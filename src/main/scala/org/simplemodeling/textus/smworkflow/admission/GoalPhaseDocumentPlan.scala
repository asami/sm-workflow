package org.simplemodeling.textus.smworkflow.admission

import io.circe.{Json, JsonObject}
import io.circe.syntax.*
import org.goldenport.Consequence
import GoalPhaseOrderedProgression as O

/** Explicit document data only; source selection and execution belong to the host.
  * @since   Oct. 17, 2026
  *  version Nov.  6, 2026
  * @version Dec. 28, 2026
  * @author  ASAMI, Tomoharu
  */
private[smworkflow] object GoalPhaseDocumentPlan {
  final case class Binding(step: String, items: Vector[String])
  final case class Item(identity: String, acceptance: String, checked: Boolean)
  final case class Imported(plan: O.Plan, bindings: Vector[Binding], items: Vector[Item])

  private final case class SelectedBlock(text: String, opening: Int, closing: Int)

  private val _schema = "sm-workflow.phase-plan.v1"
  private val _selected_open = "```sm-workflow-plan"
  private val _fence_open = " {0,3}(`{3,}|~{3,})(.*)".r
  private val _item = "- \\[([ xX])\\] ([A-Za-z0-9][A-Za-z0-9_.-]{0,127}):[ \\t]*(.*)".r
  private val _acceptance_header = Vector("ID", "Acceptance condition", "Status")
  private val _table_separator = ":?-+:?".r

  def decodeC(phaseDocument: String, checklistDocument: String,
    allowEmptySteps: Boolean = false): Consequence[Imported] = {
    val decoded = for {
      _ <- _require(phaseDocument != null && checklistDocument != null, "Phase or checklist document is null")
      block <- _selected_block(phaseDocument)
      envelope <- _envelope(block)
      schema <- envelope("schemaVersion").get.as[String].left.map(_ => "schemaVersion must be a string")
      _ <- _require(schema == _schema, "unsupported schemaVersion")
      plan <- envelope("plan").get.as[O.Plan].left.map(_ => "plan does not decode as an ordered Phase Plan")
      _ <- _require(O.validatePlanC(plan, allowEmptySteps).isSuccess,
        "plan violates ordered Phase Step/dependency, acceptance or work classification constraints")
      bindings <- _bindings(envelope("bindings").get)
      items <- _checklist(checklistDocument)
      imported <- _bind(plan, bindings, items)
    } yield imported
    decoded.fold(reason => Consequence.configurationInvalid("GoalPhase document plan: " + reason), Consequence.success)
  }

  /** Reuse the owning checklist grammar without interpreting checked marks as acceptance. */
  private[admission] def checklistItemsC(document: String): Consequence[Vector[Item]] =
    if (document == null) Consequence.configurationInvalid("GoalPhase checklist document is null")
    else _checklist(document).fold(Consequence.configurationInvalid(_), Consequence.success)

  /** A plain prose Phase has no selected block; malformed selected blocks still refuse. */
  private[admission] def selectedPlanPresentC(document: String): Consequence[Boolean] =
    if (document == null) Consequence.configurationInvalid("GoalPhase document is null")
    else _selected_blocks(document).flatMap(blocks =>
      _require(blocks.size <= 1, "duplicate top-level sm-workflow-plan blocks").map(_ => blocks.nonEmpty))
      .fold(Consequence.configurationInvalid(_), Consequence.success)

  /** True when a document edit leaves the selected Plan block, or its absence, as it was. */
  private[admission] def selectedPlanUnchanged(before: String, after: String): Boolean =
    (_selected_blocks(before), _selected_blocks(after)) match {
      case (Right(oldblocks), Right(newblocks)) =>
        oldblocks.size <= 1 && oldblocks.map(_.text) == newblocks.map(_.text)
      case _ => false
    }

  /** Match a persisted document transition without granting authority over surrounding prose. */
  private[admission] def matchesRevisionC(before: String, after: String, previous: O.Plan, revised: O.Plan,
    bindings: Vector[Binding]): Consequence[Boolean] = {
    val matched = for {
      oldblock <- _selected_block(before)
      newblock <- _selected_block(after)
      oldfields <- _envelope(oldblock)
      newfields <- _envelope(newblock)
      oldbindings <- _bindings(oldfields("bindings").get)
      newbindings <- _bindings(newfields("bindings").get)
    } yield {
      val oldlines = before.split("\\n", -1).toVector
      val newlines = after.split("\\n", -1).toVector
      oldlines.take(oldblock.opening + 1) == newlines.take(newblock.opening + 1) &&
        oldlines.drop(oldblock.closing) == newlines.drop(newblock.closing) &&
        oldfields("schemaVersion") == Some(Json.fromString(_schema)) &&
        newfields("schemaVersion") == Some(Json.fromString(_schema)) &&
        oldbindings == bindings && newbindings == bindings &&
        _matches_plan(oldfields("plan").get, previous) && _matches_plan(newfields("plan").get, revised)
    }
    matched.fold(reason => Consequence.configurationInvalid("GoalPhase document plan: " + reason), Consequence.success)
  }

  private def _matches_plan(json: Json, plan: O.Plan): Boolean = {
    val normalized = json.mapObject(fields =>
      if (fields("phaseRepairInventory").contains(Json.arr())) fields.remove("phaseRepairInventory") else fields)
    normalized == plan.asJson
  }

  private def _envelope(block: SelectedBlock): Either[String, JsonObject] =
    io.circe.parser.parse(block.text).left.map(_ => "selected plan block contains malformed JSON")
      .flatMap(_closed_object(_, Set("schemaVersion", "plan", "bindings"), "plan envelope"))

  private def _selected_block(document: String): Either[String, SelectedBlock] =
    _selected_blocks(document).flatMap { blocks =>
      if (blocks.isEmpty) Left("exactly one top-level sm-workflow-plan block is required; none found")
      else if (blocks.size != 1) Left("duplicate top-level sm-workflow-plan blocks")
      else Right(blocks.head)
    }

  private def _selected_blocks(document: String): Either[String, Vector[SelectedBlock]] = {
    var fence = Option.empty[(Char, Int)]
    var selected = Option.empty[Int]
    val blocks = Vector.newBuilder[SelectedBlock]
    val body = Vector.newBuilder[String]
    for ((line, index) <- document.split("\\r?\\n", -1).iterator.zipWithIndex) {
      selected match {
        case Some(opening) =>
          if (line == "```") {
            blocks += SelectedBlock(body.result().mkString("\n"), opening, index)
            body.clear()
            selected = None
          } else body += line
        case None => fence match {
          case Some(value) => if (_fence_close(line, value)) fence = None
          case None =>
            if (line == _selected_open) selected = Some(index)
            else fence = _opening(line)
        }
      }
    }
    if (selected.nonEmpty) Left("selected sm-workflow-plan block is unclosed")
    else Right(blocks.result())
  }

  private def _opening(line: String): Option[(Char, Int)] = line match {
    case _fence_open(marker, info) if marker.head != '`' || !info.contains('`') => Some(marker.head -> marker.length)
    case _ => None
  }

  private def _fence_close(line: String, fence: (Char, Int)): Boolean = {
    val indent = line.takeWhile(_ == ' ').length
    val rest = line.drop(indent)
    indent <= 3 && rest.takeWhile(_ == fence._1).length >= fence._2 &&
      rest.dropWhile(_ == fence._1).forall(c => c == ' ' || c == '\t')
  }

  private def _closed_object(value: Json, fields: Set[String], label: String): Either[String, JsonObject] =
    value.asObject.filter(_.keys.toSet == fields).toRight(label + " must contain exactly " + fields.toVector.sorted.mkString(", "))

  private def _bindings(value: Json): Either[String, Vector[Binding]] = for {
    rows <- value.asArray.toRight("bindings must be an array")
    bindings <- rows.foldLeft[Either[String, Vector[Binding]]](Right(Vector.empty)) { (prior, row) => for {
      result <- prior
      obj <- _closed_object(row, Set("step", "items"), "binding")
      step <- obj("step").get.as[String].left.map(_ => "binding step must be a string")
      items <- obj("items").get.as[Vector[String]].left.map(_ => "binding items must be a string array")
      _ <- _require(_identity(step) && items.nonEmpty && items.forall(_identity),
        "binding requires a stable Step ID and a nonempty list of stable item IDs")
    } yield result :+ Binding(step, items) }
  } yield bindings

  private def _checklist(document: String): Either[String, Vector[Item]] = {
    val items = Vector.newBuilder[Item]
    var current = Option.empty[Item]
    var fence = Option.empty[(Char, Int)]
    def _finish_(): Unit = {
      current.foreach(items += _)
      current = None
    }
    val lines = document.split("\\r?\\n", -1).iterator.buffered
    while (lines.hasNext) {
      val line = lines.next()
      fence match {
        case Some(value) => if (_fence_close(line, value)) fence = None
        case None => _opening(line) match {
          case Some(value) =>
            _finish_()
            fence = Some(value)
          case None if line.startsWith("|") && _table_cells(line) == _acceptance_header =>
            _finish_()
            if (!lines.hasNext || !lines.head.startsWith("|") || !_valid_table_separator(lines.next()))
              return Left("acceptance table requires a three-column Markdown separator")
            while (lines.hasNext && lines.head.startsWith("|")) {
              _table_cells(lines.next()) match {
                case Vector(identity, acceptance, status)
                    if _identity(identity) && acceptance.nonEmpty && Set("TODO", "DONE")(status) =>
                  items += Item(identity, acceptance, status == "DONE")
                case _ => return Left("acceptance table row requires a stable ID, acceptance text and TODO or DONE status")
              }
            }
          case None => line match {
            case _item(mark, identity, text) =>
              _finish_()
              current = Some(Item(identity, text.trim, mark != " "))
            case value if value.trim.isEmpty => ()
            case value if value.head == ' ' || value.head == '\t' =>
              current = current.map(item => item.copy(acceptance = (item.acceptance + " " + value.trim).trim))
            case _ => _finish_()
          }
        }
      }
    }
    _finish_()
    val result = items.result()
    _require(result.map(_.identity).distinct.size == result.size, "checklist contains repeated stable item IDs").map(_ => result)
  }

  private def _valid_table_separator(line: String): Boolean = {
    val cells = _table_cells(line)
    cells.size == _acceptance_header.size && cells.forall(_table_separator.matches)
  }

  /** Only an unescaped pipe separates cells. Preserve the original Markdown in each cell. */
  private def _table_cells(line: String): Vector[String] = {
    val cells = Vector.newBuilder[String]
    var start = 1
    var escaped = false
    for (index <- 1 until line.length) {
      val character = line(index)
      if (character == '|' && !escaped) {
        cells += line.substring(start, index).trim
        start = index + 1
      }
      escaped = character == '\\' && !escaped
    }
    if (start < line.length && line.substring(start).trim.nonEmpty)
      cells += line.substring(start).trim
    cells.result()
  }

  private def _bind(plan: O.Plan, bindings: Vector[Binding], items: Vector[Item]): Either[String, Imported] = {
    val steps = plan.steps.map(_.identity)
    val references = bindings.flatMap(_.items)
    for {
      _ <- _require(bindings.map(_.step).distinct.size == bindings.size, "duplicate Step binding")
      _ <- _require(bindings.map(_.step).toSet == steps.toSet, "bindings must cover exactly every Plan Step")
      _ <- _require(references.distinct.size == references.size, "item ID is referenced more than once")
      _ <- _require(references.forall(id => items.exists(_.identity == id)), "referenced checklist item is missing")
      _ <- _require(items.filter(i => references.contains(i.identity)).forall(_.acceptance.nonEmpty),
        "referenced checklist acceptance is empty")
      ordered = steps.map(step => bindings.find(_.step == step).get)
      selected = ordered.flatMap(_.items).map(id => items.find(_.identity == id).get)
    } yield Imported(plan, ordered, selected)
  }

  private def _identity(value: String): Boolean = value.matches("[A-Za-z0-9][A-Za-z0-9_.-]{0,127}")
  private def _require(valid: Boolean, reason: String): Either[String, Unit] = Either.cond(valid, (), reason)
}
