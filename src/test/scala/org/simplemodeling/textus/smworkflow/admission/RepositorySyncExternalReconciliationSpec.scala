package org.simplemodeling.textus.smworkflow.admission

import java.nio.file.{Files, Path}
import org.goldenport.cncf.processexecution.{GitObjectId, GitPath, GitTreeChange}
import org.goldenport.cncf.workflow.*
import org.goldenport.cncf.workflow.WorkflowInstancePersistence.{InstanceIdentity, InstanceRecord, Lifecycle, ProgressionReference}
import org.goldenport.cncf.workflow.WorkflowProtocolV1.*
import org.goldenport.protocol.{Property, Request}
import org.goldenport.record.Record
import org.scalacheck.{Gen, Prop, Test}
import org.scalatest.GivenWhenThen
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import org.simplemodeling.textus.smworkflow.value as V
import RepositorySyncManagedGitObservation as G
import RepositorySyncNativeConvergence as C
import RepositorySyncNativeMergeRepair as M
import RepositorySyncNativeMergeValidation as K
import RepositorySyncNativeMergeReview as R
import RepositorySyncNativeProgressStore as N
import SplitPhaseExplicitPartitionFixture.take

/** Pure decisions of an external closure. Values are controlled facts, not
  * evidence of an actual repository or review.
  * @since   Dec. 22, 2026
  * @version Dec. 24, 2026
  */
@org.goldenport.cncf.validation.annotation.ValidationSpecification(
  declaration = classOf[org.simplemodeling.textus.smworkflow.testing.LocalTestDeclaration])
final class RepositorySyncExternalReconciliationSpec extends AnyWordSpec with Matchers with GivenWhenThen {
  private val _tip = "a" * 40
  private val _tree = "b" * 40
  private val _candidate = "c" * 40
  private val _other = "d" * 40
  private val _actual = G.Native(G.Observed("main", _tip, _tree, Vector.empty, Some(_tip), Some(G.Counts(0, 0)), Some(_tip)), None)
  private val _evidence = C.ExternalReconciliation("ReviewDecisionRequired", "12", "native-repository:session:pending-merge", "7",
    _candidate, _tip, _tree, Vector("e" * 40, "f" * 40), C.includedChangesBasis,
    C.unresolvedObligations("ReviewDecisionRequired", C.includedChangesBasis, false))
  private val _payload = N.Payload("Converged", "/specification/repository", _actual.observed, indexTree = Some(_tree),
    after = Some(_actual.observed), mergeHead = Some(_other), finalTip = Some(_tip))
  private def _changes(paths: Iterable[String]): Vector[GitTreeChange] = paths.toVector.map(path =>
    GitTreeChange("100644", "100644", GitObjectId.parseC(_tip).toOption, GitObjectId.parseC(_tree).toOption, "M", take(GitPath.parseC(path))))
  private def _verify(property: Prop): Unit =
    Test.check(Test.Parameters.default.withMinSuccessfulTests(100), property).passed shouldBe true
  private val _paths = Gen.containerOf[Set, String](Gen.chooseNum(1, 30).map(n => "docs/file-" + n.toString + ".md"))

  "Content inclusion" should {
    "report exactly the requested paths whose content differs, whatever else changed" in {
      Given("arbitrary paths changed by the retained candidate and by the observed commit")
      When("the requested changes are compared with the difference from the candidate tree")
      val property = Prop.forAll(_paths, _paths) { (requested, drift) =>
        C.missingChanges(_changes(requested), _changes(drift)) == requested.intersect(drift).toVector.sorted &&
          C.missingChanges(_changes(requested), Vector.empty).isEmpty
      }
      Then("only requested paths that differ are missing, and unrelated changes are allowed")
      _verify(property)
    }
  }

  "Repository state" should {
    "need one clean local, tracking and remote tip on the original branch" in {
      Given("a clean checkout whose three tips agree")
      When("each fact is changed separately")
      val observed = _actual.observed
      val gaps = Vector(
        _actual.copy(observed = observed.copy(branch = "topic")) -> _tip,
        _actual.copy(mergeHead = Some(_other)) -> _tip,
        _actual.copy(observed = observed.copy(dirty = Vector(G.DirtyPath('M', ' ', "value.txt", None)))) -> _tip,
        _actual.copy(observed = observed.copy(trackingTip = Some(_other))) -> _tip,
        _actual -> _other).map((native, remote) => C.externalStateGaps(native, remote, "main"))
      Then("the agreeing state has no gap and each change reports its own")
      C.externalStateGaps(_actual, _tip, "main") shouldBe empty
      gaps.map(_.size) shouldBe Vector.fill(5)(1)
      gaps.flatten.distinct.size shouldBe 5
    }
  }

  "The closure evidence" should {
    "always name an unresolved obligation and say when the observed tree was not examined" in {
      Given("every eligible frontier and both content bases")
      When("the remaining obligations are listed")
      val property = Prop.forAll(Gen.oneOf(C.externalFrontiers.toSeq),
        Gen.oneOf(C.candidateTreeBasis, C.includedChangesBasis), Gen.oneOf(true, false)) { (frontier, basis, uncertain) =>
        val unresolved = C.unresolvedObligations(frontier, basis, uncertain)
        unresolved.size == (if (frontier == "RepairDecisionRequired") 2 else 1) + Vector(basis == C.includedChangesBasis, uncertain).count(identity) &&
          C.externalMessage(_tip, _evidence.copy(basis = basis, unresolved = unresolved)).contains(unresolved.mkString("; "))
      }
      Then("the held decision is never presented as accepted")
      _verify(property)
    }
    "name the failed check, the checks that never ran and the requested repair" in {
      Given("a candidate whose second required check failed before a third one ran")
      val checks = Vector(K.Check("compile", 1, WorkflowSbtValidation.Kind.Compile), K.Check("test", 2), K.Check("lint", 3))
      val structural = Vector("index-local", "index-remote").map(K.Receipt(_, "exited", Some(0), "", ""))
      val compiled = K.Receipt("compile", "exited", Some(0), "", "", Some(WorkflowSbtValidation.Facts(
        WorkflowSbtValidation.Kind.Compile, WorkflowSbtValidation.Outcome.Succeeded, None, None)))
      val failed = K.State("required", "Controlled selection", checks, "6",
        structural ++ Vector(compiled, K.Receipt("test", "exited", Some(1), "", "")))
      When("the obligations of the complete, failed and unrecorded validations are listed")
      val listed = C.checkObligations(false, Some(failed))
      Then("the failed check and only the later checks are named")
      listed shouldBe Vector("the required check test failed on the retained candidate",
        "the required checks lint did not run on the retained candidate")
      C.checkObligations(true, None) shouldBe empty
      C.checkObligations(false, None) shouldBe Vector("the required checks of the retained candidate were not completed")
      And("they stay in the closure even when the pushed tree equals the candidate tree")
      C.unresolvedObligations("RepairDecisionRequired", C.candidateTreeBasis, false, listed) shouldBe Vector(
        "the repair decision was never answered", "no independent review accepted the retained candidate") ++ listed
      C.unresolvedObligations("RepairDecisionRequired", C.candidateTreeBasis, false, Vector.empty, Some(Vector("finding-1"))) shouldBe
        Vector("the repair decision was never answered",
          "the independent review requested a repair that was not completed: finding-1")
    }
    "stay visible in a directory list without changing an ordinary convergence" in {
      Given("an externally reconciled result and an ordinary converged result")
      val result = C.Result("session", "/specification/repository", "main", "origin", "main", _tip, _tree)
      When("the directory list retains their diagnostics")
      val external = RepositorySyncDirectoryList.resultDiagnostic(C.externalComplete(result, _evidence))
      val ordinary = RepositorySyncDirectoryList.resultDiagnostic(NativeWorkflowOperationOutput.repositoryComplete("session", result))
      Then("only the external closure carries its unresolved obligations")
      external shouldBe Some(C.externalMessage(_tip, _evidence))
      ordinary shouldBe None
    }
    "round-trip only in a matching Converged record and stay absent from every other record" in {
      Given("an ordinary converged record and one with external evidence")
      val external = _payload.copy(external = Some(_evidence))
      When("both are encoded and decoded")
      val ordinary = N.codec.encode(_payload)
      Then("ordinary records keep their form and the evidence keeps its exact value")
      ordinary.noSpaces should not include "external"
      N.codec.decode(ordinary) shouldBe Right(_payload)
      N.codec.decode(N.codec.encode(external)) shouldBe Right(external)
      And("another stage, another commit, a contradictory basis or an empty obligation list is refused")
      Vector(external.copy(stage = "ReviewAccepted"), external.copy(finalTip = Some(_other)), external.copy(indexTree = Some(_candidate)),
        external.copy(external = Some(_evidence.copy(basis = C.candidateTreeBasis))),
        external.copy(external = Some(_evidence.copy(frontierStage = "NativePushUncertain"))),
        external.copy(external = Some(_evidence.copy(unresolved = Vector.empty))))
        .foreach(value => N.codec.decode(N.codec.encode(value)).isLeft shouldBe true)
    }
  }

  "The generated lifecycle" should {
    "permit external closure only from a held decision or repair" in {
      Given("the generated synchronization lifecycle")
      val lifecycle = domain.statemachine.RepositorySyncBoundaryLifecycle
      When("the sources of the external closure event are selected")
      val sources = lifecycle.states.map(_.name).filter(lifecycle.permits(_, C.externalEvent, "Converged")).toSet
      Then("unfinished commits, pushes, fetches and checks are not among them")
      sources shouldBe C.externalFrontiers
    }
    "count both terminal outcomes as fulfilled and nothing else" in {
      Given("terminal and waiting results")
      When("their fulfilment is decided")
      val fulfilled = Vector("Terminal" -> Some("converged"), "Terminal" -> Some(C.externalOutcome),
        "Terminal" -> Some("cancelled"), "Terminal" -> None, "Wait" -> Some(C.externalOutcome)).map(C.fulfilled(_, _))
      Then("only the two completed synchronizations qualify")
      fulfilled shouldBe Vector(true, true, false, false, false)
    }
  }
}

/** Real owned repositories, SQLite and public Operations on the standard runtime.
  * The reviews are specification input, and no product SBT is bound.
  */
private[admission] abstract class RepositorySyncExternalReconciliationFixture extends AnyWordSpec with Matchers with GivenWhenThen
    with Phase69ConfiguredRepositoryFixture {
  private val _scenario = "ExternalReconciliation"
  override protected def _setup_commands_(root: Path, scenario: String): Vector[Vector[String]] = {
    val repository = root.resolve("repository")
    val peer = root.resolve("peer")
    val remote = root.resolve("upstream.git")
    def _commit_(directory: Path, message: String): Vector[String] = Vector("-C", directory.toString,
      "-c", "user.name=Fixture", "-c", "user.email=fixture@example.invalid", "commit", "-m", message)
    Vector(Vector("init", "--bare", "--initial-branch=main", remote.toString),
      Vector("init", "--initial-branch=main", repository.toString),
      Vector("-C", repository.toString, "add", "--", "docs/shared.md"), _commit_(repository, "initial documentation"),
      Vector("-C", repository.toString, "push", remote.toString, "HEAD:refs/heads/main"),
      Vector("clone", "--no-local", remote.toString, peer.toString),
      Vector("-C", peer.toString, "add", "--", "docs/remote.bin"), _commit_(peer, "remote binary"),
      Vector("-C", peer.toString, "push", remote.toString, "HEAD:refs/heads/main"),
      Vector("-C", repository.toString, "add", "--", "docs/local.md"), _commit_(repository, "local documentation"))
  }
  override protected def _setup_files_(root: Path, scenario: String, index: Int): Unit = index match {
    case 2 =>
      Files.createDirectories(root.resolve("repository/docs"))
      Files.writeString(root.resolve("repository/docs/shared.md"), "shared\n")
    case 6 => Files.write(root.resolve("peer/docs/remote.bin"), Array[Byte](1, 0, 2, 3))
    case 9 => Files.writeString(root.resolve("repository/docs/local.md"), "local\n")
    case _ => ()
  }
  private val _parameters = Map("sm-workflow.repository-sync.document-inputs" ->
    """{"documentPaths":["docs"],"consumedPaths":["src","build.sbt","project","scripts"],"reason":"Controlled documents only"}""")

  protected final class Episode(val root: Path) {
    var session = ""
    private var _calls: (String, List[Property]) => org.goldenport.Consequence[org.goldenport.protocol.operation.OperationResponse] = null
    private var _prepare: (Setup => org.goldenport.Consequence[Unit]) => Unit = null
    def run(body: => Unit): Unit = _with_runtime_(root, _scenario, hostParameters = _parameters) { (owner, component, actor, prepare) =>
      _prepare = prepare
      _calls = (operation, properties) => owner.executeOperationResponseInContext(Request.of(component = component.name,
        service = "RepositorySyncService", operation = operation, properties = properties), actor)
      body
    }
    def git(arguments: String*): Unit = take(_run_setup_command_(Vector("-C", root.resolve("repository").toString,
      "-c", "user.name=Fixture", "-c", "user.email=fixture@example.invalid") ++ arguments))
    def read(path: String): Path = root.resolve("repository").resolve(path)
    def start(): Unit = {
      _prepare(call => call.setupC(_setup_commands_(root, _scenario).size, scenario = _scenario))
      session = read_value[V.RepositorySyncStartResult](take(_calls("startRepositorySync", List(Property("input",
        Record.data("repositoryIdentity" -> "sm-workflow", "syncMode" -> "FULL_STATE"), None))))).sessionId
    }
    def advance(): V.RepositorySyncAdvanceResult = read_value[V.RepositorySyncAdvanceResult](
      take(_calls("advanceRepositorySync", List(Property("sessionId", session, None)))))
    def current(): InstanceRecord = {
      var state = Option.empty[InstanceRecord]
      _prepare(call => call.currentC(InstanceIdentity(session)).map(value => { state = Some(value); () }))
      state.get
    }
    /** Each read rebuilds the definition binding, which has reference equality. */
    def unchanged(expected: InstanceRecord): Unit = {
      val actual = current()
      actual.copy(definition = expected.definition) shouldBe expected
    }
    def observed(): G.Native = {
      var state = Option.empty[G.Native]
      _prepare(call => G.inspectC(call.core).map(value => { state = Some(value); () }))
      state.get
    }
    def closure(): N.Stage = {
      var state = Option.empty[N.Stage]
      _prepare(call => call.nativeStageC(ThreeWorkflowNormalHostFixture.definition(root).repository.input,
        InstanceIdentity(session), root, "converged").map(value => { state = value; () }))
      state.get
    }
    def review(decision: String): Unit = {
      var submitted = Option.empty[List[Property]]
      _prepare(call => for {
        work <- call.repositoryWorkC(InstanceIdentity(session), RepositorySyncNativeMergeReviewContinuation.completionOperation, R.inputCodec)
        input <- NativeWorkflowOperationOutput.workInputC(work)
        order = work.current.asInstanceOf[WorkflowContinuation.WorkOrder[R.Request]].request
        reference = ContextReference("specification-review-" + decision, "1")
        result = ContinuationResult(work.handle, order.runId, order.continuationId, order.expectedRevision, order.context.snapshot,
          TypedValue(R.resultCodec.typeIdentity, R.Result(decision, "Specification-owned judgment of the binary change", Vector.empty)),
          reference, Vector.empty, ExecutionEvidence(Vector(reference), Some("specification-reviewer")))
        _ <- call.reviewEvidenceC(input, result)
        wire <- NativeWorkflowOperationInputFixture.submissionC(result)
      } yield { submitted = Some(wire); () })
      read_value[V.RepositorySyncNativeMergeReviewSubmissionResult](take(_calls("submitNativeMergeReview", submitted.get))).accepted shouldBe true
    }
    /** Reach the actual review decision that leaves the merge candidate pending. */
    def hold(): InstanceRecord = {
      start()
      advance().review.get.judgmentMode shouldBe Some("triage")
      review("suspicious")
      advance().review.get.judgmentMode shouldBe None
      review("decision-needed")
      val held = current()
      held.currentProgression shouldBe Some(ProgressionReference("sync.ReviewDecisionRequired"))
      held.suspension shouldBe empty
      held
    }
    def fetch(): Unit = git("fetch", root.resolve("upstream.git").toString, "refs/heads/main:refs/remotes/origin/main")
    def push(): Unit = { git("push", root.resolve("upstream.git").toString, "HEAD:refs/heads/main"); fetch() }
    def gap(held: InstanceRecord, expected: String): Unit = {
      val before = observed()
      val result = advance()
      result.kind shouldBe "Wait"
      result.condition shouldBe Some(C.externalGapCondition)
      result.message should include(expected)
      result.convergence shouldBe None
      unchanged(held)
      observed() shouldBe before
    }
  }
  protected def newEpisode(): Episode = new Episode(Files.createTempDirectory(
    Files.createDirectories(Path.of("target/external-reconciliation").toAbsolutePath), "case-"))
}

@org.goldenport.cncf.validation.annotation.ValidationSpecification(
  declaration = classOf[org.simplemodeling.textus.smworkflow.testing.LocalTestDeclaration])
final class RepositorySyncExternalReconciliationOperationSpec extends RepositorySyncExternalReconciliationFixture {
  "A synchronization held for a review decision" should {
    "close once after an explicit manual merge at another commit, and repeat without any effect" in {
      Given("a review that needs a decision and a merge candidate that is still pending")
      val episode = newEpisode()
      var held = Option.empty[InstanceRecord]
      var closed = Option.empty[InstanceRecord]
      var first = Option.empty[V.RepositorySyncAdvanceResult]
      episode.run {
        held = Some(episode.hold())
        When("ordinary Advance runs before anything changed")
        val waiting = episode.advance()
        Then("the Session keeps its ordinary route")
        waiting.kind should not be "Terminal"
        waiting.condition should not be Some(C.externalGapCondition)
        episode.unchanged(held.get)
        When("the user merges and pushes manually, and then Advance runs")
        episode.git("merge", "--abort")
        episode.git("merge", "--no-ff", "-m", "manual merge", "refs/remotes/origin/main")
        episode.push()
        val git = episode.observed()
        first = Some(episode.advance())
        closed = Some(episode.current())
        val saved = episode.closure()
        Then("one external closure records the observed commit and the unresolved review")
        first.get.kind shouldBe "Terminal"
        first.get.outcome shouldBe Some("externally-reconciled")
        first.get.convergence.get.tip shouldBe git.observed.head
        first.get.message should include("the independent review still needs a decision and accepted nothing")
        val evidence = saved.payload.external.get
        evidence.frontierStage shouldBe "ReviewDecisionRequired"
        evidence.basis shouldBe C.candidateTreeBasis
        evidence.observedCommit shouldBe git.observed.head
        evidence.observedParents.size shouldBe 2
        saved.payload.validation shouldBe None
        saved.payload.assessment shouldBe None
        And("the previous history is an unchanged prefix of the completed history")
        closed.get.lifecycle shouldBe Lifecycle.Completed
        closed.get.history.take(held.get.history.size) shouldBe held.get.history
        closed.get.history.size shouldBe held.get.history.size + 2
        closed.get.history.exists(_.currentProgression.contains(ProgressionReference("sync.ReviewAccepted"))) shouldBe false
        episode.observed() shouldBe git
      }
      episode.run {
        val git = episode.observed()
        When("a fresh runtime advances the completed Session again")
        val second = episode.advance()
        Then("it returns the same closure without a new record or Git effect")
        second shouldBe first.get
        episode.current().history shouldBe closed.get.history
        episode.observed() shouldBe git
      }
    }

    "report each gap without writing, and close after the user corrects it" in {
      Given("a held merge candidate that the user abandons in the checkout")
      val episode = newEpisode()
      episode.run {
        val held = episode.hold()
        episode.git("merge", "--abort")
        When("the changes were not merged or pushed")
        Then("the differing tips are reported")
        episode.gap(held, "the remote branch is at")
        When("the checkout is on another branch")
        episode.git("checkout", "-b", "topic")
        Then("the wrong branch is reported")
        episode.gap(held, "the checkout is on branch topic instead of main")
        episode.git("checkout", "main")
        When("all tips match but the merge dropped the remote change")
        episode.git("merge", "-s", "ours", "-m", "manual merge without the remote change", "refs/remotes/origin/main")
        episode.push()
        Then("the missing path keeps the objective open")
        episode.gap(held, "docs/remote.bin")
        When("the file is restored but not committed")
        episode.git("checkout", "refs/remotes/origin/main^2", "--", "docs/remote.bin")
        Then("the uncommitted change is reported")
        episode.gap(held, "the checkout has uncommitted changes")
        When("the correction and an unrelated file are committed and pushed")
        Files.writeString(episode.read("docs/later.md"), "unrelated\n")
        episode.git("add", "--", "docs/later.md")
        episode.git("commit", "-m", "restore the remote change")
        episode.push()
        val result = episode.advance()
        Then("the same Session closes and says that the observed tree was not examined")
        result.outcome shouldBe Some("externally-reconciled")
        result.message should include("the required checks and the review did not examine the observed tree")
        episode.closure().payload.external.get.basis shouldBe C.includedChangesBasis
        episode.current().history.take(held.history.size) shouldBe held.history
      }
    }
  }
}

/** The shared reconstruction decision on a synchronization that somebody else completed. */
@org.goldenport.cncf.validation.annotation.ValidationSpecification(
  declaration = classOf[org.simplemodeling.textus.smworkflow.testing.AdmissionTestDeclaration])
final class RepositorySyncExternalReconstructionSpec extends RepositorySyncExternalReconciliationFixture {
  "The shared decision about an external synchronization" should {
    "close only with content proof and never supply a check or a review" in {
      Given("P37-04-AC-03: an external tip, and complete, unread or absent records of the candidate")
      val head = "a" * 40
      val complete = C.RecordedHistory(true, Vector.empty, None, Vector.empty)
      val unread = C.RecordedHistory(false, Vector(C.unreadChecks), None, Vector(C.unreadChecks))
      When("each is decided")
      val proven = Vector(complete, unread).map(history => C.externalDecision(head, Some(C.candidateTreeBasis), Some(history)))
      val unrelated = C.externalDecision(head, None, None)
      Then("only the proven content closes")
      proven.map(_._3) shouldBe Vector.fill(2)(
        WorkflowObligationReconstruction.Decision.Resume(WorkflowObligationReconstruction.Response.Continue))
      unrelated._3 shouldBe WorkflowObligationReconstruction.Decision.Stop(WorkflowObligationReconstruction.StopReason.UnrelatedEffect)
      And("the review stays unmet in every case, and an unread check stays unmet too")
      proven.map(_._1.items.flatMap(_.uncovered)) shouldBe Vector(Vector(WorkflowObligationReconstruction.Proof.Review),
        Vector(WorkflowObligationReconstruction.Proof.Check, WorkflowObligationReconstruction.Proof.Review))
    }
    "refuse an unrelated tip, then close once and name the record that cannot be read" in {
      Given("a held review whose recorded checks were damaged after the hold")
      val episode = newEpisode()
      var held = Option.empty[InstanceRecord]
      episode.run { held = Some(episode.hold()) }
      _damage(episode.root)
      episode.run {
        When("the user pushes a merge that drops the remote change")
        episode.git("merge", "--abort")
        episode.git("merge", "-s", "ours", "-m", "manual merge without the remote change", "refs/remotes/origin/main")
        episode.push()
        Then("the path is missing, and the shared decision names the owner of that work")
        episode.gap(held.get, "docs/remote.bin")
        episode.gap(held.get, "Recovery stopped: UnrelatedEffect")
        When("the change is restored and pushed")
        episode.git("checkout", "refs/remotes/origin/main^2", "--", "docs/remote.bin")
        episode.git("commit", "-m", "restore the remote change")
        episode.push()
        val git = episode.observed()
        val result = episode.advance()
        Then("the Session closes on the pushed commit without another Git effect")
        result.outcome shouldBe Some("externally-reconciled")
        episode.observed() shouldBe git
        And("the unread checks and the missing review stay unresolved")
        val unresolved = episode.closure().payload.external.get.unresolved
        unresolved should contain (C.unreadChecks)
        unresolved.exists(_.contains("review")) shouldBe true
        val closed = episode.current()
        closed.history.take(held.get.history.size) shouldBe held.get.history
        episode.advance() shouldBe result
        episode.current().history shouldBe closed.history
      }
    }
  }
  private def _damage(root: Path): Unit = {
    val connection = java.sql.DriverManager.getConnection("jdbc:sqlite:" + root.resolve("operation.sqlite"))
    try {
      val statement = connection.createStatement()
      try statement.executeUpdate("UPDATE continuations SET mechanicalPayload = 'damaged fixture record' " +
        "WHERE id LIKE '%native-merge-validated@1'") shouldBe 1
      finally statement.close()
    } finally connection.close()
  }
}

/** A real failed SBT check on an owned merge, with an interruption between the
  * saved closure and the completed Session.
  */
@org.goldenport.cncf.validation.annotation.ValidationSpecification(
  declaration = classOf[org.simplemodeling.textus.smworkflow.testing.RuntimeTestDeclaration])
final class RepositorySyncExternalReconciliationCheckSpec extends AnyWordSpec with GivenWhenThen
    with ThreeWorkflowManagedRepositoryFixture {
  override protected def _prepare_sbt_build_(root: Path, scenario: String): Unit = {
    super._prepare_sbt_build_(root, scenario)
    val path = root.resolve("repository/src/test/scala/ProductCheck.scala")
    Files.writeString(path, Files.readString(path).replace("value.txt", "remote.txt"))
  }
  override protected def process_plan(root: Path, scenario: String, goal: ThreeWorkflowRuntimeParameters.Goal): io.circe.Json = {
    val git = TypedGitHostPlanFixture.plan(org.simplemodeling.textus.smworkflow.runtime.RepositoryGitRuntimePrograms.Target(
      root.resolve("repository"), "main", "origin", "main", root.resolve("upstream.git").toString), conflictPaths = Set("remote.txt"))
    TypedSbtHostPlanFixture.plan(root, TypedSbtHostPlanFixture.normalExecutable, Vector(1), Some(git))
  }

  "A synchronization held after a failed required check" should {
    "name that failure when the user pushes exactly the failed tree, and finish after an interruption" in {
      Given("a merge candidate that failed its selected SBT test and a repair that needs a decision")
      val root = Files.createTempDirectory(Files.createDirectories(
        Path.of("target/external-reconciliation").toAbsolutePath), "check-")
      val original = ThreeWorkflowNormalHostFixture.definition(root)
      val host = original.copy(repository = original.repository.copy(validation = original.repository.validation.copy(
        assessment = Some(RepositorySyncMergeAssessment.Policy("conditional", "not-applicable", "not-applicable",
          "This controlled merge changes only plain text", Vector.empty))),
        conflicts = RepositorySyncNativeConflictInput.Policy(Set("remote.txt"))))
      val input = host.repository.input
      val selection = _repository_selection_(input, "external-check-selection", "external-check-start")
      var session = ""
      var held = Option.empty[InstanceRecord]
      def _git_(arguments: String*): Unit = take(_run_setup_command_(Vector("-C", root.resolve("repository").toString,
        "-c", "user.name=Fixture", "-c", "user.email=fixture@example.invalid") ++ arguments))
      def _run_(interrupt: Option[String => org.goldenport.Consequence[Unit]])(
        body: ((String, List[Property]) => org.goldenport.Consequence[org.goldenport.protocol.operation.OperationResponse],
          (Setup => org.goldenport.Consequence[Unit]) => Unit) => Unit): Unit =
        _with_runtime_(root, "Diverged", host = Some(host), nativeAcknowledgement = interrupt) { (owner, component, actor, prepare) =>
          body((operation, properties) => owner.executeOperationResponseInContext(Request.of(component = component.name,
            service = "RepositorySyncService", operation = operation, properties = properties), actor), prepare)
        }
      def _current_(prepare: (Setup => org.goldenport.Consequence[Unit]) => Unit): InstanceRecord = {
        var state = Option.empty[InstanceRecord]
        prepare(_.currentC(InstanceIdentity(session)).map(value => { state = Some(value); () }))
        state.get
      }
      def _checks_(): Int = Files.readString(root.resolve("sbt-executions.txt")).linesIterator.size
      val interruption: String => org.goldenport.Consequence[Unit] = name =>
        if (name == C.externalEvent) org.goldenport.Consequence.stateConflict("Specification interruption after the saved closure")
        else org.goldenport.Consequence.unit
      _run_(Some(interruption)) { (call, prepare) =>
        prepare(setup => setup.setupC(_setup_commands_(root, "Diverged").size)
          .flatMap(_ => _prepare_input_(setup, input, selection, root, merged = true)))
        session = read_value[V.RepositorySyncStartResult](take(call("startRepositorySync",
          NativeWorkflowOperationInputFixture.repository(input)))).sessionId
        val failed = read_value[V.RepositorySyncAdvanceResult](take(call("advanceRepositorySync",
          NativeWorkflowOperationInputFixture.advance(session))))
        failed.repair.get.validationFailure shouldBe Some("test")
        var submitted = Option.empty[List[Property]]
        prepare(setup => for {
          work <- setup.repositoryWorkC(InstanceIdentity(session), RepositorySyncNativeMergeRepairContinuation.completionOperation, M.inputCodec)
          order = work.current.asInstanceOf[WorkflowContinuation.WorkOrder[M.Request]].request
          reference = ContextReference("specification-external-repair-decision", order.expectedRevision.value)
          wire <- NativeWorkflowOperationInputFixture.submissionC(ContinuationResult(work.handle, order.runId, order.continuationId,
            order.expectedRevision, order.context.snapshot, TypedValue(order.resultType.get.value,
              M.Result("decision-needed", "The specification leaves this product decision to the user", Vector.empty)),
            reference, Vector.empty, ExecutionEvidence(Vector(reference), Some("specification-repair-worker"))))
        } yield { submitted = Some(wire); () })
        read_value[V.RepositorySyncNativeMergeRepairSubmissionResult](take(call("submitNativeMergeRepair", submitted.get))).accepted shouldBe true
        held = Some(_current_(prepare))
        held.get.currentProgression shouldBe Some(ProgressionReference("sync.RepairDecisionRequired"))
        _checks_() shouldBe 1
        When("the user commits and pushes the failed candidate unchanged, and the runtime stops after saving the closure")
        _git_("commit", "-m", "manual merge of the failed candidate")
        _git_("push", root.resolve("upstream.git").toString, "HEAD:refs/heads/main")
        _git_("fetch", root.resolve("upstream.git").toString, "refs/heads/main:refs/remotes/origin/main")
        call("advanceRepositorySync", NativeWorkflowOperationInputFixture.advance(session)).isSuccess shouldBe false
        val saved = _current_(prepare)
        Then("exactly one closure is saved and the Session is not yet completed")
        saved.currentProgression shouldBe Some(ProgressionReference("sync.Converged"))
        saved.lifecycle shouldBe Lifecycle.Active
        saved.history.size shouldBe held.get.history.size + 1
      }
      _run_(None) { (call, prepare) =>
        When("a fresh runtime advances the interrupted Session twice")
        val results = Vector.fill(2)(read_value[V.RepositorySyncAdvanceResult](take(call("advanceRepositorySync",
          NativeWorkflowOperationInputFixture.advance(session)))))
        Then("it completes the saved closure once and still names the failed check and the missing review")
        results.map(_.outcome) shouldBe Vector.fill(2)(Some(C.externalOutcome))
        results.map(_.message).distinct.size shouldBe 1
        results.head.message should include("has exactly the retained candidate tree")
        results.head.message should include("the required check test failed on the retained candidate")
        results.head.message should include("no independent review accepted the retained candidate")
        val completed = _current_(prepare)
        completed.lifecycle shouldBe Lifecycle.Completed
        completed.history.take(held.get.history.size) shouldBe held.get.history
        completed.history.size shouldBe held.get.history.size + 2
        And("no check ran again")
        _checks_() shouldBe 1
      }
    }
  }
}
