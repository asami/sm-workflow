package org.simplemodeling.textus.smworkflow.admission

import io.circe.Json
import io.circe.syntax.*
import java.nio.file.{Files, Path}
import org.goldenport.Consequence
import org.goldenport.cncf.workflow.{ContextReference, WorkflowInstanceRecordJsonV1}
import org.scalatest.GivenWhenThen
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import GoalPhaseObligationReconstruction as G
import GoalPhaseOrderedProgression as O
import SplitPhaseExplicitPartitionFixture.take
import WorkflowObligationReconstruction as R

/** Collection from Phase documents, Git facts and retained Session facts. One
  * case damages a real saved record; the others use typed facts directly.
  * @since   Dec. 24, 2026
  * @version Dec. 24, 2026
  */
@org.goldenport.cncf.validation.annotation.ValidationSpecification(
  declaration = classOf[org.simplemodeling.textus.smworkflow.testing.AdmissionTestDeclaration])
final class GoalPhaseObligationReconstructionSpec extends AnyWordSpec with Matchers with GivenWhenThen {
  private def _oid(value: Char): String = value.toString * 40
  private val _base = O.Snapshot(_oid('a'), _oid('b'))
  private val _first = O.Commit(_oid('d'), _base.head, _oid('c'))
  private val _plan = O.Plan("obligation-plan", "1", "phase-7", "repository",
    Vector(O.Step("P7-01", "Keep the first boundary", Vector("src/first.scala"), Vector.empty, Vector("compile")),
      O.Step("P7-02", "Build the second boundary", Vector("src/second.scala"), Vector("P7-01"), Vector("compile"))),
    Vector("compile"), repairLimit = 2)
  private val _phase = "# Phase 7: Example\n\n### P7-01 — First\n\nText.\n\n### P7-02 — Second\n"
  private def _checklist(first: String, second: String): String =
    s"# Phase 7 acceptance checklist\n\n## P7-01 — First\n\n- [$first] The first result is kept.\n\n" +
      s"## P7-02 — Second\n\n- [$second] The second result is kept.\n- [ ] P7-02-named: The named result is kept.\n"
  private def _documents(checklist: String, phase: String = _phase): G.Documents =
    G.Documents("docs/phase/phase-7.md", "docs/phase/phase-7-checklist.md", phase, checklist)
  private def _selected(plan: O.Plan): String = "# Phase 7: Example\n\n```sm-workflow-plan\n" + Json.obj(
    "schemaVersion" -> Json.fromString("sm-workflow.phase-plan.v1"), "plan" -> plan.asJson,
    "bindings" -> Json.fromValues(plan.steps.map(step => Json.obj("step" -> Json.fromString(step.identity),
      "items" -> Json.arr(Json.fromString(step.identity + "-item")))))).noSpaces + "\n```\n"
  private def _selected_checklist(plan: O.Plan): String = "# Phase 7 acceptance checklist\n\n" +
    plan.steps.map(step => "- [ ] " + step.identity + "-item: Keep the result.\n").mkString
  private def _progress(commit: O.Commit): String = "\n```sm-workflow-progress\n" +
    GoalPhaseDocumentProgress.Projection("phase-7", Vector(GoalPhaseDocumentProgress.Step("P7-01",
      Vector("P7-01-AC-01"), commit, "first-review"))).asJson.noSpaces + "\n```\n"

  private val _second = O.Commit(_oid('8'), _first.identity, _oid('9'))
  private def _started(policy: Option[String] = None, plan: O.Plan = _plan): O.State = take(O.startC(plan, _base, policy))
  private def _key(state: O.State): O.WorkKey = state.next.asInstanceOf[O.Semantic].key
  /** The current Step has a captured candidate and waits for its checks. */
  private def _validating(state: O.State, tree: String): O.State = {
    val ready = take(state.acceptC(O.SemanticCompleted(_key(state), "Assigned work completed")))
    take(ready.acceptC(O.CandidateObserved(O.Snapshot(state.tipSnapshot.head, tree))))
  }
  private def _reviewing(state: O.State, tree: String): O.State = {
    val observed = _validating(state, tree)
    take(observed.acceptC(O.ChecksObserved(observed.candidate.get, Vector("compile"), "check-" + state.cursor, true)))
  }
  private def _reviewed(state: O.State, outcome: O.ReviewOutcome, phaserepair: Boolean = false): O.State =
    take(state.acceptC(O.ReviewAdmitted(_key(state), state.candidate.get, state.checksReceipt.get, "review-" + state.cursor, outcome,
      Option.when(outcome == O.ReviewOutcome.Repair)(O.RepairDirective("Correct the finding", Vector("The review found a defect"))),
      allowPhaseRepair = phaserepair)))
  /** Every Step is closed, and an accepted whole-Phase repair waits for its commit. */
  private def _releasing(tree: String): O.State = {
    val complete = _close(_closed(), _second)
    val observed = take(complete.acceptC(O.CandidateObserved(complete.tipSnapshot)))
    val checked = take(observed.acceptC(O.ChecksObserved(complete.tipSnapshot, Vector("compile"), "phase-check", true)))
    _closing(_reviewed(checked, O.ReviewOutcome.Repair, phaserepair = true), tree)
  }
  private def _closing(state: O.State, tree: String): O.State = _reviewed(_reviewing(state, tree), O.ReviewOutcome.Accept)
  private def _close(state: O.State, commit: O.Commit): O.State = {
    val accepted = _closing(state, commit.tree)
    val pending = take(accepted.acceptC(O.ClosureIntentSaved(accepted.candidate.get, "intent-" + state.cursor)))
    take(pending.acceptC(O.StepCommitObserved("intent-" + state.cursor, commit)))
  }
  private def _closed(policy: Option[String] = None): O.State = _close(_started(policy), _first)
  private val _later = Vector(ContextReference("example-session", "10"))
  private def _retained(state: O.State, later: Vector[ContextReference] = Vector.empty): G.Retained =
    G.Retained("example-session", state, GoalPhaseNativeHistory.Frontier(ContextReference("example-session", "9"), later))
  private def _repository(head: String = _first.identity, commits: Vector[O.Commit] = Vector(_first),
    unreadable: Set[String] = Set.empty, dirty: Vector[String] = Vector.empty): G.Repository =
    G.Repository(head, commits.map(value => value.identity -> value).toMap, unreadable, dirty)
  private def _assess(documents: G.Documents, repository: Option[G.Repository] = None,
    retained: Option[G.Retained] = None): R.Assessment = G.assess(documents, take(G.outlineC(documents)), repository, retained)

  private def _write_documents(root: Path, plan: O.Plan): Unit = {
    val directory = Files.createDirectories(root.resolve("repository/docs/phase"))
    val selected = _selected(plan).replace("Phase 7", "Phase 2")
    Files.writeString(directory.resolve("phase-2.md"), selected)
    Files.writeString(directory.resolve("phase-2-checklist.md"), _selected_checklist(plan).replace("Phase 7", "Phase 2"))
    ()
  }
  /** Replaces one saved record and returns its previous content. */
  private def _replace_record(root: Path, value: String, column: String = "mechanicalPayload",
    selection: String = "id LIKE '%ordered-step-closure%committed@1'"): String = {
    val connection = java.sql.DriverManager.getConnection("jdbc:sqlite:" + root.resolve("operation.sqlite"))
    try {
      val statement = connection.createStatement()
      try {
        val rows = statement.executeQuery("SELECT " + column + " FROM continuations WHERE " + selection)
        val before = try { rows.next() shouldBe true; rows.getString(1) } finally rows.close()
        val update = connection.prepareStatement("UPDATE continuations SET " + column + " = ? WHERE " + selection)
        try { update.setString(1, value); update.executeUpdate() shouldBe 1 } finally update.close()
        before
      } finally statement.close()
    } finally connection.close()
  }

  /** Every Step is reviewed, so the retained facts contain an actual review. */
  private trait ReviewedSession extends GoalPhaseStepReviewRequestFixture {
    override protected def recoveryStrategyFixture: Boolean = true
    override protected def _recovery_plan: O.Plan = {
      val selected = super._recovery_plan
      selected.copy(steps = selected.steps.take(2).map(_.copy(actionPolicy = None)))
    }
  }

  "GoalPhase obligation reconstruction" should {
    "assess from the last verifiable revision when a later saved record is damaged" in new ReviewedSession {
      Given("P37-01-AC-01: a real Session whose first Step is committed and whose commit record is then damaged")
      val root = new_review_root("damaged-record")
      var session = ""
      var issued = ""
      var before = ""
      review_episode(root, initialize = true) { episode =>
        session = episode.start()
        episode.complete(episode.advance(session), "First accepted boundary\n", "first-implementation")
        val review = episode.advance(session)
        episode.authorizeReviewed(review, episode.review(review, "accept", "first-review"), "first-authority")
        val second = episode.advance(session)
        second.work.flatMap(_.stepIdentity) shouldBe Some("step-2")
        issued = second.issuedWorkContext.get.continuationId
        before = take(WorkflowInstanceRecordJsonV1.encodeC(episode.current(session)))
      }
      _write_documents(root, _recovery_plan)
      val executions = review_executions(root)
      val original = _replace_record(root, "damaged fixture record")
      review_episode(root) { episode =>
        val observed = episode.observation()
        When("ordinary Advance cannot read the saved commit result")
        val refused = episode.native.call("advanceGoalPhase", NativeWorkflowOperationInputFixture.advance(session))
        Then("the original refusal carries what later Git facts prove and what remains")
        val messages = refused match {
          case Consequence.Failure(conclusion) => conclusion.causes.map(_.displayMessage)
          case _ => fail("A damaged record must not advance")
        }
        val assessment = messages.find(_.contains("Session reconstruction assessment")).getOrElse(fail(messages.mkString("; ")))
        messages.size should be > 1
        assessment should include ("Earliest unmet obligation: step-2-item")
        assessment should include ("step-1-item=Satisfied (ProvenButUnrecorded)")
        assessment should include (R.commitPrefix + observed.head)
        assessment should include ("later records kept without verification")
        assessment should include ("Unadopted document edits: docs/phase/phase-2")
        And("neither the Session, the damaged record, Git nor a check changes")
        take(WorkflowInstanceRecordJsonV1.encodeC(episode.current(session))) shouldBe before
        episode.observation() shouldBe observed
        review_executions(root) shouldBe executions
      }
      _replace_record(root, original) shouldBe "damaged fixture record"
      review_episode(root) { episode =>
        When("the record is readable again")
        val resumed = episode.advance(session)
        Then("the same issued work continues without a rollback or a new revision")
        resumed.issuedWorkContext.get.continuationId shouldBe issued
        take(WorkflowInstanceRecordJsonV1.encodeC(episode.current(session))) shouldBe before
      }
    }

    "refuse a verified revision that belongs to another Session" in {
      Given("P37-01-AC-01: saved histories of two unrelated Sessions")
      val definition = take(GoalPhaseRuntimeCatalog.loadC()).definition
      import org.goldenport.cncf.workflow.WorkflowInstancePersistence.*
      def _record_(identity: String): InstanceRecord = {
        val initial = take(InstanceRecord(InstanceIdentity(identity), definition, InstanceRevision(0), Lifecycle.NotStarted,
          None, CorrelationReference(identity), CausationReference("start"), None, None, None, Vector.empty).validateC)
        take(initial.appendC(initial.revision, GoalPhaseNativeRun.history(initial, "phase.Implementation", "first")))
      }
      val source = _record_("selected-session")
      val current = take(source.appendC(source.revision, GoalPhaseNativeRun.history(source, "phase.InspectCandidate", "second")))
      When("the frontier is taken from the same Session and from the other one")
      val frontier = take(GoalPhaseNativeHistory.frontierC(current, source))
      val crossed = GoalPhaseNativeHistory.frontierC(current, _record_("other-session"))
      Then("only the same Session gives a frontier, and it lists the later entry without judging it")
      frontier.verified shouldBe ContextReference("selected-session", source.revision.value.toString)
      frontier.later shouldBe Vector(ContextReference("selected-session", current.revision.value.toString))
      crossed.isSuccess shouldBe false
    }

    "derive remaining obligations from only the Phase and its checklist" in {
      Given("P37-01-AC-02: a prose Phase and checklist without Git or Session facts")
      val documents = _documents(_checklist("x", " "))
      When("the pair is assessed")
      val outline = take(G.outlineC(documents))
      val assessment = _assess(documents)
      Then("written order gives the dependencies and every item keeps a stable identity")
      outline.steps shouldBe Vector("P7-01" -> Vector.empty, "P7-02" -> Vector("P7-01"))
      outline.items.map(_.identity) shouldBe Vector("P7-01-AC-01", "P7-02-AC-01", "P7-02-named")
      assessment.items.map(_.status).distinct shouldBe Vector(R.Status.Outstanding)
      assessment.earliest.map(_.obligation.identity) shouldBe Some("P7-01-AC-01")
      assessment.items.head.findings.map(_.reason) should contain (R.Reason.RecordedWithoutProof)

      When("the selected Plan block supplies the dependencies")
      val selected = take(G.outlineC(_documents(_selected_checklist(_plan), _selected(_plan))))
      Then("the Plan is used instead of the written order")
      selected.steps shouldBe _plan.steps.map(step => step.identity -> step.dependencies)
      selected.items.map(_.identity) shouldBe Vector("P7-01-item", "P7-02-item")
    }

    "refuse a wrong pair and report unadopted edits separately from other work" in {
      Given("P37-01-AC-02: a checklist of another Phase, unnamed items and a repeated identity")
      val checklist = _checklist(" ", " ")
      val wrong = Vector(
        _documents(checklist.replace("Phase 7", "Phase 8")) -> "are not a pair",
        _documents("") -> "missing or empty",
        _documents("# Phase 7\n\n- [ ] No Step owns this.\n") -> "no Step or item identity",
        _documents(checklist + "- [ ] P7-02-named: Repeated.\n") -> "repeats an item identity",
        _documents(checklist + _progress(_first).replace("phase-7", "phase-8")) -> "another Phase",
        _documents(checklist + _progress(_first) + _progress(_first)) -> "duplicate progress blocks",
        _documents(checklist + "\n## P7-09 — Unknown\n\n- [ ] Unknown Step.\n") -> "does not define")
      When("each pair is read")
      val refused = wrong.map { case (documents, reason) => G.outlineC(documents) -> reason }
      Then("each refusal states its own reason")
      refused.foreach { case (result, reason) =>
        result.isSuccess shouldBe false
        result.toString should include (reason)
      }
      When("Git reports a local checklist edit and unrelated source work")
      val notes = _assess(_documents(checklist), Some(_repository(dirty =
        Vector("docs/phase/phase-7-checklist.md", "src/second.scala")))).notes
      Then("the document edit is unadopted and the source work is preserved")
      notes shouldBe Vector("Unadopted document edits: docs/phase/phase-7-checklist.md",
        "Local work in progress is preserved: src/second.scala")
    }

    "add Git and retained evidence step by step without discarding partial work" in {
      Given("P37-01-AC-03: recorded progress that names the first Step's commit")
      val documents = _documents(_checklist(" ", "x") + _progress(_first))
      When("documents alone, then Git, then the retained Session facts are assessed")
      val alone = _assess(documents)
      val withgit = _assess(documents, Some(_repository(dirty = Vector("src/second.scala"))))
      val complete = _assess(documents, Some(_repository(dirty = Vector("src/second.scala"))), Some(_retained(_closed())))
      Then("each added source only settles the proof that it owns")
      alone.items.head.findings.map(_.reason) should contain (R.Reason.UncertainEffect)
      withgit.items.head.uncovered shouldBe Vector(R.Proof.Check, R.Proof.Review)
      withgit.completedEffects shouldBe Vector(R.commitReference(_first.identity))
      complete.items.head.status shouldBe R.Status.Satisfied
      And("an unchecked committed item and a checked unproven item are both conflicts")
      withgit.items.head.findings.map(_.reason) should contain (R.Reason.ProvenButUnrecorded)
      complete.items.head.findings.map(_.reason) shouldBe Vector(R.Reason.ProvenButUnrecorded)
      complete.items(1).findings.map(_.reason) should contain (R.Reason.RecordedWithoutProof)
      complete.earliest.map(_.obligation.identity) shouldBe Some("P7-02-AC-01")
      complete.notes shouldBe Vector("Local work in progress is preserved: src/second.scala")
    }

    "give current and legacy Sessions the same next obligation" in {
      Given("P37-01-AC-04: equal facts retained with and without the later repair accounting fields")
      val documents = _documents(_checklist("x", " "))
      val sessions = Vector(_closed(), _closed(Some(GoalPhaseRuntimeRepairControl.version)))
      sessions.map(_.repairControl.nonEmpty) shouldBe Vector(false, true)
      And("one Session that waits for its review and an older one that stopped at a question about the same review")
      val reviewing = _reviewing(_started(Some(GoalPhaseRuntimeRepairControl.version)), _first.tree)
      val stopped = _reviewed(_reviewing(_started(), _first.tree), O.ReviewOutcome.Human)
      Vector(reviewing, stopped).map(_.stage) shouldBe Vector(O.Stage.Review, O.Stage.Decision)
      When("both are assessed against the same documents and commit")
      val results = sessions.map(state => _assess(documents, Some(_repository()), Some(_retained(state))))
      Then("the complete results are equal and select the second Step")
      results.distinct.size shouldBe 1
      results.head.earliest.map(_.obligation.scope) shouldBe Some("P7-02")
      When("the two Sessions with different stored stages are assessed")
      val before = Vector(reviewing, stopped).map(state => (state.stage, state.generation, state.completed))
      val staged = Vector(reviewing, stopped).map(state => _assess(documents, Some(_repository(head = _base.head)), Some(_retained(state))))
      Then("both keep the passed check and still need the review of the first Step")
      staged.distinct.size shouldBe 1
      staged.head.earliest.map(_.obligation.scope) shouldBe Some("P7-01")
      staged.head.items.head.uncovered shouldBe Vector(R.Proof.Review, R.Proof.Commit)
      staged.head.items.head.evidence shouldBe Vector(ContextReference("check-0", "1"))
      Vector(reviewing, stopped).map(state => (state.stage, state.generation, state.completed)) shouldBe before
    }

    "request only the review again when its saved result is damaged" in new ReviewedSession {
      Given("P37-02-AC-02: a real Session whose checks passed and whose accepted review result is then damaged")
      val root = new_review_root("damaged-review")
      val selection = "id LIKE '%:ordered-review:%'"
      var session = ""
      var before = ""
      review_episode(root, initialize = true) { episode =>
        session = episode.start()
        episode.complete(episode.advance(session), "First accepted boundary\n", "first-implementation")
        val review = episode.advance(session)
        episode.authorizeReviewed(review, episode.review(review, "accept", "first-review"), "first-authority")
        before = take(WorkflowInstanceRecordJsonV1.encodeC(episode.current(session)))
      }
      _write_documents(root, _recovery_plan)
      val executions = review_executions(root)
      val original = _replace_record(root, "damaged fixture record", "completionPayload", selection)
      review_episode(root) { episode =>
        val observed = episode.observation()
        When("ordinary Advance cannot read the saved review result")
        val refused = episode.native.call("advanceGoalPhase", NativeWorkflowOperationInputFixture.advance(session))
        Then("the refusal keeps the passed checks and asks only for the review")
        val messages = refused match {
          case Consequence.Failure(conclusion) => conclusion.causes.map(_.displayMessage)
          case _ => fail("A damaged review result must not advance")
        }
        val assessment = messages.find(_.contains("Session reconstruction assessment")).getOrElse(fail(messages.mkString("; ")))
        assessment should include ("Earliest unmet obligation: step-1-item")
        assessment should include ("Next response: ReviewOnly")
        assessment should include ("step-1-item=Outstanding without Review/Commit (LostRecord")
        And("nothing is committed, checked or changed")
        take(WorkflowInstanceRecordJsonV1.encodeC(episode.current(session))) shouldBe before
        episode.observation() shouldBe observed
        review_executions(root) shouldBe executions
      }
      _replace_record(root, original, "completionPayload", selection) shouldBe "damaged fixture record"
    }

    "separate a lost check or review from an effect that may have happened" in {
      Given("P37-02-AC-02: a Step in review with one finding, and later records that cannot be read")
      val documents = _documents(_checklist(" ", " "))
      val checking = G.Later("phase.Validation", "ordered-validation:check-result-0")
      val passed = G.Later("phase.Review", "ordered-validation:validation")
      val issued = G.Later("phase.Review", "ordered-review-issued:example")
      val accepted = G.Later("phase.Closing", "accepted-review")
      val closing = G.Later("phase.Closing", "ordered-step-closure:intent")
      val finding = GoalPhaseFixIssues.Issue("fixed", "repository", "P7-01", "REVIEW", None, "Finding", "review-0", "OPEN", Some("FIXED"))
      def _respond_(state: O.State, head: String, followed: G.Later*): (R.Response, Vector[String]) = {
        val result = _assess(documents, Some(_repository(head = head)),
          Some(_retained(state, _later).copy(issues = Vector(finding), followed = followed.toVector)))
        result.response(result.earliest.get) -> result.open.map(_.identity)
      }
      val reviewing = _reviewing(_started(), _first.tree)
      val validating = _validating(_started(), _first.tree)
      When("the later records hold only checks, a review and its result")
      val lost = Vector(_respond_(reviewing, _base.head, issued, accepted), _respond_(reviewing, _base.head, issued),
        _respond_(validating, _base.head, checking, passed, issued))
      Then("only the lost part is requested and the finding stays open")
      lost shouldBe Vector(R.Response.ReviewOnly, R.Response.ReviewOnly, R.Response.RunChecks).map(_ -> Vector("fixed"))
      When("an intent has no answer, a result may be unconfirmed, a closure started, HEAD moved, or the records are unknown")
      val uncertain = Vector(
        _respond_(reviewing, _base.head, G.Later("phase.Review", "ordered-native-review-api:intent")),
        _respond_(validating, _base.head, G.Later("phase.Validation", "ordered-validation:check-intent-0")),
        _respond_(validating, _base.head, checking),
        _respond_(validating, _base.head, checking, G.Later("phase.Decision", "ordered-validation:validation")),
        _respond_(reviewing, _base.head, G.Later("phase.Review", "ordered-native-review-api:result")),
        _respond_(reviewing, _base.head, G.Later("phase.Review", "ordered-native-review-api:followup-result:v2")),
        _respond_(reviewing, _base.head, issued, accepted, closing),
        _respond_(_closing(_started(), _first.tree), _base.head, closing),
        _respond_(reviewing, _oid('f'), issued, accepted), _respond_(reviewing, _base.head))
      Then("the effect is observed first and the finding still stays open")
      uncertain.distinct shouldBe Vector(R.Response.ObserveEffect -> Vector("fixed"))
    }

    "keep findings open and advise the next response from the retained stage" in {
      Given("P37-02-AC-06: a first Step at its work, checks and review, and findings of an earlier review")
      val documents = _documents(_checklist(" ", " "))
      def _issue_(identity: String, status: String, disposition: Option[String]): GoalPhaseFixIssues.Issue =
        GoalPhaseFixIssues.Issue(identity, "repository", "P7-01", "REVIEW", None, "Finding", "review-0", status, disposition)
      def _respond_(state: O.State, issues: Vector[GoalPhaseFixIssues.Issue] = Vector.empty): (R.Response, Vector[String]) = {
        val result = _assess(documents, Some(_repository(head = _base.head)), Some(_retained(state).copy(issues = issues)))
        result.response(result.earliest.get) -> result.open.map(_.identity)
      }
      val reviewing = _reviewing(_started(), _first.tree)
      When("each retained stage is assessed")
      val stages = Vector(_started(), _validating(_started(), _first.tree), reviewing,
        _reviewed(reviewing, O.ReviewOutcome.Repair)).map(_respond_(_)._1)
      Then("only the work that the stage lacks is advised")
      stages shouldBe Vector(R.Response.AssignWork, R.Response.RunChecks, R.Response.ReviewOnly, R.Response.Repair)
      When("one finding is unanswered, fixed or resolved")
      val findings = Vector(_issue_("open", "OPEN", None), _issue_("fixed", "OPEN", Some("FIXED")),
        _issue_("resolved", "RESOLVED", Some("RESOLVED"))).map(issue => _respond_(reviewing, Vector(issue)))
      Then("an unresolved finding stays listed, and only an unanswered one returns to its Step")
      findings shouldBe Vector(R.Response.Repair -> Vector("open"), R.Response.ReviewOnly -> Vector("fixed"),
        R.Response.ReviewOnly -> Vector.empty)
      And("a commit that Git cannot read is reported even when no Step depends on it")
      _assess(documents, Some(_repository(unreadable = Set("unreadable-commit")))).notes shouldBe
        Vector("Commits that Git cannot read: unreadable-commit")
    }

    "never count a failed check or a rejected review as proof" in {
      Given("P37-01-AC-03: Sessions that stopped at a failed check, with and without a retained receipt, and at a rejected review")
      val documents = _documents(_checklist(" ", " "))
      val exhausted = _started(plan = _plan.copy(repairLimit = 0))
      val observed = _validating(exhausted, _first.tree)
      val directive = O.RepairDirective("Correct the check", Vector("The check failed"))
      val receipt = take(observed.acceptC(O.RepairableChecksObserved(observed.candidate.get, Vector("compile"), "failed-check", directive)))
      val text = take(observed.acceptC(O.ChecksObserved(observed.candidate.get, Vector("compile"), "failed-check", false)))
      receipt.checksReceipt shouldBe Some("failed-check")
      text.checksReceipt shouldBe None
      When("each is assessed on its unchanged base")
      val failed = Vector(receipt, text).map(state => _assess(documents, Some(_repository(head = _base.head)), Some(_retained(state))))
      Then("the receipt is a failed proof and no evidence is counted")
      failed.foreach { result =>
        result.items.head.uncovered should contain (R.Proof.Check)
        result.items.head.evidence shouldBe empty
        result.items.head.findings.find(_.reason == R.Reason.FailedProof).map(_.references) shouldBe
          Some(Vector(ContextReference("failed-check", "1")))
      }

      When("a second review rejects the work after the repair window is used")
      val limited = _reviewing(_started(plan = _plan.copy(repairLimit = 1)), _first.tree)
      val rejected = _reviewed(_reviewing(_reviewed(limited, O.ReviewOutcome.Repair), _oid('e')), O.ReviewOutcome.Repair)
      rejected.stage shouldBe O.Stage.Decision
      val review = _assess(documents, Some(_repository(head = _base.head)), Some(_retained(rejected)))
      Then("the passed check is kept and the rejected review is a failed proof")
      review.items.head.evidence shouldBe Vector(ContextReference("check-0", "1"))
      review.items.head.uncovered shouldBe Vector(R.Proof.Review, R.Proof.Commit)
      review.items.head.findings.find(_.reason == R.Reason.FailedProof).map(_.references) shouldBe
        Some(Vector(ContextReference("review-0", "1")))
    }

    "let only the exact later commit prove an accepted Step" in {
      Given("P37-01-AC-01: an accepted first Step whose closure record is unreadable")
      val session = Some(_retained(_closing(_started(), _first.tree), _later))
      val foreign = O.Commit(_oid('f'), _base.head, _oid('e'))
      When("HEAD is the exact commit, or a foreign commit that the checklist claims for the Step")
      val exact = _assess(_documents(_checklist(" ", " ")), Some(_repository()), session)
      val claimed = _assess(_documents(_checklist("x", " ") + _progress(foreign)),
        Some(_repository(head = foreign.identity, commits = Vector(foreign))), session)
      Then("the exact commit closes the gap and the claimed one stays an uncertain effect")
      exact.items.head.status shouldBe R.Status.Satisfied
      exact.completedEffects shouldBe Vector(R.commitReference(_first.identity))
      claimed.items.head.status shouldBe R.Status.Unresolved
      claimed.items.head.findings.map(_.reason) should contain (R.Reason.UncertainEffect)
      claimed.completedEffects shouldBe empty

      When("a checklist claims another commit for a Step that the Session already closed")
      val crossed = _assess(_documents(_checklist("x", " ") + _progress(foreign)),
        Some(_repository(commits = Vector(_first, foreign))), Some(_retained(_closed())))
      Then("the claim is crossed work and the retained commit remains the only completed effect")
      crossed.items.head.findings.map(_.reason) shouldBe Vector(R.Reason.CrossedWork)
      crossed.completedEffects shouldBe Vector(R.commitReference(_first.identity))
    }

    "keep the whole Phase as an obligation after every Step is closed" in {
      Given("P37-01-AC-01: every Step is closed and a later whole-Phase record is unreadable")
      val complete = _close(_closed(), _second)
      val documents = _documents(_checklist("x", "x").replace("- [ ] P7-02-named", "- [x] P7-02-named"))
      val commits = Vector(_first, _second)
      When("HEAD is unchanged or was moved by an unknown owner")
      val unchanged = _assess(documents, Some(_repository(_second.identity, commits)), Some(_retained(complete, _later)))
      val moved = _assess(documents, Some(_repository(_oid('f'), commits)), Some(_retained(complete)))
      Then("the Steps stay satisfied and the whole Phase is unresolved for its own reason")
      Vector(unchanged, moved).foreach { result =>
        result.items.init.map(_.status).distinct shouldBe Vector(R.Status.Satisfied)
        result.earliest.map(_.obligation.identity) shouldBe Some("phase-7")
        result.items.last.status shouldBe R.Status.Unresolved
      }
      unchanged.items.last.findings.map(_.reason) should contain (R.Reason.UnreadableEvidence)
      moved.items.last.findings.map(_.reason) should contain (R.Reason.UncertainEffect)
    }

    "keep the whole Phase open after its release commit until its closure is proven" in {
      Given("P37-01-AC-01: an accepted whole-Phase repair, before and after its release commit is recorded")
      val release = O.Commit(_oid('5'), _second.identity, _oid('6'))
      val accepted = _releasing(release.tree)
      accepted.stage shouldBe O.Stage.PhaseClosing
      val committed = take(accepted.acceptC(O.ReleaseCommitObserved(release)))
      val closed = take(committed.acceptC(O.PhaseLocallyCompleted(committed.tipSnapshot, committed.completed.map(_.commit), "review-2")))
      val documents = _documents(_checklist("x", "x").replace("- [ ] P7-02-named", "- [x] P7-02-named"))
      val commits = Vector(_first, _second, release)
      def _result_(state: O.State, head: String, later: Vector[ContextReference]): R.Assessment =
        _assess(documents, Some(_repository(head, commits)), Some(_retained(state, later)))
      When("the commit record or the next closure record is unreadable, or HEAD left the release commit")
      val unrecorded = _result_(accepted, release.identity, _later)
      val unclosed = _result_(committed, release.identity, _later)
      val moved = _result_(committed, _oid('f'), Vector.empty)
      Then("the commit is kept as a completed effect and the closure stays unresolved")
      Vector(unrecorded, unclosed, moved).foreach { result =>
        result.earliest.map(_.obligation.identity) shouldBe Some("phase-7")
        result.items.last.status shouldBe R.Status.Unresolved
        result.items.last.uncovered shouldBe Vector(R.Proof.Closure)
        result.completedEffects should contain (R.commitReference(release.identity))
      }
      Vector(unrecorded, unclosed).foreach(_.reasons should contain (R.Reason.UnreadableEvidence))
      moved.reasons should contain (R.Reason.UncertainEffect)
      And("only the closed Phase has no remaining obligation")
      _result_(closed, release.identity, Vector.empty).earliest shouldBe None
    }

    "assess retained facts when Git or the checklist items cannot be read" in {
      Given("P37-01-AC-05: a runtime without Git access and a checklist whose items name no Step")
      val root = WorkflowFileRuntimeFixture.fresh()
      Files.createDirectories(root.resolve("docs/phase"))
      Files.writeString(root.resolve("docs/phase/phase-7.md"), _phase)
      def _assessment_(checklist: String): Consequence[R.Assessment] = {
        Files.writeString(root.resolve("docs/phase/phase-7-checklist.md"), checklist)
        WorkflowFileRuntimeFixture.withCore(root, workspace = "sm-workflow-repository")(core =>
          G.retainedC(core, _retained(_closed()), "docs/phase/phase-7.md", "docs/phase/phase-7-checklist.md"))
      }
      When("the retained Session is assessed with readable items, unnamed items and another Phase's checklist")
      val readable = take(_assessment_(_checklist("x", " ")))
      val unnamed = take(_assessment_("# Phase 7\n\n- [ ] No Step owns this.\n"))
      val duplicate = take(_assessment_(_checklist("x", " ") + _progress(_first) + _progress(_first)))
      val wrong = _assessment_(_checklist("x", " ").replace("Phase 7", "Phase 8"))
      Then("each gap is reported, commits stay unproven and only the wrong pair is refused")
      Vector(readable, unnamed).foreach { result =>
        result.notes should contain ("Git facts are unavailable")
        result.items.head.uncovered shouldBe Vector(R.Proof.Commit)
        result.items.head.findings.map(_.reason) should contain (R.Reason.UncertainEffect)
      }
      unnamed.items.map(_.obligation.identity) shouldBe Vector("P7-01", "P7-02", "phase-7")
      unnamed.notes.last should include ("cannot be identified")
      duplicate.items.map(_.obligation) shouldBe readable.items.map(_.obligation)
      duplicate.notes.last should include ("progress block cannot be used")
      wrong.isSuccess shouldBe false
    }

    "give crossed changed and unreadable evidence distinct reasons" in {
      Given("P37-01-AC-05: one completed Step and four different problems with its evidence")
      val prose = _documents(_checklist("x", " "))
      val changed = _plan.copy(steps = _plan.steps.updated(0, _plan.steps.head.copy(purpose = "A different purpose")))
      val session = Some(_retained(_closed()))
      When("the commit differs, the purpose changed, the commit is unreadable, or HEAD moved without an owner")
      val crossed = _assess(prose, Some(_repository(commits = Vector(_first.copy(tree = _oid('e'))))), session)
      val purpose = _assess(_documents(_selected_checklist(changed), _selected(changed)), Some(_repository()), session)
      val unreadable = _assess(prose, Some(_repository(commits = Vector.empty, unreadable = Set(_first.identity))), session)
      val moved = _assess(prose, Some(_repository(head = _oid('f'))), session)
      Then("each problem has its own reason and is never mistaken for completed work")
      crossed.items.head.findings.map(_.reason) should contain (R.Reason.CrossedWork)
      purpose.items.head.status shouldBe R.Status.Contradicted
      purpose.items.head.findings.map(_.reason) should contain (R.Reason.ChangedPurpose)
      unreadable.items.head.findings.map(_.reason) should contain (R.Reason.UnreadableEvidence)
      moved.items(1).findings.map(_.reason) should contain (R.Reason.UncertainEffect)
      Vector(crossed, purpose, unreadable).foreach(_.earliest.map(_.obligation.scope) shouldBe Some("P7-01"))

      When("only the optional progress block and checklist mark are absent")
      val optional = _assess(_documents(_checklist(" ", " ")), Some(_repository()), session)
      Then("the proven Step stays satisfied and the next Step is selected")
      optional.items.head.status shouldBe R.Status.Satisfied
      optional.earliest.map(_.obligation.scope) shouldBe Some("P7-02")
    }

    "keep a consistent Session on the ordinary path" in {
      Given("P37-01-AC-06: a replay that reaches its result and one that stops at an unreadable entry")
      def _visit_(broken: Option[Int])(value: Int): Consequence[Either[Int, String]] =
        if (broken.contains(value)) Consequence.stateConflict("unreadable entry " + value)
        else Consequence.success(if (value == 5) Right("frontier") else Left(value + 1))
      When("the replay runs with and without the retained last state")
      val ordinary = GoalPhaseNativeWorkContinuation.walkC[Int, String](0)(_visit_(None))
      val (last, consistent) = GoalPhaseNativeWorkContinuation.walkFrontier[Int, String](0)(_visit_(None))
      val (stopped, refused) = GoalPhaseNativeWorkContinuation.walkFrontier[Int, String](0)(_visit_(Some(3)))
      Then("the consistent result is the ordinary one, and only a refusal exposes an earlier state")
      take(consistent) shouldBe take(ordinary)
      last shouldBe 5
      stopped shouldBe 3
      refused.isSuccess shouldBe false

      When("the connection used by Advance receives each outcome")
      var requested = Vector.empty[Int]
      def _assess_(state: Int): Consequence[org.goldenport.Conclusion] = {
        requested = requested :+ state
        Consequence.success(Consequence.stateConflict[Unit]("assessment at " + state).conclusion)
      }
      val kept = GoalPhaseNativeWorkContinuation.assessRefusal(last -> consistent)(_assess_)
      val explained = GoalPhaseNativeWorkContinuation.assessRefusal(stopped -> refused)(_assess_)
      val unexplained = GoalPhaseNativeWorkContinuation.assessRefusal(stopped -> refused)(_ =>
        Consequence.stateConflict("assessment is unavailable"))
      Then("a consistent replay requests nothing, and a refusal keeps its own message first")
      take(kept) shouldBe "frontier"
      requested shouldBe Vector(3)
      def _messages_(value: Consequence[String]): Vector[String] = value match {
        case Consequence.Failure(conclusion) => conclusion.displayMessage +: conclusion.previous.toVector.map(_.displayMessage)
        case _ => fail("A refused replay must stay refused")
      }
      _messages_(explained).head shouldBe _messages_(refused).head
      _messages_(explained).last should include ("assessment at 3")
      _messages_(unexplained) shouldBe _messages_(refused)
    }

    "add no revision check or question when a consistent Session advances again" in new ReviewedSession {
      Given("P37-01-AC-06: a real consistent Session with issued work and no Phase documents")
      val root = new_review_root("consistent-session")
      review_episode(root, initialize = true) { episode =>
        val session = episode.start()
        val first = episode.advance(session)
        first.work.flatMap(_.stepIdentity) shouldBe Some("step-1")
        val before = take(WorkflowInstanceRecordJsonV1.encodeC(episode.current(session)))
        When("ordinary Advance is called again")
        val again = episode.advance(session)
        Then("it returns the same work and leaves history and checks unchanged")
        again.kind shouldBe first.kind
        again.issuedWorkContext.get.continuationId shouldBe first.issuedWorkContext.get.continuationId
        take(WorkflowInstanceRecordJsonV1.encodeC(episode.current(session))) shouldBe before
        review_executions(root) shouldBe empty
      }
    }
  }
}
