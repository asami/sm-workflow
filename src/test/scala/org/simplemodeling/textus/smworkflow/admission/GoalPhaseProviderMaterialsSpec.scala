package org.simplemodeling.textus.smworkflow.admission

import java.nio.charset.StandardCharsets.UTF_8
import java.time.{Clock, Instant, ZoneOffset}
import org.goldenport.Consequence
import org.goldenport.cncf.datastore.DataStore
import org.goldenport.cncf.security.SecuritySubject
import org.goldenport.cncf.workspace.*
import org.goldenport.record.Record
import org.scalatest.GivenWhenThen
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import org.simplemodeling.model.datatype.EntityCollectionId
import CommonEvidence as E
import GoalPhaseProviderMaterials as M
import SplitPhaseExplicitPartitionFixture.take

/** Observes exact runner input and compact dispatch facts through managed Evidence.
  * @since   Dec. 30, 2026
  * @version Dec. 30, 2026
  */
@org.goldenport.cncf.validation.annotation.ValidationSpecification(
  declaration = classOf[org.simplemodeling.textus.smworkflow.testing.LocalTestDeclaration])
final class GoalPhaseProviderMaterialsSpec extends AnyWordSpec with Matchers with GivenWhenThen {
  private val _clock = Clock.fixed(Instant.parse("2026-12-30T00:00:00Z"), ZoneOffset.UTC)
  private val _policy = E.Policy("workflow", DataStore.CollectionId.EntityStore(
    EntityCollectionId("spec", "workflow", "evidence")), "spec-host", "documents", "evidence")
  private val _context = M.Context("phase-session", "phase-session:ordered-review:17", "ReviewStep",
    GoalPhaseOrderedProgression.Snapshot("a" * 40, "b" * 40), "phase-session:ordered-validation:11:validation")
  private val _owner = M.Owner("spec-component", "participant", _context, "phase-session:native-review-api:13")

  private final class Memory extends E.Storage {
    var rows = Map.empty[String, String]
    var files = Map.empty[String, Vector[Byte]]
    var fileReads = 0
    def allocateNameC() = Consequence.success("materials-" + rows.size)
    def loadC(key: String) = Consequence.success(rows.get(key))
    def createC(key: String, value: String): Consequence[Unit] =
      if (rows.contains(key)) Consequence.stateConflict("Specification duplicate metadata")
      else { rows += key -> value; Consequence.unit }
    def writeC(workspace: String, path: String, text: String) =
      writeBytesC(workspace, path, text.getBytes(UTF_8).toVector, FileRepresentation.Identity)
    def readC(workspace: String, path: String) =
      readBytesC(workspace, path, FileRepresentation.Identity).map(_.map(bytes => new String(bytes.toArray, UTF_8)))
    override def prepareDirectoryC(workspace: String, path: String) = Consequence.success(FilePrepareDirectoryOutcome.Created)
    override def writeBytesC(workspace: String, path: String, bytes: Vector[Byte], representation: FileRepresentation) = {
      files += path -> bytes
      Consequence.success(FileWriteOutcome.Created)
    }
    override def readBytesC(workspace: String, path: String, representation: FileRepresentation) = {
      fileReads += 1
      Consequence.success(files.get(path))
    }
    override def createLifecycleC(key: String, row: Record) = Consequence.unit
  }

  private def _outcome(disposition: WorkflowAiDispatch.Disposition, attempt: String) =
    WorkflowAiDispatch.GenericOutcome(disposition, None, None, None, Record.empty,
      None, Map("ai.task.id" -> attempt))

  private def _read(store: Memory, owner: M.Owner = _owner): Record =
    take(M.readWithStorageC(store, _policy, owner))

  private def _body_reference(record: Record): String =
    record.getAny("bodyEvidence").collect { case record: Record => record.getString("identity").get }.get

  "GoalPhase provider materials" should {
    "archive the exact semantic prompt before materialization and retain one small outcome for its bound reply" in {
      Given("an exact independent review attempt and already prepared UTF-8 materials")
      val store = new Memory
      val prompt = "{\"candidate\":\"候補\",\"unavailable\":[\"check-2\"]}\n"
      val reply = _outcome(WorkflowAiDispatch.Disposition.ApiCompleted, _owner.attempt)
      var calls = 0

      When("the selected runner requests its lazy input twice and returns a response bound to this attempt")
      val result = take(M.observeWithStorageC(store, _policy, _owner, prompt, _clock) { input =>
        calls += 1
        store.files.values.map(bytes => new String(bytes.toArray, UTF_8)).toVector shouldBe Vector(prompt)
        take(input()) shouldBe prompt
        take(input()) shouldBe prompt
        Consequence.success(reply)
      })
      val selected = _read(store)
      val reads = store.fileReads
      val allocation = take(E.loadedC(store, _body_reference(selected))).get._1

      Then("the return and prompt are exact, and the work read hydrates only the compact observation")
      result shouldBe reply
      calls shouldBe 1
      selected.getString("dispatchBoundary") shouldBe Some("runner-reply-bound")
      selected.getString("runnerDisposition") shouldBe Some("api-completed")
      selected.getString("transportDelivery") shouldBe Some("unobserved")
      selected.getString("checksReceipt") shouldBe Some(_context.checksReceipt)
      selected.getString("bodyReadOperation") shouldBe Some("EvidenceService.readEvidence")
      reads shouldBe 1
      take(E.payloadC(store, allocation)) shouldBe Some(prompt)
      store.files.size shouldBe 2
      store.rows.values.exists(_.contains("候補")) shouldBe false
    }

    "distinguish prepared, accessed and unconfirmed history without adopting crossed material" in {
      Given("one selected WorkOrder and two exact round identities")
      val store = new Memory
      val followup = _owner.copy(attempt = _owner.attempt + ":followup:1")
      val unobserved = followup.copy(attempt = _owner.attempt + ":followup:2")

      When("the runner declines without reading, then consumes another round without giving a bound reply")
      take(M.observeWithStorageC(store, _policy, _owner, "first", _clock)(_ =>
        Consequence.success(_outcome(WorkflowAiDispatch.Disposition.ApiDeclined, _owner.attempt))))
      take(M.observeWithStorageC(store, _policy, followup, "second", _clock)(input =>
        input().map(_ => _outcome(WorkflowAiDispatch.Disposition.ApiCompleted, _owner.attempt))))
      val before = store.fileReads
      val crossed = _read(store, followup.copy(context = _context.copy(candidate = _context.candidate.copy(tree = "c" * 40))))
      val absent = _read(store, unobserved)

      Then("crossed and unobserved identities provide no reference and ordinary history preserves each boundary")
      crossed.getString("status") shouldBe Some("unavailable")
      crossed.getAny("bodyEvidence") shouldBe empty
      absent.getString("reason") shouldBe Some("no-observation-for-this-work-and-attempt")
      store.fileReads shouldBe before
      _read(store).getString("dispatchBoundary") shouldBe Some("prepared")
      _read(store, followup).getString("dispatchBoundary") shouldBe Some("runner-input-accessed")
    }

    "omit credential-bearing material without changing the selected runner input or replacing the first observation" in {
      Given("a semantic prompt with an explicit credential assignment and a repeated collection of the same attempt")
      val store = new Memory
      val prompt = """{"api_key":"fixture-only-placeholder"}"""

      When("the selected runner consumes that exact prompt and the same archive identity is sought again")
      val uncertain = _outcome(WorkflowAiDispatch.Disposition.ApiUncertain, _owner.attempt)
      take(M.observeWithStorageC(store, _policy, _owner, prompt, _clock)(input => {
        take(input()) shouldBe prompt
        Consequence.success(uncertain)
      })) shouldBe uncertain
      take(M.observeWithStorageC(store, _policy, _owner, "different safe prompt", _clock)(input => {
        take(input()) shouldBe "different safe prompt"
        Consequence.success(_outcome(WorkflowAiDispatch.Disposition.ApiCompleted, _owner.attempt))
      }))
      val selected = _read(store)

      Then("only the original compact unconfirmed observation is stored, with an explicit omission")
      selected.getString("bodyStatus") shouldBe Some("omitted")
      selected.getString("bodyOmission") shouldBe Some("credential-bearing-material")
      selected.getString("dispatchBoundary") shouldBe Some("runner-input-accessed")
      selected.getString("runnerDisposition") shouldBe Some("api-uncertain")
      selected.getAny("bodyEvidence") shouldBe empty
      store.files.size shouldBe 1
      store.files.values.exists(bytes => new String(bytes.toArray, UTF_8).contains("fixture-only-placeholder")) shouldBe false
    }

    "apply the shared material patterns to raw auth token assignments and temporary AWS access key shapes" in {
      Given("two semantic prompts containing deliberately fake credential patterns")
      val store = new Memory
      val prompts = Vector("auth_token=fixture-only-placeholder", "selected key id ASIA0000000000000000")
      val attempts = prompts.indices.map(index => _owner.copy(attempt = _owner.attempt + ":followup:" + (index + 1)))

      When("the runner reads each original prompt and replies at its own attempt boundary")
      attempts.zip(prompts).foreach { (owner, prompt) =>
        take(M.observeWithStorageC(store, _policy, owner, prompt, _clock)(input => {
          take(input()) shouldBe prompt
          Consequence.success(_outcome(WorkflowAiDispatch.Disposition.ApiCompleted, owner.attempt))
        }))
      }
      val retained = attempts.map(_read(store, _))

      Then("the observations are retained and neither matching body enters the evidence archive")
      retained.foreach { selected =>
        selected.getString("bodyStatus") shouldBe Some("omitted")
        selected.getString("bodyOmission") shouldBe Some("credential-bearing-material")
        selected.getString("dispatchBoundary") shouldBe Some("runner-reply-bound")
        selected.getAny("bodyEvidence") shouldBe empty
      }
      store.files.size shouldBe 2
      store.files.values.exists(bytes => prompts.exists(prompt => new String(bytes.toArray, UTF_8).contains(prompt))) shouldBe false
    }

    "read an exact provider attempt through its caller repair and preserve the actual repository and Phase scope" in {
      Given("an anticipated provider repair, its different issued caller continuation and a known repository and Phase")
      val store = new Memory
      val prompt = "Selected evidence for the original repair attempt"
      val repair = _context.copy(kind = "RepairStep", work = "phase-session:provider-repair:18", step = Some("step-1"),
        generation = Some(2L), repository = Some("fixture-repo"), phase = Some("phase-13"))
      val owner = _owner.copy(context = repair, attempt = "phase-session:phase-repair:18")
      val caller = owner.copy(context = repair.copy(work = "phase-session:caller-repair:20"))

      When("the provider materializes the prompt and the issued caller reads the same attempt")
      take(M.observeWithStorageC(store, _policy, owner, prompt, _clock)(input =>
        input().map(_ => _outcome(WorkflowAiDispatch.Disposition.ApiCompleted, owner.attempt))))
      val selected = _read(store, caller)
      val allocation = take(E.loadedC(store, _body_reference(selected))).get._1
      val crossed = Vector(caller.copy(context = caller.context.copy(generation = Some(3L))),
        caller.copy(context = caller.context.copy(step = Some("step-2"))),
        caller.copy(context = caller.context.copy(candidate = repair.candidate.copy(tree = "c" * 40))),
        caller.copy(context = caller.context.copy(checksReceipt = repair.checksReceipt + "-other")),
        caller.copy(context = caller.context.copy(repository = Some("other-repo"))),
        caller.copy(context = caller.context.copy(phase = Some("phase-14"))),
        caller.copy(participant = "other-participant"), caller.copy(attempt = caller.attempt + ":followup:1"))

      Then("the exact original material and provider WorkOrder appear under the caller's authorized read")
      selected.getString("workIdentity") shouldBe Some(caller.context.work)
      selected.getString("runnerWorkIdentity") shouldBe Some(repair.work)
      selected.getString("storageRepository") shouldBe Some("fixture-repo")
      selected.getString("storagePhase") shouldBe Some("phase-13")
      selected.getAny("storageScopeFallback") shouldBe empty
      allocation.source.step shouldBe Some("step-1")
      allocation.path should startWith ("evidence/2026/12/fixture-repo/phase-13/phase-session/")
      take(E.payloadC(store, allocation)) shouldBe Some(prompt)
      crossed.foreach(value => _read(store, value).getString("status") shouldBe Some("unavailable"))
    }

    "retain exact legacy work lookup and expose a fallback when the captured scope cannot name a managed path" in {
      Given("one legacy literal review attempt and a separate attempt whose repository is not a legal segment")
      val store = new Memory
      val fallback = _owner.copy(attempt = _owner.attempt + ":followup:1",
        context = _context.copy(repository = Some("../unsafe"), phase = Some("phase-13")))
      Vector(_owner, fallback).foreach { owner =>
        take(M.observeWithStorageC(store, _policy, owner, "fixture review prompt", _clock)(input =>
          input().map(_ => _outcome(WorkflowAiDispatch.Disposition.ApiCompleted, owner.attempt))))
      }

      When("a current reader supplies repository and Phase for the same legacy work or for another literal review")
      val current = _owner.copy(context = _context.copy(repository = Some("fixture-repo"), phase = Some("phase-13")))
      val old = _read(store, current)
      val crossed = _read(store, current.copy(context = current.context.copy(work = "phase-session:different-review")))
      val sanitized = _read(store, fallback)
      val allocation = take(E.loadedC(store, _body_reference(sanitized))).get._1

      Then("the original work remains readable and neither an invalid segment nor a different WorkOrder changes its association")
      old.getString("status") shouldBe Some("observed")
      old.getAny("storageScopeFallback").get.toString should include ("repository-legacy-storage-scope")
      crossed.getString("status") shouldBe Some("unavailable")
      sanitized.getAny("storageScopeFallback").get.toString should include ("repository-not-a-literal-segment")
      allocation.path should startWith ("evidence/2026/12/sm-workflow/phase-13/phase-session/")
    }

    "admit only the exact Component and authenticated participant for ordinary managed payload reads" in {
      Given("the real authenticated Component call and three bound source associations")
      WorkflowFileRuntimeFixture.withCore(WorkflowFileRuntimeFixture.fresh()) { core =>
        val store = new Memory
        val owner = _owner.copy(component = core.component.get.core.instanceId.canonicalKey,
          participant = SecuritySubject.from(core.executionContext.security).subjectId)
        val scopes = Vector(owner, owner.copy(participant = "foreign-participant"), owner.copy(component = "foreign-component"))
        val sources = scopes.map { scope =>
          take(M.observeWithStorageC(store, _policy, scope, "review body", _clock)(_ =>
            Consequence.success(_outcome(WorkflowAiDispatch.Disposition.ApiDeclined, scope.attempt))))
          take(E.loadedC(store, _body_reference(_read(store, scope)))).get._1.source
        }

        When("the Evidence source admission hook evaluates the original and both crossed owners")
        val results = sources.map(WorkflowPreparedImport.admitSourceC(_, core).isSuccess)

        Then("only the authenticated owner in the actual Component is admitted")
        results shouldBe Vector(true, false, false)
      }
    }
  }
}
