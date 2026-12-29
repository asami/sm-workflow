package org.simplemodeling.textus.smworkflow.admission

import io.circe.{Decoder, DecodingFailure, Encoder, Json}
import io.circe.generic.semiauto.{deriveDecoder, deriveEncoder}
import io.circe.syntax.*
import java.nio.charset.StandardCharsets.UTF_8
import org.goldenport.Consequence
import org.goldenport.cncf.action.ActionCall
import org.goldenport.cncf.processexecution.{GitPath, ProcessExecutionStream}
import GoalPhaseNativeValidation as V
import GoalPhaseNativeWork as W
import GoalPhaseOrderedProgression as O
import WorkflowEvidenceSelection.Index

/** Read-only evidence shared by a Step's independent review and provider repair.
  * @since Dec. 30, 2026
  */
private[admission] object GoalPhaseReviewMaterial {
  val maximumBytes = 24576

  final case class SourceRange(path: String, firstLine: Int, lastLine: Int)
  object SourceRange {
    given Encoder[SourceRange] = deriveEncoder
    private val _decoder: Decoder[SourceRange] = deriveDecoder
    given Decoder[SourceRange] = Decoder.instance { cursor =>
      _decoder(cursor).flatMap(value => Either.cond(rangeValid(value) && value.asJson == cursor.value, value,
        DecodingFailure("Invalid review material source range", cursor.history)))
    }
  }

  final case class Selection(checks: Vector[String], definitions: Vector[String], sourceRanges: Vector[SourceRange])
  object Selection {
    given Encoder[Selection] = deriveEncoder
    private val _decoder: Decoder[Selection] = deriveDecoder
    given Decoder[Selection] = Decoder.instance { cursor =>
      _decoder(cursor).flatMap(value => Either.cond(valid(value) && value.asJson == cursor.value, value,
        DecodingFailure("Invalid bounded review material selection", cursor.history)))
    }

    def valid(value: Selection): Boolean = value != null &&
      _identities(value.checks, _valid_check) && _identities(value.definitions, _valid_definition) &&
      value.sourceRanges != null && value.sourceRanges.size <= _entry_limit && value.sourceRanges.forall(rangeValid) &&
      value.sourceRanges.groupBy(_.path).valuesIterator.forall(ranges =>
        ranges.sortBy(_.firstLine).sliding(2).forall {
          case Vector(first, second) => first.lastLine < second.firstLine
          case _ => true
        }) && (value.checks.nonEmpty || value.definitions.nonEmpty || value.sourceRanges.nonEmpty)
  }

  private val _entry_limit = 10
  private val _check_name = "[A-Za-z0-9][A-Za-z0-9_.-]{0,127}".r
  private val _definition_name = "[A-Za-z_$][A-Za-z0-9_$]*(?:\\.[A-Za-z_$][A-Za-z0-9_$]*)*".r
  private val _build_component_path = "project/([A-Za-z_$][A-Za-z0-9_$]*)\\.scala".r
  private val _build_reference = "(?<![A-Za-z0-9_$.])([A-Za-z_$][A-Za-z0-9_$]*)\\s*\\.\\s*([A-Za-z_$][A-Za-z0-9_$]*)".r
  private val _restricted_path = "(?i)(?:^|/)(?:\\.env(?:\\.[^/]+)?|\\.npmrc|\\.netrc|id_(?:rsa|dsa|ecdsa|ed25519)|[^/]+\\.(?:pem|p12|key))(?:$|/)".r
  private val _credential = ("(?im)-----BEGIN [A-Z ]*PRIVATE KEY-----|\\b(?:gh[pousr]_[A-Za-z0-9]{20,}|github_pat_[A-Za-z0-9_]{20,}|" +
    "sk-(?:proj-)?[A-Za-z0-9_-]{20,}|(?:AKIA|ASIA)[A-Z0-9]{16})\\b|\\bauthorization\\s*[:=]\\s*(?:bearer|basic)\\s+\\S+|" +
    "\\b(?:[A-Za-z0-9_-]*[_-])?(?:api[_-]?key|access[_-]?token|auth[_-]?token|client[_-]?secret|password|passwd|secret|token)" +
    "[\\\"']?\\s*[:=]\\s*[\\\"']?[A-Za-z0-9_.+/@=-]{4,}|[a-z][a-z0-9+.-]*://[^\\s/@:]+:[^\\s/@]+@").r

  private def _identities(values: Vector[String], accepts: String => Boolean): Boolean =
    values != null && values.size <= _entry_limit && values.distinct == values &&
      values.forall(value => value != null && value.length <= 256 && accepts(value))

  private def _valid_check(value: String): Boolean = _check_name.matches(value)
  private def _valid_definition(value: String): Boolean = _definition_name.matches(value)

  def rangeValid(value: SourceRange): Boolean = value != null && value.path != null && value.path.length <= 512 &&
    !value.path.contains('\\') && !value.path.exists(_.isControl) && _restricted_path.findFirstIn(value.path).isEmpty &&
    GitPath.parseC(value.path).isSuccess && value.firstLine > 0 && value.lastLine >= value.firstLine &&
    value.lastLine - value.firstLine < GoalPhaseBoundedContext.resolvedLineLimit

  def maySupply(text: String): Boolean = _credential.findFirstIn(text).isEmpty

  private final case class Scope(owned: Vector[String], literals: Set[String]) {
    def permits(path: String): Boolean = literals(path) || owned.exists(GoalPhaseNativeCandidateBoundary.covers(_, path))
  }

  private def _scope(input: W.Request): Scope = {
    val owned = input.selectedPlan.steps.find(step => input.stepIdentity.contains(step.identity)).toVector.flatMap(_.ownedPaths)
    val changed = input.review.toVector.flatMap(_.changedPaths)
    val documents = input.documents.toVector.flatMap(bound => GoalPhaseDocumentSource.validateC(bound.source).toOption)
      .flatMap(source => Vector(source.phasePath, source.checklistPath))
    Scope(owned, (changed ++ documents).toSet)
  }

  /** Exact caller-selected paths the existing candidate index may additionally load.
    * The fixed build.sbt is loaded separately to test project component references. */
  def explicitSourcePaths(input: W.Request, selection: Selection): Vector[String] =
    if (!Selection.valid(selection)) Vector.empty
    else {
      val scope = _scope(input)
      selection.sourceRanges.iterator.map(_.path).filter(scope.permits).toVector.distinct
    }

  /** The index must come from the caller's already authorized exact candidate tree. */
  def selectC(core: ActionCall.Core, input: W.Request, validation: V.Saved, index: Either[String, Index],
    maximumBytes: Int, selection: Option[Selection] = None): Consequence[Json] = {
    val saved = validation.payload
    val revision = validation.record.revision.value
    val session = input.instanceIdentity
    val receipt = _receipt(session, saved)
    val priors = input.review.toVector.flatMap(_.priorReviews)
    val limit = maximumBytes.min(this.maximumBytes).max(0)
    val overflow = _unavailable("review-evidence-package-size-limit").mapObject(_.add("budgetBytes", limit.asJson))
    if (selection.exists(value => !Selection.valid(value))) Consequence.success(_unavailable("invalid-material-selection"))
    else {
      val findings = input.kind match {
        case "RepairStep" => reviewEvidenceSource(session, validation.record.identity.value, revision, input.stepIdentity,
          saved, priors).map(_._2.result.findings)
        case "ReviewStep" => Some(_review_findings(input, priors))
        case _ => None
      }
      val bound = input.kind match {
        case "RepairStep" => input.checkFailure.isEmpty && findings.nonEmpty &&
          input.candidate.forall(_ == saved.candidate) && input.checksReceipt.forall(_ == receipt)
        case "ReviewStep" => input.candidate.contains(saved.candidate) && input.checksReceipt.contains(receipt)
        case _ => false
      }
      val fits = validation.record.identity.value == session && input.stepIdentity.contains(saved.step) &&
        saved.outcome.contains("passed") && revision > 0L && bound
      if (input.kind == "ReviewStep" && selection.isEmpty && findings.forall(_.isEmpty)) Consequence.success(Json.Null)
      else if (!fits) Consequence.success(_unavailable("review-validation-receipt-mismatch"))
      else if (_bytes(overflow) > limit) Consequence.argumentFormatError("maximumBytes",
        "review material byte budget large enough for the omission record", limit.toString)
      else {
        val subject = _subject(session, revision, input.stepIdentity, saved.candidate)
        val scope = _scope(input)
        val citations = selection.toVector.flatMap(_ => reviewEvidenceSource(session, validation.record.identity.value,
          revision, input.stepIdentity, saved, priors)).flatMap(_._2.result.findings)
          .flatMap(finding => _definition_name.findAllIn(finding).toVector).toSet
        val checks = _selected_checks(saved)
        val names = selection.map(_.checks).getOrElse(checks.map(_._1).distinct.take(_entry_limit))
        val baseline = reviewEvidencePacket(receipt, revision, Vector.empty, Vector.empty).mapObject(_
          .add("candidate", Json.obj("head" -> saved.candidate.head.asJson, "tree" -> saved.candidate.tree.asJson))
          .add("step", saved.step.asJson).add("budgetBytes", limit.asJson))
        val room = (limit - _bytes(baseline) - names.size - _entry_limit -
          selection.fold(0)(value => value.sourceRanges.size + "sourceRanges".length + 6)).max(0)
        val chosen = names.foldLeft(Consequence.success(Vector.empty[Json] -> room)) { (prior, name) =>
          prior.flatMap { (rows, room) =>
            _check_c(core, subject, saved, name, checks, room).map { row =>
              (rows :+ row) -> (room - _bytes(row)).max(0)
            }
          }
        }
        chosen.map { (outputs, room) =>
          val definitions = selection.fold(GoalPhaseBoundedContext.reviewFindingDefinitions(findings.getOrElse(Vector.empty), index, room))(
            value => _definitions(value.definitions, index, scope, citations, room))
          val remain = definitions.foldLeft(room)((left, row) => (left - _bytes(row)).max(0))
          val ranges = _ranges(selection.toVector.flatMap(_.sourceRanges), index, scope, remain)
          val packet = baseline.mapObject { fields =>
            val projected = fields.add("checks", outputs.asJson).add("readOnlyDefinitions", definitions.asJson)
            if (ranges.isEmpty) projected else projected.add("sourceRanges", ranges.asJson)
          }
          if (_bytes(packet) <= limit) packet else overflow
        }
      }
    }
  }

  private def _review_findings(input: W.Request, priors: Vector[GoalPhaseNativeReview.Prior]): Vector[String] = {
    val relevant = priors.filter(prior => prior.kind == "ReviewStep" && prior.step == input.stepIdentity)
    val unresolved = GoalPhaseFixIssues.assigned(input).filter(issue => issue.source == "REVIEW" &&
      issue.repository == input.selectedPlan.repository && relevant.exists(_.resultIdentity == issue.evidenceReference))
    if (input.issues.nonEmpty) unresolved.map(_.summary)
    else relevant.lastOption.filter(_.result.outcome == "repair").toVector.flatMap(_.result.findings)
  }

  private def _selected_checks(saved: V.Payload): Vector[(String, WorkflowSbtValidation.Kind)] =
    saved.selected.filter(_.dependency.isEmpty).flatMap(check => check.sbtKind
      .filter(Set(WorkflowSbtValidation.Kind.Test, WorkflowSbtValidation.Kind.TestOnly)).map(check.identity -> _))

  private def _check_c(core: ActionCall.Core, subject: WorkflowValidationOutput.Subject, saved: V.Payload, name: String,
    checks: Vector[(String, WorkflowSbtValidation.Kind)], room: Int): Consequence[Json] = {
    val identity = Json.obj("identity" -> name.asJson, "stream" -> "stdout".asJson)
    def _omitted_(reason: String) = Consequence.success(identity.mapObject(_.add("unavailable", reason.asJson)))
    checks.collect { case (`name`, kind) => kind } match {
      case Vector(kind) =>
        val passed = saved.receipts.filter(row => row.identity == name && RepositorySyncNativeMergeValidation.productSuccessful(row, kind))
        if (passed.isEmpty) _omitted_("passed-check-receipt-unavailable")
        else if (room <= 0) _omitted_("diagnostic-limit-exceeded")
        else WorkflowValidationOutput.selectC(subject, passed, WorkflowValidationOutput.Selector(name)).flatMap {
          case WorkflowValidationOutput.Selected.Managed(reference) =>
            val selected = identity.mapObject(_.add("executionId", reference.intent.executionId.value.asJson))
            val capture = WorkflowSbtCompletion.capture(reference)
            def _capture_unavailable_(reason: String) = selected.mapObject(_.add("unavailable", reason.asJson))
            if (!capture.complete) Consequence.success(_capture_unavailable_("retained-output-incomplete"))
            else if (capture.stdout.retainedBytes > room)
              Consequence.success(_capture_unavailable_("diagnostic-limit-exceeded"))
            else WorkflowProcessOutput.textC(core, capture, ProcessExecutionStream.Stdout, room).map { output =>
              val body = selected.mapObject(_.add("stdout", output.asJson))
              if (!maySupply(output)) _capture_unavailable_("sensitive-content-omitted")
              else if (_bytes(body) > room) _capture_unavailable_("diagnostic-limit-exceeded")
              else body
            }.recoverWith(_ => Consequence.success(_capture_unavailable_("managed-stdout-unavailable")))
          case _ => _omitted_("managed-stdout-unavailable")
        }.recoverWith(_ => _omitted_("managed-stdout-occurrence-missing-or-ambiguous"))
      case _ => _omitted_("check-not-selected-or-ambiguous")
    }
  }

  private def _definitions(names: Vector[String], index: Either[String, Index], scope: Scope, citations: Set[String],
    limit: Int): Vector[Json] = {
    val scoped = index.map(value => new Index(value.sources.filter(source => scope.permits(source.file.path))))
    names.foldLeft((Vector.empty[Json], limit)) { case ((rows, room), name) =>
      val selected = scoped.flatMap { sources =>
        val simple = name.split('.').last
        val local = sources.named(simple).exists(value => value.declaration.name == name ||
          value.declaration.qualified == name || value.declaration.qualified.endsWith("." + name))
        if (local) scoped
        else if (citations(name)) index
        else Left("definition-outside-issued-review-scope")
      }
      val row = GoalPhaseBoundedContext.reviewNamedDefinitions(Vector(name), selected, room).head
      (rows :+ row, (room - _bytes(row)).max(0))
    }._1
  }

  private def _ranges(ranges: Vector[SourceRange], index: Either[String, Index], scope: Scope, limit: Int): Vector[Json] = {
    lazy val references = _build_references(index)
    ranges.foldLeft((Vector.empty[Json], limit)) { case ((rows, room), range) =>
      val identity = range.asJson.mapObject(_.add("evidenceKind", "candidate-source-context".asJson)
        .add("provenance", "text-only-no-upstream-artifact-attestation".asJson))
      val result = for {
        source <- _range_source(range.path, scope, index, references)
        body <- GoalPhaseBoundedContext.reviewSourceRange(source, range.firstLine, range.lastLine, room)
        row = identity.mapObject(_.add("blob", source.file.blob.asJson).add("text", body.asJson))
        _ <- Either.cond(_bytes(row) <= room, (), "diagnostic-limit-exceeded")
      } yield row
      val row = result.fold(reason => identity.mapObject(_.add("unavailable", reason.asJson)), value => value)
      (rows :+ row, (room - _bytes(row)).max(0))
    }._1
  }

  private def _range_source(path: String, scope: Scope, index: Either[String, Index],
    references: => Either[String, Map[String, Set[String]]]): Either[String, WorkflowEvidenceSelection.Source] = {
    if (scope.permits(path)) index.flatMap(_.source(path).toRight("source-unavailable"))
    else path match {
      case _build_component_path(name) => for {
        usages <- references
        members <- usages.get(name).toRight("build-component-not-referenced")
        sources <- index
        source <- sources.source(path).toRight("source-unavailable")
        declarations = source.scan.all
        _ <- Either.cond(declarations.exists(declaration => declaration.keyword == "object" && declaration.name == name &&
            declaration.owners == source.namespace) && declarations.exists(declaration => !declaration.local &&
            declaration.owners == (source.namespace :+ name) && members(declaration.name)), (),
          "build-component-declaration-unavailable")
      } yield source
      case _ => Left("source-outside-issued-review-scope")
    }
  }

  private def _build_references(index: Either[String, Index]): Either[String, Map[String, Set[String]]] = for {
    sources <- index
    build <- sources.source("build.sbt").toRight("candidate-build-reference-unavailable")
    _ <- Either.cond(build.file.text.length <= 256 * 1024, (), "candidate-build-reference-limit")
    code <- WorkflowEvidenceSelection.mask(build.file.text).toRight("candidate-build-reference-unavailable")
  } yield _build_reference.findAllMatchIn(code).toVector.groupMap(_.group(1))(_.group(2)).view.mapValues(_.toSet).toMap

  private def _receipt(session: String, validation: V.Payload): String =
    session + ":ordered-validation:" + validation.sourceRevision + ":validation"

  private def _subject(session: String, revision: Long, step: Option[String], candidate: O.Snapshot): WorkflowValidationOutput.Subject =
    WorkflowValidationOutput.Subject(session, candidate.tree, Some(candidate.head), WorkflowValidationOutput.Scope.Snapshot(step, revision))

  private def _bytes(value: Json): Int = value.noSpaces.getBytes(UTF_8).length

  private def _unavailable(reason: String): Json = Json.obj("unavailable" -> reason.asJson)

  def reviewEvidenceSource(session: String, validationSession: String, revision: Long, step: Option[String],
    validation: V.Payload, reviews: Vector[GoalPhaseNativeReview.Prior]):
      Option[(WorkflowValidationOutput.Subject, GoalPhaseNativeReview.Prior)] = for {
    _ <- Option.when(validationSession == session && step.contains(validation.step) && validation.outcome.contains("passed")) (())
    review <- reviews.findLast(prior => prior.kind == "ReviewStep" && prior.step == step)
      .filter(prior => prior.candidate == validation.candidate && prior.checksReceipt == _receipt(session, validation) &&
        prior.result.outcome == "repair")
  } yield _subject(session, revision, step, validation.candidate) -> review

  def reviewEvidencePacket(receipt: String, revision: Long, checks: Vector[Json], definitions: Vector[Json]): Json =
    Json.obj("validationReceipt" -> receipt.asJson, "validationRevision" -> revision.asJson, "checks" -> checks.asJson,
      "readOnlyDefinitions" -> definitions.asJson)
}
