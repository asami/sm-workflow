package org.simplemodeling.textus.smworkflow.admission

import io.circe.{Decoder, Encoder, Json}
import io.circe.generic.semiauto.{deriveDecoder, deriveEncoder}
import io.circe.syntax.*
import org.goldenport.Consequence
import org.goldenport.cncf.action.ActionCall
import org.goldenport.record.Record
import GoalPhaseNativeRun as F
import GoalPhaseNativeWork as W
import GoalPhaseOrderedProgression as O
import GoalPhaseReleaseFocusedTests.Program
import GoalPhaseNativeValidation as V

/** Bounded follow-up of a completed review that could not reach a verdict. */
/**
  * @since   Dec.  5, 2026
  * @version Dec.  5, 2026
  */
private[smworkflow] object GoalPhaseReviewFollowup {
  val instructions = "For an incomplete ReviewStep with an identified missing registered TestOnly suite, return " +
    "decision-needed with reviewFollowup {kind: test-only, suites: [fully qualified suite names]}. " +
    "If the remaining action is independent review of the complete issued scope, return reviewFollowup {kind: review-scope}. " +
    "Only ask for Human direction when an actual choice remains, using reviewFollowup {kind: human-decision, question: explicit question} " +
    "or the existing typed decision proposal. Do not claim acceptance or invent a suite, authority or executed evidence."
  val causePrefix = "ordered-review-followup-validation:"
  val seedKey = "review-followup-prefix"
  private val _policy = "review-followup-test-only"
  private val _schema = "sm-workflow.review-followup-programs.v1"
  private val _continued_schema = "sm-workflow.review-followup-after-reselection.v1"
  private val _suite_name = "[A-Za-z_][A-Za-z0-9_]*(\\.[A-Za-z_][A-Za-z0-9_]*)+".r

  final case class Request(kind: String, suites: Option[Vector[String]] = None, question: Option[String] = None) {
    def actionable: Boolean = kind == "test-only" || kind == "review-scope"
  }
  object Request {
    given Encoder[Request] = deriveEncoder[Request].mapJson(_.mapObject(_.filter { case (_, value) => !value.isNull }))
    private val _decoder = deriveDecoder[Request]
    given Decoder[Request] = Decoder.instance { cursor =>
      _decoder.tryDecode(cursor).flatMap(request => Either.cond(requestValid(request) && request.asJson == cursor.value,
        request, io.circe.DecodingFailure("Invalid bounded review follow-up", cursor.history)))
    }
  }

  def suitesValid(suites: Vector[String]): Boolean = suites != null && suites.nonEmpty && suites.size <= 8 &&
    suites.distinct == suites && suites.forall(name => name != null && _suite_name.matches(name))

  private def requestValid(request: Request): Boolean =
    request != null && request.suites != null && request.question != null && (request.kind match {
      case "test-only" => request.suites.exists(suitesValid) && request.question.isEmpty
      case "review-scope" => request.suites.isEmpty && request.question.isEmpty
      case "human-decision" => request.suites.isEmpty && request.question.exists(value =>
        value != null && value.trim.nonEmpty && value.length <= 1000 && !value.exists(_.isControl))
      case _ => false
    })

  def resultValid(result: W.Result): Boolean = result != null && result.reviewFollowup != null &&
    result.reviewFollowup.forall(request => requestValid(request) && result.outcome == "decision-needed" &&
      Option(result.dependencyProposal).contains(None) && Option(result.planRevision).contains(None) &&
      Option(result.completionConditions).contains(None) &&
      (!request.actionable || (Option(result.findings).contains(Vector.empty) && Option(result.reviewObservations).contains(None))))

  def admitC(kind: String, result: W.Result): Consequence[Unit] =
    if (resultValid(result) && result.reviewFollowup.forall(request =>
        (kind == "ReviewStep" || kind == "ReviewPhase") && (!request.actionable || kind == "ReviewStep"))) Consequence.unit
    else F.invalid("Review follow-up requires one exact Step validation or review scope, or a concrete Human question")

  def firstRequestC(work: Option[W.Request], result: W.Result, used: Set[String] = Set.empty): Consequence[Unit] =
    if (result.reviewFollowup.forall(request => !request.actionable || work.exists(actual =>
        actual.review.exists(context => !_consumed(actual, context, request.kind, used)))))
      Consequence.unit
    else F.invalid("This Step candidate already used the requested independent review follow-up action")

  /** A complete, typed review can repeat an already used action without
    * supplying an admissible verdict. Use the same scope as normal admission. */
  def consumedAction(work: W.Request, result: W.Result, used: Set[String]): Option[String] =
    if (work.kind != "ReviewStep" || work.stepIdentity.isEmpty || work.candidate.isEmpty ||
        work.checksReceipt.isEmpty || !resultValid(result)) None
    else for {
      request <- result.reviewFollowup.filter(_.actionable)
      context <- work.review
      if _consumed(work, context, request.kind, used)
    } yield request.kind

  private def _consumed(work: W.Request, context: GoalPhaseNativeReview.Context, kind: String, used: Set[String]): Boolean =
    used(kind) ||
      (kind == "test-only" && context.qualification.exists(q =>
        applies(q.target) && GoalPhaseReviewTestReselection.captured(q.target).isEmpty)) ||
      context.priorReviews.exists(previous => previous.kind == "ReviewStep" && previous.step == work.stepIdentity &&
        work.candidate.contains(previous.candidate) && previous.result.reviewFollowup.exists(_.kind == kind))

  /** An issued legacy report after scope correction can request evidence
    * without supplying a business question. The owner selects the suite
    * explicitly; prose is never an execution input. */
  def scopeEvidenceGap(result: W.Result, used: Set[String]): Boolean =
    used("review-scope") && !used("test-only") && result.outcome == "decision-needed" &&
      result.reviewFollowup.isEmpty && result.findings.isEmpty &&
      result.planRevision.isEmpty && result.dependencyProposal.isEmpty && result.completionConditions.isEmpty &&
      result.reviewObservations.isEmpty && result.fixAssessment.isEmpty &&
      result.issueReport.exists(report => report.deferredIssues.isEmpty &&
        report.dispositions.nonEmpty && report.dispositions.forall(_.disposition == "RESOLVED"))

  // Read the exact public record before the generated base DTO drops adjuncts.
  def fromResultC(record: Record): Consequence[Option[Request]] = for {
    text <- record.toJsonStringC
    json <- io.circe.parser.parse(text).left.map(_.message)
      .flatMap(GoalPhaseNativeMetadata.normalizePublicJson).fold(F.invalid, Consequence.success)
    request <- json.hcursor.downField("reviewFollowup").focus match {
      case None => Consequence.success(Option.empty[Request])
      case Some(field) => field.as[Request].left.map(_.message).fold(F.invalid, value => Consequence.success(Some(value)))
    }
  } yield request

  def record(value: Request): Record = GoalPhaseNativeMetadata.record(Json.obj("reviewFollowup" -> value.asJson))

  def applies(target: GoalPhaseQualification.Target): Boolean = target.policyIdentity == _policy

  private[admission] def missingCandidateSuite(suite: String, candidate: Vector[String],
    receipts: Vector[RepositorySyncNativeMergeValidation.Receipt]): Boolean =
    suitesValid(Vector(suite)) && candidate.contains("src/test/scala/" + suite.replace('.', '/') + ".scala") &&
      missingSuite(suite, receipts)

  def missingSuite(suite: String, receipts: Vector[RepositorySyncNativeMergeValidation.Receipt]): Boolean =
      !receipts.exists(_.sbt.filter(_.outcome == WorkflowSbtValidation.Outcome.Succeeded)
        .flatMap(_.selection).exists(selection => selection.testsRun > 0 && selection.testClasses.contains(suite)))

  def check(program: Program): V.Check =
    V.Check("review-test-only-" + program.ordinal, program.ordinal, WorkflowSbtValidation.Kind.TestOnly)

  def selectC(suites: Vector[String], selected: Vector[V.Check], programs: Vector[Program]): Consequence[Vector[Program]] = {
    if (!suitesValid(suites)) return F.invalid("Review follow-up requires exact fully qualified TestOnly suite names")
    val available = programs.filterNot(p => selected.exists(c => c.ordinal == p.ordinal || c.identity == check(p).identity))
    val exact = available.find(_.classes.toSet == suites.toSet).map(Vector(_))
    val singles = suites.flatMap(name => available.find(_.classes == Vector(name)))
    exact.orElse(Option.when(singles.size == suites.size)(singles)).map(Consequence.success)
      .getOrElse(Consequence.configurationInvalid("Review follow-up needs a registered, granted fixed TestOnly program for: " +
        suites.mkString(", ")))
  }

  given Encoder[Program] = deriveEncoder
  given Decoder[Program] = deriveDecoder

  def target(session: F.Session, controller: O.State, candidate: GoalPhaseNativeCandidate.Saved,
    from: org.goldenport.cncf.workflow.WorkflowInstancePersistence.InstanceRecord, validation: V.Payload,
    programs: Vector[Program]): GoalPhaseQualification.Target = {
    val capture = Json.obj("schema" -> _schema.asJson, "programs" -> programs.asJson).noSpaces
    GoalPhaseQualification.Target(from.identity.value, from.definition.workflowIdentity.value,
      from.definition.workflowRevision.value, session.participantIdentity, from.revision.value,
      controller.plan.identity, controller.plan.revision, validation.step, controller.generation,
      validation.candidate, candidate.record.revision.value, _policy, "1", capture,
      validation.selected, programs.map(check))
  }

  def continuedTarget(target: GoalPhaseQualification.Target, previous: GoalPhaseQualification.Target,
    programs: Vector[Program]): GoalPhaseQualification.Target =
    target.copy(policyRevision = "3", hostPlan = _continued_capture(previous, programs), required = previous.required,
      supplemental = previous.supplemental ++ programs.map(check))

  private def _continued_capture(previous: GoalPhaseQualification.Target, programs: Vector[Program]): String =
    Json.obj("schema" -> _continued_schema.asJson, "previous" -> previous.asJson, "programs" -> programs.asJson).noSpaces

  def previousReselection(target: GoalPhaseQualification.Target): Option[(GoalPhaseQualification.Target, Vector[Program])] =
    if (!applies(target) || target.policyRevision != "3") None
    else for {
      json <- io.circe.parser.parse(target.hostPlan).toOption
      previous <- json.hcursor.get[GoalPhaseQualification.Target]("previous").toOption
      programs <- json.hcursor.get[Vector[Program]]("programs").toOption
      if GoalPhaseQualification.targetValid(previous) && GoalPhaseReviewTestReselection.captured(previous).exists(s =>
        suitesValid(programs.flatMap(_.classes)) && programs.flatMap(_.classes).forall(name => !s.original.classes.contains(name)))
      if previous.frontierRevision < target.frontierRevision && previous.generation < target.generation &&
        previous.executionOrder.isEmpty && target == continuedTarget(target, previous, programs) &&
        previous.copy(frontierRevision = target.frontierRevision, generation = target.generation,
          policyRevision = target.policyRevision, hostPlan = target.hostPlan, supplemental = target.supplemental) == target
    } yield previous -> programs

  def captured(target: GoalPhaseQualification.Target): Option[Vector[Program]] =
    if (applies(target) && target.policyRevision == "3") previousReselection(target).map(_._2)
    else if (!applies(target) || target.policyRevision != "1") None
    else io.circe.parser.parse(target.hostPlan).toOption.flatMap { json =>
      val cursor = json.hcursor
      cursor.get[Vector[Program]]("programs").toOption.filter(programs =>
        cursor.get[String]("schema").contains(_schema) && programs.nonEmpty &&
          programs.map(check) == target.supplemental &&
          suitesValid(programs.flatMap(_.classes)))
    }

  def beforeCheckC(d: F.Declaration, core: ActionCall.Core, selection: Option[GoalPhaseQualification.Selection],
    selected: V.Check): Consequence[Unit] =
    selection.flatMap { q =>
      if (GoalPhaseReviewTestReselection.applies(q.target)) GoalPhaseReviewTestReselection.captured(q.target).flatMap { value =>
        if (value.caseChecks.contains(selected)) Some(value.original)
        else value.remainingSuites.find(p => check(p) == selected)
      }
      else captured(q.target).flatMap(_.find(p => check(p) == selected))
    }.fold(Consequence.unit) { program =>
      GoalPhaseReleaseFocusedTests.programsC(d, core).flatMap { current =>
        if (current.contains(program)) Consequence.unit
        else Consequence.configurationInvalid("Review follow-up TestOnly registration changed: " + program.classes.mkString(", "))
      }
    }

  def receiptsMatch(payload: V.Payload): Boolean =
    payload.qualification.filter(q => applies(q.target)).forall { q =>
      if (GoalPhaseReviewTestReselection.applies(q.target)) GoalPhaseReviewTestReselection.receiptsMatch(payload, q.target)
      else (q.target.policyRevision != "3" || previousReselection(q.target).exists { case (previous, _) =>
        GoalPhaseReviewTestReselection.receiptsMatch(payload, previous)
      }) && captured(q.target).exists(_.forall { program =>
        payload.receipts.filter(_.identity == check(program).identity).forall { receipt =>
          receipt.sbtProgram.contains(program.identity) &&
            receipt.sbt.exists(facts =>
              facts.kind == WorkflowSbtValidation.Kind.TestOnly && (facts.selection match {
                case Some(selection) => selection.testClasses == program.classes
                case None => facts.outcome != WorkflowSbtValidation.Outcome.Succeeded
              })) ||
            payload.reviewFollowupFailure.exists(observation =>
              GoalPhaseReviewFollowupFailure.matches(payload, program, receipt, observation))
        }
      })
    }
}
