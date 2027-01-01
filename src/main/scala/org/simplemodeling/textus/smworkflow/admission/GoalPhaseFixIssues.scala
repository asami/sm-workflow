package org.simplemodeling.textus.smworkflow.admission

import java.nio.charset.StandardCharsets.UTF_8
import io.circe.{Decoder, DecodingFailure, Encoder, Json}
import io.circe.generic.semiauto.{deriveDecoder, deriveEncoder}
import org.goldenport.Consequence
import org.goldenport.cncf.workflow.ContextReference
import org.simplemodeling.textus.smworkflow.value as V
import GoalPhaseNativeWork as W
import GoalPhaseOrderedProgression as O

/** Execution-local business issues reconstructed by the native history owner.
  * Claims never replace fresh checks or independent review evidence.
  * @since   Oct. 18, 2026
  *  version Oct. 26, 2026
  *  version Nov. 29, 2026
  *  version Dec.  2, 2026
  * @version Dec. 24, 2026
  * @author  ASAMI, Tomoharu
  */
private[smworkflow] object GoalPhaseFixIssues {
  final case class Issue(identity: String, repository: String, step: String, source: String,
    sourceIdentity: Option[String], summary: String, evidenceReference: String,
    status: String, latestDisposition: Option[String])
  object Issue {
    given Encoder[Issue] = deriveEncoder[Issue].mapJson(_.mapObject(_.filter((key, value) =>
      !Set("sourceIdentity", "latestDisposition")(key) || !value.isNull)))
    private val _decoder: Decoder[Issue] = deriveDecoder
    given Decoder[Issue] = _strict(_decoder, Vector("sourceIdentity", "latestDisposition"))(_issue)
  }
  final case class Transition(issueIdentity: String, previousStatus: Option[String], status: String,
    evidenceReference: String)
  object Transition {
    given Encoder[Transition] = deriveEncoder[Transition].mapJson(_.mapObject(_.filter((key, value) =>
      key != "previousStatus" || !value.isNull)))
    private val _decoder: Decoder[Transition] = deriveDecoder
    given Decoder[Transition] = _strict(_decoder, Vector("previousStatus"))(_transition)
  }
  final case class Movement(evidenceReference: String, openIssues: Int, resolvedIssues: Int,
    newIssues: Int, reopenedIssues: Int, correspondenceKnown: Boolean)
  object Movement {
    given Encoder[Movement] = deriveEncoder
    given Decoder[Movement] = _strict(deriveDecoder[Movement], Vector.empty)(_movement)
  }
  final case class State(issues: Vector[Issue], history: Vector[Transition], movement: Option[Movement])
  object State {
    given Encoder[State] = deriveEncoder[State].mapJson(_.mapObject(_.filter((key, value) =>
      key != "movement" || !value.isNull)))
    private val _decoder: Decoder[State] = deriveDecoder
    given Decoder[State] = _strict(_decoder, Vector("movement"))(value => validateC(value).isSuccess)
  }
  final case class Disposition(issueIdentity: String, disposition: String, rationale: String,
    findingOrdinal: Option[Int])
  object Disposition {
    given Encoder[Disposition] = deriveEncoder[Disposition].mapJson(_.mapObject(_.filter((key, value) =>
      key != "findingOrdinal" || !value.isNull)))
    private val _decoder: Decoder[Disposition] = deriveDecoder
    given Decoder[Disposition] = _strict(_decoder, Vector("findingOrdinal"))(_disposition)
  }
  /** The independent reviewer attributes the entire issue to these conditions. */
  final case class Deferral(issueIdentity: String, conditionIdentities: Vector[String])
  object Deferral {
    given Encoder[Deferral] = deriveEncoder
    given Decoder[Deferral] = _strict(deriveDecoder[Deferral], Vector.empty)(_deferral)
  }
  final case class Report(dispositions: Vector[Disposition], deferredIssues: Option[Vector[Deferral]] = None)
  object Report {
    given Encoder[Report] = deriveEncoder[Report].mapJson(_.mapObject(_.filter((key, value) =>
      key != "deferredIssues" || !value.isNull)))
    given Decoder[Report] = _strict(deriveDecoder[Report], Vector("deferredIssues"))(value => validateReportC(value).isSuccess)
  }

  final class ReviewCoverage private[GoalPhaseFixIssues] (val issues: Vector[Issue]) {
    val knownIdentities: Vector[String] = issues.map(_.identity)
    val requiredIdentities: Vector[String] = issues.collect { case issue if issue.source == "REVIEW" => issue.identity }

    private[GoalPhaseFixIssues] def refusal(entries: Vector[Disposition], findingCount: Int): Option[ReviewCoverageRefusal] = {
      val known = knownIdentities.toSet
      val reported = entries.map(_.issueIdentity).toSet
      val ordinals = entries.filter(_.disposition == "RECURRING").flatMap(_.findingOrdinal)
      val counts = ordinals.groupMapReduce(identity)(_ => 1)(_ + _)
      val refusal = ReviewCoverageRefusal(
        requiredIdentities.filterNot(reported),
        entries.map(_.issueIdentity).filterNot(known),
        entries.filterNot(entry => _review(entry.disposition)).map(entry => s"${entry.issueIdentity}=${entry.disposition}"),
        entries.filter(entry => if (entry.disposition == "RECURRING")
          !entry.findingOrdinal.exists(n => n > 0 && n <= findingCount) else entry.findingOrdinal.nonEmpty)
          .map(entry => s"${entry.issueIdentity}=${entry.findingOrdinal.fold("absent")(_.toString)}"),
        ordinals.distinct.filter(counts(_) > 1))
      Option.when(refusal.nonEmpty)(refusal)
    }
  }

  private[GoalPhaseFixIssues] final case class ReviewCoverageRefusal(missing: Vector[String], unknown: Vector[String],
    dispositions: Vector[String], ordinals: Vector[String], reused: Vector[Int]) {
    private val _details = Vector(
      "Missing required issue IDs" -> missing, "Unknown issue IDs" -> unknown,
      "Invalid review dispositions" -> dispositions, "Invalid finding ordinals" -> ordinals,
      "Reused recurrence ordinals" -> reused.map(_.toString)).filter(_._2.nonEmpty)

    def nonEmpty: Boolean = _details.nonEmpty

    def description: String = _details.map { (label, values) =>
      val shown = values.take(12)
      val preview = shown.map { value =>
        if (value.codePointCount(0, value.length) <= 96) value
        else value.substring(0, value.offsetByCodePoints(0, 96)) + "…"
      }
      val omitted = Option.when(values.size > shown.size)(s" (${values.size - shown.size} more)").getOrElse("")
      label + " " + Json.fromValues(preview.map(Json.fromString)).noSpaces + omitted
    }.mkString("Review issue coverage rejected. ", ". ", ".")
  }

  val reviewDispositions: Vector[String] = Vector("RESOLVED", "RECURRING", "NOT_REVIEWED")

  /** Rebuilt only by the native walker after an actual Human Plan adoption. */
  final class AdoptedDeferral private[GoalPhaseFixIssues] (
    val review: W.Request, val result: W.Result, val successor: O.State, val reference: ContextReference,
    val conditions: Set[String], val issues: Vector[Issue], val history: Vector[Transition], val previous: Option[AdoptedDeferral])

  private[admission] def adoptedDeferralC(review: W.Request, result: W.Result, reference: ContextReference,
    previous: O.State, successor: O.State, issues: Option[State],
    earlier: Option[AdoptedDeferral] = None): Consequence[AdoptedDeferral] = for {
    _ <- _check(review.kind == "ReviewPhase" && _text(review.instanceIdentity) &&
      review.selectedPlan == previous.plan && review.originalBase == previous.base &&
      review.completed == previous.completed && review.candidate == previous.candidate &&
      review.checksReceipt == previous.checksReceipt && successor.base == previous.base &&
      successor.completed == previous.completed && successor.candidate == previous.candidate &&
      successor.checksReceipt == previous.checksReceipt &&
      result.outcome == (if (previous.awaitingHeldPhaseDeferral) "repair" else "decision-needed") &&
      _text(reference.identity) && _text(reference.revision), "deferral crosses the retained Phase review")
    conditions <- O.phaseAcceptanceDeferralConditionsC(previous.plan, successor.plan)
    observations = result.acceptance.toVector.flatMap(_.conditions).filter(o => conditions.contains(o.identity))
    _ <- _check(observations.map(_.identity).toSet == conditions.toSet &&
      observations.forall(o => _unverified(o.status)), "deferral conditions have no retained unmet observations")
    state = issues.getOrElse(_empty)
    before = review.issues.getOrElse(_empty)
    existing = before.issues.map(i => i.identity -> i).toMap
    opened = state.history.collect {
      case t if !existing.contains(t.issueIdentity) && t.previousStatus.isEmpty && t.status == "OPEN" &&
          t.evidenceReference == reference.identity =>
        t.issueIdentity
    }.toSet
    recurring = result.issueReport.toVector.flatMap(_.dispositions).filter(_.disposition == "RECURRING")
    observed = recurring.flatMap(d => for {
      prior <- existing.get(d.issueIdentity).filter(i => i.status == "OPEN" && i.evidenceReference != reference.identity)
      ordinal <- d.findingOrdinal if recurring.count(_.findingOrdinal.contains(ordinal)) == 1
      finding <- result.findings.lift(ordinal - 1)
    } yield _recurring_review_issue(prior, finding, reference.identity)).toSet
    phasescope = "phase:" + review.selectedPlan.phase
    // An accepted Step may carry an open finding. Only its explicit recurrence
    // in this Phase review makes it eligible; the issue keeps its Step scope.
    selected = state.issues.filter(i => i.evidenceReference == reference.identity &&
      i.repository == review.selectedPlan.repository && i.source == "REVIEW" && i.status == "OPEN" &&
      ((observed(i) && (i.step == phasescope || review.completed.exists(_.step == i.step))) ||
        (i.step == phasescope && opened(i.identity) && result.findings.contains(i.summary))))
  } yield new AdoptedDeferral(review, result, successor, reference, conditions.toSet, selected, state.history, earlier)

  private val _statuses = Set("OPEN", "DECLINED", "RESOLVED", "REOPENED", "DEFERRED")
  private[admission] val completedRepairDispositions: Vector[String] = Vector("FIXED", "UNRESOLVED", "DECLINED")
  private val _repair = (completedRepairDispositions :+ "BLOCKED").toSet
  private val _review = reviewDispositions.toSet
  private val _empty = State(Vector.empty, Vector.empty, None)
  private val _step_scope_deferral = "step-scope-deferral:"

  def unresolved(issue: Issue): Boolean = issue.status != "RESOLVED" && issue.status != "DEFERRED"

  /** A Human can identify this entire batch as evidence gaps. A missing
    * disposition, actual finding or failed required condition cannot join it. */
  private[admission] def stepEvidenceGaps(request: W.Request, result: W.Result): Vector[Disposition] = {
    if (request.kind != "ReviewStep" || result.outcome != "decision-needed" ||
        result.findings.nonEmpty || result.planRevision.nonEmpty || result.dependencyProposal.nonEmpty ||
        result.reviewFollowup.nonEmpty || result.completionConditions.nonEmpty ||
        !GoalPhaseAcceptanceBoundary.admitRequestC(request, result.copy(outcome = "accept")).isSuccess)
      Vector.empty
    else {
      val issues = assigned(request)
      val report = result.issueReport.toVector.flatMap(_.dispositions)
      val gaps = issues.flatMap(issue => report.find(_.issueIdentity == issue.identity).filter(entry =>
        issue.source == "REVIEW" && issue.status == "OPEN" && issue.step == request.stepIdentity.getOrElse("") &&
          issue.repository == request.selectedPlan.repository && issue.latestDisposition.contains("NOT_REVIEWED") &&
          entry.disposition == "NOT_REVIEWED" && entry.findingOrdinal.isEmpty))
      if (gaps.size == issues.size) gaps else Vector.empty
    }
  }

  def relevant(request: W.Request, issue: Issue): Boolean =
    (issue.repository == request.selectedPlan.repository ||
      (request.checkFailure.toVector.map(_.validation) ++ request.review.toVector.flatMap(_.dependencyValidations))
        .exists(payload => GoalPhaseDependencySourceRevision.binding(payload.dependency, payload.dependencySource)
          .exists(_.dependency.repository == issue.repository))) &&
      (request.kind == "ReviewPhase" || request.stepIdentity.contains(issue.step) ||
        (request.kind == "RepairStep" && request.stepIdentity.isEmpty &&
          request.completed.map(_.step) == request.selectedPlan.steps.map(_.identity))) &&
      !(issue.status == "DEFERRED" && request.issues.exists(_.history.reverseIterator
        .find(_.issueIdentity == issue.identity).exists(_.evidenceReference.startsWith(_step_scope_deferral))))

  private[admission] def transferStepScopeC(previous: Option[State], repository: String,
    dispositions: Vector[GoalPhaseStepDisposition.Recorded]): Consequence[Option[State]] =
    previous.fold(Consequence.success(Option.empty[State])) { before =>
      val after = dispositions.foldLeft(before) { (state, record) =>
        val transfer = record.transfer
        val evidence = _step_scope_deferral + record.directive.identity + "@" + record.directive.revision
        state.issues.filter { issue =>
          val transferredCheck = issue.source == "TEST" && issue.sourceIdentity.exists(id =>
            id.indexOf(':') >= 0 && transfer.deferred.contains(id.substring(id.indexOf(':') + 1)))
          issue.repository == repository && issue.step == transfer.scope.step && unresolved(issue) &&
            (transfer.open.isEmpty && transfer.accepted.isEmpty || transferredCheck)
        }.foldLeft(state)((result, issue) => _update(result, issue.copy(status = "DEFERRED"), evidence))
      }
      validateC(after).map(_ => Some(after))
    }

  private def _is_review(kind: String): Boolean = kind == "ReviewStep" || kind == "ReviewPhase"

  def reviewCoverage(request: W.Request): ReviewCoverage =
    reviewCoverageForIssuedIssues(request.issues.toVector.flatMap(_.issues)
      .filter(issue => _is_review(request.kind) && relevant(request, issue)))

  private[admission] def reviewCoverageForIssuedIssues(issues: Vector[Issue]): ReviewCoverage = new ReviewCoverage(issues)

  def reviewCoverageRefusal(request: W.Request, result: W.Result): Option[String] =
    Option.when(_is_review(request.kind) && result.outcome != "declined" && result.outcome != "blocked") {
      reviewCoverage(request).refusal(result.issueReport.toVector.flatMap(_.dispositions), result.findings.size)
    }.flatten.map(_.description)

  def assigned(request: W.Request): Vector[Issue] = request.issues.toVector.flatMap(_.issues)
    .filter(issue => relevant(request, issue) && unresolved(issue) &&
      (request.kind != "RepairStep" || request.stepIdentity.nonEmpty ||
        (request.checkFailure match {
          case None => request.review.toVector.flatMap(_.priorReviews).findLast(_.kind == "ReviewPhase").exists(prior =>
            prior.result.outcome == "repair" && issue.evidenceReference == prior.resultIdentity &&
              request.repairDirective.exists(_.findings.contains(issue.summary)))
          case Some(failure) =>
            request.review.toVector.flatMap(_.priorReviews).findLast(_.kind == "ReviewPhase").exists(prior =>
              prior.result.outcome == "repair" && issue.source == "REVIEW" &&
                issue.repository == request.selectedPlan.repository && issue.evidenceReference == prior.resultIdentity &&
                prior.result.findings.contains(issue.summary)) || _release_check_issue(request, issue, failure)
        })))

  private def _release_check_issue(request: W.Request, issue: Issue, failure: W.CheckFailureContext): Boolean = {
    val payload = failure.validation
    GoalPhaseNativeValidation.repairable(payload) && payload.receipts.zip(payload.selected).lastOption.exists { (receipt, check) =>
      val repository = check.dependency.flatMap(_ => payload.dependency)
        .map(_.admission.binding.dependency.repository).getOrElse(request.selectedPlan.repository)
      issue.source == "TEST" && issue.repository == repository && issue.step == payload.step &&
        issue.sourceIdentity.contains(check.wireKind + ":" + check.identity) &&
        !GoalPhaseNativeValidation.successful(Vector(receipt), Vector(check))
    }
  }

  def validateC(value: State): Consequence[Unit] = _check(value != null && value.issues != null &&
    value.issues.size <= 16384 && value.issues.forall(_issue) &&
    value.issues.map(_.identity).distinct.size == value.issues.size && value.history != null &&
    value.history.size <= 65536 && value.history.forall(t => _transition(t) &&
      value.issues.exists(_.identity == t.issueIdentity)) && value.movement != null &&
    value.movement.forall(_movement), "invalid issue state")
  def validateOptionC(value: Option[State]): Consequence[Unit] =
    if (value == null) _invalid("issue state option is null") else value.fold(Consequence.unit)(validateC)
  def validateReportC(value: Report): Consequence[Unit] = _check(value != null &&
    value.dispositions != null && value.dispositions.size <= 16384 && value.dispositions.forall(_disposition) &&
    value.dispositions.map(_.issueIdentity).distinct.size == value.dispositions.size &&
    value.deferredIssues != null && value.deferredIssues.forall(entries => entries != null && entries.nonEmpty &&
      entries.size <= value.dispositions.size && entries.forall(_deferral) &&
      entries.map(_.issueIdentity).distinct.size == entries.size), "invalid issue report")
  def validateReportOptionC(value: Option[Report]): Consequence[Unit] =
    if (value == null) _invalid("issue report option is null") else value.fold(Consequence.unit)(validateReportC)

  /** Project an already-returned Step review onto its original issue boundary.
    * The caller must retain the original review and use ordinary admission.
    */
  def correctRetainedReviewScopeC(request: W.Request, raw: W.Result, evidence: String): Consequence[Option[W.Result]] =
    if (request == null || raw == null) _invalid("missing retained review")
    else if (request.kind != "ReviewStep") Consequence.success(None)
    else for {
      _ <- _check(request.selectedPlan != null && request.stepIdentity != null && request.stepIdentity.exists(_text),
        "missing retained Step review boundary")
      _ <- validateOptionC(request.issues)
      _ <- validateReportOptionC(raw.issueReport)
      issues = request.issues.toVector.flatMap(_.issues)
      known = issues.map(issue => issue.identity -> issue).toMap
      applicable = issues.filter(relevant(request, _)).map(_.identity).toSet
      result <- raw.issueReport match {
        case Some(report) =>
          val (kept, extras) = report.dispositions.partition(entry => applicable(entry.issueIdentity))
          if (extras.isEmpty) Consequence.success(None)
          else for {
            _ <- _check(report.deferredIssues.isEmpty && request.completed != null &&
              request.completed.forall(_ != null) && request.selectedPlan.steps != null &&
              request.selectedPlan.steps.forall(_ != null), "retained review correction has an invalid completed Step boundary")
            completedsteps = request.completed.map(_.step).toSet intersect request.selectedPlan.steps.map(_.identity).toSet
            _ <- _check(extras.forall(entry => (entry.disposition == "RESOLVED" || entry.disposition == "NOT_REVIEWED") &&
              entry.findingOrdinal.isEmpty && known.get(entry.issueIdentity).exists(issue =>
                issue.repository == request.selectedPlan.repository && issue.source == "REVIEW" &&
                  issue.status == "RESOLVED" && !request.stepIdentity.contains(issue.step) && completedsteps(issue.step))),
              "retained review correction requires unattributed dispositions for already resolved earlier Step REVIEW issues")
            corrected = raw.copy(issueReport = Some(report.copy(dispositions = kept)))
            _ <- completedC(request, corrected, evidence)
          } yield Some(corrected)
        case None => Consequence.success(None)
      }
    } yield result

  /** Shared by native admission and the sole actual-completion traversal. */
  def completedC(request: W.Request, result: W.Result, evidence: String,
    adopted: Option[AdoptedDeferral] = None): Consequence[Option[State]] =
    _completed_c(request, result, evidence, adopted.toVector, false)

  private[admission] def completedAccumulatedC(request: W.Request, result: W.Result, evidence: String,
    adopted: Vector[AdoptedDeferral]): Consequence[Option[State]] =
    _completed_c(request, result, evidence, adopted, true)

  private def _completed_c(request: W.Request, result: W.Result, evidence: String,
    adopted: Vector[AdoptedDeferral], accumulated: Boolean): Consequence[Option[State]] = for {
    _ <- _check(request != null && result != null && request.selectedPlan != null &&
      request.stepIdentity != null && _text(evidence), "missing assigned issue boundary")
    _ <- validateOptionC(request.issues)
    _ <- validateReportOptionC(result.issueReport)
    current = request.issues.getOrElse(_empty)
    reports = result.issueReport.toVector.flatMap(_.dispositions)
    deferred = result.issueReport.toVector.flatMap(_.deferredIssues.toVector.flatten)
    _ <- _check(deferred.isEmpty || (request.kind == "ReviewPhase" && result.outcome == "accept"),
      "deferred issues require an accepting whole-Phase review")
    next <- if (Set("declined", "blocked")(result.outcome))
      W.admitProviderStopC(request, result).map(_ => current)
    else if (result.outcome == GoalPhasePartialWork.outcome)
      GoalPhasePartialWork.admitC(request, result).map(_ => current)
    else request.kind match {
      case "ImplementStep" | "TriageStep" => _check(result.issueReport.isEmpty,
        "initial implementation cannot supply an issue report").map(_ => current)
      case "RepairStep" => _repair_c(request, result, current, reports, evidence)
      case "ReviewStep" | "ReviewPhase" => _review_c(request, result, current, reports, evidence, deferred, adopted, accumulated)
      case _ => _invalid("unsupported assigned issue kind")
    }
    _ <- validateC(next)
  } yield if (request.issues.isEmpty && next.issues.isEmpty) None else Some(next)

  def admitC(request: W.Request, result: W.Result, adopted: Option[AdoptedDeferral] = None): Consequence[Unit] =
    completedC(request, result, "semantic-admission", adopted).map(_ => ())

  private[admission] def admitAccumulatedC(request: W.Request, result: W.Result,
    adopted: Vector[AdoptedDeferral]): Consequence[Unit] =
    completedAccumulatedC(request, result, "semantic-admission", adopted).map(_ => ())

  /** Eligibility only; this never settles an issue or supplies byte evidence. */
  private[admission] def coveredIssuesC(previous: Option[State], request: W.Request,
    result: W.Result, prior: GoalPhaseNativeReview.Prior): Consequence[Vector[Issue]] = for {
    _ <- validateOptionC(previous)
    _ <- _check(request != null && result != null && prior != null && request.selectedPlan != null &&
      request.kind == "RepairStep" && request.stepIdentity != null && request.stepIdentity.nonEmpty &&
      prior.kind == "ReviewStep" && prior.step == request.stepIdentity && prior.result != null &&
      prior.result.outcome == "repair" && prior.result.findings != null && prior.result.findings.nonEmpty &&
      result.outcome == "completed", "covered issue source is not its actual prior review and completed repair")
    _ <- validateReportOptionC(result.issueReport)
    current = previous.toVector.flatMap(_.issues).filter(issue => relevant(request, issue) && unresolved(issue))
    entries = result.issueReport.toVector.flatMap(_.dispositions)
    _ <- _check(current.nonEmpty && current.size == prior.result.findings.size &&
      current.forall(issue => issue.source == "REVIEW" && issue.evidenceReference == prior.resultIdentity &&
        issue.latestDisposition.contains("FIXED")) &&
      current.map(_.summary).groupMapReduce(identity)(_ => 1)(_ + _) ==
        prior.result.findings.groupMapReduce(identity)(_ => 1)(_ + _) &&
      entries.map(_.issueIdentity).toSet == current.map(_.identity).toSet &&
      entries.forall(entry => entry.disposition == "FIXED" && entry.findingOrdinal.isEmpty),
      "covered completion must account for exactly the original unresolved REVIEW findings and actual FIXED dispositions")
    ordered = prior.result.findings.foldLeft((Vector.empty[Issue], current)) { case ((saved, remaining), finding) =>
      val issue = remaining.find(_.summary == finding).get
      (saved :+ issue, remaining.filterNot(_.identity == issue.identity))
    }._1
  } yield ordered

  /** Called only by the native completion owner after actual byte proof. No
    * reviewer report or reviewer disposition is synthesized. */
  private[admission] def completeCoveredC(previous: Option[State], request: W.Request,
    result: W.Result, prior: GoalPhaseNativeReview.Prior, evidence: String): Consequence[Option[State]] = for {
    _ <- _check(_text(evidence), "covered completion reference is absent")
    selected <- coveredIssuesC(previous, request, result, prior)
    state = previous.get
    resolved = selected.foldLeft(state)((saved, issue) => _update(saved,
      issue.copy(status = "RESOLVED", evidenceReference = evidence), evidence))
    next = _movement_at(resolved, state.history.size, request.selectedPlan.repository,
      request.stepIdentity, evidence, _correspondence(resolved, request.selectedPlan.repository, request.stepIdentity))
    _ <- validateC(next)
  } yield Some(next)

  private def _repair_c(request: W.Request, result: W.Result, state: State,
    entries: Vector[Disposition], evidence: String): Consequence[State] = for {
    _ <- _check(entries.forall(e => _repair(e.disposition) && e.findingOrdinal.isEmpty),
      "repair requires repair dispositions without finding ordinals")
    issued = assigned(request).map(_.identity).toSet
    _ <- _check(entries.map(_.issueIdentity).toSet == issued,
      "repair must account exactly once for every issued unresolved issue")
    _ <- _check(!entries.exists(_.disposition == "BLOCKED") || result.outcome == "decision-needed",
      "BLOCKED requires decision-needed")
    next = entries.foldLeft(state) { (prior, entry) =>
      val issue = prior.issues.find(_.identity == entry.issueIdentity).get
      _update(prior, issue.copy(status = if (entry.disposition == "DECLINED") "DECLINED" else issue.status,
        latestDisposition = Some(entry.disposition)), evidence)
    }
  } yield _movement_at(next, state.history.size, request.selectedPlan.repository,
    request.stepIdentity, evidence, _correspondence(next, request.selectedPlan.repository, request.stepIdentity))

  private def _review_c(request: W.Request, result: W.Result, state: State,
    entries: Vector[Disposition], evidence: String, deferred: Vector[Deferral],
    adopted: Vector[AdoptedDeferral], accumulated: Boolean): Consequence[State] = for {
    _ <- _check(result.findings != null && result.findings.forall(_text), "review requires actual findings")
    coverage = reviewCoverage(request)
    _ <- coverage.refusal(entries, result.findings.size).fold(Consequence.unit)(failure => _invalid(failure.description))
    recurring = entries.filter(_.disposition == "RECURRING")
    carried <- _deferred_issues_c(request, result, state, coverage.issues, entries, deferred, adopted, accumulated)
    covered = entries.foldLeft(state) { (prior, entry) =>
      val issue = prior.issues.find(_.identity == entry.issueIdentity).get
      val updated = entry.disposition match {
        case "RESOLVED" => issue.copy(status = "RESOLVED", evidenceReference = evidence,
          latestDisposition = Some(entry.disposition))
        case "RECURRING" => _recurring_review_issue(issue, result.findings(entry.findingOrdinal.get - 1), evidence)
        case _ => issue.copy(latestDisposition = Some(entry.disposition))
      }
      _update(prior, updated, evidence)
    }
    claimed = recurring.flatMap(_.findingOrdinal).toSet
    next = result.findings.zipWithIndex.filterNot((_, n) => claimed(n + 1)).foldLeft(covered) {
      case (prior, (finding, _)) => _new(prior, request.selectedPlan.repository,
        request.stepIdentity.getOrElse("phase:" + request.selectedPlan.phase), "REVIEW", None, finding, evidence)
    }
    _ <- _check(result.outcome != "accept" ||
      !next.issues.exists(i => relevant(request, i) && unresolved(i) && !carried(i.identity)),
      "review accept cannot leave relevant unresolved issues")
    correspondence = !next.issues.exists(i => relevant(request, i) && i.source == "REVIEW" && i.sourceIdentity.isEmpty)
  } yield _movement_at(next, state.history.size, request.selectedPlan.repository,
    if (request.kind == "ReviewPhase") None else request.stepIdentity, evidence, correspondence)

  private def _recurring_review_issue(issue: Issue, finding: String, evidence: String): Issue =
    issue.copy(status = if (issue.status == "RESOLVED") "REOPENED" else issue.status,
      summary = finding, evidenceReference = evidence, latestDisposition = Some("RECURRING"))

  private def _deferred_issues_c(request: W.Request, result: W.Result, state: State, known: Vector[Issue],
    dispositions: Vector[Disposition], entries: Vector[Deferral],
    adopted: Vector[AdoptedDeferral], accumulated: Boolean): Consequence[Set[String]] =
    if (accumulated) _accumulated_deferrals_c(request, result, state, known, dispositions, entries, adopted)
    else _single_deferral_c(request, result, known, dispositions, entries, adopted.headOption)

  private def _single_deferral_c(request: W.Request, result: W.Result, known: Vector[Issue],
    dispositions: Vector[Disposition], entries: Vector[Deferral],
    adopted: Option[AdoptedDeferral]): Consequence[Set[String]] =
    if (entries.isEmpty) Consequence.success(Set.empty[String])
    else for {
      proof <- adopted.map(Consequence.success).getOrElse(_invalid("no actual adopted Phase deferral for these issues"))
      _ <- _check(request.kind == "ReviewPhase" && request.stepIdentity.isEmpty &&
        request.instanceIdentity == proof.review.instanceIdentity && request.selectedPlan == proof.successor.plan &&
        request.generation == proof.successor.generation && request.originalBase == proof.successor.base &&
        request.completed == proof.successor.completed && request.candidate == proof.successor.candidate &&
        request.checksReceipt == proof.successor.checksReceipt && request.review.exists(_.priorReviews.exists(prior =>
          prior.kind == "ReviewPhase" && prior.step.isEmpty && prior.generation == proof.review.generation &&
          prior.resultIdentity == proof.reference.identity && prior.resultRevision == proof.reference.revision &&
          proof.review.candidate.contains(prior.candidate) && proof.review.checksReceipt.contains(prior.checksReceipt) &&
          prior.result == proof.result)),
        "deferred issues cross the adopted Plan, reviewed candidate or exact prior review")
      observed = result.acceptance.toVector.flatMap(_.conditions).map(o => o.identity -> o.status).toMap
      // The current WorkOrder displays only the latest Phase review. Earlier
      // proofs come from their already authenticated native adoption history.
      applicable = Iterator.iterate(Option(proof))(_.flatMap(_.previous)).takeWhile(_.nonEmpty).flatten
        .filter(_.review.instanceIdentity == request.instanceIdentity).toVector
      optional = request.selectedPlan.effectiveAcceptance.toVector.flatMap(_.conditions)
        .filter(condition => condition.scope == "phase" && !condition.required).map(condition => condition.identity -> condition).toMap
      _ <- _check(entries.forall(entry =>
        dispositions.exists(d => d.issueIdentity == entry.issueIdentity && d.disposition == "NOT_REVIEWED") &&
          known.exists(issue => issue.identity == entry.issueIdentity && applicable.exists(prior =>
            prior.issues.exists(saved => saved == issue || (issue.latestDisposition.contains("NOT_REVIEWED") &&
              saved.copy(latestDisposition = issue.latestDisposition) == issue)) &&
            entry.conditionIdentities.forall(id => prior.conditions(id) && optional.get(id).exists(condition =>
              prior.successor.plan.effectiveAcceptance.exists(_.conditions.contains(condition)))))) &&
          entry.conditionIdentities.forall(id => observed.get(id).exists(_unverified))),
        "deferred issue must be the original open finding and fully attributed to adopted Phase conditions")
    } yield entries.map(_.issueIdentity).toSet

  // Proofs enter this path only through native reconstruction of the exact Human adoption.
  private def _accumulated_deferrals_c(request: W.Request, result: W.Result, state: State,
    known: Vector[Issue], dispositions: Vector[Disposition], entries: Vector[Deferral],
    proofs: Vector[AdoptedDeferral]): Consequence[Set[String]] = {
    if (entries.isEmpty) Consequence.success(Set.empty[String])
    else {
      val observed = result.acceptance.toVector.flatMap(_.conditions).map(o => o.identity -> o.status).toMap
      def eligible(entry: Deferral, proof: AdoptedDeferral): Boolean = {
        val oldConditions = proof.successor.plan.acceptance.toVector.flatMap(_.conditions)
        val currentConditions = request.selectedPlan.acceptance.toVector.flatMap(_.conditions)
        val oldEffective = proof.successor.plan.effectiveAcceptance.toVector.flatMap(_.conditions)
        val currentEffective = request.selectedPlan.effectiveAcceptance.toVector.flatMap(_.conditions)
        val issueMatches = proof.issues.exists { original =>
          known.exists { current =>
            current.copy(latestDisposition = original.latestDisposition) == original &&
              (current.latestDisposition == original.latestDisposition || current.latestDisposition.contains("NOT_REVIEWED")) &&
              state.history.startsWith(proof.history) &&
              !state.history.drop(proof.history.size).exists(_.issueIdentity == original.identity) &&
              current.identity == entry.issueIdentity
          }
        }
        request.kind == "ReviewPhase" && request.stepIdentity.isEmpty &&
          request.instanceIdentity == proof.review.instanceIdentity &&
          request.generation >= proof.successor.generation && request.generation > proof.review.generation &&
          request.candidate.nonEmpty &&
          request.checksReceipt.exists(_text) &&
          request.selectedPlan.identity == proof.successor.plan.identity &&
          request.selectedPlan.phase == proof.successor.plan.phase &&
          request.selectedPlan.repository == proof.successor.plan.repository &&
          request.originalBase == proof.successor.base && request.completed == proof.successor.completed &&
          issueMatches && entry.conditionIdentities.forall { id =>
            proof.conditions(id) && observed.get(id).exists(_unverified) &&
              oldConditions.find(_.identity == id).exists(c => !c.required && currentConditions.contains(c)) &&
              oldEffective.find(_.identity == id).exists(c => !c.required && currentEffective.contains(c))
          }
      }
      _check(entries.forall(entry =>
        dispositions.exists(d => d.issueIdentity == entry.issueIdentity && d.disposition == "NOT_REVIEWED") &&
          proofs.exists(eligible(entry, _))),
        "deferred issue lacks its unchanged original finding and adopted optional condition lineage")
        .map(_ => entries.map(_.issueIdentity).toSet)
    }
  }

  /** Called once per completed native validation boundary, after its typed owner admits it. */
  def validationC(instance: String, repository: String, previous: Option[State],
    payload: GoalPhaseNativeValidation.Payload, evidence: String): Consequence[Option[State]] = for {
    _ <- validateOptionC(previous)
    _ <- _check(_text(instance) && _text(repository) && _text(evidence) &&
      payload != null && _text(payload.step) && payload.selected != null &&
      payload.selected.forall(c => c != null && c.kind != null && _text(c.identity)) &&
      payload.receipts != null && payload.receipts.forall(r => r != null && r.sbt != null && r.exitCode != null) &&
      payload.outcome != null, "missing actual selected validation boundary")
    state = previous.getOrElse(_empty)
    // The common typed classifier alone establishes the actual negative receipt.
    failed = GoalPhaseNativeValidation.repairable(payload)
    known = payload.outcome.exists(Set("passed", "failed", "repair-required", "repair-limit-reached"))
    next = if (!known) state else payload.receipts.zip(payload.selected).zipWithIndex.foldLeft(state) {
      case (prior, ((receipt, check), index)) =>
        val actualrepository = check.dependency.flatMap(_ =>
          GoalPhaseDependencySourceRevision.binding(payload.dependency, payload.dependencySource))
          .map(_.dependency.repository).getOrElse(repository)
        val source = check.wireKind + ":" + check.identity
        val existing = prior.issues.find(i => i.repository == actualrepository && i.step == payload.step &&
          i.source == "TEST" && i.sourceIdentity.contains(source))
        if (GoalPhaseNativeValidation.successful(Vector(receipt), Vector(check))) existing.fold(prior)(issue =>
          _update(prior, issue.copy(status = "RESOLVED", evidenceReference = evidence), evidence))
        else if (failed && index == payload.receipts.size - 1) {
          val diagnostics = receipt.stderr.codePoints().limit(2048).toArray.map(cp => new String(Character.toChars(cp))).mkString
          val summary = "Selected check " + check.identity + " (" + check.wireKind + ") failed with exit " + receipt.exitCode.get +
            (if (diagnostics.trim.isEmpty) "" else ": " + diagnostics)
          existing.fold(_new(prior, actualrepository, payload.step, "TEST", Some(source), summary, evidence))(issue =>
            _update(prior, issue.copy(status = if (!unresolved(issue)) "REOPENED" else issue.status,
              summary = summary, evidenceReference = evidence), evidence))
        } else prior
    }
    measured = _movement_at(next, state.history.size, repository, Some(payload.step), evidence,
      _correspondence(next, repository, Some(payload.step)))
    _ <- validateC(measured)
  } yield if (previous.isEmpty && measured.issues.isEmpty) None else Some(measured)

  private[admission] def deferFixCheckC(previous: Option[State], repository: String, step: String, check: String,
    original: String, evidence: String): Consequence[State] = for {
    state <- previous.map(Consequence.success).getOrElse(_invalid("Step FixCheck failure has no retained issue state"))
    matching = state.issues.filter(issue => issue.repository == repository && issue.step == step &&
      unresolved(issue) && issue.source == "TEST" && issue.sourceIdentity.contains("fix-check:" + check) &&
      issue.evidenceReference == original)
    _ <- _check(matching.size == 1 && _text(evidence), "Step FixCheck exclusion has no exact retained failed check issue")
    updated = _update(state, matching.head.copy(status = "DEFERRED"), evidence)
    measured = _movement_at(updated, state.history.size, repository, Some(step), evidence,
      _correspondence(updated, repository, Some(step)))
    _ <- validateC(measured)
  } yield measured

  /** A Human deferral is retained as an issue so that every later review receives it. */
  private[admission] def deferReviewTestsC(previous: Option[State], repository: String, step: String,
    checks: Vector[(GoalPhaseNativeValidation.Check, Vector[String])], rationale: String,
    evidence: String): Consequence[State] = {
    val state = previous.getOrElse(State(Vector.empty, Vector.empty, None))
    val next = checks.foldLeft(state) { case (prior, (check, suites)) =>
      val source = check.wireKind + ":" + check.identity
      val existing = prior.issues.find(i => i.repository == repository && i.step == step &&
        i.source == "TEST" && i.sourceIdentity.contains(source))
      val summary = "Human direction deferred selected check " + check.identity + " (" + check.wireKind +
        ") without an accepted result. Its tests are not run evidence and need no new request in this Step: " +
        suites.mkString(", ") + ". Rationale: " + _bounded(rationale) +
        existing.fold("")(issue => " Earlier record: " + _bounded(issue.summary))
      val opened = if (existing.nonEmpty) prior
        else _new(prior, repository, step, "TEST", Some(source), summary, evidence)
      val issue = existing.getOrElse(opened.issues.last)
      _update(opened, issue.copy(status = "DEFERRED", summary = summary, evidenceReference = evidence), evidence)
    }
    val measured = _movement_at(next, state.history.size, repository, Some(step), evidence,
      _correspondence(next, repository, Some(step)))
    validateC(measured).map(_ => measured)
  }
  private def _bounded(text: String): String =
    text.codePoints().limit(2048).toArray.map(cp => new String(Character.toChars(cp))).mkString

  private def _new(state: State, repository: String, step: String, source: String,
    sourceIdentity: Option[String], summary: String, evidence: String): State = {
    val next = state.issues.foldLeft(0L)((n, i) => math.max(n, i.identity.stripPrefix("issue-").toLongOption.getOrElse(0L))) + 1
    val issue = Issue("issue-" + next, repository, step, source, sourceIdentity, summary, evidence, "OPEN", None)
    state.copy(issues = state.issues :+ issue,
      history = state.history :+ Transition(issue.identity, None, issue.status, evidence))
  }
  private def _update(state: State, issue: Issue, evidence: String): State = {
    val previous = state.issues.find(_.identity == issue.identity).get
    state.copy(issues = state.issues.map(i => if (i.identity == issue.identity) issue else i),
      history = if (previous.status == issue.status) state.history else
        state.history :+ Transition(issue.identity, Some(previous.status), issue.status, evidence))
  }
  private def _movement_at(state: State, from: Int, repository: String, step: Option[String],
    evidence: String, correspondence: Boolean): State = {
    val transitions = state.history.drop(from)
    state.copy(movement = Some(Movement(evidence,
      state.issues.count(i => i.repository == repository && step.forall(_ == i.step) && unresolved(i)),
      transitions.count(_.status == "RESOLVED"), transitions.count(_.previousStatus.isEmpty),
      transitions.count(_.status == "REOPENED"), correspondence)))
  }
  private def _correspondence(state: State, repository: String, step: Option[String]): Boolean =
    !state.issues.exists(i => i.repository == repository && step.forall(_ == i.step) &&
      i.source == "REVIEW" && i.sourceIdentity.isEmpty)

  private def _strict[A](decoder: Decoder[A], options: Vector[String])(valid: A => Boolean): Decoder[A] =
    Decoder.instance { cursor =>
      if (options.exists(key => cursor.downField(key).focus.exists(_.isNull)))
        Left(DecodingFailure("Issue optional values must be absent or nonnull", cursor.history))
      else decoder.tryDecode(cursor).flatMap(value => if (valid(value)) Right(value)
        else Left(DecodingFailure("Invalid bounded issue value", cursor.history)))
    }
  private def _issue(i: Issue): Boolean = i != null && Vector(i.identity, i.repository, i.step, i.evidenceReference)
    .forall(_text) && i.identity.matches("issue-[1-9][0-9]{0,4}") &&
    i.identity.stripPrefix("issue-").toInt <= 16384 && Set("TEST", "REVIEW")(i.source) && _statuses(i.status) &&
    i.sourceIdentity != null && i.sourceIdentity.forall(_text) && _text(i.summary) &&
    i.latestDisposition != null && i.latestDisposition.forall(d => _repair(d) || _review(d))
  private def _transition(t: Transition): Boolean = t != null && _text(t.issueIdentity) &&
    t.previousStatus != null && t.previousStatus.forall(_statuses) && _statuses(t.status) && _text(t.evidenceReference)
  private def _movement(m: Movement): Boolean = m != null && _text(m.evidenceReference) &&
    Vector(m.openIssues, m.resolvedIssues, m.newIssues, m.reopenedIssues).forall(n => n >= 0 && n <= 16384)
  private def _disposition(d: Disposition): Boolean = d != null && _text(d.issueIdentity) &&
    (_repair(d.disposition) || _review(d.disposition)) && _text(d.rationale) &&
    d.findingOrdinal != null && d.findingOrdinal.forall(_ > 0)
  private def _deferral(d: Deferral): Boolean = d != null && _text(d.issueIdentity) &&
    d.conditionIdentities != null && d.conditionIdentities.nonEmpty && d.conditionIdentities.forall(_text) &&
    d.conditionIdentities.distinct == d.conditionIdentities
  private def _unverified(status: String): Boolean = status == "unsatisfied" || status == "not-evaluated"
  private def _text(value: String): Boolean = value != null && value.trim.nonEmpty &&
    !value.contains('\u0000') && UTF_8.newEncoder().canEncode(value)
  private def _check(value: Boolean, reason: String): Consequence[Unit] =
    if (value) Consequence.unit else _invalid(reason)
  private def _invalid[A](reason: String): Consequence[A] = Consequence.stateConflict("GoalPhase Fix issues: " + reason)

  private def _map[A, B](values: Vector[A])(f: A => B): Vector[B] =
    if (values == null) null else values.map(v => if (v == null) null.asInstanceOf[B] else f(v))
  private def _option[A, B](value: Option[A])(f: A => B): Option[B] =
    if (value == null) null else value.map(v => if (v == null) null.asInstanceOf[B] else f(v))
  def publicState(value: Option[State]): Option[V.GoalPhaseIssueState] = _option(value)(s =>
    V.GoalPhaseIssueState(_map(s.issues)(i => V.GoalPhaseTrackedIssue(i.identity, i.repository, i.step, i.source,
      i.sourceIdentity, i.summary, i.evidenceReference, i.status, i.latestDisposition)),
      _map(s.history)(t => V.GoalPhaseIssueTransition(t.issueIdentity, t.previousStatus, t.status, t.evidenceReference)),
      _option(s.movement)(m => V.GoalPhaseIssueMovement(m.evidenceReference, m.openIssues, m.resolvedIssues,
        m.newIssues, m.reopenedIssues, m.correspondenceKnown))))
  def internalStateC(value: Option[V.GoalPhaseIssueState]): Consequence[Option[State]] = {
    val mapped = _option(value)(s => State(_map(s.issues)(i => Issue(i.identity, i.repository, i.step, i.source,
      i.sourceIdentity, i.summary, i.evidenceReference, i.status, i.latestDisposition)),
      _map(s.history)(t => Transition(t.issueIdentity, t.previousStatus, t.status, t.evidenceReference)),
      _option(s.movement)(m => Movement(m.evidenceReference, m.openIssues, m.resolvedIssues,
        m.newIssues, m.reopenedIssues, m.correspondenceKnown))))
    validateOptionC(mapped).map(_ => mapped)
  }
  def publicReport(value: Option[Report]): Option[V.GoalPhaseIssueReport] = _option(value)(r =>
    V.GoalPhaseIssueReport(_map(r.dispositions)(d => V.GoalPhaseIssueDisposition(
      d.issueIdentity, d.disposition, d.rationale, d.findingOrdinal)),
      _map(r.deferredIssues.toVector.flatten)(d => V.GoalPhaseIssueDeferral(d.issueIdentity, d.conditionIdentities))))
  def internalReportC(value: Option[V.GoalPhaseIssueReport]): Consequence[Option[Report]] = {
    val mapped = _option(value)(r => Report(_map(r.dispositions)(d => Disposition(
      d.issueIdentity, d.disposition, d.rationale, d.findingOrdinal)),
      if (r.deferredIssues == null) null else Option.when(r.deferredIssues.nonEmpty)(
        _map(r.deferredIssues)(d => Deferral(d.issueIdentity, d.conditionIdentities)))))
    validateReportOptionC(mapped).map(_ => mapped)
  }
  def publicStateC(value: Option[State]): Consequence[Option[V.GoalPhaseIssueState]] =
    validateOptionC(value).map(_ => publicState(value))
  def publicReportC(value: Option[Report]): Consequence[Option[V.GoalPhaseIssueReport]] =
    validateReportOptionC(value).map(_ => publicReport(value))
}
