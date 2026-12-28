package org.simplemodeling.textus.smworkflow.admission

import io.circe.Json
import java.nio.charset.StandardCharsets.UTF_8
import CompilerCauseRepair as C
import WorkflowEvidenceForm.*
import WorkflowEvidenceSelection.*

/** Collects what a repair needs for each cause of a failed compilation. The compiler message comes
  * first, then the candidate text, then existing SemanticDB files. A tool is asked last, and only
  * for a fact that is still missing. It starts no compiler.
  * @since   Dec. 25, 2026
  * @version Dec. 28, 2026
  * @author  ASAMI, Tomoharu
  */
private[smworkflow] object CompilerEvidence {
  enum Family { case TypeMismatch, MissingMember, UnresolvedSymbol, Overload, Implicit }
  /** Scala 2 and Scala 3 word the same failure differently. */
  enum Dialect { case Scala2, Scala3 }

  /** What the message itself says. Texts are those of the compiler. */
  final case class Stated(family: Family, dialect: Dialect, name: Option[String] = None, expected: Option[String] = None,
    actual: Option[String] = None, receiver: Option[String] = None, arguments: Option[String] = None,
    candidates: Vector[String] = Vector.empty)

  private val _mismatch2 = "(?s).*type mismatch;\\s*found\\s*: (.*?)\\n\\s*required: ([^\\n]*).*".r
  private val _mismatch3 = "(?s).*Found:\\s+(.*?)\\nRequired:\\s+(.*?)(?:\\n(?:where:|longer explanation|The following import|One of the following|Note).*)?".r
  private val _member = "(?s).*?(?:value|method|type|object) (\\S+) is not a member of (package )?(.*?)(?:, but could be made available.*| - did you mean.*)?".r
  private val _absent2 = "(?s).*not found: (?:value|type|object) (\\S+).*".r
  private val _absent3 = "(?s).*Not found: (?:type |object )?([^\\s]+).*".r
  private val _overload2 = "(?s).*overloaded method (?:value |constructor )?(\\S+) with alternatives:\\s*(.*?)\\s*cannot be applied to \\((.*?)\\)\\s*(?:\\n.*)?".r
  private val _needs3 = "(?:type arguments \\[.*?\\] and )?(?:arguments \\((.*)\\)(?: and expected result type (.*?))?|expected type (.*?))\\s*"
  private val _overload3 = ("(?s).*None of the overloaded alternatives of (?:method|constructor) (\\S+) in .*? with types\\s*(.*?)\\s*match " + _needs3).r
  private val _ambiguous2 = "(?s).*ambiguous reference to overloaded definition,\\s*both (.*?)\\s*and\\s+(.*?)\\s*match (?:argument types \\((.*?)\\)|expected type ([^\\n]*)).*".r
  private val _ambiguous3 = ("(?s).*Ambiguous overload\\. The overloaded alternatives of (?:method|constructor) (\\S+) in .*? with types\\s*(.*?)\\s*both match " + _needs3).r
  private val _implicit2 = "(?s).*could not find implicit value for (?:evidence )?parameter (?:of type |\\S+: )([^\\n]*).*".r
  private val _missing_implicit2 = "(?s).*No implicit (\\S+) defined for (.*?)\\.\\s*".r
  private val _implicit3 = "(?s).*No given instance of type (.*?) was found.*".r
  private val _several_implicit2 = "(?s).*ambiguous implicit values:\\s*both (.*?)\\s*and (.*?)\\s*match expected type ([^\\n]*).*".r
  private val _several_implicit3 = "(?s).*Ambiguous (?:given instances|implicit arguments): both (.*?) and (.*?)\\s*match type (.*?)(?: of parameter.*)?".r

  private val _advice = "longer explanation available when compiling with `-explain`|\\S+ errors? found".r

  /** Text after the message proper. */
  private val _hint = ("^(?:An extension method was tried|Extension methods were tried|The following import|One of the following imports|" +
    "possible cause:|Note:? |Note that|where:|But |I found:|The tests were made under).*$").r

  /** The family of a message. Another message has none, and its text stays the only fact. */
  def classify(finding: C.Finding): Option[Stated] = {
    val scala3 = finding.code.nonEmpty || finding.message.startsWith("-- ")
    // A Scala 2 message ends with the source line. A Scala 3 message can end with advice.
    val told = finding.message.linesIterator.toVector.filterNot(line => _advice.matches(line.trim))
    val message = (if (scala3) told else told.dropRight(1)).takeWhile(line => !_hint.matches(line.trim)).mkString("\n")
    val imported = finding.source.exists(_.trim.startsWith("import "))
    def _lines_(text: String, separator: String): Vector[String] = text.split(separator).toVector.map(_.trim).filter(_.nonEmpty)
    // The compiler breaks a long type at a space or at a dot.
    def _text_(value: String): Option[String] = Option(value).map(_.trim.replaceAll("\\.\\s*\\n\\s*", ".").replaceAll("\\s*\\n\\s*\\.", ".")
      .replaceAll("\\s*\\n\\s*", " ")).filter(_.nonEmpty)
    message.trim match {
      case _several_implicit3(a, b, required) => Some(Stated(Family.Implicit, Dialect.Scala3, expected = _text_(required), candidates = Vector(a.trim, b.trim)))
      case _several_implicit2(a, b, required) => Some(Stated(Family.Implicit, Dialect.Scala2, expected = _text_(required), candidates = Vector(a.trim, b.trim)))
      case _implicit3(required) => Some(Stated(Family.Implicit, Dialect.Scala3, expected = _text_(required)))
      case _implicit2(required) => Some(Stated(Family.Implicit, Dialect.Scala2, expected = _text_(required)))
      case _missing_implicit2(owner, argument) => Some(Stated(Family.Implicit, if (scala3) Dialect.Scala3 else Dialect.Scala2,
        expected = _text_(owner + "[" + argument + "]")))
      case _overload3(name, types, arguments, result, expected) =>
        Some(Stated(Family.Overload, Dialect.Scala3, Some(name), expected = _text_(expected).orElse(_text_(result)), arguments = _text_(arguments), candidates = _lines_(types, "\\n")))
      case _ambiguous3(name, types, arguments, result, expected) =>
        Some(Stated(Family.Overload, Dialect.Scala3, Some(name), expected = _text_(expected).orElse(_text_(result)), arguments = _text_(arguments), candidates = _lines_(types, "\\n")))
      case _overload2(name, types, arguments) =>
        Some(Stated(Family.Overload, Dialect.Scala2, Some(name), arguments = _text_(arguments), candidates = _lines_(types, "<and>")))
      case _ambiguous2(a, b, arguments, expected) =>
        Some(Stated(Family.Overload, Dialect.Scala2, expected = _text_(expected), arguments = _text_(arguments), candidates = Vector(a.trim, b.trim)))
      case _mismatch2(found, required) =>
        Some(Stated(Family.TypeMismatch, Dialect.Scala2, expected = _text_(required), actual = _text_(found)))
      case _mismatch3(found, required) =>
        Some(Stated(Family.TypeMismatch, Dialect.Scala3, expected = _text_(required), actual = _text_(found)))
      case _member(name, owner, receiver) =>
        val dialect = if (scala3) Dialect.Scala3 else Dialect.Scala2
        // An import of an unknown name is an unresolved symbol. A package has no members to compare with.
        val inside = owner != null || Option(receiver).exists(_.trim.matches("[a-z0-9_]+(?:\\.[a-z0-9_]+)*"))
        Some(if (!inside && !imported) Stated(Family.MissingMember, dialect, Some(name), receiver = _text_(receiver).map(_.stripSuffix(".")))
          else Stated(Family.UnresolvedSymbol, dialect, Some(name), receiver = _text_(receiver).map(_.stripSuffix("."))))
      case _absent3(name) => Some(Stated(Family.UnresolvedSymbol, Dialect.Scala3, Some(name)))
      case _absent2(name) => Some(Stated(Family.UnresolvedSymbol, Dialect.Scala2, Some(name)))
      case _ => None
    }
  }

  /** A question for a tool, such as the members of a library type. */
  enum Question {
    case Members(receiver: String, name: String)
    case Givens(required: String)
    case SymbolNamed(name: String)
    def key: String = this match {
      case Members(receiver, name) => "members:" + receiver + "#" + name
      case Givens(required) => "givens:" + required
      case SymbolNamed(name) => "symbol:" + name
    }
  }
  /** `ask` must answer for the bound candidate. A disabled tool has a reason and is never asked. */
  final case class Tool(name: String, disabled: Option[String], ask: Question => Either[Missing, Found])

  /** A place where the compiler of this check writes SemanticDB files. `read` takes a path below it. */
  final case class SemanticRoot(location: String, read: String => Option[Array[Byte]])

  /** `actions` are proposals that an earlier tool run of this candidate retained. `basis` is the
    * build that gave the diagnostics, the facts of the tool and the actions. */
  final case class Input(candidate: Candidate, findings: Vector[C.Finding], diff: String,
    actions: Vector[Fact.Action] = Vector.empty, roots: Vector[SemanticRoot] = Vector.empty, tool: Option[Tool] = None,
    basis: Option[Basis] = None)
  final case class Selection(collection: Collection, causes: Vector[C.Cause], events: Vector[LookupEvent])
  enum Failure {
    case NoDiagnostic
    case Refused(refusal: Refusal)
  }

  private val _semantic_provider = "semanticdb"
  private val _listed = 40

  def select(input: Input, lookups: Names, index: Index): Either[Failure, Selection] =
    if (input.findings.isEmpty) Left(Failure.NoDiagnostic)
    else {
      val causes = C.causes(index.sources.map(s => s.file.path -> s.file.text), input.findings, input.diff)
      val identities = causes.indices.toVector.map(i => "diagnostic-" + (i + 1))
      val changed = changes(input.diff).getOrElse(Vector.empty)
      val results = causes.zip(identities).map((cause, identity) => _one(input, identity, cause, changed, lookups, index))
      val roles = Vector(Role.Diagnostic, Role.Semantic) ++ Option.when(input.actions.nonEmpty)(Role.CodeAction)
      val request = Request(TaskKind.CompilerError, input.candidate, causes.zip(identities).map((cause, identity) =>
        Requirement(identity, "Correct the compiler error at " + cause.representative.path + ":" + cause.representative.line, roles)))
      val actions = input.actions.zipWithIndex.map((a, i) => Item("action:" + (i + 1), identities.filter(id =>
        causes(identities.indexOf(id)).findings.exists(f => a.edits.exists(_.location.source == f.path))), Origin.ToolSuggestion, input.candidate, a, None, input.basis))
        .filter(_.serves.nonEmpty)
      val items = results.flatMap(_.items).groupBy(_.identity).toVector.sortBy(_._1).map((_, same) => same.head.copy(serves = same.flatMap(_.serves).distinct))
      def _of_(role: Role): Answer = Answer.Complete(items.filter(_.fact.role.contains(role)))
      val answers = Vector(Role.Diagnostic -> _of_(Role.Diagnostic), Role.Semantic -> _of_(Role.Semantic)) ++
        Option.when(input.actions.nonEmpty)(Role.CodeAction -> Answer.Complete(actions))
      collect(request, answers, items.filter(_.fact.role.isEmpty)).left.map(Failure.Refused(_)).map { collection =>
        // Each cause names what it misses. A symbol that nothing asked for is not missing.
        val gaps = collection.gaps.filterNot(g => g.role.contains(Role.Semantic) && g.reason == GapReason.Absent)
        Selection(withFiles(collection.copy(gaps = gaps ++ results.flatMap(_.gaps)), index), causes, lookups.events)
      }
    }

  private final case class Part(items: Vector[Item], gaps: Vector[Gap])

  /** The change inside an excerpt. A removed line can explain an error that the candidate text alone does not. */
  private def _change(changed: Vector[FileChange], path: String, first: Int, last: Int): Vector[(String, Json)] = {
    val hunks = changed.filter(_.path == path).flatMap(_.hunks)
    val added = hunks.flatMap(_.added).filter(n => first <= n && n <= last)
    val removed = hunks.flatMap(_.removed).filter((n, _) => first <= n && n <= last)
    Option.when(added.nonEmpty)("added" -> Json.fromString(compact(added))).toVector ++ Option.when(removed.nonEmpty)("removed" ->
      Json.fromValues(removed.map((n, text) => Json.arr(Json.fromInt(n), Json.fromString(text)))))
  }

  private def _one(input: Input, identity: String, cause: C.Cause, changed: Vector[FileChange], lookups: Names, index: Index): Part = {
    def _gap_(missing: Missing, effect: Effect = Effect.Blocks): Gap = Gap(identity, None, missing.reason, missing.detail, effect)
    def _item_(name: String, origin: Origin, fact: Fact, extension: Extension, basis: Option[Basis] = None): Item =
      Item(name, Vector(identity), origin, input.candidate, fact, Some(extension), basis)
    val first = cause.representative
    val stated = classify(first)
    val diagnostics = cause.findings.zipWithIndex.map { (finding, i) =>
      val said = classify(finding)
      _item_("diagnostic:" + identity + ":" + (i + 1), Origin.ToolFact,
        Fact.Diagnostic(DiagnosticKind.Compiler, Severity.Error, finding.code, finding.message, Some(Location(finding.path,
          Some(Range(finding.line, finding.line, finding.column.filter(_ > 0).map(c => Columns(c, c, ColumnUnit.Utf16)))))), Vector.empty),
        Extension("sm-workflow.selection", _stated_json(said)), input.basis)
    }
    val places = cause.findings.zipWithIndex.map { (finding, i) => index.source(finding.path) match {
      case None => Left(Missing(GapReason.Unreadable, finding.path + " has no candidate text"))
      case Some(source) if finding.line > source.lines.size => Left(Missing(GapReason.Stale, finding.path + " has no line " + finding.line))
      case Some(source) =>
        val chain = around(source.scan.all, finding.line)
        val holder = chain.filter(_.kind == DeclarationKind.Test).lastOption.orElse(chain.find(_.kind == DeclarationKind.Member))
        // Other uses of one cause need their own line only.
        val (start, end) = if (i > 0) (finding.line, finding.line) else holder.fold(
          (math.max(1, finding.line - 12), math.min(source.lines.size, finding.line + 12)))(d => (d.firstLine, d.lastLine))
        Right(_item_("enclosing:" + finding.path + ":" + start + "-" + end, Origin.ToolFact, source.excerpt(start, end),
          confirmed("enclosing", source.file.blob, (chain.headOption.map(d => "scope" -> Json.fromString(chain.map(_.name).mkString("."))).toVector ++
            _change(changed, finding.path, start, end))*)))
    } }
    val unparsable = index.source(first.path).flatMap(s => s.scan match {
      case Scan.Unparsable(reason) => Some(undivided(first.path, reason).of(identity))
      case _ => None
    })
    val definition = cause.definition.filterNot(_.removed).toVector.flatMap(d => index.source(d.path).flatMap(s =>
      s.scan.all.find(_.line == d.line).map(value => Definition(d.path, value))))
    val removed = cause.definition.filter(_.removed).map(d => _gap_(Missing(GapReason.Absent,
      "the candidate removed " + d.name + " near " + d.path + ":" + d.line), Effect.Note))
    val needed = stated match {
      case None => Needed(definition, Vector.empty, Vector(Missing(GapReason.Unknown, "the message belongs to no known family")))
      case Some(value) => _needed(input, first, value, definition, lookups, index)
    }
    val shown = needed.definitions.distinct.map(d => _definition_item(input, identity, d, lookups, index, needed.receivers(d)))
    Part(diagnostics ++ places.collect { case Right(item) => item } ++ shown.map(_._1) ++
        needed.facts.zipWithIndex.map { case ((fact, provider), i) => _item_(provider + ":" + identity + ":" + (i + 1),
          if (provider == candidateText) Origin.Inference else Origin.ToolFact, fact,
          Extension("sm-workflow.selection", Json.obj("relation" -> Json.fromString("scope"),
            "confirmed" -> Json.fromBoolean(provider != candidateText))), if (provider == candidateText) None else input.basis) } ++ _imports(input, identity, stated, first, index),
      places.collect { case Left(missing) => _gap_(missing) } ++ unparsable ++ removed ++
        // The complete message and the enclosing declaration are there. Only a fact that the family needs blocks.
        needed.missing.map(m => _gap_(m, if (m.reason == GapReason.Partial || stated.isEmpty) Effect.Note else Effect.Blocks)) ++
        shown.flatMap(_._2).distinct.map(_gap_(_, Effect.Note)))
  }

  private def _stated_json(stated: Option[Stated]): Json = Json.obj(stated.toVector.flatMap(s =>
    Vector("family" -> Json.fromString(s.family.toString), "dialect" -> Json.fromString(s.dialect.toString)) ++
      s.name.map("name" -> Json.fromString(_)) ++ s.expected.map("expected" -> Json.fromString(_)) ++
      s.actual.map("actual" -> Json.fromString(_)) ++ s.receiver.map("receiver" -> Json.fromString(_)) ++
      s.arguments.map("arguments" -> Json.fromString(_)) ++
      Option.when(s.candidates.nonEmpty)("candidates" -> Json.fromValues(s.candidates.map(Json.fromString))))*)

  /** `facts` carry the provider that supplied them. `receivers` belong to exactly the type that the message names. */
  private final case class Needed(definitions: Vector[Definition], facts: Vector[(Fact, String)], missing: Vector[Missing],
    receivers: Set[Definition] = Set.empty)

  /** Asks for the facts that the message leaves open, in the order text and then tool. */
  private def _needed(input: Input, finding: C.Finding, stated: Stated, definition: Vector[Definition],
    lookups: Names, index: Index): Needed = {
    val answered = Needed(definition, Vector.empty, Vector.empty)
    def _skip_(reason: String): Unit = input.tool.foreach(t => lookups.skip(LookupKey(t.name, stated.family.toString + ":" +
      finding.path + ":" + finding.line), reason))
    def _tool_(question: Question, missing: String): Needed = input.tool match {
      case None => answered.copy(missing = Vector(Missing(GapReason.Unsupported, missing + ", and no tool is available")))
      case Some(Tool(name, Some(reason), _)) =>
        lookups.skip(LookupKey(name, question.key), reason)
        answered.copy(missing = Vector(Missing(GapReason.Unsupported, missing + ", and " + name + " is not used: " + reason)))
      case Some(tool) => lookups(LookupKey(tool.name, question.key))(tool.ask(question)) match {
        case Right(found) => answered.copy(facts = found.facts.take(_listed).map(_ -> tool.name), missing = Option.when(found.facts.size > _listed)(
          Missing(GapReason.Partial, (found.facts.size - _listed).toString + " more facts of " + tool.name)).toVector)
        case Left(value) => answered.copy(missing = Vector(value))
      }
    }
    // A repeated request takes the places of the first search, so nothing is searched twice.
    def _text_(fact: String)(find: => Vector[Definition]): Either[Missing, Vector[Definition]] =
      lookups(LookupKey(candidateText, fact + _scope(index, finding.path)))(Right(Found(find.map(symbol)))).map(index.definitionsOf)
    def _listed_(values: Vector[Definition], what: String): Needed = answered.copy(definitions = (definition ++ values.take(_listed)).distinct,
      missing = Option.when(values.size > _listed)(Missing(GapReason.Partial, (values.size - _listed).toString + " more " + what)).toVector)
    stated.family match {
      case Family.TypeMismatch if stated.expected.nonEmpty && stated.actual.nonEmpty =>
        _skip_("the message states both types")
        answered
      case Family.Overload if stated.candidates.nonEmpty && (stated.arguments.nonEmpty || stated.expected.nonEmpty) =>
        _skip_("the message states the arguments or the expected type, and the alternatives")
        answered
      case Family.TypeMismatch | Family.Overload =>
        answered.copy(missing = Vector(Missing(GapReason.Unknown, "the message does not state all types")))
      case Family.MissingMember =>
        val receiver = Receiver.of(stated.receiver.getOrElse(""))
        val name = stated.name.getOrElse("")
        _text_("members:" + receiver.text)(_members(index, finding.path, receiver)) match {
          case Left(missing) => answered.copy(missing = Vector(missing))
          case Right(values) if values.isEmpty => _tool_(Question.Members(stated.receiver.getOrElse(""), name), "the candidate does not define " + receiver.text)
          case Right(values) =>
            _skip_("the candidate defines the receiver")
            val (types, members) = values.partition(d => receiver.fits(d.declaration))
            // Names close to the missing one come first.
            val result = _listed_(members.sortBy(d => (_distance(d.declaration.name, name), d.path, d.declaration.line)), "members of " + receiver.text)
            val parents = types.flatMap(d => parentsOf(d.declaration)).distinct
            result.copy(definitions = (types ++ result.definitions).distinct,
              receivers = if (types.size == 1 && types.head.declaration.qualified == receiver.path) values.toSet else Set.empty,
              missing = result.missing ++
                Option.when(types.size > 1)(Missing(GapReason.Ambiguous, receiver.text + " can be " + listed(types.map(_.declaration.qualified)))) ++
                Option.when(parents.nonEmpty)(Missing(GapReason.Partial, "inherited members of " + receiver.text + " are not listed: " + listed(parents))))
        }
      case Family.UnresolvedSymbol =>
        val name = stated.name.getOrElse("")
        _text_("definition:" + name)(_visible(index, finding.path).filter(_.declaration.name == name)) match {
          case Left(missing) => answered.copy(missing = Vector(missing))
          case Right(values) if values.isEmpty => _tool_(Question.SymbolNamed(name), "the candidate does not define " + name)
          case Right(values) =>
            _skip_("the candidate defines the name")
            _listed_(values, "definitions of " + name)
        }
      case Family.Implicit =>
        val required = stated.expected.getOrElse("")
        // `sample.Show[String]` has the types `Show` and `String`.
        val types = identifiers(required.replaceAll("[A-Za-z0-9_$]+\\.", "")).toSet
        _text_("givens:" + required)(_visible(index, finding.path).filter(d => _implicit(d.declaration) &&
          types.nonEmpty && types.subsetOf(identifiers(d.declaration.signature).toSet))) match {
          case Left(missing) => answered.copy(missing = Vector(missing))
          case Right(values) if values.isEmpty && stated.candidates.isEmpty =>
            _tool_(Question.Givens(required), "the candidate has no given for " + required)
          case Right(values) =>
            _skip_(if (stated.candidates.nonEmpty) "the message states the candidates" else "the candidate has givens of this type")
            _listed_(values, "givens for " + required)
        }
    }
  }

  private def _implicit(value: Declaration): Boolean = value.keyword == "given" || value.signature.matches("(?:.*\\s)?implicit\\s.*")

  /** What a file can see depends on its module and on whether it is a test. */
  private def _scope(index: Index, from: String): String = index.source(from).fold("")(s =>
    " in " + (if (s.module.isEmpty) "." else s.module) + (if (isTest(from)) " tests" else ""))

  /** Declarations of the same module that are not local to another member. */
  private def _visible(index: Index, from: String): Vector[Definition] = index.source(from).toVector.flatMap(source =>
    index.sources.filter(s => s.scala && s.module == source.module && (isTest(from) || !isTest(s.file.path)))
      .flatMap(s => s.scan.all.filter(d => !d.local && (d.kind == DeclarationKind.Member || d.kind == DeclarationKind.Type)).map(Definition(s.file.path, _))))

  /** The type that a message names. `sample.Order[Int]` and `(x : sample.Order)` are the class, and
    * `object sample.Order` and `sample.Order.type` are the object. */
  private final case class Receiver(path: String, singleton: Boolean) {
    def text: String = (if (singleton) "object " else "") + path
    /** Whether this declaration is the receiver. A path without its package can fit several types. */
    def fits(value: Declaration): Boolean = value.kind == DeclarationKind.Type && value.keyword.contains("object") == singleton &&
      (value.qualified == path || path.headOption.exists(_.isUpper) && value.qualified.endsWith("." + path))
  }
  private object Receiver {
    def of(value: String): Receiver = {
      val inner = value.trim.replaceFirst("^\\([^\\s:]+ : (.*)\\)$", "$1").trim
      val named = inner.replaceFirst("^(?:object|class|trait|type) ", "")
      val path = named.takeWhile(c => c.isLetterOrDigit || "_$.#".contains(c)).replace('#', '.').stripSuffix(".")
      Receiver(path.stripSuffix(".type"), inner.startsWith("object ") || path.endsWith(".type"))
    }
  }

  /** The receiver and its members. A complete path selects its type alone. */
  private def _members(index: Index, from: String, receiver: Receiver): Vector[Definition] = {
    val types = for {
      source <- index.sources
      if source.scala && (isTest(from) || !isTest(source.file.path))
      d <- source.scan.all
      if !d.local && receiver.fits(d)
    } yield source -> d
    val exact = types.filter(_._2.qualified == receiver.path)
    (if (exact.nonEmpty) exact else types).flatMap((source, owner) => Definition(source.file.path, owner) +: source.scan.all.filter(d =>
      d.owners == owner.owners :+ owner.name && !d.local && d.line >= owner.line && d.lastLine <= owner.lastLine).map(Definition(source.file.path, _)))
  }

  private def _distance(left: String, right: String): Int = {
    val first = (0 to right.length).toVector
    left.toLowerCase.foldLeft(first) { (row, a) =>
      right.toLowerCase.zipWithIndex.foldLeft(Vector(row.head + 1)) { case (next, (b, j)) =>
        next :+ math.min(math.min(next(j) + 1, row(j + 1) + 1), row(j) + (if (a == b) 0 else 1)) }
    }.last
  }

  /** A definition by its signature. SemanticDB proves that it exists and gives its symbol. It is confirmed only when
    * it also belongs to the type that the message names, because every other match rests on the name. */
  private def _definition_item(input: Input, identity: String, value: Definition, lookups: Names,
    index: Index, receiver: Boolean): (Item, Option[Missing]) = {
    val blob = index.source(value.path).fold("")(_.file.blob)
    val d = value.declaration
    val proof = if (input.roots.isEmpty) Left(None)
      else lookups(LookupKey(_semantic_provider, "document:" + value.path))(_document_symbols(input.roots, value.path, index)) match {
        case Left(missing) => Left(Some(missing))
        case Right(found) => found.facts.collectFirst {
          case Fact.Symbol(name, LanguageText(_, id), Some(Location(_, Some(range)))) if range.firstLine == d.line && name == d.name => id
        }.toRight(None)
      }
    val more = proof.toOption.map(id => "symbol" -> Json.fromString(id)).toVector
    val sure = receiver && proof.isRight
    Item("definition:" + value.path + ":" + d.line, Vector(identity), if (sure) Origin.ToolFact else Origin.Inference, input.candidate,
      symbol(value), Some(if (sure) confirmed("definition", blob, more*) else unconfirmed("definition", blob, more*)), if (sure) input.basis else None) ->
      proof.left.toOption.flatten
  }

  private def _document_symbols(roots: Vector[SemanticRoot], path: String, index: Index): Either[Missing, Found] = {
    val text = index.source(path).fold("")(_.file.text)
    Semanticdb.read(roots, path, text).map(document => Found(document.definitions.map(d =>
      Fact.Symbol(d.name, LanguageText("semanticdb", d.symbol), Some(Location(path, Some(Range(d.line, d.line))))))))
  }

  /** Imports decide whether a name or a given is in scope. */
  private def _imports(input: Input, identity: String, stated: Option[Stated], finding: C.Finding, index: Index): Vector[Item] =
    // A missing member can be an extension that needs an import. An ambiguous name has no family, and its message
    // names the imports that bring it.
    if (!stated.exists(s => Set(Family.UnresolvedSymbol, Family.Implicit, Family.MissingMember)(s.family)) &&
      !finding.message.replaceAll("\\s+", " ").contains(" is ambiguous. It is both ")) Vector.empty
    else index.source(finding.path).toVector.flatMap { source =>
      val lines = source.code.indices.toVector.filter(i => source.code(i).trim.startsWith("import ")).map(_ + 1)
        .filter(n => n <= finding.line && around(source.scan.all, n).forall(_.contains(finding.line)))
      compact(lines).split(",").toVector.filter(_.nonEmpty).map { range =>
        val ends = range.split("-").map(_.toInt)
        // An import list can continue on the next lines.
        val end = (ends.last to source.code.size).find(n => source.code.slice(ends.last - 1, n).mkString.count(_ == '{') ==
          source.code.slice(ends.last - 1, n).mkString.count(_ == '}')).getOrElse(ends.last)
        Item("imports:" + finding.path + ":" + ends.head, Vector(identity), Origin.ToolFact, input.candidate,
          source.excerpt(ends.head, end), Some(confirmed("imports", source.file.blob)))
      }
    }

  /** Reads the definitions of a SemanticDB file. The format is that of the Scala compilers, for Scala 2 and Scala 3. */
  object Semanticdb {
    final case class Defined(symbol: String, name: String, line: Int)
    final case class Document(uri: String, digest: String, definitions: Vector[Defined])

    private val _compiling = "compiling (?:.* sources?) to (.*?)(?: \\.\\.\\.)?$".r.unanchored

    /** The directories of the output that this compilation reported. sbt writes SemanticDB files to `meta` beside
      * `classes`, and the compiler writes them to `classes` when sbt does not manage them. */
    def locations(console: String): Vector[String] = console.linesIterator.collect { case _compiling(output) =>
      val at = output.lastIndexOf('/') + 1
      Vector(output) ++ Option.when(output.drop(at) == "classes" || output.drop(at) == "test-classes")(
        output.take(at) + output.drop(at).replace("classes", "meta"))
    }.toVector.flatten.distinct

    /** Only a document of exactly this source is used. After a failed compilation an older one often remains. */
    def read(roots: Vector[SemanticRoot], path: String, text: String): Either[Missing, Document] = {
      val found = roots.flatMap(root => root.read("META-INF/semanticdb/" + path + ".semanticdb").map(root.location -> _))
      val parsed = found.map((location, bytes) => location -> documents(bytes))
      val current = digest(text)
      val matching = parsed.collect { case (_, Some(values)) => values.filter(_.uri == path) }.flatten
      if (found.isEmpty) Left(Missing(GapReason.Absent, "no SemanticDB file for " + path + " in " + roots.map(_.location).mkString(", ")))
      else matching.find(_.digest.equalsIgnoreCase(current)).toRight(
        if (matching.nonEmpty) Missing(GapReason.Stale, "the SemanticDB file for " + path + " belongs to another text")
        else Missing(GapReason.Unreadable, "the SemanticDB file for " + path + " cannot be read"))
    }

    def digest(text: String): String = java.security.MessageDigest.getInstance("MD5").digest(text.getBytes(UTF_8))
      .map(b => f"${b & 0xff}%02X").mkString

    private enum Field {
      case Number(tag: Int, value: Long)
      case Bytes(tag: Int, value: Array[Byte])
    }

    /** The fields of one protobuf message, or nothing when it is damaged. */
    private def _fields(bytes: Array[Byte]): Option[Vector[Field]] = {
      def _varint_(start: Int): Option[(Long, Int)] = {
        @annotation.tailrec def _go_(i: Int, shift: Int, value: Long): Option[(Long, Int)] =
          if (i >= bytes.length || shift > 63) None
          else {
            val next = value | ((bytes(i) & 0x7fL) << shift)
            if ((bytes(i) & 0x80) == 0) Some(next -> (i + 1)) else _go_(i + 1, shift + 7, next)
          }
        _go_(start, 0, 0L)
      }
      @annotation.tailrec def _all_(i: Int, saved: Vector[Field]): Option[Vector[Field]] =
        if (i == bytes.length) Some(saved)
        else _varint_(i) match {
          case Some((key, at)) =>
            val tag = (key >>> 3).toInt
            (key & 7).toInt match {
              case 0 => _varint_(at) match {
                case Some((value, next)) => _all_(next, saved :+ Field.Number(tag, value))
                case None => None
              }
              case 2 => _varint_(at) match {
                case Some((size, next)) if size >= 0 && size <= bytes.length - next =>
                  _all_(next + size.toInt, saved :+ Field.Bytes(tag, bytes.slice(next, next + size.toInt)))
                case _ => None
              }
              case 1 if at + 8 <= bytes.length => _all_(at + 8, saved)
              case 5 if at + 4 <= bytes.length => _all_(at + 4, saved)
              case _ => None
            }
          case None => None
        }
      _all_(0, Vector.empty)
    }

    private def _strings(fields: Vector[Field], tag: Int): Vector[String] =
      fields.collect { case Field.Bytes(`tag`, value) => new String(value, UTF_8) }
    private def _messages(fields: Vector[Field], tag: Int): Option[Vector[Vector[Field]]] = {
      val values = fields.collect { case Field.Bytes(`tag`, value) => _fields(value) }
      Option.when(values.forall(_.nonEmpty))(values.flatten)
    }
    private def _number(fields: Vector[Field], tag: Int): Long =
      fields.collectFirst { case Field.Number(`tag`, value) => value }.getOrElse(0L)

    // TextDocuments.documents = 1. TextDocument: uri = 2, symbols = 5, occurrences = 6, md5 = 11.
    // SymbolInformation: symbol = 1, display_name = 5. SymbolOccurrence: range = 1, symbol = 2, role = 3.
    def documents(bytes: Array[Byte]): Option[Vector[Document]] = for {
      top <- _fields(bytes)
      values <- _messages(top, 1)
      result <- {
        val read = values.map { fields => for {
          symbols <- _messages(fields, 5)
          occurrences <- _messages(fields, 6)
          uri <- _strings(fields, 2).headOption
        } yield {
          val names = symbols.flatMap(s => _strings(s, 1).headOption.map(_ -> _strings(s, 5).headOption.getOrElse(""))).toMap
          val definitions = for {
            occurrence <- occurrences
            if _number(occurrence, 3) == 2
            symbol <- _strings(occurrence, 2).headOption.toVector
            range <- _messages(occurrence, 1).toVector.flatten.headOption
          } yield Defined(symbol, names.getOrElse(symbol, ""), _number(range, 1).toInt + 1)
          Document(uri, _strings(fields, 11).headOption.getOrElse(""), definitions)
        } }
        Option.when(read.forall(_.nonEmpty))(read.flatten)
      }
    } yield result
  }
}
