package org.simplemodeling.textus.smworkflow.admission

import io.circe.Json
import org.simplemodeling.textus.smworkflow.admission.DeterministicRepair.*

/** Bounded LSP projection over a host-owned transport; never starts a process.
  * @since   Nov. 22, 2026
  *  version Nov. 24, 2026
  * @version Dec. 28, 2026
  * @author  ASAMI, Tomoharu
  */
private[smworkflow] object ScalaMetalsRepair {
  final case class Policy(enabled: Boolean = true, timeoutMillis: Int = 30000, maxEdits: Int = 32,
    maxReplacementChars: Int = 65536, maxActions: Int = 64, serverIdentity: Option[String] = None)
  sealed trait Outcome
  final case class Available(patch: Patch) extends Outcome
  case object NoAction extends Outcome
  final case class Unavailable(reason: String) extends Outcome
  final case class Malformed(reason: String) extends Outcome
  trait Transport {
    def request(method: String, params: Json, timeoutMillis: Int): Either[String, Json]
    def notify(method: String, params: Json): Either[String, Unit]
  }

  /** Projection for the one-shot companion after its confirmed LSP lifecycle. */
  def project(policy: Policy, document: Document, diagnostic: Diagnostic, response: Json,
    rules: Vector[Rule]): Outcome = _project(response, policy, document, diagnostic, Set(document.uri), rules) match {
    case Left(error) => Malformed(error)
    case Right(Vector(patch)) => Available(patch)
    case Right(values) if values.isEmpty => NoAction
    case Right(_) => Unavailable("competing admissible actions")
  }

  // Metals 1.5.3 RemoveInvalidImportQuickFix, PR #7416. Restrict its broader
  // syntax support to simple top-level imports and authenticated compiler echoes.
  private def _invalid_import_scala2(material: CompilerMaterial): Option[(Diagnostic, Action)] = {
    val header = raw"\[error\] (/[^\r\n:]+\.scala):(\d+):(\d+): object ([A-Za-z_][A-Za-z0-9_]*) is not a member of package ([A-Za-z_][A-Za-z0-9_]*(?:\.[A-Za-z_][A-Za-z0-9_]*)*)".r
    val source = raw"\[error\] (import [A-Za-z_][A-Za-z0-9_]*(?:\.[A-Za-z_][A-Za-z0-9_]*)+)".r
    val caret = raw"\[error\] ( *)\^".r
    val lines = material.document.text.split("\n", -1).toVector
    material.diagnostic.message.linesIterator.take(3).toVector match {
      case Vector(header(path, line, column, name, owner), source(echo), caret(indent)) => for {
        row <- line.toIntOption.map(_ - 1).filter(_ >= 0)
        col <- column.toIntOption.map(_ - 1).filter(_ >= 0)
        uri <- scala.util.Try(java.nio.file.Path.of(path).toUri.toString).toOption
        actual <- lines.lift(row)
        selector = actual.lastIndexOf(name)
        if material.diagnostic.producer == "scala-compiler" && material.diagnostic.code == "compiler-error" &&
          validateSelection(material.document, material.diagnostic, Set(material.document.uri)).isRight &&
          java.util.Objects.equals(actual, echo) && java.util.Objects.equals(actual, "import " + owner + "." + name) && row + 1 < lines.size &&
          (col == "import ".length || col == selector) && indent.length == col &&
          java.util.Objects.equals(material.diagnostic.range, Range(Position(row, col), Position(row, col))) &&
          material.document.uri == uri &&
          material.document.revision == material.candidate &&
          _import_prefix(lines.take(row)) &&
          lines.count(value => java.util.Objects.equals(value, actual)) == 1
        range = Range(Position(row, selector), Position(row, selector + name.length))
        diagnostic = material.diagnostic.copy(producer = "metals", code = "compiler-error", range = range,
          message = "object " + name + " is not a member of package " + owner)
        action = Action("metals", "Remove invalid import of '" + name + "'", diagnostic,
          Vector(Edit(material.document.uri, material.document.version, Range(Position(row, 0), Position(row + 1, 0)), "")))
      } yield diagnostic -> action
      case _ => None
    }
  }

  private def _invalid_import_scala3(material: CompilerMaterial): Option[(Diagnostic, Action)] = {
    val header = raw"\[error\] -- \[E006\] Not Found Error: (/[^\r\n:]+\.scala):(\d+):(\d+) *".r
    val simple = raw"import ([A-Za-z_][A-Za-z0-9_]*)\.([A-Za-z_][A-Za-z0-9_]*)".r
    val lines = material.document.text.split("\n", -1).toVector
    val diagnosticLines = material.diagnostic.message.linesIterator.toVector
    for {
      first <- diagnosticLines.headOption
      (path, rowText, columnText) <- first match {
        case header(path, row, column) => Some((path, row, column))
        case _ => None
      }
      uri <- scala.util.Try(java.nio.file.Path.of(path).toUri.toString).toOption
      row <- rowText.toIntOption.map(_ - 1).filter(_ >= 0)
      column <- columnText.toIntOption
      actual <- lines.lift(row)
      (qualifier, member) <- actual match {
        case simple(qualifier, member) => Some((qualifier, member))
        case _ => None
      }
      selection <- compilerDiagnosticSelection(material)
      (range, text) = selection
      if material.diagnostic.producer == "scala-compiler" && material.diagnostic.code == "compiler-error" &&
        validateSelection(material.document, material.diagnostic, Set(material.document.uri)).isRight &&
        material.document.uri == uri && material.document.revision == material.candidate &&
        row + 1 < lines.size && row == range.start.line && column == "import ".length &&
        java.util.Objects.equals(range.start, Position(row, column)) && java.util.Objects.equals(text, qualifier) &&
        diagnosticLines.exists(_.matches("\\[error\\] +\\| *Not found: " + qualifier + " *")) &&
        _import_prefix(lines.take(row)) && lines.count(value => java.util.Objects.equals(value, actual)) == 1
      diagnostic = material.diagnostic.copy(producer = "metals", code = "compiler-error", range = range,
        message = "Not found: " + qualifier)
      action = Action("metals", "Remove invalid import of '" + qualifier + "'", diagnostic,
        Vector(Edit(material.document.uri, material.document.version, Range(Position(row, 0), Position(row + 1, 0)), "")))
    } yield diagnostic -> action
  }

  private def _invalid_import(material: CompilerMaterial): Option[(Diagnostic, Action)] =
    _invalid_import_scala2(material).orElse(_invalid_import_scala3(material))

  private def _import_prefix(lines: Vector[String]): Boolean =
    lines.mkString("\n").replaceAll("(?s)/\\*.*?\\*/", "").replaceAll("//[^\\n]*", "")
      .split("\n", -1).forall(value => value.trim.isEmpty ||
        value.matches("(?:package|import) [A-Za-z_][A-Za-z0-9_]*(?:\\.[A-Za-z_][A-Za-z0-9_]*)*"))

  private def _missing_import(material: CompilerMaterial): Option[(Diagnostic, String)] = for {
    selected <- compilerDiagnosticSelection(material)
    (range, name) = selected
    // The caret can select punctuation, so the name is checked before it becomes part of a pattern.
    if name.matches("[A-Z][A-Za-z0-9_]*")
    lines = material.diagnostic.message.linesIterator.toVector
    message <- lines.collectFirst {
      case line if line.matches("\\[error\\] +\\| *Not found: (?:(?:type|value) )?" + java.util.regex.Pattern.quote(name) + "(?: - did you mean .+)? *") =>
        line.replaceFirst("^\\[error\\] +\\| *", "").trim
    }
    if material.diagnostic.producer == "scala-compiler" &&
      material.diagnostic.code == "compiler-error" && material.document.revision == material.candidate &&
      lines.headOption.exists(_.startsWith("[error] -- [E006] Not Found Error:")) &&
      material.document.text.split("\n", -1).lift(range.start.line).exists(!_.trim.startsWith("import "))
  } yield material.diagnostic.copy(producer = "metals", range = range, message = message) -> name

  def productionDiagnostic(material: CompilerMaterial): Option[Diagnostic] =
    _invalid_import(material).map(_._1).orElse(_missing_import(material).map(_._1))

  /** A Java type is not taken for a name that the Scala library also has. The compiler cannot tell which of the two
    * was meant, and a suggestion that names only the Java type does not either. */
  private def _java_only(insertion: String, name: String): Boolean =
    insertion.matches("import (?:_root_\\.)?javax?\\..*") && _scala_packages.exists(owner =>
      classOf[Option[?]].getClassLoader.getResource(owner + "/" + name + ".class") != null)
  /** The public packages of the library that have a type with the simple name of a type of the Java platform. */
  private val _scala_packages = Vector("annotation", "beans", "collection", "collection/concurrent", "collection/immutable",
    "collection/mutable", "concurrent", "concurrent/duration", "io", "jdk", "math", "quoted", "ref", "reflect", "sys/process",
    "util", "util/control", "util/matching").map("scala/" + _)

  private final class MissingImportRule(name: String, selected: Diagnostic) extends Rule {
    def accepts(document: Document, diagnostic: Diagnostic, action: Action): Boolean = action.edits match {
      case Vector(edit) if diagnostic == selected && edit.range.start == edit.range.end =>
        val line = edit.range.start.line
        val column = edit.range.start.character
        val lines = document.text.split("\n", -1).toVector
        val insertion = edit.replacement.trim
        val namePattern = "import (?:_root_\\.)?(?:[A-Za-z_][A-Za-z0-9_]*\\.)+" + name
        line <= diagnostic.range.start.line && lines.lift(line).exists { existing =>
          val boundary = column == 0 && edit.replacement.endsWith("\n") ||
            column == existing.length && edit.replacement.startsWith("\n") && _import_prefix(Vector(existing))
          boundary && _import_prefix(lines.take(line)) && DeterministicRepair.codeAtLine(lines, line) &&
            insertion.matches(namePattern) && edit.replacement.matches("\\n*" + namePattern + "\\n*") &&
            !_java_only(insertion, name) &&
            !lines.exists(_.trim.matches(namePattern))
        }
      case _ => false
    }
  }

  private final class ExactRule(material: CompilerMaterial, diagnostic: Diagnostic, expected: Action) extends Rule {
    def accepts(document: Document, selected: Diagnostic, action: Action): Boolean =
      java.util.Objects.equals(document, material.document) && java.util.Objects.equals(selected, diagnostic) && java.util.Objects.equals(action, expected)
  }

  /** Exact transform used for both admission and retained-transaction replay. */
  def productionRendered(material: CompilerMaterial): Option[String] = {
    _invalid_import(material).flatMap { (diagnostic, expected) =>
      val rule = new ExactRule(material, diagnostic, expected)
      admit(expected, material.document, Set(material.document.uri), Vector(rule), Limits(1, 0))
        .flatMap(render(_, material.document)).toOption
    }
  }

  def productionOutcome(material: CompilerMaterial, policy: Policy, response: Json): Outcome = {
    val selected = _invalid_import(material).map { case (diagnostic, expected) =>
      diagnostic -> new ExactRule(material, diagnostic, expected)
    }.orElse(_missing_import(material).map { case (diagnostic, name) =>
      diagnostic -> new MissingImportRule(name, diagnostic)
    })
    selected match {
      case None => Unavailable("unsupported compiler diagnostic")
      case Some((diagnostic, rule)) => {
        if (response.isNull) NoAction else response.asArray match {
          case None => Malformed("protocol: invalid code action response")
          case Some(items) if items.size > policy.maxActions || items.exists(!_.isObject) => Malformed("protocol: invalid action collection")
          case Some(items) => project(policy, material.document, diagnostic,
            Json.fromValues(items.filter(_.hcursor.get[String]("kind").contains("quickfix"))), Vector(rule))
        }
      }
    }
  }

  def productionTransaction(material: CompilerMaterial, policy: Policy, response: Json): Option[Transaction] = for {
    patch <- productionOutcome(material, policy, response) match {
      case Available(value) => Some(value)
      case _ => None
    }
    rendered <- render(patch, material.document).toOption
    transaction = Transaction(material.session, material.sourceRevision, material.candidate, material.validationReference,
      material.path, material.document.text, rendered, material.workspace)
    if validTransaction(transaction)
  } yield transaction

  /** Project-aware tools retain native actions. Reuse the same diagnostic and
    * edit-shape admission as the companion without trusting an action title. */
  def directTransaction(material: CompilerMaterial, policy: Policy,
    actions: Vector[ScalaMetalsProcess.DirectAction]): Option[Transaction] = {
    val response = Json.fromValues(actions.map { action =>
      Json.obj("title" -> Json.fromString(action.title), "kind" -> action.kind.fold(Json.Null)(Json.fromString),
        "edit" -> Json.obj("documentChanges" -> Json.arr(Json.obj(
          "textDocument" -> Json.obj("uri" -> Json.fromString(material.document.uri),
            "version" -> Json.fromInt(material.document.version)),
          "edits" -> Json.fromValues(action.edits.map(edit => Json.obj(
            "range" -> _range_json(edit.range), "newText" -> Json.fromString(edit.replacement))))))))
    })
    if (!policy.enabled || !_valid_policy(policy) || actions.size != 1 || actions.exists(_.edits.exists(edit => edit.path != material.path ||
        edit.sourceSha256 != GoalPhaseNativeScalaCleanup.hashText(material.document.text)))) None
    else productionTransaction(material, policy, response)
  }

  def actions(policy: Policy, transport: Option[Transport], rootUri: String, document: Document,
    diagnostic: Diagnostic, ownedUris: Set[String], rules: Vector[Rule]): Outcome = {
    if (!policy.enabled) Unavailable("disabled")
    else if (!_valid_policy(policy)) Unavailable("invalid limits or server identity")
    else validateSelection(document, diagnostic, ownedUris) match {
      case Left(error) => Malformed(error)
      case Right(_) => transport match {
        case None => Unavailable("transport unavailable")
        case Some(channel) => _exchange(policy, channel, rootUri, document, diagnostic, ownedUris, rules)
      }
    }
  }
  private def _valid_policy(policy: Policy): Boolean =
    policy.timeoutMillis > 0 && policy.timeoutMillis <= 60000 && policy.maxEdits > 0 && policy.maxEdits <= 256 &&
      policy.maxReplacementChars >= 0 && policy.maxReplacementChars <= 1048576 && policy.maxActions > 0 &&
      policy.maxActions <= 256 && policy.serverIdentity.forall(value => value.nonEmpty && value.length <= 128 &&
        value.forall(character => character.isLetterOrDigit || character == '.' || character == '-' || character == '_'))

  private def _exchange(policy: Policy, channel: Transport, rooturi: String, document: Document,
    diagnostic: Diagnostic, owneduris: Set[String], rules: Vector[Rule]): Outcome = {
    var initialized = false
    var opened = false
    val result = for {
      response <- channel.request("initialize", Json.obj("processId" -> Json.Null, "rootUri" -> Json.fromString(rooturi),
        "capabilities" -> Json.obj("general" -> Json.obj("positionEncodings" -> Json.arr(Json.fromString("utf-16"))),
          "workspace" -> Json.obj("workspaceEdit" -> Json.obj("documentChanges" -> Json.True)),
          "textDocument" -> Json.obj("codeAction" -> Json.obj("codeActionLiteralSupport" -> Json.obj(
            "codeActionKind" -> Json.obj("valueSet" -> Json.arr(Json.fromString("quickfix")))))))), policy.timeoutMillis)
      _ = initialized = true
      capabilities <- response.hcursor.downField("capabilities").focus.filter(_.isObject).toRight("protocol: missing capabilities")
      encoding <- capabilities.hcursor.downField("positionEncoding").focus match {
        case None => Right("utf-16")
        case Some(value) => value.asString.toRight("protocol: malformed position encoding")
      }
      _ <- Either.cond(encoding == "utf-16", (), "unsupported position encoding")
      provider <- capabilities.hcursor.downField("codeActionProvider").focus match {
        case None => Right(false)
        case Some(value) if value.isBoolean => Right(value.asBoolean.contains(true))
        case Some(value) if value.isObject => Right(true)
        case _ => Left("protocol: malformed codeActionProvider")
      }
      _ <- Either.cond(provider, (), "code actions unsupported")
      _ <- channel.notify("initialized", Json.obj())
      _ <- channel.notify("textDocument/didOpen", Json.obj("textDocument" -> Json.obj(
        "uri" -> Json.fromString(document.uri), "languageId" -> Json.fromString("scala"),
        "version" -> Json.fromInt(document.version), "text" -> Json.fromString(document.text)))).map { _ => opened = true }
      response <- channel.request("textDocument/codeAction", Json.obj("textDocument" -> Json.obj("uri" -> Json.fromString(document.uri)),
        "range" -> _range_json(diagnostic.range), "context" -> Json.obj("diagnostics" -> Json.arr(Json.obj(
          "range" -> _range_json(diagnostic.range), "message" -> Json.fromString(diagnostic.message),
          "code" -> Json.fromString(diagnostic.code))))), policy.timeoutMillis)
      patches <- _project(response, policy, document, diagnostic, owneduris, rules)
    } yield patches
    val closed = if (opened) channel.notify("textDocument/didClose", Json.obj("textDocument" -> Json.obj("uri" -> Json.fromString(document.uri)))) else Right(())
    val shutdown = if (initialized) channel.request("shutdown", Json.Null, policy.timeoutMillis).map(_ => ()) else Right(())
    val exited = if (initialized) channel.notify("exit", Json.obj()) else Right(())
    val completed = for { patches <- result; _ <- closed; _ <- shutdown; _ <- exited } yield patches
    completed match {
      case Left(error) if error.startsWith("protocol:") => Malformed(error)
      case Left(error) => Unavailable(error)
      case Right(patches) if patches.isEmpty => NoAction
      case Right(Vector(patch)) => Available(patch)
      case Right(_) => Unavailable("competing admissible actions")
    }
  }
  private def _project(response: Json, policy: Policy, document: Document, diagnostic: Diagnostic,
    owneduris: Set[String], rules: Vector[Rule]): Either[String, Vector[Patch]] = {
    var remaining = policy.maxReplacementChars.toLong
    def _charge_(amount: Long): Boolean = {
      remaining -= amount
      remaining >= 0
    }
    val values = if (response.isNull) Some(Vector.empty) else response.asArray.map(_.toVector)
    for {
      items <- values.toRight("protocol: invalid code action response")
      _ <- Either.cond(items.size <= policy.maxActions, (), "protocol: action limit exceeded")
      patches <- items.foldLeft[Either[String, Vector[Patch]]](Right(Vector.empty)) { (result, value) => for {
        accumulated <- result
        action <- _action(value, document, diagnostic, policy, _charge_)
        patch = action.flatMap(candidate => admit(candidate, document, owneduris, rules,
          Limits(policy.maxEdits, policy.maxReplacementChars)).toOption)
      } yield accumulated ++ patch.toVector }
      _ <- Either.cond(patches.flatMap(_.action.edits).map(_.replacement.length.toLong).sum <= policy.maxReplacementChars.toLong,
        (), "protocol: cumulative replacement limit exceeded")
    } yield patches
  }
  private def _range_json(range: Range): Json = {
    def _position_(position: Position) = Json.obj("line" -> Json.fromInt(position.line), "character" -> Json.fromInt(position.character))
    Json.obj("start" -> _position_(range.start), "end" -> _position_(range.end))
  }
  private def _position(value: Json): Either[String, Position] = for {
    line <- value.hcursor.downField("line").as[Int].left.map(_ => "protocol: invalid line")
    character <- value.hcursor.downField("character").as[Int].left.map(_ => "protocol: invalid character")
  } yield Position(line, character)
  private def _range(value: Json): Either[String, Range] = for {
    start <- value.hcursor.downField("start").focus.toRight("protocol: missing start").flatMap(_position)
    end <- value.hcursor.downField("end").focus.toRight("protocol: missing end").flatMap(_position)
  } yield Range(start, end)
  private def _action(value: Json, document: Document, diagnostic: Diagnostic, policy: Policy, charge: Long => Boolean): Either[String, Option[Action]] = {
    val cursor = value.hcursor
    if (!value.isObject) Left("protocol: action must be object")
    else if (cursor.downField("command").succeeded || cursor.downField("data").succeeded || cursor.downField("disabled").succeeded || !cursor.downField("edit").succeeded) Right(None)
    else for {
      title <- cursor.downField("title").as[String].left.map(_ => "protocol: missing title")
      edit <- cursor.downField("edit").focus.filter(_.isObject).toRight("protocol: invalid workspace edit")
      changes = edit.hcursor.downField("changes").focus
      documents = edit.hcursor.downField("documentChanges").focus
      _ <- Either.cond(!(changes.nonEmpty && documents.nonEmpty), (), "protocol: mixed edits")
      raw <- if (edit.hcursor.downField("changeAnnotations").succeeded) Right(None)
        else (changes, documents) match {
          case (Some(value), None) => _legacy(value, document)
          case (None, Some(value)) => _documents(value, document)
          case _ => Left("protocol: missing changes")
        }
      action <- raw match {
        case None => Right(None)
        case Some(items) if items.size > policy.maxEdits => Left("protocol: edit limit exceeded")
        case Some(items) if !charge(items.iterator.map(_.hcursor.downField("newText").as[String].toOption.fold(0L)(_.length.toLong)).sum) =>
          Left("protocol: cumulative replacement limit exceeded")
        case Some(items) => items.foldLeft[Either[String, Option[Vector[Edit]]]](Right(Some(Vector.empty))) { (result, item) => for {
          existing <- result
          next <- if (existing.isEmpty || item.hcursor.downField("insertTextFormat").succeeded || item.hcursor.downField("annotationId").succeeded) Right(None)
            else for {
              range <- item.hcursor.downField("range").focus.toRight("protocol: missing range").flatMap(_range)
              text <- item.hcursor.downField("newText").as[String].left.map(_ => "protocol: missing newText")
              _ <- Either.cond(text.length <= policy.maxReplacementChars, (), "protocol: replacement limit exceeded")
            } yield existing.map(_ :+ Edit(document.uri, document.version, range, text))
        } yield next }.map(_.map(edits => Action("metals", title, diagnostic, edits)))
      }
    } yield action
  }
  private def _legacy(value: Json, document: Document): Either[String, Option[Vector[Json]]] = for {
    changes <- value.asObject.toRight("protocol: invalid changes")
    entries = changes.toVector
    result <- entries match {
      case Vector((uri, edits)) if uri.equals(document.uri) =>
        edits.asArray.map(items => Some(items.toVector)).toRight("protocol: invalid edits")
      case _ => Right(None)
    }
  } yield result
  private def _documents(value: Json, document: Document): Either[String, Option[Vector[Json]]] = for {
    entries <- value.asArray.toRight("protocol: invalid documentChanges")
    result <- entries.toVector match {
      case Vector(value) =>
      val entry = value.hcursor
      val target = entry.downField("textDocument")
      if (!target.succeeded || target.downField("uri").as[String].toOption != Some(document.uri) ||
        target.downField("version").as[Int].toOption != Some(document.version)) Right(None)
      else entry.downField("edits").focus.flatMap(_.asArray).map(items => Some(items.toVector)).toRight("protocol: invalid edits")
      case _ => Right(None)
    }
  } yield result
}
