package org.simplemodeling.textus.smworkflow.admission

import io.circe.{ACursor, Json}
import java.nio.charset.StandardCharsets.UTF_8

/** The evidence that a review or a repair receives, in a form that names no
  * language, build tool or protocol. An adapter turns its own facts into items.
  * This form reads nothing, runs nothing and grants no authority.
  * @since   Dec. 25, 2026
  * @version Dec. 28, 2026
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
    /** A complete file of the candidate. */
    case File(source: String, content: LanguageText)
    /** The text of a file that the change deletes. The candidate no longer has it. */
    case Removed(source: String, content: LanguageText)

    /** Text comes from the candidate itself and needs no provider. */
    def role: Option[Role] = this match {
      case _: Check | _: TestFailure => Some(Role.Build)
      case _: Diagnostic => Some(Role.Diagnostic)
      case _: Symbol => Some(Role.Semantic)
      case _: Action => Some(Role.CodeAction)
      case _: Rewrite => Some(Role.Rewrite)
      case _: Excerpt | _: File | _: Removed => None
    }
  }

  /** The state of one source from which a tool derived a fact. */
  final case class SourceState(source: String, blob: String)
  final case class ToolVersion(name: String, version: String)
  /** What a tool fact was derived from. The option, class path and similar values are
    * identities that only need to be comparable. */
  final case class Basis(sources: Vector[SourceState], target: String, sourceSet: String, compilerOptions: String,
    classpath: String, tools: Vector[ToolVersion])

  /** One acceptance condition or one failure, with the roles that can answer it.
    * `files` names the sources that it can only be judged on as a whole. */
  final case class Requirement(identity: String, description: String, roles: Vector[Role],
    files: Vector[String] = Vector.empty)
  final case class Item(identity: String, serves: Vector[String], origin: Origin, candidate: Candidate,
    fact: Fact, extension: Option[Extension] = None, basis: Option[Basis] = None)
  /** What a gap means for a decision about its requirement. */
  enum Effect {
    case Blocks
    /** It blocks only a requirement whose description mentions one of these names. */
    case Names(names: Vector[String])
    /** It is reported and blocks nothing. */
    case Note
  }
  /** The complete text of `files` closes the gap. */
  final case class Gap(requirement: String, role: Option[Role], reason: GapReason, detail: String,
    effect: Effect = Effect.Blocks, files: Vector[String] = Vector.empty)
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

  /** Whether a decision about one requirement can rest on the evidence. */
  enum Sufficiency {
    case Sufficient
    /** `files` must be supplied complete. The gaps cannot be closed by them. */
    case Insufficient(gaps: Vector[Gap], files: Vector[String])
  }

  /** Judges each requirement by its own evidence. A line that is not supplied is no gap. */
  def assess(collection: Collection): Vector[(String, Sufficiency)] = {
    val whole = collection.items.collect { case Item(_, _, _, _, Fact.File(source, _), _, _) => source }.toSet
    collection.request.requirements.map { requirement =>
      val open = collection.gaps.filter(g => g.requirement == requirement.identity && _affects(g, requirement) &&
        (g.files.isEmpty || !g.files.forall(whole)))
      val files = (requirement.files ++ open.flatMap(_.files)).distinct.filterNot(whole)
      val nothing = Option.when(!collection.items.exists(_.serves.contains(requirement.identity)))(
        Gap(requirement.identity, None, GapReason.Absent, "no evidence is supplied"))
      val gaps = open.filter(_.files.isEmpty) ++ nothing
      requirement.identity -> (if (gaps.isEmpty && files.isEmpty) Sufficiency.Sufficient else Sufficiency.Insufficient(gaps, files))
    }
  }

  private def _affects(gap: Gap, requirement: Requirement): Boolean = gap.effect match {
    case Effect.Blocks => true
    case Effect.Note => false
    case Effect.Names(names) => names.exists(mentions(requirement.description, _))
  }

  /** Whether a text mentions a declared name, the last part of a qualified name, or the name of a file with
    * or without its directory. A lower-case name such as `check` is also a common word. It counts only in
    * backquotes, after a dot or before a parenthesis. */
  def mentions(text: String, name: String): Boolean = {
    // Text of another script can follow an ASCII name without a space.
    def _part_(i: Int, edge: Char = 'a'): Boolean = i >= 0 && i < text.length && (Character.isUnicodeIdentifierPart(text(i)) || text(i) == '$') &&
      (text(i) < 128 || edge >= 128)
    def _word_(value: String): Boolean = {
      val distinct = value.exists(c => c.isUpper || c.isDigit || !c.isLetter)
      Iterator.iterate(text.indexOf(value))(i => text.indexOf(value, i + 1)).takeWhile(_ >= 0).exists { i =>
        val end = i + value.length
        !_part_(i - 1, value.head) && !_part_(end, value.last) && (distinct || _quoted_(i) || i > 1 && text(i - 1) == '.' && _part_(i - 2) || text.startsWith("(", end))
      }
    }
    def _quoted_(at: Int): Boolean = text.take(at).count(_ == '`') % 2 == 1
    name.nonEmpty && (_word_(name) || name.contains("/") && _word_(name.substring(name.lastIndexOf('/') + 1)) ||
      !name.contains("/") && name.contains(".") && {
      val last = name.substring(name.lastIndexOf('.') + 1)
      last.nonEmpty && _word_(last)
    })
  }

  /** The parts in which the state of a build differs. A tool fact holds only while none does. */
  def changed(saved: Basis, current: Basis): Vector[String] = {
    val before = saved.sources.map(s => s.source -> s.blob).toMap
    val after = current.sources.map(s => s.source -> s.blob).toMap
    (saved.sources ++ current.sources).map(_.source).distinct.filterNot(s => before.get(s) == after.get(s)).map("source " + _) ++ Vector(
      "target" -> (saved.target == current.target), "source set" -> (saved.sourceSet == current.sourceSet),
      "compiler options" -> (saved.compilerOptions == current.compilerOptions),
      "class path" -> (saved.classpath == current.classpath),
      "tool versions" -> (saved.tools.toSet == current.tools.toSet)).collect { case (part, false) => part }
  }

  /** Whether a build or a tool gave the fact. Text of the candidate and names that were found in it need no basis. */
  private def _derived(item: Item): Boolean = item.fact.role.exists {
    case Role.Semantic => item.origin == Origin.ToolFact
    case _ => true
  }

  /** Retained evidence for another round on the same candidate. A stale verdict, failure, fact or proposal
    * becomes a gap, and so does one without a recorded basis. */
  def reuse(saved: Collection, candidate: Candidate, current: Basis): Either[Refusal, Collection] =
    if (saved.request.candidate != candidate || saved.items.exists(_.candidate != candidate))
      Left(Refusal.CrossedCandidate(saved.items.find(_.candidate != candidate).fold("request")(_.identity)))
    else {
      val states = saved.items.map(item => item -> (item.basis match {
        case Some(basis) => changed(basis, current)
        case None if _derived(item) => Vector("an unrecorded basis")
        case None => Vector.empty
      }))
      val stale = for {
        (item, parts) <- states
        if parts.nonEmpty
        requirement <- item.serves
      } yield Gap(requirement, item.fact.role, GapReason.Stale, item.identity + " is not reused: " + parts.mkString(", "))
      Right(saved.copy(items = states.collect { case (item, parts) if parts.isEmpty => item }, gaps = saved.gaps ++ stale))
    }

  /** The column of the same character in another unit. A column inside a character or
    * beyond the line has none. */
  def column(line: String, value: Int, from: ColumnUnit, to: ColumnUnit): Option[Int] = {
    def _width_(point: Int, unit: ColumnUnit): Int = unit match {
      case ColumnUnit.Utf8 => new String(Character.toChars(point)).getBytes(UTF_8).length
      case ColumnUnit.Utf16 => Character.charCount(point)
      case ColumnUnit.CodePoint => 1
    }
    val starts = line.codePoints().toArray.toVector.scanLeft((1, 1)) { case ((a, b), point) =>
      (a + _width_(point, from), b + _width_(point, to)) }
    starts.collectFirst { case (`value`, result) => result }
  }

  /** The same collection always gives the same text, so it can be measured
    * before a route is chosen. */
  def encode(collection: Collection): String = _collection_json(collection).noSpaces
  def encodedBytes(collection: Collection): Int = encode(collection).getBytes(UTF_8).length

  /** A record from before this form has no evidence and takes the baseline path. */
  enum Record {
    case Evidence(collection: Collection)
    case Baseline
  }
  def decode(text: String): Either[String, Record] = io.circe.parser.parse(text).left.map(_ => "the record is no JSON").flatMap { json =>
    val cursor = json.hcursor
    if (!json.isObject) Left("the record is no object")
    else cursor.downField("form").focus match {
      case None => Right(Record.Baseline)
      case Some(value) if !value.asString.contains(_version) => Left("the version of the evidence is not supported: " + value.noSpaces)
      case _ => _read_collection(cursor).flatMap { collection =>
        val identities = collection.items.map(_.identity)
        val requirements = collection.request.requirements.map(_.identity).toSet
        Either.cond(_valid(collection.request) && collection.items.forall(i => _valid(i) && i.serves.forall(requirements)) &&
          identities.distinct == identities && collection.gaps.forall(g => requirements(g.requirement)),
          Record.Evidence(collection), "the evidence is invalid")
      }
    }
  }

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
      request.requirements.forall(r => _name(r.identity) && r.description.trim.nonEmpty && r.roles.distinct == r.roles &&
        r.files.forall(_name) && r.files.distinct == r.files)
  }
  private def _valid(candidate: Candidate): Boolean = _name(candidate.workspace) && _name(candidate.revision)
  private def _valid(item: Item): Boolean = _name(item.identity) && item.serves.nonEmpty &&
    item.serves.distinct == item.serves && item.extension.forall(e => _name(e.owner)) && item.basis.forall(_valid) && (item.fact match {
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
      case Fact.File(source, content) => _name(source) && _name(content.language)
      case Fact.Removed(source, content) => _name(source) && _name(content.language)
    })
  private def _valid(basis: Basis): Boolean = basis.sources.nonEmpty && basis.sources.forall(s => _name(s.source) && _name(s.blob)) &&
    basis.sources.map(_.source).distinct.size == basis.sources.size && basis.tools.nonEmpty &&
    basis.tools.forall(t => _name(t.name) && _name(t.version)) &&
    Vector(basis.target, basis.sourceSet, basis.compilerOptions, basis.classpath).forall(_name)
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

  private val _version = "sm-workflow.evidence.v1"

  private def _collection_json(value: Collection): Json = Json.obj(
    "form" -> _text(_version),
    "task" -> _text(value.request.task.toString),
    "candidate" -> Json.obj("workspace" -> _text(value.request.candidate.workspace),
      "revision" -> _text(value.request.candidate.revision)),
    "requirements" -> Json.fromValues(value.request.requirements.map(r => _object("identity" -> Some(_text(r.identity)),
      "description" -> Some(_text(r.description)), "roles" -> Some(_texts(r.roles.map(_.toString))),
      "files" -> _some(r.files.map(_text))))),
    "items" -> Json.fromValues(value.items.map(_item_json)),
    "gaps" -> Json.fromValues(value.gaps.map(g => _object("requirement" -> Some(_text(g.requirement)),
      "role" -> g.role.map(r => _text(r.toString)), "reason" -> Some(_text(g.reason.toString)),
      "detail" -> Some(_text(g.detail)), "effect" -> _effect_json(g.effect), "files" -> _some(g.files.map(_text))))))

  /** The usual effect is left out. */
  private def _effect_json(value: Effect): Option[Json] = value match {
    case Effect.Blocks => None
    case Effect.Note => Some(_text("Note"))
    case Effect.Names(names) => Some(Json.obj("names" -> _texts(names)))
  }

  /** Every item belongs to the candidate of the collection, so it is not repeated. */
  private def _item_json(item: Item): Json = _object("identity" -> Some(_text(item.identity)),
    "serves" -> Some(_texts(item.serves)), "origin" -> Some(_text(item.origin.toString)),
    "kind" -> Some(_text(item.fact.productPrefix)), "fact" -> Some(factJson(item.fact)),
    "extension" -> item.extension.map(e => Json.obj("owner" -> _text(e.owner), "value" -> e.value)),
    "basis" -> item.basis.map(b => Json.obj(
      "sources" -> Json.fromValues(b.sources.map(s => Json.obj("source" -> _text(s.source), "blob" -> _text(s.blob)))),
      "target" -> _text(b.target), "sourceSet" -> _text(b.sourceSet), "compilerOptions" -> _text(b.compilerOptions),
      "classpath" -> _text(b.classpath),
      "tools" -> Json.fromValues(b.tools.map(t => Json.obj("name" -> _text(t.name), "version" -> _text(t.version)))))))

  private[admission] def factJson(fact: Fact): Json = fact match {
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
    case Fact.File(source, content) => Json.obj("source" -> _text(source), "content" -> _language_json(content))
    case Fact.Removed(source, content) => Json.obj("removedSource" -> _text(source), "content" -> _language_json(content))
  }
  private def _language_json(value: LanguageText): Json =
    Json.obj("language" -> _text(value.language), "text" -> _text(value.text))
  private def _edits_json(edits: Vector[Edit]): Json = Json.fromValues(edits.map(e => Json.obj(
    "location" -> _location_json(e.location), "expected" -> _text(e.expected), "replacement" -> _text(e.replacement))))
  private def _location_json(value: Location): Json = _object("source" -> Some(_text(value.source)),
    "lines" -> value.range.map(r => Json.arr(Json.fromInt(r.firstLine), Json.fromInt(r.lastLine))),
    "columns" -> value.range.flatMap(_.columns).map(c => Json.obj("first" -> Json.fromInt(c.first),
      "last" -> Json.fromInt(c.last), "unit" -> _text(c.unit.toString))))

  // Reading. An unknown value is an error and never a default.

  private type Read[A] = Either[String, A]
  private def _field[A: io.circe.Decoder](cursor: ACursor, name: String): Read[A] =
    cursor.get[A](name).left.map(_ => "the field " + name + " is missing or invalid")
  private def _maybe[A: io.circe.Decoder](cursor: ACursor, name: String): Read[Option[A]] =
    if (cursor.downField(name).succeeded) _field[A](cursor, name).map(Some(_)) else Right(None)
  private def _read_texts(cursor: ACursor, name: String): Read[Vector[String]] = _maybe[Vector[String]](cursor, name).map(_.getOrElse(Vector.empty))
  private def _named[A](cursor: ACursor, name: String, values: Array[A]): Read[A] = _field[String](cursor, name).flatMap(text =>
    values.find(_.toString == text).toRight("the value " + text + " of " + name + " is unknown"))
  private def _all[A](cursor: ACursor, name: String, required: Boolean)(read: ACursor => Read[A]): Read[Vector[A]] =
    cursor.downField(name).focus match {
      case None => Either.cond(!required, Vector.empty, "the field " + name + " is missing")
      case Some(value) => value.asArray.toRight("the field " + name + " is no list").flatMap(_.foldLeft[Read[Vector[A]]](Right(Vector.empty)) {
        (saved, next) => saved.flatMap(values => read(next.hcursor).map(values :+ _)) })
    }
  private def _optional[A](cursor: ACursor, name: String)(read: ACursor => Read[A]): Read[Option[A]] = {
    val field = cursor.downField(name)
    if (field.succeeded) read(field).map(Some(_)) else Right(None)
  }

  private def _read_collection(cursor: ACursor): Read[Collection] = for {
    task <- _named(cursor, "task", TaskKind.values)
    candidatefield = cursor.downField("candidate")
    workspace <- _field[String](candidatefield, "workspace")
    revision <- _field[String](candidatefield, "revision")
    candidate = Candidate(workspace, revision)
    requirements <- _all(cursor, "requirements", true)(c => for {
      identity <- _field[String](c, "identity")
      description <- _field[String](c, "description")
      names <- _read_texts(c, "roles")
      roles <- names.foldLeft[Read[Vector[Role]]](Right(Vector.empty))((saved, name) => for {
        values <- saved
        role <- Role.values.find(_.toString == name).toRight("the role " + name + " is unknown")
      } yield values :+ role)
      files <- _read_texts(c, "files")
    } yield Requirement(identity, description, roles, files))
    items <- _all(cursor, "items", true)(_read_item(_, candidate))
    gaps <- _all(cursor, "gaps", true)(c => for {
      requirement <- _field[String](c, "requirement")
      role <- if (c.downField("role").succeeded) _named(c, "role", Role.values).map(Some(_)) else Right(None)
      reason <- _named(c, "reason", GapReason.values)
      detail <- _field[String](c, "detail")
      effect <- _read_effect(c.downField("effect"))
      files <- _read_texts(c, "files")
    } yield Gap(requirement, role, reason, detail, effect, files))
  } yield Collection(Request(task, candidate, requirements), items, gaps)

  private def _read_effect(cursor: ACursor): Read[Effect] = cursor.focus match {
    case None => Right(Effect.Blocks)
    case Some(value) if value.asString.contains("Note") => Right(Effect.Note)
    case Some(_) => _field[Vector[String]](cursor, "names").map(Effect.Names(_))
  }

  private def _read_item(cursor: ACursor, candidate: Candidate): Read[Item] = for {
    identity <- _field[String](cursor, "identity")
    serves <- _field[Vector[String]](cursor, "serves")
    origin <- _named(cursor, "origin", Origin.values)
    kind <- _field[String](cursor, "kind")
    fact <- _read_fact(kind, cursor.downField("fact"))
    extension <- _optional(cursor, "extension")(c => for {
      owner <- _field[String](c, "owner")
      value <- _field[Json](c, "value")
    } yield Extension(owner, value))
    basis <- _optional(cursor, "basis")(c => for {
      sources <- _all(c, "sources", true)(s => for {
        source <- _field[String](s, "source")
        blob <- _field[String](s, "blob")
      } yield SourceState(source, blob))
      target <- _field[String](c, "target")
      sourceset <- _field[String](c, "sourceSet")
      options <- _field[String](c, "compilerOptions")
      classpath <- _field[String](c, "classpath")
      tools <- _all(c, "tools", true)(t => for {
        name <- _field[String](t, "name")
        version <- _field[String](t, "version")
      } yield ToolVersion(name, version))
    } yield Basis(sources, target, sourceset, options, classpath, tools))
  } yield Item(identity, serves, origin, candidate, fact, extension, basis)

  private def _read_fact(kind: String, cursor: ACursor): Read[Fact] = kind match {
    case "Check" => for {
      identity <- _field[String](cursor, "check")
      verdict <- _named(cursor, "verdict", Verdict.values)
    } yield Fact.Check(identity, verdict)
    case "TestFailure" => for {
      check <- _field[String](cursor, "check")
      suite <- _field[String](cursor, "suite")
      test <- _field[String](cursor, "test")
      location <- _optional(cursor, "location")(_read_location)
      message <- _field[String](cursor, "message")
      expected <- _maybe[String](cursor, "expected")
      actual <- _maybe[String](cursor, "actual")
    } yield Fact.TestFailure(check, suite, test, location, message, expected, actual)
    case "Diagnostic" => for {
      diagnostickind <- _named(cursor, "diagnosticKind", DiagnosticKind.values)
      severity <- _named(cursor, "severity", Severity.values)
      code <- _maybe[String](cursor, "code")
      message <- _field[String](cursor, "message")
      location <- _optional(cursor, "location")(_read_location)
      related <- _all(cursor, "related", false)(c => for {
        place <- _read_location(c.downField("location"))
        text <- _field[String](c, "message")
      } yield Related(place, text))
    } yield Fact.Diagnostic(diagnostickind, severity, code, message, location, related)
    case "Symbol" => for {
      name <- _field[String](cursor, "name")
      signature <- _read_language(cursor.downField("signature"))
      definition <- _optional(cursor, "definition")(_read_location)
    } yield Fact.Symbol(name, signature, definition)
    case "Action" => for {
      title <- _field[String](cursor, "title")
      edits <- _read_edits(cursor)
    } yield Fact.Action(title, edits)
    case "Rewrite" => for {
      rule <- _field[String](cursor, "rule")
      edits <- _read_edits(cursor)
    } yield Fact.Rewrite(rule, edits)
    case "Excerpt" => for {
      location <- _read_location(cursor.downField("location"))
      content <- _read_language(cursor.downField("content"))
    } yield Fact.Excerpt(location, content)
    case "File" => for {
      source <- _field[String](cursor, "source")
      content <- _read_language(cursor.downField("content"))
    } yield Fact.File(source, content)
    case "Removed" => for {
      source <- _field[String](cursor, "removedSource")
      content <- _read_language(cursor.downField("content"))
    } yield Fact.Removed(source, content)
    case _ => Left("the kind " + kind + " is unknown")
  }

  private def _read_language(cursor: ACursor): Read[LanguageText] = for {
    language <- _field[String](cursor, "language")
    text <- _field[String](cursor, "text")
  } yield LanguageText(language, text)

  private def _read_edits(cursor: ACursor): Read[Vector[Edit]] = _all(cursor, "edits", true)(c => for {
    location <- _read_location(c.downField("location"))
    expected <- _field[String](c, "expected")
    replacement <- _field[String](c, "replacement")
  } yield Edit(location, expected, replacement))

  private def _read_location(cursor: ACursor): Read[Location] = for {
    source <- _field[String](cursor, "source")
    lines <- _maybe[Vector[Int]](cursor, "lines")
    columns <- _optional(cursor, "columns")(c => for {
      first <- _field[Int](c, "first")
      last <- _field[Int](c, "last")
      unit <- _named(c, "unit", ColumnUnit.values)
    } yield Columns(first, last, unit))
    range <- lines match {
      case None => Either.cond(columns.isEmpty, None, "columns need lines")
      case Some(Vector(first, last)) => Right(Some(Range(first, last, columns)))
      case Some(_) => Left("lines must have a first and a last line")
    }
  } yield Location(source, range)
}
