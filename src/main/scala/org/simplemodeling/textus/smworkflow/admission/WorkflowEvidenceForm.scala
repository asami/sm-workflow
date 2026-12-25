package org.simplemodeling.textus.smworkflow.admission

import io.circe.Json
import java.nio.charset.StandardCharsets.UTF_8

/** The evidence that a review or a repair receives, in a form that names no
  * language, build tool or protocol. An adapter turns its own facts into items.
  * This form reads nothing, runs nothing and grants no authority.
  * @since   Dec. 25, 2026
  * @version Dec. 25, 2026
  * @author  ASAMI, Tomoharu
  */
private[smworkflow] object WorkflowEvidenceForm {
  enum TaskKind { case Review, FailedTest, CompilerError }
  /** What a provider supplies. Each role is enabled on its own. */
  enum Role { case Build, Diagnostic, Semantic, CodeAction, Rewrite }
  /** A tool fact was observed. A suggestion or an inference is never a fact. */
  enum Origin { case ToolFact, ToolSuggestion, Inference }
  enum GapReason { case Unsupported, Unknown, Partial, Stale, Absent, Unreadable, Ambiguous, Withheld }
  enum ColumnUnit { case Utf8, Utf16, CodePoint }
  enum DiagnosticKind { case Compiler, Lint, Static, Runtime }
  enum Severity { case Error, Warning, Information }
  enum Verdict { case Passed, Failed, NotRun }

  final case class Candidate(workspace: String, revision: String)
  /** Columns are 1-based and carry their unit. The last column is included. */
  final case class Columns(first: Int, last: Int, unit: ColumnUnit)
  final case class Range(firstLine: Int, lastLine: Int, columns: Option[Columns] = None)
  final case class Location(source: String, range: Option[Range])
  final case class LanguageText(language: String, text: String)
  final case class Edit(location: Location, expected: String, replacement: String)
  final case class Related(location: Location, message: String)
  /** Data that only the named owner understands. No shared decision reads it. */
  final case class Extension(owner: String, value: Json)

  enum Fact {
    case Check(identity: String, verdict: Verdict)
    case TestFailure(check: String, suite: String, test: String, location: Option[Location],
      message: String, expected: Option[String], actual: Option[String])
    case Diagnostic(kind: DiagnosticKind, severity: Severity, code: Option[String], message: String,
      location: Option[Location], related: Vector[Related])
    case Symbol(name: String, signature: LanguageText, definition: Option[Location])
    case Action(title: String, edits: Vector[Edit])
    case Rewrite(rule: String, edits: Vector[Edit])
    /** Text of the candidate. Its line count equals its range. */
    case Excerpt(location: Location, content: LanguageText)

    /** An excerpt comes from the candidate itself and needs no provider. */
    def role: Option[Role] = this match {
      case _: Check | _: TestFailure => Some(Role.Build)
      case _: Diagnostic => Some(Role.Diagnostic)
      case _: Symbol => Some(Role.Semantic)
      case _: Action => Some(Role.CodeAction)
      case _: Rewrite => Some(Role.Rewrite)
      case _: Excerpt => None
    }
  }

  /** One acceptance condition or one failure, with the roles that can answer it. */
  final case class Requirement(identity: String, description: String, roles: Vector[Role])
  final case class Item(identity: String, serves: Vector[String], origin: Origin, candidate: Candidate,
    fact: Fact, extension: Option[Extension] = None)
  final case class Gap(requirement: String, role: Option[Role], reason: GapReason, detail: String)
  final case class Request(task: TaskKind, candidate: Candidate, requirements: Vector[Requirement])

  enum Answer {
    case Complete(items: Vector[Item])
    case Partial(items: Vector[Item], missing: String)
    /** The provider only knows another candidate. Its facts are not passed on. */
    case Stale(observed: Candidate)
    case Unsupported(detail: String)
    case Unknown(detail: String)
  }

  sealed trait Provider {
    def role: Role
    def answer(request: Request): Answer
  }
  /** Reports results that the runtime's own validation already retained. */
  trait BuildProvider extends Provider { final val role = Role.Build }
  trait DiagnosticProvider extends Provider { final val role = Role.Diagnostic }
  trait SemanticProvider extends Provider { final val role = Role.Semantic }
  /** Proposes edits. It applies none. */
  trait CodeActionProvider extends Provider { final val role = Role.CodeAction }
  trait RewriteProvider extends Provider { final val role = Role.Rewrite }

  final case class Collection(request: Request, items: Vector[Item], gaps: Vector[Gap]) {
    def open: Vector[Requirement] = request.requirements.filter(r => gaps.exists(_.requirement == r.identity))
  }
  enum Refusal {
    case InvalidRequest
    case DuplicateRole(role: Role)
    case WrongRole(item: String)
    /** The item serves a requirement that does not name the role of the item. */
    case UnrequestedRole(item: String)
    case CrossedCandidate(item: String)
    case UnknownRequirement(item: String)
    case InvalidItem(item: String)
    case ConflictingItem(item: String)
  }

  /** Join the answers and the excerpts for one request. The order in which they
    * arrive does not matter. A requested role that gave nothing usable for a
    * requirement always leaves a gap. */
  def collect(request: Request, answers: Vector[(Role, Answer)],
    excerpts: Vector[Item] = Vector.empty): Either[Refusal, Collection] = {
    val requirements = request.requirements.map(_.identity)
    val roles = answers.map(_._1)
    val supplied = answers.flatMap((role, answer) => _items(answer).map(Some(role) -> _)) ++ excerpts.map(None -> _)
    val items = supplied.map(_._2).distinct.sortBy(_.identity)
    def _refusal_(role: Option[Role], item: Item): Option[Refusal] =
      if (item.fact.role != role) Some(Refusal.WrongRole(item.identity))
      else if (item.candidate != request.candidate) Some(Refusal.CrossedCandidate(item.identity))
      else if (!item.serves.forall(requirements.contains)) Some(Refusal.UnknownRequirement(item.identity))
      else if (request.requirements.exists(r => item.serves.contains(r.identity) && !role.forall(r.roles.contains)))
        Some(Refusal.UnrequestedRole(item.identity))
      else Option.when(!_valid(item))(Refusal.InvalidItem(item.identity))
    if (!_valid(request)) Left(Refusal.InvalidRequest)
    else roles.diff(roles.distinct).headOption.map(Refusal.DuplicateRole(_))
      .orElse(supplied.sortBy(_._2.identity).flatMap((role, item) => _refusal_(role, item)).headOption)
      .orElse(items.zip(items.drop(1)).collectFirst {
        case (a, b) if a.identity == b.identity => Refusal.ConflictingItem(a.identity) }) match {
        case Some(refusal) => Left(refusal)
        case None =>
          val known = answers.toMap
          val gaps = for {
            requirement <- request.requirements
            role <- requirement.roles
            gap <- _gap(requirement, role, known.get(role))
          } yield gap
          Right(Collection(request, items, gaps))
      }
  }

  /** The same collection always gives the same text, so it can be measured
    * before a route is chosen. */
  def encode(collection: Collection): String = _collection_json(collection).noSpaces
  def encodedBytes(collection: Collection): Int = encode(collection).getBytes(UTF_8).length

  private def _items(answer: Answer): Vector[Item] = answer match {
    case Answer.Complete(items) => items
    case Answer.Partial(items, _) => items
    case _ => Vector.empty
  }

  private def _gap(requirement: Requirement, role: Role, answer: Option[Answer]): Option[Gap] = {
    def _gap_(reason: GapReason, detail: String) = Some(Gap(requirement.identity, Some(role), reason, detail))
    answer match {
      case None => _gap_(GapReason.Unsupported, "no provider is enabled")
      case Some(Answer.Unsupported(detail)) => _gap_(GapReason.Unsupported, detail)
      case Some(Answer.Unknown(detail)) => _gap_(GapReason.Unknown, detail)
      case Some(Answer.Stale(observed)) => _gap_(GapReason.Stale, "observed at " + observed.revision)
      case Some(Answer.Partial(_, missing)) => _gap_(GapReason.Partial, missing)
      case Some(Answer.Complete(items)) =>
        if (items.exists(_.serves.contains(requirement.identity))) None
        else _gap_(GapReason.Absent, "the provider has nothing for this requirement")
    }
  }

  private def _valid(request: Request): Boolean = {
    val identities = request.requirements.map(_.identity)
    _valid(request.candidate) && identities.nonEmpty && identities.distinct == identities &&
      request.requirements.forall(r => _name(r.identity) && r.description.trim.nonEmpty && r.roles.distinct == r.roles)
  }
  private def _valid(candidate: Candidate): Boolean = _name(candidate.workspace) && _name(candidate.revision)
  private def _valid(item: Item): Boolean = _name(item.identity) && item.serves.nonEmpty &&
    item.serves.distinct == item.serves && item.extension.forall(e => _name(e.owner)) && (item.fact match {
      case Fact.Check(identity, _) => _name(identity)
      case Fact.TestFailure(check, suite, test, location, _, _, _) =>
        _name(check) && _name(suite) && test.trim.nonEmpty && location.forall(_valid)
      case Fact.Diagnostic(_, _, _, message, location, related) =>
        message.trim.nonEmpty && location.forall(_valid) && related.forall(r => _valid(r.location))
      case Fact.Symbol(name, signature, definition) => _name(name) && _name(signature.language) && definition.forall(_valid)
      case Fact.Action(title, edits) => title.trim.nonEmpty && _valid_edits(edits)
      case Fact.Rewrite(rule, edits) => _name(rule) && _valid_edits(edits)
      case Fact.Excerpt(location, content) => _valid(location) && _name(content.language) &&
        location.range.exists(r => r.columns.isEmpty && content.text.split("\n", -1).length == r.lastLine - r.firstLine + 1)
    })
  private def _valid_edits(edits: Vector[Edit]): Boolean = edits.nonEmpty &&
    edits.forall(e => _valid(e.location) && e.location.range.nonEmpty && e.expected != e.replacement)
  private def _valid(location: Location): Boolean = _name(location.source) && location.range.forall { range =>
    range.firstLine >= 1 && range.lastLine >= range.firstLine && range.columns.forall(c => c.first >= 1 && c.last >= 1 &&
      (range.lastLine > range.firstLine || c.last >= c.first))
  }
  private def _name(value: String): Boolean = value.trim.nonEmpty && value.trim == value && !value.exists(_.isControl)

  private def _text(value: String): Json = Json.fromString(value)
  private def _texts(values: Vector[String]): Json = Json.fromValues(values.map(_text))
  /** Absent values and empty lists are left out. */
  private def _object(fields: (String, Option[Json])*): Json =
    Json.obj(fields.collect { case (name, Some(value)) => name -> value }*)
  private def _some(values: Vector[Json]): Option[Json] = Option.when(values.nonEmpty)(Json.fromValues(values))

  private def _collection_json(value: Collection): Json = Json.obj(
    "task" -> _text(value.request.task.toString),
    "candidate" -> Json.obj("workspace" -> _text(value.request.candidate.workspace),
      "revision" -> _text(value.request.candidate.revision)),
    "requirements" -> Json.fromValues(value.request.requirements.map(r => Json.obj("identity" -> _text(r.identity),
      "description" -> _text(r.description), "roles" -> _texts(r.roles.map(_.toString))))),
    "items" -> Json.fromValues(value.items.map(_item_json)),
    "gaps" -> Json.fromValues(value.gaps.map(g => _object("requirement" -> Some(_text(g.requirement)),
      "role" -> g.role.map(r => _text(r.toString)), "reason" -> Some(_text(g.reason.toString)),
      "detail" -> Some(_text(g.detail))))))

  /** Every item belongs to the candidate of the collection, so it is not repeated. */
  private def _item_json(item: Item): Json = _object("identity" -> Some(_text(item.identity)),
    "serves" -> Some(_texts(item.serves)), "origin" -> Some(_text(item.origin.toString)),
    "kind" -> Some(_text(item.fact.productPrefix)), "fact" -> Some(_fact_json(item.fact)),
    "extension" -> item.extension.map(e => Json.obj("owner" -> _text(e.owner), "value" -> e.value)))

  private def _fact_json(fact: Fact): Json = fact match {
    case Fact.Check(identity, verdict) => Json.obj("check" -> _text(identity), "verdict" -> _text(verdict.toString))
    case Fact.TestFailure(check, suite, test, location, message, expected, actual) => _object(
      "check" -> Some(_text(check)), "suite" -> Some(_text(suite)), "test" -> Some(_text(test)),
      "location" -> location.map(_location_json), "message" -> Some(_text(message)),
      "expected" -> expected.map(_text), "actual" -> actual.map(_text))
    case Fact.Diagnostic(kind, severity, code, message, location, related) => _object(
      "diagnosticKind" -> Some(_text(kind.toString)), "severity" -> Some(_text(severity.toString)),
      "code" -> code.map(_text), "message" -> Some(_text(message)), "location" -> location.map(_location_json),
      "related" -> _some(related.map(r => Json.obj("location" -> _location_json(r.location), "message" -> _text(r.message)))))
    case Fact.Symbol(name, signature, definition) => _object("name" -> Some(_text(name)),
      "signature" -> Some(_language_json(signature)), "definition" -> definition.map(_location_json))
    case Fact.Action(title, edits) => Json.obj("title" -> _text(title), "edits" -> _edits_json(edits))
    case Fact.Rewrite(rule, edits) => Json.obj("rule" -> _text(rule), "edits" -> _edits_json(edits))
    case Fact.Excerpt(location, content) => Json.obj("location" -> _location_json(location),
      "content" -> _language_json(content))
  }
  private def _language_json(value: LanguageText): Json =
    Json.obj("language" -> _text(value.language), "text" -> _text(value.text))
  private def _edits_json(edits: Vector[Edit]): Json = Json.fromValues(edits.map(e => Json.obj(
    "location" -> _location_json(e.location), "expected" -> _text(e.expected), "replacement" -> _text(e.replacement))))
  private def _location_json(value: Location): Json = _object("source" -> Some(_text(value.source)),
    "lines" -> value.range.map(r => Json.arr(Json.fromInt(r.firstLine), Json.fromInt(r.lastLine))),
    "columns" -> value.range.flatMap(_.columns).map(c => Json.obj("first" -> Json.fromInt(c.first),
      "last" -> Json.fromInt(c.last), "unit" -> _text(c.unit.toString))))
}
