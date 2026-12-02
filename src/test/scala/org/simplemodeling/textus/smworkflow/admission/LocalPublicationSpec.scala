package org.simplemodeling.textus.smworkflow.admission

import io.circe.Json
import io.circe.generic.auto.*
import io.circe.syntax.*
import org.goldenport.Consequence
import org.goldenport.configuration.{Configuration, ConfigurationTrace, ConfigurationValue, ResolvedConfiguration}
import org.goldenport.cncf.cli.RunMode
import org.goldenport.cncf.component.{ComponentCreate, ComponentDescriptor, ComponentOrigin}
import org.goldenport.cncf.path.AliasResolver
import org.goldenport.cncf.processexecution.*
import org.goldenport.cncf.subsystem.Subsystem
import org.goldenport.cncf.testutil.RuntimeBindingAdmissionFixture
import org.goldenport.cncf.workspace.WorkspaceId
import org.goldenport.cncf.workflow.ContextReference
import org.goldenport.protocol.{Property, Request as ProtocolRequest}
import org.goldenport.record.{Field, Record}
import org.simplemodeling.textus.smworkflow.SmWorkflowComponent
import org.scalatest.GivenWhenThen
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import SplitPhaseExplicitPartitionFixture.take
import LocalPublication.*

/** Pure decision and continuation contracts. Supplied process facts are test
  * data; actual CLI/UoW execution is qualified separately.
  * @since   Oct. 26, 2026
  *  version Oct. 28, 2026
  * @version Nov. 19, 2026
  * @author  ASAMI, Tomoharu
  */
@org.goldenport.cncf.validation.annotation.ValidationSpecification(
  declaration = classOf[org.simplemodeling.textus.smworkflow.testing.LocalTestDeclaration])
final class LocalPublicationSpec extends AnyWordSpec with Matchers with GivenWhenThen {
  "The workflow configuration recovery policy" should {
    "require an explicit continuation mode and an existing alternative before running it" in {
      import WorkflowConfigurationRecovery.*
      Given("a missing prerequisite and an ordinary selected fallback")
      val missing = Missing("publish-local-applicability", "fixed-publish-local-program", "program-not-configured")
      var observations = Vector.empty[String]
      def retained(decision: String, fallback: Option[String]): Unit =
        observations = observations :+ (decision + ":" + fallback.getOrElse("none"))
      val fallback = Alternative("existing-check", () => {
        observations = observations :+ "started"
        Consequence.success("ordinary-result")
      })
      When("the owner evaluates the policy before the alternative is executed")
      decideC(Mode.Error, missing, Some(fallback), retained).isSuccess shouldBe false
      decideC(Mode.Continue, missing, None, retained).isSuccess shouldBe false
      take(decideC(Mode.Continue, missing, Some(fallback), retained)) shouldBe "ordinary-result"
      Then("only the explicit continued case starts the already admitted route and records that choice first")
      observations shouldBe Vector("error:none", "error:none", "continue:existing-check", "started")
    }
  }

  private val _target = Target("producer", "org.example.Producer", "producer-workspace")
  private val _repository_target = Target("repository", "repository", "sm-workflow-repository")
  private val _clean = Source("a" * 40, "b" * 40, Vector.empty)
  private val _catalog_path = "src/main/catalog/car/org/example/producer.yaml"
  private val _catalog = "schemaVersion: 2\nkind: car\nversions:\n  - version: 0.1.0-SNAPSHOT\n" +
    "    component: org.example.Producer\n    publishedAt: 2026-10-29T01:02:03.123+09:00\n" +
    "    file: repository/car/producer.car\n    runtime:\n      cncf:\n        minimum: 0.5.3-SNAPSHOT\n"
  private val _timestamp_output = _catalog.replace("2026-10-29T01:02:03.123+09:00", "2026-10-29T02:03:04Z")
  private def _policy(value: Json): Consequence[LocalPublicationRuntime.Policy] = {
    val subsystem = RuntimeBindingAdmissionFixture.admit(Subsystem(name = "publication-policy", version = None,
      configuration = ResolvedConfiguration(Configuration(Map(LocalPublicationRuntime.declaration.name ->
        ConfigurationValue.StringValue(value.noSpaces))), ConfigurationTrace.empty),
      aliasResolver = AliasResolver.empty, runMode = RunMode.Command))
    val id = SmWorkflowComponent.componentId
    val descriptor = ComponentDescriptor(name = Some(id.name), componentName = Some(id.name),
      version = Some("0.1.0"), schemaVersion = Some(3), componentId = Some(id))
    var decoded = Option.empty[LocalPublicationRuntime.Policy]
    val factory = new SmWorkflowConfiguredComponentFactory(Vector(LocalPublicationRuntime.declaration), Vector.empty,
      (_, parameters, _) => parameters.resolve(LocalPublicationRuntime.declaration).map { resolution =>
        decoded = resolution.value
        Vector(SmWorkflowComponent.GoalPhaseStepReviewServiceService)
      })
    factory.primaryFactory.createPrimaryC(ComponentCreate(subsystem, ComponentOrigin.Builtin, Vector(descriptor)))
      .flatMap(_ => decoded.map(Consequence.success).getOrElse(Consequence.configurationInvalid("No selected publication policy")))
  }
  private def _observed(termination: ProcessExecutionTermination, workspace: String = _target.workspace): SbtExecutionAttempt = {
    val capture = ProcessExecutionCapture(Vector.empty, 0L, false)
    SbtExecutionAttempt.Observed(SbtExecutionResult(SbtTarget(take(WorkspaceId.parseC(workspace))), SbtOperation.PublishLocal,
      ProcessExecutionResult(termination, capture, capture, Vector.empty, 0L, "test-owned-publication")))
  }
  private class Memory extends Port {
    val rows = scala.collection.mutable.Map.empty[String, Json]
    var source = _clean
    var starts = 0
    var ids = 0
    var sourceObservations = 0
    var reuse = false
    var applicabilityFailure = false
    var next: SbtExecutionAttempt = _observed(ProcessExecutionTermination.Exited(0))
    def loadC(key: String) = Consequence.success(rows.get(key))
    def createC(key: String, value: Json): Consequence[Unit] = {
      if (rows.contains(key)) Consequence.stateConflict("Immutable duplicate")
      else { rows(key) = value; Consequence.unit }
    }
    def sourceC(t: Target) = { sourceObservations += 1; Consequence.success(source) }
    def executeC(t: Target) = { starts += 1; Consequence.success(next) }
    def newIdentity() = { ids += 1; "runtime-issued-" + ids }
    override def sourceApplicabilityC(t: Target, previous: Result, current: Source) =
      if (applicabilityFailure) Consequence.stateConflict("SPECIFICATION-ONLY typed Git observation failure")
      else Consequence.success(Option.when(reuse)(CommittedNoninputApplicabilitySpecificationFixture.fact(previous, current)))
  }
  private def _ensure(m: Memory, identity: String = "request", explicit: Boolean = false,
    answer: Option[Answer] = None): Result = take(LocalPublication.ensureC(
    Input(identity, _target.identity, Some("same-retained-session"), explicit, answer), _target, "actor", m))

  private def _request_key(request: Request): String = "local-publication:" +
    java.net.URLEncoder.encode(request.participant, "UTF-8") + ":" +
    java.net.URLEncoder.encode(request.input.requestIdentity, "UTF-8")
  private def _unknown_prerequisite(m: Memory): Request = {
    val original = take(ensurePrerequisiteC(Input("unknown-prerequisite", _target.identity,
      Some("same-retained-session")), _target, "actor", m))
    m.rows.remove(_request_key(original.request) + ":result")
    original.request
  }
  private def _successor(previous: Request, source: Source = _clean): QualifiedSuccessor =
    QualifiedSuccessor(ContextReference("runtime-issued-publication-direction", "revision-1"), previous, source)
  private def _successor_input(identity: String = "qualified-successor"): Input =
    Input(identity, _target.identity, Some("same-retained-session"))

  private def _failed_primary(memory: Memory, target: Target): Result = {
    memory.next = _observed(ProcessExecutionTermination.Exited(7))
    take(ensurePrerequisiteC(Input("primary-before-checks", target.identity, Some("same-retained-session")), target, "actor", memory))
  }
  private def _failure_permit(previous: Result, revision: String = "30"): ConfirmedFailureSuccessor =
    ConfirmedFailureSuccessor(ContextReference("same-retained-session", revision), previous, _clean,
      ContextReference("same-retained-session", "27"), "{\"program\":1}", "{\"targets\":2}")

  "Private sbt plugin publication" should {
    def binding = PrivateSbtPluginPublication.Binding("phase-private", "plugin", "/tmp/phase/plugin", "staging",
      "private-plugin-program", "delegate-request", "delegate-session", "org.example:plugin:1.0-SNAPSHOT", "2.12", "1.0")
    def target = _target.copy(privatePlugin = Some(binding))
    def input = Input("delegate-publication", target.identity, Some(binding.destinationSession), explicit = true)
    val prefix = "org/example/plugin_2.12_1.0/1.0-SNAPSHOT/plugin_2.12_1.0-1.0-SNAPSHOT"
    def receipt = PrivateSbtPluginPublication.Receipt("sm-workflow.private-sbt-plugin-result.v1", "plugin-" + _clean.head,
      _clean.head, _clean.tree, binding.coordinate, binding.repositoryRoot, "2.12", "1.0",
      PrivateSbtPluginPublication.Artifact(prefix + ".jar", "a" * 64, 10),
      PrivateSbtPluginPublication.Artifact(prefix + ".pom", "b" * 64, 20))
    def observed(value: PrivateSbtPluginPublication.Receipt,
      termination: ProcessExecutionTermination = ProcessExecutionTermination.Exited(0), duplicate: Boolean = false,
      program: String = binding.program): SbtExecutionAttempt = {
      val line = PrivateSbtPluginPublication.marker + value.asJson.noSpaces + "\n"
      val bytes = (if (duplicate) line + line else line).getBytes(java.nio.charset.StandardCharsets.UTF_8).toVector
      SbtExecutionAttempt.Observed(SbtExecutionResult(SbtTarget(take(WorkspaceId.parseC(target.workspace))),
        SbtOperation.ScopedPublish, ProcessExecutionResult(termination,
          ProcessExecutionCapture(bytes, bytes.size.toLong, false), ProcessExecutionCapture(Vector.empty, 0L, false),
          Vector.empty, 0L, program)))
    }
    def memory(facts: SbtExecutionAttempt): Memory = new Memory {
      next = facts
      override def observePrivatePluginC(request: Request, actual: ProcessExecutionResult) =
        PrivateSbtPluginPublication.receiptC(request, binding, actual).map(Some(_))
    }
    "admit the exact typed receipt and collect it without another launch" in {
      Given("an accepted source and a selected private publisher result")
      val retained = memory(observed(receipt))
      When("the owner runs and collects the same publication")
      val first = take(LocalPublication.ensureC(input, target, "actor", retained))
      Then("the real result is attributable to the original request, source, metadata and output root")
      first.status shouldBe "published"
      first.privatePlugin shouldBe Some(receipt)
      take(LocalPublication.ensureC(input, target, "actor", retained)) shouldBe first
      retained.starts shouldBe 1
    }
    "retain uncertainty instead of adopting crossed or ambiguous publication output" in {
      Given("receipt claims with wrong source, coordinate, layout, root, or producer identity")
      val invalid = Vector(observed(receipt.copy(commit = "c" * 40)),
        observed(receipt.copy(coordinate = "org.example:other:1.0-SNAPSHOT")),
        observed(receipt.copy(repositoryRoot = "/tmp/shared")),
        observed(receipt.copy(pom = receipt.pom.copy(path = "shared.pom"))),
        observed(receipt, duplicate = true), observed(receipt, program = "another-program"))
      When("each claimed result is evaluated and collected")
      Then("each is uncertain and no effect is replayed")
      invalid.foreach { effect =>
        val retained = memory(effect)
        val result = take(LocalPublication.ensureC(input, target, "actor", retained))
        result.status shouldBe "uncertain"
        result.privatePlugin shouldBe None
        take(LocalPublication.ensureC(input, target, "actor", retained)) shouldBe result
        retained.starts shouldBe 1
      }
    }
    "keep a nonzero exit failed even when it printed a matching receipt" in {
      Given("a terminated private producer that may have written partial output")
      val retained = memory(observed(receipt, ProcessExecutionTermination.Exited(1)))
      When("the owner advances the same publication twice")
      val result = take(LocalPublication.ensureC(input, target, "actor", retained))
      Then("the failure remains and no successful receipt is adopted")
      result.status shouldBe "failed"
      result.privatePlugin shouldBe None
      take(LocalPublication.ensureC(input, target, "actor", retained)) shouldBe result
      retained.starts shouldBe 1
    }
    "preserve the old ordinary prelaunch rejection without treating it as an effect or a success" in {
      Given("the original request retained by the earlier runtime at the same committed source")
      val old = Request(input.copy(ownerSessionId = None, explicit = false), _target, _clean, "actor", "original", None, Vector.empty)
      val rejected = Result("admission-rejected", "no admitted program", old)
      When("the private successor evaluates the old outcome")
      val wrongSource = rejected.copy(request = old.copy(source = _clean.copy(head = "c" * 40)))
      Then("only absence or the same source's proven prelaunch rejection permits private selection")
      PrivateSbtPluginPublication.legacyNonstartC(None, _clean).isSuccess shouldBe true
      PrivateSbtPluginPublication.legacyNonstartC(Some(rejected), _clean).isSuccess shouldBe true
      Vector(wrongSource, rejected.copy(status = "uncertain"), rejected.copy(status = "failed"),
        rejected.copy(status = "published")).foreach { history =>
        PrivateSbtPluginPublication.legacyNonstartC(Some(history), _clean).isSuccess shouldBe false
      }
    }
  }

  "Declared committed non-input applicability" should {
    "decode only explicit producer declarations and preserve empty legacy policy text" in {
      Given("the ordinary host Component policy and one explicit versioned producer artifact declaration")
      val base = Json.obj("storeName" -> "publication".asJson,
        "collection" -> ThreeWorkflowNormalHostFixture.collection("artifact_inputs").asJson,
        "targets" -> Vector(_target).asJson)
      val declaration = CommittedNoninputApplicabilitySpecificationFixture.applicability.declaration.copy(targetIdentity = _target.identity)
      When("the Component parameter selects absent, empty, declared, null or crossed artifact inputs")
      val legacy = take(_policy(base))
      val empty = take(_policy(base.mapObject(_.add("artifactInputs", Json.arr()))))
      val declared = take(_policy(base.mapObject(_.add("artifactInputs", Vector(declaration).asJson))))
      val invalid = Vector(Json.Null, Vector(declaration.copy(targetIdentity = "unknown")).asJson,
        Vector(declaration, declaration).asJson,
        Json.arr(declaration.asJson.mapObject(_.add("argv", Json.arr()))))
      Then("only a closed producer declaration is retained and empty historical policy stays literal")
      legacy.artifactInputs shouldBe empty.artifactInputs
      legacy.artifactInputs shouldBe Vector.empty
      declared.artifactInputs shouldBe Vector(declaration)
      GoalPhasePrerequisitePublicationRecovery.publicationPolicy(legacy) shouldBe
        GoalPhasePrerequisitePublicationRecovery.publicationPolicy(empty)
      io.circe.parser.parse(GoalPhasePrerequisitePublicationRecovery.publicationPolicy(declared)).toOption.get
        .hcursor.get[Vector[LocalPublicationSourceApplicability.Declaration]]("artifactInputs") shouldBe Right(Vector(declaration))
      all(invalid.map(j => _policy(base.mapObject(_.add("artifactInputs", j))).isSuccess)) shouldBe false
    }
    "retain one actual publication while repeat prerequisites reuse one current nonexecuting decision" in {
      Given("one actual successful target attempt followed by a declared clean documentation descendant")
      val memory = new Memory
      val input = Input("declared-prerequisite", _target.identity, Some("same-retained-session"))
      val original = take(ensurePrerequisiteC(input, _target, "actor", memory))
      val literal = original.asJson
      memory.source = Source("e" * 40, "f" * 40, Vector.empty)
      memory.reuse = true
      When("ordinary prerequisites repeat and original collection remains passive")
      val decision = take(ensurePrerequisiteC(input, _target, "actor", memory))
      val rows = memory.rows.toMap
      val repeated = take(ensurePrerequisiteC(input, _target, "actor", memory))
      val collected = take(collectC(original.request.input, _target, "actor", memory)).get
      val fresh = take(collectApplicabilityC(collected, memory))
      Then("the original stays literal Published and only one decision describes the new source without another target attempt")
      decision.status shouldBe "unnecessary"
      decision.request.source shouldBe memory.source
      decision.applicability.map(_.original) shouldBe Some(original.request)
      repeated shouldBe decision
      memory.rows.toMap shouldBe rows
      collected.asJson shouldBe literal
      fresh shouldBe decision.applicability
      take(collectLatestC(LatestCollectionInput(_target.identity, "same-retained-session"), _target, "actor", memory)) shouldBe Some(original)
      memory.rows.keys.count(_.startsWith("local-publication-target:")) shouldBe 1
      memory.starts shouldBe 1
      take(collectC(decision.request.input, _target, "actor", memory)) shouldBe Some(decision)
    }
    "refuse an older success after a newer failed or incomplete actual writer" in {
      Given("a retained success and a changed clean source with declared non-input applicability")
      val outcomes = Vector(ProcessExecutionTermination.Exited(9), ProcessExecutionTermination.TerminationUnconfirmed,
        ProcessExecutionTermination.NotStarted)
      When("an explicit ordinary attempt supersedes the earlier artifact")
      val results = outcomes.map { outcome =>
        val memory = new Memory
        val original = _ensure(memory)
        memory.source = Source("e" * 40, "f" * 40, Vector.empty)
        memory.reuse = true
        memory.next = _observed(outcome)
        _ensure(memory, "later-explicit", explicit = true)
        (take(collectApplicabilityC(original, memory)), memory.starts)
      }
      Then("collection never scans past the newer actual writer to revive the old success")
      all(results.map(_._1)) shouldBe None
      all(results.map(_._2)) shouldBe 2
    }
    "propagate typed assessment failure before storing a new request or executing" in {
      Given("one success followed by a changed clean source and an admitted typed Git failure")
      val memory = new Memory
      _ensure(memory)
      memory.source = Source("e" * 40, "f" * 40, Vector.empty)
      memory.applicabilityFailure = true
      val rows = memory.rows.toMap
      When("necessity asks the ordinary owner for current native applicability")
      val result = ensureC(Input("failed-assessment", _target.identity, Some("same-retained-session")), _target, "actor", memory)
      Then("the failure propagates without authorizing a replacement publication")
      result.isSuccess shouldBe false
      memory.rows.toMap shouldBe rows
      memory.starts shouldBe 1
    }
    "reassess a retained skip and refuse it when its current relation disappears" in {
      Given("one actual success and a retained nonexecuting decision for a clean descendant")
      val memory = new Memory
      _ensure(memory)
      memory.source = Source("e" * 40, "f" * 40, Vector.empty)
      memory.reuse = true
      val decision = _ensure(memory, "current-decision")
      memory.reuse = false
      When("the same ensure identity tries to skip again without current applicability")
      val result = ensureC(decision.request.input, _target, "actor", memory)
      Then("the retained history remains readable but cannot skip a new effect")
      result.isSuccess shouldBe false
      take(collectC(decision.request.input, _target, "actor", memory)) shouldBe Some(decision)
      memory.starts shouldBe 1
    }
  }

  "Terminated primary failure continuation" should afterWord(
    "in spec:goal-phase-prerequisite-publication-recovery, example:E1,E2,E3,E4,E5, rules:R1,R2,R3, phase:M3-PRIMARY-CONTINUATION-409") {
    "E1 reserve one version-two successor and recollect without replaying the original failure" in {
      Given("docs/spec/goal-phase-prerequisite-publication-recovery.md R1 E1: an actual typed nonzero primary result")
      val memory = new Memory
      val target = _target.copy(beforeChecks = true)
      val failed = _failed_primary(memory, target)
      val permit = _failure_permit(failed)
      val input = _successor_input("primary-directed-once")
      memory.next = _observed(ProcessExecutionTermination.Exited(0))
      When("the admitted primary Direction is advanced and then repeatedly collected")
      val published = take(ensureConfirmedFailureSuccessorC(input, target, "actor", permit, memory))
      val rows = memory.rows.toMap
      val observations = memory.sourceObservations
      val repeated = take(ensureConfirmedFailureSuccessorC(input, target, "actor", permit, memory))
      val latest = take(collectLatestC(LatestCollectionInput(target.identity, "same-retained-session"), target, "actor", memory))
      Then("one successor is saved under the existing qualification store and every old result remains queryable")
      published.status shouldBe "published"
      repeated shouldBe published
      latest shouldBe Some(published)
      take(collectC(failed.request.input, target, "actor", memory)) shouldBe Some(failed)
      memory.rows.toMap shouldBe rows
      memory.sourceObservations shouldBe observations
      memory.starts shouldBe 2
      rows(_request_key(published.request) + ":qualification").hcursor.get[Int]("version") shouldBe Right(2)
      ensureC(input, target, "actor", memory).isSuccess shouldBe false
      ensureQualifiedSuccessorC(input.copy(requestIdentity = "wrong-unknown-route"), target, "actor",
        QualifiedSuccessor(permit.direction, failed.request, _clean), memory).isSuccess shouldBe false
    }

    "E2 retain genuine nonstarts and consume the single start grant only after preparation" in {
      Given("docs/spec/goal-phase-prerequisite-publication-recovery.md R2 E2: an admitted primary permit and confirmed NotExecuted observations")
      val memory = new Memory
      val target = _target.copy(beforeChecks = true)
      val failed = _failed_primary(memory, target)
      val input = _successor_input("primary-preparation")
      val permit = _failure_permit(failed)
      memory.next = _observed(ProcessExecutionTermination.NotStarted)
      When("two ordinary advances each perform one preparation while intervening collection remains passive")
      val first = take(ensureConfirmedFailureSuccessorC(input, target, "actor", permit, memory))
      val firstrows = memory.rows.toMap
      take(collectC(input, target, "actor", memory)) shouldBe Some(first)
      memory.rows.toMap shouldBe firstrows
      memory.starts shouldBe 2
      val second = take(ensureConfirmedFailureSuccessorC(input, target, "actor", permit, memory))
      memory.next = _observed(ProcessExecutionTermination.Exited(9))
      val terminal = take(ensureConfirmedFailureSuccessorC(input, target, "actor", permit, memory))
      val repeated = take(ensureConfirmedFailureSuccessorC(input, target, "actor", permit, memory))
      Then("each preparation token is retained and a started failure cannot renew its own authority")
      first.status shouldBe "not-started"
      first.nextPreparation should not be empty
      second.nextPreparation should not be first.nextPreparation
      terminal.status shouldBe "failed"
      terminal.nextPreparation shouldBe empty
      repeated shouldBe terminal
      memory.starts shouldBe 4
      take(collectC(failed.request.input, target, "actor", memory)) shouldBe Some(failed)
      When("a fresh actual Direction authorizes the retained new terminal failure")
      memory.next = _observed(ProcessExecutionTermination.Exited(0))
      val fresh = take(ensureConfirmedFailureSuccessorC(input.copy(requestIdentity = "new-primary-answer"), target, "actor",
        _failure_permit(terminal, "31"), memory))
      Then("only the fresh permit creates a new started successor")
      fresh.status shouldBe "published"
      memory.starts shouldBe 5
    }

    "E3 keep primary UNKNOWN collect-only and reject uncertainty as a terminated-failure grant" in {
      Given("docs/spec/goal-phase-prerequisite-publication-recovery.md R3 E3: a genuine failure followed by termination-unconfirmed")
      val memory = new Memory
      val target = _target.copy(beforeChecks = true)
      val failed = _failed_primary(memory, target)
      memory.next = _observed(ProcessExecutionTermination.TerminationUnconfirmed)
      val input = _successor_input("primary-unknown")
      val permit = _failure_permit(failed)
      When("the same admitted Direction is advanced repeatedly")
      val unknown = take(ensureConfirmedFailureSuccessorC(input, target, "actor", permit, memory))
      val repeated = take(ensureConfirmedFailureSuccessorC(input, target, "actor", permit, memory))
      val refused = ensureConfirmedFailureSuccessorC(input.copy(requestIdentity = "unapproved-unknown-retry"), target, "actor",
        _failure_permit(unknown, "31"), memory)
      Then("the actual UNKNOWN is preserved and no second process start is inferred")
      unknown.status shouldBe "uncertain"
      unknown.nextPreparation shouldBe empty
      repeated shouldBe unknown
      refused.isSuccess shouldBe false
      memory.starts shouldBe 2
    }

    "E4 refuse incomplete reservations without guessing or replaying their missing effects" in {
      Given("docs/spec/goal-phase-prerequisite-publication-recovery.md R3 E4: interrupted immutable qualification, request or intent writes")
      Vector(":request", ":intent", ":result").foreach { suffix =>
        var interrupted = false
        val memory = new Memory {
          override def createC(key: String, value: Json): Consequence[Unit] =
            if (interrupted && key.endsWith(suffix)) { interrupted = false; Consequence.stateConflict("SPECIFICATION interruption") }
            else super.createC(key, value)
        }
        val target = _target.copy(beforeChecks = true)
        val failed = _failed_primary(memory, target)
        val input = _successor_input("partial-primary-" + suffix.drop(1))
        val permit = _failure_permit(failed)
        interrupted = true
        When("an advance loses an immutable write and the exact Direction is resumed")
        ensureConfirmedFailureSuccessorC(input, target, "actor", permit, memory).isSuccess shouldBe false
        val starts = memory.starts
        val rows = memory.rows.toMap
        val resumed = ensureConfirmedFailureSuccessorC(input, target, "actor", permit, memory)
        Then("retained partial intent remains uncertain or a typed refusal, with no repair write or replay")
        resumed.toOption.foreach(_.status shouldBe "uncertain")
        memory.starts shouldBe starts
        memory.rows.toMap shouldBe rows
      }
    }

    "E5 reject stale, crossed-source and non-primary permits" in {
      Given("docs/spec/goal-phase-prerequisite-publication-recovery.md R1 E5: an exact primary failure with a source-bound grant")
      val memory = new Memory
      val target = _target.copy(beforeChecks = true)
      val failed = _failed_primary(memory, target)
      val input = _successor_input("primary-stale")
      val permit = _failure_permit(failed)
      memory.source = _clean.copy(tree = "f" * 40)
      When("the primary source differs or another actual publication is now latest")
      val drift = ensureConfirmedFailureSuccessorC(input, target, "actor", permit, memory)
      memory.source = _clean
      take(ensureC(input.copy(requestIdentity = "another-primary-attempt"), target, "actor", memory))
      val stale = ensureConfirmedFailureSuccessorC(input, target, "actor", permit, memory)
      Then("neither the old failure nor the changed source can spend the permit")
      drift.isSuccess shouldBe false
      stale.isSuccess shouldBe false
      ensureConfirmedFailureSuccessorC(input, target.copy(dependency = Some("dependency")), "actor", permit, memory).isSuccess shouldBe false
      ensureConfirmedFailureSuccessorC(input, target, "actor", permit.copy(sourceCapture = ContextReference("foreign-session", "27")), memory).isSuccess shouldBe false
      memory.starts shouldBe 2
    }
  }

  "Exact primary continuation collection" should {
    "reject real prefix and suffix lookalike publications outside the canonical native request" in {
      Given("CB-M3-02: a genuine original prerequisite failure and caller-selected ordinary request identities")
      import PrimaryPublicationContinuationSpecificationFixture as P
      val session = "same-retained-session"
      val target = _target.copy(beforeChecks = true)
      Vector(false, true).foreach { aftergrant =>
        val memory = new Memory
        memory.next = _observed(ProcessExecutionTermination.Exited(7))
        val originalinput = LocalPublicationRuntime.prerequisiteInput(session, P.candidate, target)
        val failed = take(ensurePrerequisiteC(originalinput, target, "actor", memory))
        val permit = _failure_permit(failed)
        val identity = if (aftergrant) "unrelated-stem:primary:" + permit.direction.identity + ":" + permit.direction.revision
          else originalinput.requestIdentity + ":prerequisite:unrelated"
        When("an ordinary public publication with a matching name fragment becomes the actual latest failure")
        val unrelated = take(ensureC(_successor_input(identity), target, "actor", memory))
        val rows = memory.rows.toMap
        val starts = memory.starts
        val collected = LocalPublicationRuntime.collectPrimaryPrerequisiteC(session, "actor", P.candidate,
          P.currentCandidate, target, Option.when(aftergrant)(permit), memory)
        Then("the exact native collector refuses the unrelated real result without writes or execution")
        unrelated.status shouldBe "failed"
        collected.isSuccess shouldBe false
        take(collectPrerequisiteC(originalinput, target, "actor", memory)) shouldBe Some(failed)
        memory.rows.toMap shouldBe rows
        memory.starts shouldBe starts
      }
    }

    "collect the exact current-candidate qualification and genuine preparation children without starting them" in {
      Given("CB-M3-01/02: retained native authority at a new source revision before any successor reservation")
      import PrimaryPublicationContinuationSpecificationFixture as P
      val memory = new Memory
      val session = "same-retained-session"
      val target = _target.copy(beforeChecks = true)
      memory.next = _observed(ProcessExecutionTermination.Exited(7))
      val failed = take(ensurePrerequisiteC(LocalPublicationRuntime.prerequisiteInput(session, P.candidate, target), target, "actor", memory))
      val permit = _failure_permit(failed)
      val input = LocalPublicationRuntime.confirmedFailureInput(session, P.currentCandidate, target, permit)
      def _collect_() = LocalPublicationRuntime.collectPrimaryPrerequisiteC(session, "actor", P.candidate,
        P.currentCandidate, target, Some(permit), memory)
      When("collection observes unused authority, then follows the retained exact qualification and its same-request preparation")
      val initialrows = memory.rows.toMap
      take(_collect_()) shouldBe failed
      memory.rows.toMap shouldBe initialrows
      memory.starts shouldBe 1
      memory.next = _observed(ProcessExecutionTermination.NotStarted)
      val prepared = take(ensureConfirmedFailureSuccessorC(input, target, "actor", permit, memory))
      val preparedrows = memory.rows.toMap
      take(_collect_()) shouldBe prepared
      memory.rows.toMap shouldBe preparedrows
      memory.starts shouldBe 2
      memory.next = _observed(ProcessExecutionTermination.Exited(0))
      val published = take(ensureConfirmedFailureSuccessorC(input, target, "actor", permit, memory))
      val rows = memory.rows.toMap
      val observations = memory.sourceObservations
      val collected = take(_collect_())
      Then("the original candidate identifies only the old failure and the captured candidate identifies the qualified chain")
      input should not be LocalPublicationRuntime.confirmedFailureInput(session, P.candidate, target, permit)
      prepared.status shouldBe "not-started"
      collected shouldBe published
      collected.status shouldBe "published"
      collected.request.input shouldBe input
      memory.rows.toMap shouldBe rows
      memory.sourceObservations shouldBe observations
      memory.starts shouldBe 3
      collectConfirmedFailureSuccessorC(input, target, "actor", permit.copy(processPolicy = "{\"program\":2}"), memory).isSuccess shouldBe false
      collectConfirmedFailureSuccessorC(input, target, "actor", permit.copy(direction = ContextReference(session, "31")), memory).isSuccess shouldBe false
    }

    "reject an exact request identity created through ordinary publication without its version-two qualification" in {
      Given("CB-M3-02: a caller can choose even the exact qualified request name through ordinary publication")
      import PrimaryPublicationContinuationSpecificationFixture as P
      val memory = new Memory
      val session = "same-retained-session"
      val target = _target.copy(beforeChecks = true)
      memory.next = _observed(ProcessExecutionTermination.Exited(7))
      val failed = take(ensurePrerequisiteC(LocalPublicationRuntime.prerequisiteInput(session, P.candidate, target), target, "actor", memory))
      val permit = _failure_permit(failed)
      val input = LocalPublicationRuntime.confirmedFailureInput(session, P.currentCandidate, target, permit)
      When("the ordinary route saves that request without the owning primary qualification")
      take(ensureC(input, target, "actor", memory)).status shouldBe "failed"
      val rows = memory.rows.toMap
      val collected = LocalPublicationRuntime.collectPrimaryPrerequisiteC(session, "actor", P.candidate,
        P.currentCandidate, target, Some(permit), memory)
      Then("the same text identity supplies no qualified authority and collection remains passive")
      collected.isSuccess shouldBe false
      memory.rows.toMap shouldBe rows
      memory.starts shouldBe 2
    }

    "refuse incomplete qualification and request writes even while the old failure remains latest" in {
      Given("CB-M3-01/02: reservation is interrupted before its request or target-wide attempt write")
      import PrimaryPublicationContinuationSpecificationFixture as P
      val session = "same-retained-session"
      val target = _target.copy(beforeChecks = true)
      Vector(false, true).foreach { afterrequest =>
        var interrupted = false
        val memory = new Memory {
          override def createC(key: String, value: Json): Consequence[Unit] =
            if (interrupted && (if (afterrequest) key.startsWith("local-publication-target:") else key.endsWith(":request"))) {
              interrupted = false
              Consequence.stateConflict("SPECIFICATION interrupted primary reservation")
            } else super.createC(key, value)
        }
        memory.next = _observed(ProcessExecutionTermination.Exited(7))
        val failed = take(ensurePrerequisiteC(LocalPublicationRuntime.prerequisiteInput(session, P.candidate, target), target, "actor", memory))
        val permit = _failure_permit(failed)
        val input = LocalPublicationRuntime.confirmedFailureInput(session, P.currentCandidate, target, permit)
        interrupted = true
        When("advance retains only part of its immutable qualification and passive collection resumes")
        ensureConfirmedFailureSuccessorC(input, target, "actor", permit, memory).isSuccess shouldBe false
        val rows = memory.rows.toMap
        val collected = LocalPublicationRuntime.collectPrimaryPrerequisiteC(session, "actor", P.candidate,
          P.currentCandidate, target, Some(permit), memory)
        Then("the old latest failure cannot disguise a partial reservation as unused authority")
        take(collectLatestC(LatestCollectionInput(target.identity, session), target, "actor", memory)) shouldBe Some(failed)
        collected.isSuccess shouldBe false
        memory.rows.toMap shouldBe rows
        memory.starts shouldBe 1
      }
    }
  }

  "Qualified uncertain publication successor" should afterWord(
    "in spec:local-publication-qualified-successor, example:E1,E2,E3,E4,E5,E6,E7, rules:R1,R2,R3, phase:M3-UNKNOWN323-PUBLICATION") {
    "E1 retain intent-only uncertainty and refuse ordinary permission" in {
      Given("LocalPublicationSpec.scala E1 R1: an original prerequisite intent with no terminal result")
      val m = new Memory
      val previous = _unknown_prerequisite(m)
      val before = take(collectC(previous.input, _target, "actor", m)).get
      val observations = m.sourceObservations
      val rows = m.rows.toMap
      When("the original owner collects that request and latest attempt")
      val latest = take(collectLatestC(LatestCollectionInput(_target.identity, "same-retained-session"),
        _target, "actor", m))
      val original = take(collectC(previous.input, _target, "actor", m))
      Then("both collectors preserve the actual original UNKNOWN without source reads or execution")
      before.status shouldBe "uncertain"
      original shouldBe Some(before)
      latest shouldBe original
      m.rows.toMap shouldBe rows
      m.sourceObservations shouldBe observations
      m.starts shouldBe 1
      When("an ordinary new request or resumed prerequisite seeks another effect")
      val ordinary = take(ensureC(_successor_input("ordinary"), _target, "actor", m))
      val resumed = take(ensurePrerequisiteC(Input("unknown-prerequisite", _target.identity,
        Some("same-retained-session")), _target, "actor", m))
      Then("ordinary admission retains UNKNOWN and creates no successor execution")
      ordinary.status shouldBe "uncertain"
      resumed.status shouldBe "uncertain"
      m.starts shouldBe 1
    }

    "retain a standalone UNKNOWN while collecting one qualified successor" in {
      Given("an explicit standalone request with an intent and no terminal result")
      val m = new Memory
      val originalInput = Input("standalone-original", _target.identity, explicit = true)
      val original = take(ensureC(originalInput, _target, "actor", m)).request
      m.rows.remove(_request_key(original) + ":result")
      val unknown = take(collectC(originalInput, _target, "actor", m)).get
      val oldFacts = m.rows.toMap
      take(describeStandaloneUnknownC(originalInput, _target, "actor", m)) shouldBe (unknown -> _clean)
      describeStandaloneUnknownC(originalInput, _target, "other-actor", m).isFaillure shouldBe true
      val successor = Input("standalone-successor", _target.identity)
      val permit = _successor(original)
      ensureQualifiedSuccessorC(successor, _target, "other-actor", permit, m).isFaillure shouldBe true
      ensureQualifiedSuccessorC(successor, _target, "actor",
        _successor(original, _clean.copy(dirty = Vector(Change("src/change", "M", " ")))), m)
        .isFaillure shouldBe true
      m.starts shouldBe 1
      When("the independently admitted Direction supplies the distinct successor")
      val result = take(ensureQualifiedSuccessorC(successor, _target, "actor", permit, m))
      Then("recollection preserves both actual identities and never repeats the effect")
      result.status shouldBe "published"
      take(ensureQualifiedSuccessorC(successor, _target, "actor", permit, m)) shouldBe result
      take(collectC(successor, _target, "actor", m)) shouldBe Some(result)
      take(collectC(originalInput, _target, "actor", m)) shouldBe Some(unknown)
      unknown.status shouldBe "uncertain"
      oldFacts.foreach { (key, value) => m.rows(key) shouldBe value }
      m.starts shouldBe 2
      describeStandaloneUnknownC(originalInput, _target, "actor", m).isFaillure shouldBe true
      ensureQualifiedSuccessorC(successor.copy(requestIdentity = "stale"), _target, "actor", permit, m)
        .isFaillure shouldBe true
      m.starts shouldBe 2
    }

    "E2 execute one exactly bound successor and collect its retained result after later attempts" in {
      Given("LocalPublicationSpec.scala E2 R1,R2: a latest UNKNOWN and an independently admitted runtime Direction")
      val m = new Memory
      val previous = _unknown_prerequisite(m)
      val permit = _successor(previous)
      val input = _successor_input()
      val oldfacts = m.rows.toMap
      When("the owning Direction supplies its distinct nonexplicit successor")
      val result = take(ensureQualifiedSuccessorC(input, _target, "actor", permit, m))
      Then("one actual typed publication succeeds and the original immutable facts remain")
      result.status shouldBe "published"
      result.request.input shouldBe input
      result.request.input.explicit shouldBe false
      result.request.source shouldBe _clean
      m.starts shouldBe 2
      oldfacts.foreach { (key, value) => m.rows(key) shouldBe value }
      val saved = m.rows.toMap
      val observations = m.sourceObservations
      When("the same input and Direction are repeated and collected")
      val repeated = take(ensureQualifiedSuccessorC(input, _target, "actor", permit, m))
      val collected = take(collectC(input, _target, "actor", m))
      Then("the exact retained result is returned without new source observation or writes")
      repeated shouldBe result
      collected shouldBe Some(result)
      m.rows.toMap shouldBe saved
      m.sourceObservations shouldBe observations
      m.starts shouldBe 2
      When("a later foreign publication completes and the old Direction arrives again")
      take(ensureC(Input("later-independent", _target.identity, Some("foreign-session"), explicit = true),
        _target, "foreign-actor", m)).status shouldBe "published"
      val laterobservations = m.sourceObservations
      take(ensureQualifiedSuccessorC(input, _target, "actor", permit, m)) shouldBe result
      ensureQualifiedSuccessorC(_successor_input("stale-after-foreign"), _target, "actor", permit, m)
        .isFaillure shouldBe true
      Then("delayed collection returns its historical result without adopting the later effect")
      m.starts shouldBe 3
      m.sourceObservations shouldBe laterobservations
      take(collectC(previous.input, _target, "actor", m)).get.status shouldBe "uncertain"
    }

    "E3 reject crossed identities sources purposes and Directions before any effect" in {
      Given("LocalPublicationSpec.scala E3 R1: an actual latest UNKNOWN with exact target and Session binding")
      val m = new Memory
      val previous = _unknown_prerequisite(m)
      val input = _successor_input()
      val permit = _successor(previous)
      val rows = m.rows.toMap
      val cases = Vector(
        (input.copy(ownerSessionId = Some("foreign-session")), _target, "actor", permit),
        (input.copy(ownerSessionId = None), _target, "actor", permit),
        (input.copy(targetIdentity = "foreign-target"), _target, "actor", permit),
        (input, _target.copy(workspace = "foreign-workspace"), "actor", permit),
        (input, _target, "foreign-actor", permit),
        (input.copy(explicit = true), _target, "actor", permit),
        (input.copy(answer = Some(Answer("generic", true, "not an admission"))), _target, "actor", permit),
        (previous.input, _target, "actor", permit),
        (input, _target, "actor", permit.copy(direction = ContextReference(" ", "revision-1"))),
        (input, _target, "actor", permit.copy(direction = ContextReference("direction", " revision-1"))),
        (input, _target, "actor", permit.copy(previous = previous.copy(input = previous.input.copy(explicit = true)))),
        (input, _target, "actor", permit.copy(previous = previous.copy(input = previous.input.copy(requestIdentity = "ordinary")))),
        (input, _target, "actor", permit.copy(previous = previous.copy(reason = "foreign retained request"))),
        (input, _target, "actor", permit.copy(source = _clean.copy(head = "invalid"))),
        (input, _target, "actor", permit.copy(source = _clean.copy(tree = "c" * 40))))
      When("crossed or malformed internal successors are supplied")
      val refused = cases.map { (selected, target, participant, successor) =>
        ensureQualifiedSuccessorC(selected, target, participant, successor, m)
      }
      Then("every crossed binding refuses without retaining a request or executing")
      refused.foreach(_.isFaillure shouldBe true)
      m.rows.toMap shouldBe rows
      m.starts shouldBe 1
      When("the actual source drifts after admission")
      m.source = _clean.copy(tree = "d" * 40)
      val drifted = ensureQualifiedSuccessorC(input, _target, "actor", permit, m)
      Then("the admitted source cannot execute against changed native inputs")
      drifted.isFaillure shouldBe true
      m.rows.toMap shouldBe rows
      m.starts shouldBe 1
      When("the exact source returns and a different Direction tries the already retained successor identity")
      m.source = _clean
      take(ensureQualifiedSuccessorC(input, _target, "actor", permit, m)).status shouldBe "published"
      val saved = m.rows.toMap
      val observations = m.sourceObservations
      val crossed = ensureQualifiedSuccessorC(input, _target, "actor",
        permit.copy(direction = permit.direction.copy(revision = "revision-2")), m)
      Then("the immutable Direction binding refuses even when all other fields match")
      crossed.isFaillure shouldBe true
      ensureC(input, _target, "actor", m).isFaillure shouldBe true
      m.rows.toMap shouldBe saved
      m.sourceObservations shouldBe observations
      m.starts shouldBe 2
    }

    "E4 reserve the next target append once under competing and duplicate calls" in {
      Given("LocalPublicationSpec.scala E4 R2: two admitted callers compete at immutable target reservation")
      var competing = Option.empty[Consequence[Result]]
      var duplicate = Option.empty[Consequence[Result]]
      var armed = false
      var permit = Option.empty[QualifiedSuccessor]
      val m = new Memory {
        override def createC(key: String, value: Json): Consequence[Unit] = {
          if (armed && key == "local-publication-target:producer:2") {
            armed = false
            competing = Some(ensureQualifiedSuccessorC(_successor_input("competing-successor"), _target,
              "actor", permit.get, this))
            duplicate = Some(ensureQualifiedSuccessorC(_successor_input(), _target, "actor", permit.get, this))
          }
          super.createC(key, value)
        }
      }
      val previous = _unknown_prerequisite(m)
      permit = Some(_successor(previous))
      armed = true
      When("a second caller reserves the same exact ordinal before the first immutable create completes")
      val lost = ensureQualifiedSuccessorC(_successor_input(), _target, "actor", permit.get, m)
      Then("the unique target append permits exactly one publication and never replays the loser")
      lost.isFaillure shouldBe true
      take(competing.get).status shouldBe "published"
      duplicate.get.isFaillure shouldBe true
      m.starts shouldBe 2
      ensureQualifiedSuccessorC(_successor_input(), _target, "actor", permit.get, m).isFaillure shouldBe true
      m.starts shouldBe 2
    }

    "E5 retain UNKNOWN after interruption at reservation or intent without replay" in {
      Given("LocalPublicationSpec.scala E5 R2: an interruption after saving the successor reservation or intent")
      Vector(":intent", ":result").foreach { suffix =>
        var armed = false
        val m = new Memory {
          override def createC(key: String, value: Json): Consequence[Unit] =
            if (armed && key == "local-publication:actor:qualified-successor" + suffix)
              Consequence.stateConflict("fixture-owned interrupted write")
            else super.createC(key, value)
        }
        val previous = _unknown_prerequisite(m)
        val permit = _successor(previous)
        val input = _successor_input()
        armed = true
        When("the response is interrupted and the same Direction resumes repeatedly")
        ensureQualifiedSuccessorC(input, _target, "actor", permit, m).isFaillure shouldBe true
        val rows = m.rows.toMap
        val observations = m.sourceObservations
        val starts = m.starts
        val repeated = Vector.fill(2)(take(ensureQualifiedSuccessorC(input, _target, "actor", permit, m)))
        val collected = take(collectC(input, _target, "actor", m)).get
        val latest = take(collectLatestC(LatestCollectionInput(_target.identity, "same-retained-session"),
          _target, "actor", m)).get
        Then("reservation and intent interruptions both remain UNKNOWN with no writes source reads or replay")
        repeated.map(_.status) shouldBe Vector("uncertain", "uncertain")
        collected shouldBe repeated.head
        latest shouldBe collected
        starts shouldBe (if (suffix == ":intent") 1 else 2)
        m.starts shouldBe starts
        m.rows.toMap shouldBe rows
        m.sourceObservations shouldBe observations
        ensureC(input, _target, "actor", m).isFaillure shouldBe true
        m.starts shouldBe starts
      }
    }

    "E6 retain failed unknown and nonstarted successors without authorizing another successor" in {
      Given("LocalPublicationSpec.scala E6 R3: one Direction independently admits exactly one successor")
      val cases = Vector(_observed(ProcessExecutionTermination.Exited(8)) -> "failed",
        _observed(ProcessExecutionTermination.TimedOut) -> "uncertain",
        _observed(ProcessExecutionTermination.NotStarted) -> "not-started")
      cases.foreach { (attempt, status) =>
        val m = new Memory
        val previous = _unknown_prerequisite(m)
        val permit = _successor(previous)
        val input = _successor_input()
        m.next = attempt
        When("the successor produces an actual non-success outcome and its Direction repeats")
        val first = take(ensureQualifiedSuccessorC(input, _target, "actor", permit, m))
        val rows = m.rows.toMap
        val observations = m.sourceObservations
        take(ensureQualifiedSuccessorC(input, _target, "actor", permit, m)) shouldBe first
        take(collectC(input, _target, "actor", m)) shouldBe Some(first)
        Then("the exact terminal outcome is retained without a preparation or second execution")
        first.status shouldBe status
        first.nextPreparation shouldBe None
        m.rows.toMap shouldBe rows
        m.sourceObservations shouldBe observations
        m.starts shouldBe 2
        When("the old permit is reused for another successor after that newer actual attempt")
        val additional = ensureQualifiedSuccessorC(_successor_input("unadmitted-next"), _target, "actor", permit, m)
        Then("the previous permit is stale and cannot authorize any additional attempt")
        additional.isFaillure shouldBe true
        m.rows.toMap shouldBe rows
        m.starts shouldBe 2
      }
    }

    "E7 accept an actual uncertain outcome while refusing terminal or unstarted previous requests" in {
      Given("LocalPublicationSpec.scala E7 R1,R3: a prerequisite with an actual typed uncertain process outcome")
      val m = new Memory
      val originalinput = Input("unknown-prerequisite", _target.identity, Some("same-retained-session"))
      m.next = _observed(ProcessExecutionTermination.TimedOut)
      val original = take(ensurePrerequisiteC(originalinput, _target, "actor", m))
      original.status shouldBe "uncertain"
      m.next = _observed(ProcessExecutionTermination.Exited(0))
      When("the independently admitted Direction identifies that exact uncertain previous request")
      val successful = take(ensureQualifiedSuccessorC(_successor_input(), _target, "actor",
        _successor(original.request), m))
      Then("one actual successor succeeds while the previous uncertain result is unchanged")
      successful.status shouldBe "published"
      m.starts shouldBe 2
      take(collectC(original.request.input, _target, "actor", m)) shouldBe Some(original)

      Given("a successful failed nonstarted or reservation-only previous prerequisite")
      Vector("published", "failed", "not-started", "prepared").foreach { status =>
        val retained = new Memory
        retained.next = status match {
          case "failed" => _observed(ProcessExecutionTermination.Exited(3))
          case "not-started" => _observed(ProcessExecutionTermination.NotStarted)
          case _ => _observed(ProcessExecutionTermination.Exited(0))
        }
        val prior = take(ensurePrerequisiteC(originalinput, _target, "actor", retained))
        if (status == "prepared") {
          retained.rows.remove(_request_key(prior.request) + ":result")
          retained.rows.remove(_request_key(prior.request) + ":intent")
        }
        val rows = retained.rows.toMap
        val observations = retained.sourceObservations
        When("a typed successor claims that non-uncertain previous request")
        val refused = ensureQualifiedSuccessorC(_successor_input(), _target, "actor",
          _successor(prior.request), retained)
        Then("a typed value supplies no permission to replace a terminal or merely prepared publication")
        refused.isFaillure shouldBe true
        retained.rows.toMap shouldBe rows
        retained.sourceObservations shouldBe observations
        retained.starts shouldBe 1
      }
    }
  }

  /** Invoked by the selected completion suite; all effect observations are fixture-owned. */
  def qualifyDeliveryContinuation(narrator: GivenWhenThen): Unit = {
    narrator.Given("a delivery publication whose actual process ended with a nonzero exit")
    val m = new Memory
    val input = Input("retained-delivery", _target.identity, Some("same-retained-session"))
    m.next = _observed(ProcessExecutionTermination.Exited(9))
    val failed = take(ensureDeliveryC(input, _target, "actor", m))
    failed.status shouldBe "failed"
    narrator.When("the same delivery resumes and the separately retained successor succeeds")
    m.next = _observed(ProcessExecutionTermination.Exited(0))
    val successful = take(ensureDeliveryC(input, _target, "actor", m))
    successful.status shouldBe "published"
    take(ensureDeliveryC(input, _target, "actor", m)) shouldBe successful
    narrator.Then("the failed result remains collectible and successful publication is not replayed")
    m.starts shouldBe 2
    take(collectC(input, _target, "actor", m)) shouldBe Some(failed)

    narrator.Given("a delivery whose execution intent has no retained result")
    val pending = new Memory
    val original = take(ensureDeliveryC(input, _target, "actor", pending))
    val resultKey = pending.rows.collectFirst { case (key, value) if key.endsWith(":result") &&
      value.hcursor.downField("request").get[Input]("input").toOption.contains(original.request.input) => key }.get
    pending.rows.remove(resultKey)
    narrator.When("delivery resumes without an actual terminal process result")
    val uncertain = take(ensureDeliveryC(input, _target, "actor", pending))
    narrator.Then("uncertainty remains retained and no second publication starts")
    uncertain.status shouldBe "uncertain"
    pending.starts shouldBe 1
  }

  "Latest local publication collection" should {
    "return the latest actual append rather than request identity order or an old successful source" in {
      Given("an earlier successful publication and a later failed attempt with a lexically older request identity")
      val m = new Memory
      val first = _ensure(m, "z-first")
      m.next = _observed(ProcessExecutionTermination.Exited(7))
      val latest = _ensure(m, "a-last", explicit = true)
      val retained = m.rows.toMap
      val observations = m.sourceObservations
      val starts = m.starts
      val ids = m.ids
      When("the same owner repeatedly collects the declared target without supplying a request identity")
      val input = LatestCollectionInput(_target.identity, "same-retained-session")
      val reads = Vector.fill(3)(take(collectLatestC(input, _target, "actor", m)))
      Then("each read returns the exact later saved request and failure with no writes, source observation or execution")
      reads shouldBe Vector.fill(3)(Some(latest))
      latest.request.input.requestIdentity shouldBe "a-last"
      latest.status shouldBe "failed"
      first.status shouldBe "published"
      take(collectC(first.request.input, _target, "actor", m)) shouldBe Some(first)
      m.rows.toMap shouldBe retained
      m.sourceObservations shouldBe observations
      m.starts shouldBe starts
      m.ids shouldBe ids
    }

    "preserve absence preparation uncertainty and actual success through the original collector" in {
      Given("no actual target attempt")
      val absent = new Memory
      val input = LatestCollectionInput(_target.identity, "same-retained-session")
      When("latest collection has no target index")
      val missing = take(collectLatestC(input, _target, "actor", absent))
      Then("it is absent without acquiring source or executing")
      missing shouldBe None
      absent.sourceObservations shouldBe 0
      absent.starts shouldBe 0

      Given("an actual successful attempt and interruptions before and after its saved intent")
      val m = new Memory
      val published = _ensure(m)
      val resultkey = "local-publication:actor:request:result"
      val intentkey = "local-publication:actor:request:intent"
      val observations = m.sourceObservations
      When("the retained successful result is collected")
      val success = take(collectLatestC(input, _target, "actor", m))
      Then("the original result and request are returned exactly")
      success shouldBe Some(published)
      When("the actual result is missing but its intent remains")
      m.rows.remove(resultkey)
      val uncertain = take(collectLatestC(input, _target, "actor", m)).get
      Then("the original request remains uncertain without manufactured success")
      uncertain.status shouldBe "uncertain"
      uncertain.request shouldBe published.request
      When("the target append and request exist but effect intent was never saved")
      m.rows.remove(intentkey)
      val preparedrows = m.rows.toMap
      val prepared = take(collectLatestC(input, _target, "actor", m)).get
      Then("only that no-intent state is prepared and reads cause no effects")
      prepared.status shouldBe "prepared"
      prepared.request shouldBe published.request
      m.rows.toMap shouldBe preparedrows
      m.sourceObservations shouldBe observations
      m.starts shouldBe 1
    }

    "follow retained nonstart preparations without starting the next preparation" in {
      Given("a confirmed nonstart followed by a retained successful preparation under one original request")
      val m = new Memory
      m.next = _observed(ProcessExecutionTermination.NotStarted)
      val first = _ensure(m)
      m.next = _observed(ProcessExecutionTermination.Exited(0))
      val last = _ensure(m)
      val input = LatestCollectionInput(_target.identity, "same-retained-session")
      val rows = m.rows.toMap
      val observations = m.sourceObservations
      When("latest collection resolves the original saved request through its actual preparation chain")
      val collected = take(collectLatestC(input, _target, "actor", m))
      Then("it returns the real successful preparation while preserving the original identity and all facts")
      collected shouldBe Some(last)
      collected.get.request shouldBe first.request
      m.rows.toMap shouldBe rows
      m.sourceObservations shouldBe observations
      m.starts shouldBe 2
    }

    "reject a newer owner or participant rather than finding a convenient older attempt" in {
      Given("an earlier owned success and a later target attempt owned by a different Session and participant")
      val m = new Memory
      _ensure(m, "older-owned")
      val foreign = take(ensureC(Input("newer-foreign", _target.identity, Some("foreign-session"), explicit = true),
        _target, "foreign-actor", m))
      val retained = m.rows.toMap
      val observations = m.sourceObservations
      val reads = scala.collection.mutable.ArrayBuffer.empty[String]
      val readonly = new Port {
        def loadC(key: String) = { reads += key; m.loadC(key) }
        def createC(key: String, value: Json) = fail("Latest collection must not write")
        def sourceC(target: Target) = fail("Latest collection must not inspect source")
        def executeC(target: Target) = fail("Latest collection must not execute")
        def newIdentity() = fail("Latest collection must not allocate identities")
      }
      When("the old owner, a wrong owner and a wrong participant each request the latest attempt")
      val rejected = Vector(
        collectLatestC(LatestCollectionInput(_target.identity, "same-retained-session"), _target, "actor", readonly),
        collectLatestC(LatestCollectionInput(_target.identity, "wrong-session"), _target, "foreign-actor", readonly),
        collectLatestC(LatestCollectionInput(_target.identity, "foreign-session"), _target, "wrong-actor", readonly),
        collectLatestC(LatestCollectionInput("wrong-target", "foreign-session"), _target, "foreign-actor", readonly))
      Then("all refuse before intent or result disclosure and no older matching request is selected")
      rejected.foreach(_.isSuccess shouldBe false)
      reads.forall(_.startsWith("local-publication-target:")) shouldBe true
      m.rows.toMap shouldBe retained
      m.sourceObservations shouldBe observations
      m.starts shouldBe 2
      When("the actual latest owner and participant collect")
      val actual = take(collectLatestC(LatestCollectionInput(_target.identity, "foreign-session"), _target, "foreign-actor", readonly))
      Then("only that exact latest request is disclosed")
      actual shouldBe Some(foreign)
    }

    "reject crossed retained target request result and intent bindings" in {
      Given("a valid indexed attempt with separately crossed retained facts")
      val input = LatestCollectionInput(_target.identity, "same-retained-session")
      val mutations: Vector[(Memory, Result) => Unit] = Vector(
        (m, r) => m.rows("local-publication-target:producer:1") = Json.obj(
          "key" -> "local-publication:actor:request".asJson,
          "request" -> r.request.copy(target = _target.copy(component = "org.example.Other")).asJson),
        (m, r) => m.rows("local-publication:actor:request:request") = r.request.copy(reason = "crossed").asJson,
        (m, r) => m.rows("local-publication:actor:request:result") = r.copy(request = r.request.copy(reason = "crossed")).asJson,
        (m, r) => m.rows("local-publication:actor:request:intent") = r.request.copy(participant = "crossed").asJson)
      When("latest collection encounters each crossed fact")
      val rejected = mutations.map { mutate =>
        val m = new Memory
        val saved = _ensure(m)
        mutate(m, saved)
        collectLatestC(input, _target, "actor", m)
      }
      Then("no mismatched original request, effect intent or result can be returned")
      rejected.foreach(_.isSuccess shouldBe false)
    }

    "strictly decode only required nonblank strings and reject duplicate wire fields" in {
      Given("the generated latest operation and its exact required target and Session identities")
      val service = LocalPublicationService.bind(None, (_, _) => fail("Request decoding must not read a Session"))
      val operation = service.operations.operations.find(_.name == "collectLatestLocalPublication").get
      val valid = Json.obj("targetIdentity" -> _target.identity.asJson, "ownerSessionId" -> "same-retained-session".asJson)
      def _request_(value: Any) = ProtocolRequest.of(component = SmWorkflowComponent.componentId.name,
        service = service.name, operation = operation.name, properties = List(Property("input", value, None)))
      val malformed = Vector(Json.Null, Json.arr(), Json.obj(),
        valid.mapObject(_.remove("targetIdentity")), valid.mapObject(_.remove("ownerSessionId")),
        valid.mapObject(_.add("requestIdentity", "guessed".asJson)), valid.mapObject(_.add("explicit", true.asJson)),
        valid.mapObject(_.add("ownerSessionId", Json.Null)), valid.mapObject(_.add("targetIdentity", Json.Null)),
        valid.mapObject(_.add("ownerSessionId", 1.asJson)), valid.mapObject(_.add("targetIdentity", false.asJson)),
        valid.mapObject(_.add("ownerSessionId", " \t".asJson)), valid.mapObject(_.add("targetIdentity", "".asJson)))
      val duplicate = Record.empty.copy(fields = Vector(Field("targetIdentity", Field.Value.Single(_target.identity)),
        Field("ownerSessionId", Field.Value.Single("same-retained-session")),
        Field("ownerSessionId", Field.Value.Single("another-session"))))
      val duplicatejson = "{\"targetIdentity\":\"producer\",\"ownerSessionId\":\"same-retained-session\",\"ownerSessionId\":\"another-session\"}"
      When("normal operation request creation decodes valid, malformed and duplicate representations")
      val accepted = operation.createOperationRequest(_request_(valid.noSpaces))
      val rejected = malformed.map(value => operation.createOperationRequest(_request_(value.noSpaces))) ++ Vector(
        operation.createOperationRequest(_request_(duplicate)), operation.createOperationRequest(_request_(duplicatejson)))
      Then("only the exact valid contract is admitted without opening a Session or performing publication work")
      accepted.isSuccess shouldBe true
      rejected.foreach(_.isSuccess shouldBe false)
      ThreeWorkflowLauncherAssembly.publishedMcpOperations should contain("LocalPublicationService.collectLatestLocalPublication")
    }
  }

  "Historical publication scheduling" should {
    "publish changed source once across either scheduling flag without rewriting history" in {
      Vector(_target.copy(beforeChecks = true), _target.copy(beforeSync = true),
        _target.copy(beforeChecks = true, beforeSync = true)).foreach { target =>
        Given("a retained successful publication before the host changes only its scheduling flags")
        val m = new Memory
        val original = _ensure(m)
        val history = m.rows.toMap.map { (key, value) => key -> value.noSpaces }
        m.source = Source("c" * 40, "d" * 40, Vector.empty)
        val input = original.request.input.copy(requestIdentity = "changed-source")
        When("a new request ensures the changed source with the new schedule and is recollected")
        val published = take(ensureC(input, target, "actor", m))
        val repeated = take(ensureC(input, target, "actor", m))
        val collected = take(collectC(original.request.input, _target, "actor", m))
        Then("exactly one fresh actual publication retains the new full target and the old result remains passive")
        published.status shouldBe "published"
        published.request.target shouldBe target
        published.request.source shouldBe m.source
        repeated shouldBe published
        collected shouldBe Some(original)
        m.starts shouldBe 2
        m.rows.keys.count(_.startsWith("local-publication-target:")) shouldBe 2
        history.foreach { (key, bytes) => m.rows(key).noSpaces shouldBe bytes }
      }
    }

    "skip the same clean source when only scheduling changes" in {
      Vector(_target.copy(beforeChecks = true), _target.copy(beforeSync = true),
        _target.copy(beforeChecks = true, beforeSync = true)).foreach { target =>
        Given("successful evidence for the same clean source under the original schedule")
        val m = new Memory
        val original = _ensure(m)
        val history = m.rows.toMap.map { (key, value) => key -> value.noSpaces }
        When("a new request selects either or both prerequisite scheduling flags")
        val skipped = take(ensureC(original.request.input.copy(requestIdentity = "same-source"), target, "actor", m))
        Then("the retained source success makes publication unnecessary without another actual attempt")
        skipped.status shouldBe "unnecessary"
        skipped.request.target shouldBe target
        m.starts shouldBe 1
        m.rows.keys.count(_.startsWith("local-publication-target:")) shouldBe 1
        history.foreach { (key, bytes) => m.rows(key).noSpaces shouldBe bytes }
      }
    }

    "reject a changed stable target field before executing or saving a new request" in {
      Vector(_target.copy(component = "org.example.Other"),
        _target.copy(workspace = "other-workspace"),
        _target.copy(dependency = Some("other-dependency"))).foreach { target =>
        Given("an actual publication indexed by the same target identity with different effect bindings")
        val m = new Memory
        val original = _ensure(m)
        val history = m.rows.toMap
        m.source = Source("c" * 40, "d" * 40, Vector.empty)
        When("a fresh request changes component, workspace or dependency under that identity")
        val rejected = ensureC(original.request.input.copy(requestIdentity = "crossed-target"), target, "actor", m)
        Then("historical traversal rejects the mismatch without executing or mutating retained rows")
        rejected.isFaillure shouldBe true
        m.starts shouldBe 1
        m.rows.toMap shouldBe history
      }
    }

    "keep unknown effects unreplayed across scheduling changes" in {
      Vector(false, true).foreach { missingresult =>
        Given("an actual UNKNOWN publication or its intent with a missing terminal result")
        val m = new Memory
        m.next = _observed(ProcessExecutionTermination.TerminationUnconfirmed)
        val original = _ensure(m)
        original.status shouldBe "uncertain"
        if (missingresult) m.rows.remove(_request_key(original.request) + ":result")
        val history = m.rows.toMap.map { (key, value) => key -> value.noSpaces }
        val target = _target.copy(beforeChecks = true, beforeSync = true)
        m.source = Source("c" * 40, "d" * 40, Vector.empty)
        m.next = _observed(ProcessExecutionTermination.Exited(0))
        val input = original.request.input.copy(requestIdentity = "new-schedule")
        When("a new request and its repeat encounter the old uncertainty under the new schedule")
        val blocked = take(ensureC(input, target, "actor", m))
        val repeated = take(ensureC(input, target, "actor", m))
        val collected = take(collectC(original.request.input, _target, "actor", m)).get
        Then("uncertainty remains retained and neither source nor scheduling changes authorize execution")
        blocked.status shouldBe "uncertain"
        blocked.request.target shouldBe target
        repeated shouldBe blocked
        collected.status shouldBe "uncertain"
        collected.request shouldBe original.request
        m.starts shouldBe 1
        m.rows.keys.count(_.startsWith("local-publication-target:")) shouldBe 1
        history.foreach { (key, bytes) => m.rows(key).noSpaces shouldBe bytes }
      }
    }

    "retain exact full target bindings for request replay and collection" in {
      Vector(_target.copy(beforeChecks = true), _target.copy(beforeSync = true)).foreach { target =>
        Given("an original request whose retained full target has different scheduling flags")
        val m = new Memory
        val original = _ensure(m)
        val history = m.rows.toMap
        val observations = m.sourceObservations
        When("replay, original collection and latest collection use the changed schedule")
        val replay = ensureC(original.request.input, target, "actor", m)
        val collected = collectC(original.request.input, target, "actor", m)
        val latest = collectLatestC(LatestCollectionInput(target.identity, "same-retained-session"), target, "actor", m)
        Then("all refuse the crossed request binding without observing source or changing history")
        replay.isFaillure shouldBe true
        collected.isFaillure shouldBe true
        latest.isFaillure shouldBe true
        m.starts shouldBe 1
        m.sourceObservations shouldBe observations
        m.rows.toMap shouldBe history
      }
    }
  }

  "The standard repository publication history" should {
    "resolve the generic label and one declared component against retained attempts" in {
      Given("a successful ordinary publication using the generic component label")
      val memory = new Memory
      val generic = _repository_target
      val named = generic.copy(component = "org.example.Producer")
      memory.next = _observed(ProcessExecutionTermination.Exited(0), generic.workspace)
      val initial = Input("ordinary-publication", generic.identity, explicit = true)
      val original = take(ensureC(initial, generic, "actor", memory))
      val delegated = Input("delegated-publication", named.identity)

      When("delegated publication first observes the same clean source and later observes a new commit")
      val reused = take(ensureDeliveryC(delegated, named, "actor", memory))
      memory.source = Source("c" * 40, "d" * 40, Vector.empty)
      val changed = delegated.copy(requestIdentity = "delegated-new-source")
      val published = take(ensureDeliveryC(changed, named, "actor", memory))
      val ordinary = take(ensureC(Input("ordinary-new-source", generic.identity), generic, "actor", memory))
      val crossed = ensureC(Input("different-component", named.identity), named.copy(component = "org.example.Other"),
        "actor", memory)

      Then("the same clean source is reused, a new commit is published once, and a distinct component is refused")
      reused.status shouldBe "unnecessary"
      reused.request.target shouldBe named
      reused.request.source shouldBe original.request.source
      published.status shouldBe "published"
      published.request.target shouldBe named
      published.request.source shouldBe memory.source
      ordinary.status shouldBe "unnecessary"
      take(collectC(initial, generic, "actor", memory)) shouldBe Some(original)
      crossed.isSuccess shouldBe false
      memory.starts shouldBe 2
    }

    "retain unresolved effects across the generic and declared component forms" in {
      Given("an ordinary publication whose execution has no confirmed outcome")
      val memory = new Memory
      val generic = _repository_target
      val named = generic.copy(component = "org.example.Producer")
      memory.next = _observed(ProcessExecutionTermination.TerminationUnconfirmed, generic.workspace)
      val initial = Input("ordinary-uncertain", generic.identity, explicit = true)
      val original = take(ensureC(initial, generic, "actor", memory))

      When("the declared component requests publication for a new clean commit")
      memory.source = Source("c" * 40, "d" * 40, Vector.empty)
      memory.next = _observed(ProcessExecutionTermination.Exited(0), named.workspace)
      val blocked = take(ensureDeliveryC(Input("delegated-after-uncertain", named.identity), named, "actor", memory))

      Then("the request reports the unresolved effect without starting a publisher")
      blocked.status shouldBe "uncertain"
      take(collectC(initial, generic, "actor", memory)) shouldBe Some(original)
      memory.starts shouldBe 1
    }
  }

  "Runtime-owned publication" should {
    "project only canonical version timestamps while preserving semantic and exact text inputs" in {
      Given("a canonical CAR catalog and the publisher's changed offset timestamp")
      val second = "  - version: 0.2.0-SNAPSHOT\n    component: org.example.Producer\n" +
        "    publishedAt: 2026-10-29T03:04:05+09:00\n    file: repository/car/next.car\n"
      When("semantic JSON and the exact original text are projected together")
      val canonical = catalogTimestampOnly(_target.component, _catalog, _timestamp_output)
      val canonicalcrlf = catalogTimestampOnly(_target.component, _catalog.replace("\n", "\r\n"),
        _timestamp_output.replace("\n", "\r\n"))
      val canonicalmulti = catalogTimestampOnly(_target.component, _catalog + second,
        _timestamp_output + second.replace("03:04:05", "04:05:06"))
      Then("canonical timestamp-only changes are accepted for LF, CRLF and multiple versions")
      canonical shouldBe true
      canonicalcrlf shouldBe true
      canonicalmulti shouldBe true
      Given("catalog variants with semantic or noncanonical textual changes")
      val changes = Vector(
        _timestamp_output.replace("producer.car", "different.car"),
        _timestamp_output.replace("0.1.0-SNAPSHOT", "0.2.0-SNAPSHOT"),
        _timestamp_output.replace("0.5.3-SNAPSHOT", "0.5.4-SNAPSHOT"),
        _timestamp_output.replace("org.example.Producer", "org.example.Other"),
        _timestamp_output.replace("2026-10-29T02:03:04Z", "2026-02-30T02:03:04Z"),
        _timestamp_output.replace("kind: car", "kind: car # generated"),
        _timestamp_output.replace("kind: car", "kind:  car"),
        _timestamp_output.replace("    publishedAt:", "   publishedAt:"),
        _timestamp_output.replace("    publishedAt: 2026-10-29T02:03:04Z\n", ""),
        _timestamp_output.replace("    publishedAt: 2026-10-29T02:03:04Z", "    publishedAt: \"2026-10-29T02:03:04Z\""),
        _timestamp_output + "extra: null\n", _timestamp_output.replace("\n", "\r\n"),
        "schemaVersion: 2\nkind: car\nversions: []\n", "not: [valid yaml")
      When("each variant is compared with the actual indexed catalog")
      val variantresults = changes.map(next => catalogTimestampOnly(_target.component, _catalog, next))
      val wrongcomponent = catalogTimestampOnly("wrong-component", _catalog, _timestamp_output)
      val equal = catalogTimestampOnly(_target.component, _catalog, _catalog)
      val absent = catalogTimestampOnly(_target.component, null, _timestamp_output)
      val empty = catalogTimestampOnly(_target.component, "", _timestamp_output)
      Then("every semantic or noncanonical textual change remains an input")
      variantresults.foreach(_ shouldBe false)
      wrongcomponent shouldBe false
      equal shouldBe false
      absent shouldBe false
      empty shouldBe false
      Given("a canonical-looking timestamp line inside block scalar content")
      val block = "description: |\n    publishedAt: 2026-10-29T01:02:03.123+09:00\n"
      When("the same block appears in both catalogs")
      val blockresult = catalogTimestampOnly(_target.component, _catalog + block, _timestamp_output + block)
      Then("it cannot be projected as version timestamp metadata")
      blockresult shouldBe false
      Given("a separate publishedAt field outside the version entries")
      When("that field changes alongside the canonical timestamp")
      val fieldresult = catalogTimestampOnly(_target.component, _catalog + "publishedAt: unchanged\n",
        _timestamp_output + "publishedAt: changed\n")
      Then("its change remains a catalog input")
      fieldresult shouldBe false
    }

    "keep old policy compatibility and reject ambiguous finite catalog bindings" in {
      Given("the existing target configuration with no output policy")
      val base = Json.obj("storeName" -> "workflow".asJson,
        "collection" -> ThreeWorkflowNormalHostFixture.collection("publication_policy").asJson,
        "targets" -> Json.arr(_target.asJson))
      val output = Json.obj("targetIdentity" -> _target.identity.asJson,
        "path" -> _catalog_path.asJson, "selection" -> "publication-catalog".asJson)
      def _selected_(value: Json) = base.mapObject(_.add("catalogOutputs", value))
      When("the normal configured factory resolves absent, empty and explicit finite outputs")
      val basepolicy = take(_policy(base))
      val emptypolicy = take(_policy(_selected_(Json.arr())))
      val outputpolicy = take(_policy(_selected_(Json.arr(output))))
      Then("absent and empty outputs preserve compatibility and the explicit binding is retained exactly")
      basepolicy.catalogOutputs shouldBe Vector.empty
      emptypolicy.catalogOutputs shouldBe Vector.empty
      outputpolicy.catalogOutputs shouldBe Vector(
        LocalPublicationRuntime.CatalogOutput(_target.identity, _catalog_path, "publication-catalog"))
      Given("null, extra-field, invalid and ambiguous catalog bindings")
      val invalid = Vector(Json.Null, Json.obj(), "not-an-array".asJson,
        Json.arr(output, output), Json.fromValues(Vector.fill(17)(output)), Json.arr(Json.Null),
        Json.arr(output.mapObject(_.remove("path"))), Json.arr(output.mapObject(_.add("extra", true.asJson))),
        Json.arr(output.mapObject(_.add("path", Json.Null))),
        Json.arr(output.mapObject(_.add("path", 1.asJson))),
        Json.arr(output.mapObject(_.add("targetIdentity", Json.Null))),
        Json.arr(output.mapObject(_.add("selection", Json.Null))),
        Json.arr(output.mapObject(_.add("targetIdentity", "undeclared".asJson))),
        Json.arr(output.mapObject(_.add("selection", "".asJson))),
        Json.arr(output.mapObject(_.add("selection", "not a selection".asJson))),
        Json.arr(output, output.mapObject(_.add("path", "src/main/catalog/car/other.yaml".asJson)))) ++
        Vector("/src/main/catalog/car/x.yaml", "src/main/catalog/car/../x.yaml", "src/main/catalog/car//x.yaml",
          "src/main/catalog/car/x.yml", "docs/x.yaml", "src/main/catalog/car/./x.yaml")
          .map(path => Json.arr(output.mapObject(_.add("path", path.asJson))))
      When("the normal configured factory resolves each malformed policy")
      val invalidresults = invalid.map(value => _policy(_selected_(value)))
      val extrafield = _policy(base.mapObject(_.add("extra", true.asJson)))
      val extratargetfield = _policy(base.mapObject(_.add("targets", Json.arr(_target.asJson.mapObject(_.add("extra", true.asJson))))))
      Then("nulls, extra fields, invalid paths and selections, undeclared targets and duplicates are rejected")
      invalidresults.foreach(_.isFaillure shouldBe true)
      extrafield.isFaillure shouldBe true
      extratargetfield.isFaillure shouldBe true
    }

    "reuse a prerequisite after timestamp projection but retain actual changed inputs and unknown effects" in {
      Given("a successful clean prerequisite and the same index with timestamp-only worktree output")
      val m = new Memory
      val input = Input("catalog-prerequisite", _target.identity)
      val original = take(ensurePrerequisiteC(input, _target, "actor", m))
      // sourceC omits only the qualified output; the index and HEAD stay exact.
      m.source = _clean
      When("the owning prerequisite sees that projected source repeatedly")
      val repeated = take(ensurePrerequisiteC(input, _target, "actor", m))
      Then("the timestamp-only projection reuses the successful prerequisite")
      catalogTimestampOnly(_target.component, _catalog, _timestamp_output) shouldBe true
      repeated shouldBe original
      m.starts shouldBe 1
      Given("the retained publication and meaningful changed catalog metadata")
      When("the owning prerequisite observes that catalog input change")
      m.source = _clean.copy(dirty = Vector(Change(_catalog_path, " ", "M")))
      val metadata = take(ensurePrerequisiteC(input, _target, "actor", m))
      Then("the meaningful catalog input requires a new publication")
      metadata.status shouldBe "published"
      m.starts shouldBe 2
      Given("the actual catalog publication followed by staged catalog and dirty build inputs")
      When("the owning prerequisite observes those changed inputs")
      m.source = _clean.copy(tree = "c" * 40, dirty = Vector(Change(_catalog_path, "M", " "),
        Change("build.sbt", " ", "M")))
      val changed = take(ensurePrerequisiteC(input, _target, "actor", m))
      Then("the staged catalog and other dirty source remain in the new publication source")
      changed.status shouldBe "published"
      changed.request.source shouldBe m.source
      m.starts shouldBe 3
      Given("that last actual intent loses its terminal result")
      val key = m.rows.collectFirst { case (key, value) if key.endsWith(":result") &&
        value.hcursor.downField("request").get[Input]("input").toOption.contains(changed.request.input) => key }.get
      m.rows.remove(key)
      When("the source returns to timestamp-only output and the prerequisite resumes")
      m.source = _clean
      val uncertain = take(ensurePrerequisiteC(input, _target, "actor", m))
      Then("the unknown effect is retained without another publication")
      uncertain.status shouldBe "uncertain"
      m.starts shouldBe 3
    }

    "observe a new source change after a ready successor skipped without publishing" in {
      Given("a prerequisite published A, then a documentation-only successor skipped")
      val m = new Memory
      val input = Input("changing-source-prerequisite", _target.identity)
      take(ensurePrerequisiteC(input, _target, "actor", m)).status shouldBe "published"
      m.source = _clean.copy(dirty = Vector(Change("docs/guide.md", " ", "M")))
      take(ensurePrerequisiteC(input, _target, "actor", m)).status shouldBe "unnecessary"
      When("source code changes without another target publication")
      m.source = _clean.copy(dirty = Vector(Change("src/main/scala/Input.scala", " ", "M")))
      take(ensurePrerequisiteC(input, _target, "actor", m)).status shouldBe "published"
      Then("the obsolete no-effect successor cannot hide the newly necessary build")
      m.starts shouldBe 2
    }

    "reuse a prerequisite's accepted negative semantic answer while its publication baseline stays current" in {
      Given("an A publication and a prerequisite's actual bounded question")
      val m = new Memory
      _ensure(m, "external-a")
      m.source = _clean.copy(tree = "c" * 40, dirty = Vector(Change("rules/example.conf", "M", " ")))
      val input = Input("semantic-prerequisite", _target.identity)
      val question = take(ensurePrerequisiteC(input, _target, "actor", m))
      val answer = Answer(question.request.question.get, false, "This staged file does not affect the build")
      val resolved = take(ensurePrerequisiteC(input.copy(answer = Some(answer)), _target, "actor", m))
      When("the same prerequisite resumes with the same source and actual publication baseline")
      take(ensurePrerequisiteC(input, _target, "actor", m)) shouldBe resolved
      Then("its accepted answer is retained without another question or publication")
      resolved.status shouldBe "unnecessary"
      m.starts shouldBe 1
      m.ids shouldBe 1
    }

    "preserve a prerequisite's own dirty success and terminal failure instead of selecting another attempt" in {
      Given("a dirty producer and each actual terminal outcome")
      val attempts = Vector(_observed(ProcessExecutionTermination.Exited(0)),
        _observed(ProcessExecutionTermination.Exited(9)),
        SbtExecutionAttempt.AdmissionRejected(SbtTarget(take(WorkspaceId.parseC(_target.workspace))),
          SbtOperation.PublishLocal, Consequence.stateConflict("fixture admission rejection").conclusion))
      attempts.foreach { attempt =>
        val m = new Memory
        m.source = _clean.copy(dirty = Vector(Change("src/main/scala/Input.scala", " ", "M")))
        m.next = attempt
        val input = Input("same-prerequisite", _target.identity)
        val first = take(ensurePrerequisiteC(input, _target, "actor", m))
        When("the same prerequisite resumes before its check")
        take(ensurePrerequisiteC(input, _target, "actor", m)) shouldBe first
        Then("the original result remains terminal with exactly one publication attempt")
        m.starts shouldBe 1
      }
    }

    "reassess a prerequisite that initially skipped without an actual publication attempt of its own" in {
      Given("another request published A and a prerequisite reused that applicable success")
      val m = new Memory
      _ensure(m, "other-a")
      val input = Input("skipped-prerequisite", _target.identity)
      take(ensurePrerequisiteC(input, _target, "actor", m)).status shouldBe "unnecessary"
      m.source = _clean.copy(head = "c" * 40, tree = "d" * 40)
      _ensure(m, "other-b")
      When("the skipped prerequisite resumes on the original A source")
      m.source = _clean
      take(ensurePrerequisiteC(input, _target, "actor", m)).status shouldBe "published"
      Then("the superseded skip is retained but cannot leave B installed")
      m.starts shouldBe 3
    }

    "reassess a resumed prerequisite against the latest target without replaying old successful requests" in {
      Given("a prerequisite that published A and was interrupted before its check")
      val m = new Memory
      val input = Input("session-candidate-prerequisite", _target.identity)
      val first = take(ensurePrerequisiteC(input, _target, "actor", m))
      take(ensurePrerequisiteC(input, _target, "actor", m)) shouldBe first
      m.starts shouldBe 1
      When("another actual publication changes the target to B and the original A prerequisite resumes")
      m.source = _clean.copy(head = "c" * 40, tree = "d" * 40)
      _ensure(m, "different-b")
      m.source = _clean
      take(ensurePrerequisiteC(input, _target, "actor", m)).status shouldBe "published"
      Then("only the newly necessary successor executes and the original success remains unchanged")
      m.starts shouldBe 3
      take(LocalPublication.collectC(first.request.input, _target, "actor", m)).get shouldBe first
    }

    "retain a negative build-relevance answer without using its superseded publication baseline" in {
      Given("a bounded unknown-path question based on successful A")
      val m = new Memory
      _ensure(m, "clean-a")
      val questioned = _clean.copy(tree = "c" * 40, dirty = Vector(Change("rules/example.conf", "M", " ")))
      m.source = questioned
      val question = _ensure(m, "pending-question")
      question.status shouldBe "semantic-required"
      m.source = _clean.copy(head = "d" * 40, tree = "e" * 40)
      _ensure(m, "clean-b")
      When("the exact questioned A source returns and the answer says its staged paths do not affect the build")
      m.source = questioned
      val answer = Answer(question.request.question.get, false, "The staged rules are documentation-only inputs")
      _ensure(m, "pending-question", answer = Some(answer)).status shouldBe "published"
      Then("the semantic answer cannot leave B installed instead of the required A source")
      m.starts shouldBe 3
    }

    "require publication when an intervening successful build superseded an older clean source" in {
      Given("a clean A publication followed by a dirty publication or clean B publication")
      Vector(_clean.copy(dirty = Vector(Change("src/main/scala/Input.scala", " ", "M"))),
        _clean.copy(head = "c" * 40, tree = "d" * 40)).foreach { intervening =>
        val m = new Memory
        _ensure(m, "original-a").status shouldBe "published"
        m.source = intervening
        _ensure(m, "intervening").status shouldBe "published"
        When("the working tree returns to clean A with a fresh request")
        m.source = _clean
        _ensure(m, "returned-a").status shouldBe "published"
        Then("the old A receipt remains collectible but cannot describe the latest local artifact")
        m.starts shouldBe 3
        _ensure(m, "original-a").status shouldBe "published"
        _ensure(m, "same-current-a").status shouldBe "unnecessary"
        m.starts shouldBe 3
      }
    }

    "retain uncertainty across fresh request identities when the latest target effect has no terminal result" in {
      Given("a successful A publication followed by an interrupted dirty publication")
      val m = new Memory
      _ensure(m, "original-a")
      m.source = _clean.copy(dirty = Vector(Change("src/main/scala/Input.scala", " ", "M")))
      val changed = _ensure(m, "interrupted")
      val key = m.rows.collectFirst { case (key, value) if key.endsWith(":result") &&
        value.hcursor.get[String]("status").toOption.contains("published") &&
        value.hcursor.downField("request").get[Input]("input").toOption.contains(changed.request.input) => key }.get
      m.rows.remove(key)
      When("a fresh request returns to the old clean source")
      m.source = _clean
      _ensure(m, "fresh-key").status shouldBe "uncertain"
      Then("neither historical success nor a new identity permits another effect")
      m.starts shouldBe 2
    }

    "publish missing evidence once and recollect completed success without executing again" in {
      Given("a selected producer with no retained publication evidence")
      val m = new Memory
      When("ensure executes, its response is lost, and the same request is collected and ensured")
      val first = _ensure(m)
      val collected = take(LocalPublication.collectC(first.request.input, _target, "actor", m)).get
      val repeated = _ensure(m)
      Then("the actual terminal result is reused and the publication count remains one")
      first.status shouldBe "published"
      collected shouldBe first
      repeated shouldBe first
      m.starts shouldBe 1
    }

    "skip the same native source and documentation-only changes using actual retained success" in {
      Given("a successful clean publication created by the same runtime path")
      val m = new Memory
      _ensure(m)
      When("a new prerequisite observes the same native source and then only documentation changes")
      _ensure(m, "same-source").status shouldBe "unnecessary"
      m.source = _clean.copy(dirty = Vector(Change("docs/guide.md", " ", "M")))
      val docs = _ensure(m, "docs-only")
      Then("neither requires another publication")
      docs.status shouldBe "unnecessary"
      m.starts shouldBe 1
    }

    "keep explicit requests and actual source changes on the same execution path" in {
      Given("successful evidence for the clean source")
      val m = new Memory
      _ensure(m)
      When("an explicit publication is requested and later a source path is renamed into documentation")
      _ensure(m, "explicit", explicit = true).status shouldBe "published"
      m.source = _clean.copy(dirty = Vector(Change("docs/old.scala", "R", " ", Some("src/main/scala/Old.scala"))))
      val changed = _ensure(m, "source-rename")
      Then("both use the same typed execution and the rename is not mistaken for a documentation-only edit")
      changed.status shouldBe "published"
      m.starts shouldBe 3
    }

    "delegate only unresolved staged build relevance and bind the answer to the issued source" in {
      Given("successful evidence followed by a staged unclassified build input")
      val m = new Memory
      _ensure(m)
      m.source = _clean.copy(tree = "c" * 40, dirty = Vector(Change("rules/example.conf", "M", " ")))
      When("the runtime prepares a bounded semantic question")
      val question = _ensure(m, "semantic")
      Then("there is no process or generic publication approval question")
      question.status shouldBe "semantic-required"
      question.request.paths shouldBe Vector("rules/example.conf")
      m.starts shouldBe 1
      When("the actual answer identifies this path as a build input")
      _ensure(m, "semantic", answer = Some(Answer(question.request.question.get, true, "This rule is loaded during compile")))
        .status shouldBe "published"
      Then("the runtime executes exactly once after that answer")
      m.starts shouldBe 2
    }

    "reject a stale semantic answer and preserve the original question" in {
      Given("an issued staged-source question")
      val m = new Memory
      _ensure(m)
      m.source = _clean.copy(dirty = Vector(Change("rules.conf", "M", " ")))
      val question = _ensure(m, "semantic")
      m.source = m.source.copy(tree = "d" * 40)
      When("an answer arrives after the actual source changed")
      val result = LocalPublication.ensureC(Input("semantic", _target.identity, Some("same-retained-session"),
        answer = Some(Answer(question.request.question.get, true, "Relevant"))), _target, "actor", m)
      Then("no publication occurs and the original immutable question remains")
      result.isFaillure shouldBe true
      m.starts shouldBe 1
      m.rows.values.count(_.hcursor.get[String]("status").toOption.contains("published")) should be >= 1
    }

    "continue only confirmed nonstart preparation while retaining each actual attempt" in {
      Given("an actual typed NotStarted result")
      val m = new Memory
      m.next = _observed(ProcessExecutionTermination.NotStarted)
      val first = _ensure(m)
      When("a read collects it and the next ordinary ensure follows its runtime-owned preparation")
      take(LocalPublication.collectC(first.request.input, _target, "actor", m)).get shouldBe first
      m.starts shouldBe 1
      val second = _ensure(m)
      second.status shouldBe "not-started"
      m.next = _observed(ProcessExecutionTermination.Exited(0))
      val third = _ensure(m)
      Then("two nonstarts and one success remain retained without permission renewal or product repair")
      third.status shouldBe "published"
      m.starts shouldBe 3
      m.rows.values.count(_.hcursor.get[String]("status").toOption.contains("not-started")) shouldBe 2
      take(LocalPublication.collectC(first.request.input, _target, "actor", m)).get shouldBe third
      m.starts shouldBe 3
    }

    "retain actual failure admission rejection and uncertainty without automatic replay" in {
      Given("actual-shaped failed, rejected and uncertain outcomes")
      val conclusion = Consequence.serviceUnavailable("test-owned admission failure").conclusion
      val cases = Vector(_observed(ProcessExecutionTermination.Exited(1)) -> "failed",
        _observed(ProcessExecutionTermination.TimedOut) -> "uncertain",
        SbtExecutionAttempt.AdmissionRejected(SbtTarget(take(WorkspaceId.parseC(_target.workspace))), SbtOperation.PublishLocal, conclusion) -> "admission-rejected",
        SbtExecutionAttempt.Uncertain(SbtTarget(take(WorkspaceId.parseC(_target.workspace))), SbtOperation.PublishLocal, conclusion) -> "uncertain")
      When("each request is ensured twice")
      cases.foreach { (attempt, status) =>
        val m = new Memory
        m.next = attempt
        _ensure(m).status shouldBe status
        _ensure(m).status shouldBe status
        Then("only one actual attempt exists")
        m.starts shouldBe 1
      }
    }

    "never replay an intent whose terminal outcome is missing" in {
      Given("an immutable intent without a terminal result after a response interruption")
      val m = new Memory
      val result = _ensure(m)
      m.rows.remove("local-publication:actor:request:result")
      When("the same publication request is ensured")
      val recollected = _ensure(m)
      Then("uncertainty is returned without another process")
      recollected.status shouldBe "uncertain"
      m.starts shouldBe 1
    }

    "reject a mismatched workspace result and caller-supplied execution or destination fields" in {
      Given("a process result for a different target and an input with arbitrary argv")
      val m = new Memory
      m.next = _observed(ProcessExecutionTermination.Exited(0), "other-workspace")
      When("the runtime accepts results and decodes the closed input")
      LocalPublication.ensureC(Input("bad", _target.identity), _target, "actor", m).isFaillure shouldBe true
      LocalPublication.decodeInputC(Json.obj("requestIdentity" -> Json.fromString("bad"),
        "targetIdentity" -> Json.fromString(_target.identity), "argv" -> Json.arr(Json.fromString("publish"))))
        .isFaillure shouldBe true
      Then("no successful publication is recorded")
      m.rows.values.exists(_.hcursor.get[String]("status").toOption.contains("published")) shouldBe false
    }

    "collect an absent request without process execution or source observation" in {
      Given("a collector with no retained request")
      val m = new Memory { override def sourceC(t: Target) = fail("Collection must not inspect source") }
      When("collection is called")
      take(LocalPublication.collectC(Input("absent", _target.identity), _target, "actor", m)) shouldBe None
      Then("no publication starts")
      m.starts shouldBe 0
    }
  }
}
