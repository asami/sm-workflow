package org.simplemodeling.textus.smworkflow.admission

import cats.data.NonEmptyVector
import io.circe.Json
import java.nio.file.{Files, Path}
import org.goldenport.Consequence
import org.goldenport.cncf.component.{Component, ComponentId, ComponentInstanceId}
import org.goldenport.cncf.context.ExecutionContext
import org.goldenport.cncf.spi.{ResolvedSpiMember, SpiMemberMetadata}
import org.goldenport.cncf.spi.ai.runner.{AiChatRequest, AiChatResponse, AiGenerateRequest, AiGenerateResponse,
  AiRecordRequest, AiRecordResponse, AiRunner, AiRunnerSocketSet}
import org.goldenport.cncf.workflow.ContextReference
import org.goldenport.cncf.workflow.WorkflowInstancePersistence.InstanceIdentity
import org.goldenport.protocol.{Property, Request}
import org.goldenport.record.Record
import org.scalatest.GivenWhenThen
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import org.simplemodeling.model.datatype.EntityCollectionId
import org.simplemodeling.textus.smworkflow.preparation.{NativeDelegateTaskStartInput, NativeGoalTaskStartInput,
  NativeStandaloneFixStartInput, NativeStandaloneReviewFixStartInput}
import org.simplemodeling.textus.smworkflow.value as V

/** Connected executable specification for runtime-owned included AI in a local managed delivery.
  * @since   Nov. 29, 2026
  *  version Nov. 30, 2026
  * @version Dec. 28, 2026
  */
@org.goldenport.cncf.validation.annotation.ValidationSpecification(
  declaration = classOf[org.simplemodeling.textus.smworkflow.testing.RuntimeTestDeclaration])
final class BoundedWorkIncludedAiSpec extends AnyWordSpec with Matchers with GivenWhenThen {
  import BoundedWorkIncludedAiSpec.Scenario

  "The ordinary managed destination's included AI route" should {
    "admit the completed program repair while its daily reservation awaits settlement and revalidate before fresh review" in {
      (new Phase7ManagedDevelopmentSpec).exerciseManagedIncludedAi(Scenario.Repair)
    }

    "retain and expose verified daily exhaustion before issuing the ordinary alternative" in {
      (new Phase7ManagedDevelopmentSpec).exerciseManagedIncludedAi(Scenario.Exhausted)
    }

    "retain and expose a missing included provider binding before issuing the ordinary alternative" in {
      (new Phase7ManagedDevelopmentSpec).exerciseManagedIncludedAi(Scenario.MissingBinding)
    }

    "hold back the API packet when a required external source is unavailable and expose the concrete reason" in {
      (new Phase7ManagedDevelopmentSpec).exerciseManagedIncludedAi(Scenario.UnresolvedReference)
    }

    "retain one native Codex result admission at the linked DelegateTask checkout" in {
      (new Phase7ManagedDevelopmentSpec).exerciseManagedIncludedAi(Scenario.CodexAdmission)
    }

    "hold the original unresolved API attempt without sending again or exposing alternative work" in {
      (new Phase7ManagedDevelopmentSpec).exerciseManagedIncludedAi(Scenario.Uncertain)
    }
  }

  "An admitted GoalTask scope document" should {
    "retain the exact source revision once and reuse it for subsequent context assembly" in {
      Given("an authorized file read and ordinary managed evidence storage")
      val store = new CommonEvidenceLifecycleFixture.Memory
      val policy = CommonEvidenceLifecycleFixture.policy
      val clock = CommonEvidenceLifecycleFixture.clock
      val reference = ContextReference("file:///fixture/scope.md", "1")
      val source = CommonEvidence.Source(ContextReference("scope-session:goal-task-source:document", reference.revision),
        "sm-workflow", "goal-task", None, "scope-session", "source-document", "passed")
      var reads = 0
      def _capture_(value: String, limit: Int) =
        BoundedWorkIncludedAi.retainedSourceC(store, policy, source, reference, limit, clock, () => {
          reads += 1
          Consequence.success(value)
        })
      When("review and later repair resolve the same admitted document after its working copy changes")
      val first = _capture_("Original scope 資料", 128).toOption.flatten
      val next = _capture_("Changed working copy", 128).toOption.flatten
      Then("both receive the first exact observation and the same identified revision")
      first.flatMap(_.hcursor.get[String]("content").toOption) shouldBe Some("Original scope 資料")
      first.flatMap(_.hcursor.downField("sourceReference").get[String]("revision").toOption) shouldBe Some("1")
      next shouldBe first
      _capture_("Unused", 1).toOption shouldBe Some(None)
      reads shouldBe 1
      store.writes shouldBe 1
    }

    "refuse unreadable or oversized input before it can be retained for provider dispatch" in {
      Given("a declared source with no previous observation")
      val store = new CommonEvidenceLifecycleFixture.Memory
      val policy = CommonEvidenceLifecycleFixture.policy
      val clock = CommonEvidenceLifecycleFixture.clock
      val reference = ContextReference("file:///fixture/scope.md", "2")
      val source = CommonEvidence.Source(ContextReference("scope-session:goal-task-source:document", reference.revision),
        "sm-workflow", "goal-task", None, "scope-session", "source-document", "passed")
      When("the authorized reader rejects the file or the text exceeds the UTF-8 byte budget")
      val denied = BoundedWorkIncludedAi.retainedSourceC(store, policy, source, reference, 1, clock,
        () => Consequence.securityPermissionDenied("Fixture denied source read"))
      val oversized = BoundedWorkIncludedAi.retainedSourceC(store, policy, source, reference, 1, clock,
        () => Consequence.success("資"))
      Then("neither yields usable provider context or a managed evidence write")
      denied.isSuccess shouldBe false
      oversized.toOption shouldBe Some(None)
      store.writes shouldBe 0
    }
  }
}

object BoundedWorkIncludedAiSpec {
  private[admission] enum Scenario {
    case Repair, Exhausted, MissingBinding, UnresolvedReference, Uncertain, CodexAdmission
  }
}

/** Every bounded entry point reaches the shared compiler repair after an actual
  * Scala 3 compilation failure. The provider is offline and specification-owned;
  * Git, SBT, formatting admission and storage are the ordinary runtime owners.
  */
@org.goldenport.cncf.validation.annotation.ValidationSpecification(
  declaration = classOf[org.simplemodeling.textus.smworkflow.testing.RuntimeTestDeclaration])
final class BoundedWorkCompilerRepairOperationSpec extends AnyWordSpec with GivenWhenThen with ThreeWorkflowManagedRepositoryFixture {
  import SplitPhaseExplicitPartitionFixture.take
  import StandaloneFixExecution as S

  private enum Entry(val service: String, val start: String, val advance: String, val submit: String) {
    case Fix extends Entry("StandaloneFixService", "startStandaloneFix", "advanceStandaloneFix", "submitStandaloneFixWorkResult")
    case ReviewFix extends Entry("StandaloneFixService", "startStandaloneReviewFix", "advanceStandaloneFix", "submitStandaloneFixWorkResult")
    case GoalTask extends Entry("GoalTaskService", "startGoalTask", "advanceGoalTask", "submitGoalTaskWorkResult")
    case DelegateTask extends Entry("DelegateTaskService", "startDelegateTask", "advanceDelegateTask", "submitDelegateTaskWorkResult")
    def standalone: Boolean = this == Fix || this == ReviewFix
  }
  private enum Route { case Local, Daily, Declined }
  /** The fixture answer to one bounded request. */
  private final case class Answer(outcome: String, edits: Vector[CompilerCauseRepair.Edit],
    missing: Vector[(String, Int, Int)] = Vector.empty)

  private val _library = "src/main/scala/Library.scala"
  private val _first = "src/main/scala/FirstUse.scala"
  // A separate directory lets one write fail after the first file succeeds.
  private val _second = "src/main/scala/second/SecondUse.scala"
  private val _paths = Vector(_library, _first, _second)
  private val _checks = NonEmptyVector.of("compile", "test-only")
  private val _authority = NonEmptyVector.one(V.WorkflowArtifactReference("compiler-repair-request", "1"))
  private val _far_marker = "UNRELATED_SOURCE_OUTSIDE_THE_REPAIR_CONTEXT"
  private val _padding = ("// " + _far_marker + "\n") + "// unrelated line\n" * 40
  private val _library_base = _padding + "object Library {\n  def original(value: Int): Int = value\n}\n" +
    "package limits {\n  object Limits {\n    def value: Int = 3\n  }\n}\n"
  private val _library_renamed = _library_base.replace("def original", "def renamed")
  private def _use(name: String, member: String): String =
    _padding + s"object $name {\n  val result: Int = Library.$member(1)\n}\n"
  private val _use_line = 43
  private def _rename(path: String): CompilerCauseRepair.Edit =
    CompilerCauseRepair.Edit(path, _use_line, _use_line, "Library.original", "Library.renamed")

  override protected def standard_runtime: Boolean = true
  override protected def process_plan(root: Path, scenario: String, goal: ThreeWorkflowRuntimeParameters.Goal): Json =
    NativeCommonDelegateTaskFixture.processPlan(root)
  override protected def _prepare_sbt_build_(root: Path, scenario: String): Unit =
    if (!Files.exists(root.resolve("repository/build.sbt"))) {
      // The common setup commits the files of the ordinary product check.
      TypedSbtHostPlanFixture.build(root, true)
      TypedSbtHostPlanFixture.buildAuthoring(root)
      val repository = root.resolve("repository")
      val behavior = repository.resolve(NativeCommonDelegateTaskFixture.testPath)
      Files.createDirectories(behavior.getParent)
      Files.writeString(behavior, """package org.simplemodeling.textus.smworkflow.p62authored
        |import org.scalatest.wordspec.AnyWordSpec
        |final class LineWriterSpec extends AnyWordSpec {
        |  "LineWriter" should { "append LF" in { assert(LineWriter.render("fixture") == "fixture\n") } }
        |  "Limits" should { "keep the limit" in { assert(limits.Limits.value == 3) } }
        |}
        |""".stripMargin)
      Files.createDirectories(repository.resolve("src/main/scala/second"))
      Files.writeString(repository.resolve(_library), _library_base)
      Files.writeString(repository.resolve(_first), _use("FirstUse", "original"))
      Files.writeString(repository.resolve(_second), _use("SecondUse", "original"))
    }
  override protected def _setup_commands_(root: Path, scenario: String): Vector[Vector[String]] =
    super._setup_commands_(root, scenario).patch(2, Vector(Vector("-C", root.resolve("repository").toString, "add", "--all")), 0)

  private final class Provider(route: Route, answer: (Int, String) => Answer,
    conditions: String => Vector[(String, Boolean)] = _ => Vector("behavior" -> true)) extends AiRunner {
    val prompts = scala.collection.mutable.ArrayBuffer.empty[String]
    val schemas = scala.collection.mutable.ArrayBuffer.empty[String]
    def generate(request: AiGenerateRequest)(using ExecutionContext): Consequence[AiGenerateResponse] =
      Consequence.operationInvalid("The compiler repair fixture supports structured records only")
    def chat(request: AiChatRequest)(using ExecutionContext): Consequence[AiChatResponse] =
      Consequence.operationInvalid("The compiler repair fixture supports structured records only")
    def generateRecord(request: AiRecordRequest)(using ExecutionContext): Consequence[AiRecordResponse] = {
      val wire = io.circe.parser.parse(request.metadata("ai.task.generic")).toOption.get.hcursor
      val id = wire.get[String]("id").toOption.get
      val prompt = take(request.properties.find(_.name == "textus-ai.generic-dispatch.encoder").get.value
        .asInstanceOf[java.util.function.Supplier[Consequence[String]]].get())
      prompts += prompt
      val base = Map("ai.task.contract" -> "textus-ai.generic-dispatch.v1", "ai.task.id" -> id) ++
        wire.get[String]("routingPolicy").toOption.map("ai.task.routing_policy" -> _) ++
        wire.get[String]("thinkingModel").toOption.map("ai.task.thinking_model" -> _)
      def _attempt_(name: String, route: String, disposition: String, extra: (String, Json)*): Json =
        Json.obj((Vector("attempt_id" -> Json.fromString(id + ":" + name), "route" -> Json.fromString(route),
          "disposition" -> Json.fromString(disposition)) ++ extra)*)
      def _routes_(active: Option[String], attempts: Json*): String = Json.obj(
        "schema_version" -> Json.fromString("textus-ai.route-attempts.v1"), "request_id" -> Json.fromString(id),
        "work_identity" -> Json.fromString(wire.get[String]("workIdentity").toOption.get),
        "active_attempt_id" -> active.fold(Json.Null)(name => Json.fromString(id + ":" + name)),
        "attempts" -> Json.fromValues(attempts)).noSpaces
      val refused = _attempt_("local", "local-ollama", "declined", "reason" -> Json.fromString("no-verified-candidate"))
      if (route == Route.Declined)
        Consequence.success(AiRecordResponse(Record.empty, None, base ++ Map("ai.task.disposition" -> "api-declined",
          "ai.task.reason" -> "known-exhausted", "ai.task.route_attempts" -> _routes_(None, refused,
            _attempt_("daily", "openai-daily", "declined", "reason" -> Json.fromString("known-exhausted"))))))
      else {
        val local = route == Route.Local
        val model = if (local) "fixture-local" else "gpt-6-astra"
        val observed = Map("ai.execution.provider" -> (if (local) "ollama" else "openai"), "ai.execution.model" -> model) ++
          (if (local) Map.empty else Map("ai.usage.reservation_basis" -> "verified-daily-reservation",
            "ai.provider.http.request-id" -> ("req_compiler_repair_" + prompts.size)))
        val receipt = Json.obj(observed.toVector.map((key, value) => key -> Json.fromString(value))*)
        val completed = if (local) _attempt_("local", "local-ollama", "completed", "receipt" -> receipt)
          else _attempt_("daily", "openai-daily", "completed", "receipt" -> receipt)
        // A later independent review accepts the candidate that it receives.
        val reviewing = prompt.contains("Independently review")
        val value = if (reviewing) Answer("accept", Vector.empty) else answer(prompts.size, prompt)
        val complete = Record.dataAuto("outcome" -> value.outcome, "summary" -> "Specification-owned correction of the reported cause",
          "findings" -> Vector.empty[String], "conditions" -> conditions(prompt).map((name, satisfied) => Record.dataAuto("identity" -> name, "satisfied" -> satisfied,
            "detail" -> "The reported uses follow the changed definition")), "unresolvedQuestions" -> Vector.empty[String],
          "edits" -> value.edits.map(edit => Record.dataAuto("path" -> edit.path, "firstLine" -> edit.firstLine,
            "lastLine" -> edit.lastLine, "expected" -> edit.expected, "replacement" -> edit.replacement)),
          "missingRanges" -> value.missing.map((path, first, last) =>
            Record.dataAuto("path" -> path, "firstLine" -> first, "lastLine" -> last)))
        val record = if (reviewing) complete.removeKeys(Set("edits", "missingRanges")) else complete
        Consequence.success(AiRecordResponse(record, Some(model), base ++ observed ++ Map("ai.task.disposition" -> "api-completed",
          "ai.usage.input_tokens" -> "21", "ai.usage.output_tokens" -> "8",
          "ai.task.route_attempts" -> (if (local) _routes_(Some("local"), completed) else _routes_(Some("daily"), refused, completed)))))
      }
    }
  }

  private final case class View(kind: String, message: String, issued: Option[V.WorkflowIssuedWorkContext], work: Option[Record])

  private final class Episode(val root: Path, entry: Entry, invoke: (String, List[Property]) => Consequence[org.goldenport.protocol.operation.OperationResponse],
    prepare: (Setup => Consequence[Unit]) => Unit) {
    var session: String = ""
    val repository: Path = root.resolve("repository").toRealPath()
    def text(path: String): String = Files.readString(repository.resolve(path))
    def write(path: String, value: String): Unit = Files.writeString(repository.resolve(path), value)
    private def _view(response: org.goldenport.protocol.operation.OperationResponse): View = entry match {
      case Entry.Fix | Entry.ReviewFix => val v = read_value[V.StandaloneFixView](response); View(v.kind, v.message, v.issuedWorkContext, v.work)
      case Entry.GoalTask => val v = read_value[V.GoalTaskView](response); View(v.kind, v.message, v.issuedWorkContext, v.work)
      case Entry.DelegateTask => val v = read_value[V.DelegateTaskView](response); View(v.kind, v.message, v.issuedWorkContext, v.work)
    }
    def advance(): View = _view(take(invoke(entry.advance, List(Property("sessionId", session, None)))))
    def payload: BoundedWorkRuntime.Payload = {
      var actual = Option.empty[BoundedWorkRuntime.Payload]
      prepare { call =>
        val settings = BoundedWorkRuntime.Host(_configuration_, _collection_("instances"), _collection_("continuations"),
          "sm-workflow", repository.toString, "main", _paths, Vector.empty, None, None, None, None, None)
        val native = entry match {
          case Entry.Fix | Entry.ReviewFix => StandaloneFixNativeRun
          case Entry.GoalTask => GoalTaskNativeRun
          case Entry.DelegateTask => DelegateTaskNativeRun
        }
        for {
          definition <- entry match {
            case Entry.Fix | Entry.ReviewFix => StandaloneFixRuntimeCatalog.loadC()
            case Entry.GoalTask => GoalTaskRuntimeCatalog.loadC()
            case Entry.DelegateTask => DelegateTaskRuntimeCatalog.loadC()
          }
          store <- native.storageC(settings, definition, call.core)
          instances <- store.bindInstancesC()(using call.core.executionContext)
          current <- instances.loadC(InstanceIdentity(session))(using call.core.executionContext)
          // Issuing work can follow the checkpoint that an Advance saved.
          revision = current.get.revision.value
          value <- (revision to (revision - 3).max(1L) by -1L).iterator.map(number =>
            native.loadPayloadC(store, session, number, call.core)).find(_.isSuccess)
            .getOrElse(native.loadPayloadC(store, session, revision, call.core))
        } yield { actual = Some(value); () }
      }
      actual.get
    }
    /** Ordinary Advances until the retained state satisfies the condition. */
    def until(limit: Int)(condition: (View, BoundedWorkRuntime.Payload) => Boolean): (View, BoundedWorkRuntime.Payload) = {
      var view = advance()
      var value = payload
      var count = 1
      while (!condition(view, value) && count < limit) { view = advance(); value = payload; count += 1 }
      withClue(s"Last view=$view; stage=${value.state.stage}; included=${value.includedAi}: ") { condition(view, value) shouldBe true }
      view -> value
    }
    def submit(issued: V.WorkflowIssuedWorkContext, dispositions: Vector[V.StandaloneReviewFixDisposition] = Vector.empty,
      conditions: Vector[(String, Boolean)] = Vector("behavior" -> true), identity: String = "compiler-repair-implementation"): Unit = {
      val summary = "SPECIFICATION-OWNED implementation renames the library operation"
      val reference = V.WorkflowArtifactReference(identity, "1")
      val result: Any = entry match {
        case Entry.Fix | Entry.ReviewFix => V.StandaloneFixWorkResult("completed", summary, Vector.empty,
          NonEmptyVector.one(V.StandaloneFixCondition("behavior", true, summary)), Vector.empty, None, None, dispositions)
        case Entry.GoalTask => V.GoalTaskWorkResult("completed", summary, Vector.empty,
          NonEmptyVector.fromVectorUnsafe(conditions.map((name, satisfied) => V.GoalTaskCondition(name, satisfied, summary))),
          Vector.empty, None, None)
        case Entry.DelegateTask => V.DelegateTaskWorkResult("completed", summary, Vector.empty,
          NonEmptyVector.one(V.DelegateTaskCondition("behavior", true, summary)), Vector.empty, None, None)
      }
      val origin = BoundedWorkExecutionAdmissionFixture.origin.current.contextIdentity
      take(invoke(entry.submit, List(Property("sessionId", session, None), Property("issuedWorkContext", issued, None),
        Property("result", result, None), Property("resultReference", reference, None),
        Property("executionEvidence", V.WorkflowExecutionEvidence(Vector(reference), Some("specification-implementer"), None,
          Some(V.WorkflowExecutionObservation("INLINE", origin, origin, BoundedWorkExecutionAdmissionFixture.profile.identity))), None))))
    }
    def head: String = {
      val process = new ProcessBuilder("/usr/bin/git", "-C", repository.toString, "rev-parse", "HEAD").start()
      try new String(process.getInputStream.readAllBytes(), "UTF-8").trim finally process.waitFor()
    }
  }

  private def _input(entry: Entry, adoption: Option[V.WorkflowRequirementAdoption] = None,
    composition: Option[V.GoalTaskComposition] = None,
    authority: NonEmptyVector[V.WorkflowArtifactReference] = _authority): (org.goldenport.record.RecordPresentable, Map[String, String] => Consequence[Record]) = {
    val objective = "Rename the library operation and keep every use compiling"
    val owned = NonEmptyVector.fromVectorUnsafe(_paths)
    val conditions = NonEmptyVector.fromVector(composition.toVector.flatMap(_.units.toVector.flatMap(_.conditions.toVector)).sorted)
      .getOrElse(NonEmptyVector.one("behavior"))
    val sources = adoption.fold(authority)(_.sources.map(_.reference))
    val kind = adoption.map(_.sources.toVector.map(_.kind).distinct).fold("direct-instruction")(kinds =>
      if (kinds.size == 1) kinds.head else "combined")
    entry match {
      case Entry.Fix =>
        val value = V.StandaloneFixInput("sm-workflow", "compiler-repair", objective, owned, _checks, conditions, sources, false,
          "code", "off", 10, adoption, compatibilityReview = None)
        value -> (NativeStandaloneFixStartInput.prepareC(_, _ => value.toRecord().toJsonStringC))
      case Entry.ReviewFix =>
        val value = V.StandaloneReviewFixInput("sm-workflow", "compiler-repair", objective, owned, _checks, conditions, _authority, false,
          "code", "off", 10, V.WorkflowArtifactReference("original-review", "7"), "The operation name differs from the adopted term",
          NonEmptyVector.one(V.StandaloneReviewFixFinding("finding-1", "Rename Library.original", NonEmptyVector.one(_library), Vector.empty)))
        value -> (NativeStandaloneReviewFixStartInput.prepareC(_, _ => value.toRecord().toJsonStringC))
      case Entry.GoalTask =>
        val value = V.GoalTaskInput("sm-workflow", "compiler-repair", objective, owned, _checks, conditions, sources, false,
          "code", "off", 10, kind, Vector.empty, None, adoption, composition)
        value -> (NativeGoalTaskStartInput.prepareC(_, _ => value.toRecord().toJsonStringC))
      case Entry.DelegateTask =>
        val value = V.DelegateTaskInput("sm-workflow", "compiler-repair", objective, owned, _checks, conditions, _authority, true,
          "code", "off", 10, "direct-instruction", Vector.empty, V.DelegateTaskContract("SPEC-requester", "SPEC-destination", "SPEC-requester",
            "SPEC-component", "destination", "localized", NonEmptyVector.of("dispatch", "implement", "validate", "review", "commit", "return", "adopt"),
            Vector.empty, _authority, None, Vector.empty, "SPEC-only", None, None, None), Vector("behavior"), None)
        value -> (NativeDelegateTaskStartInput.prepareC(_, _ => value.toRecord().toJsonStringC))
    }
  }

  /** Reach the first compilation of a source whose definition no longer matches
    * its uses, through the ordinary assignments of the selected entry. */
  private def _with_failure(entry: Entry, provider: Option[Provider], scenario: String = "Compiler",
    change: Episode => Unit = _.write(_library, _library_renamed),
    adoption: Path => Option[V.WorkflowRequirementAdoption] = _ => None, retain: Boolean = false,
    composition: Option[V.GoalTaskComposition] = None, submitted: Vector[(String, Boolean)] = Vector("behavior" -> true),
    settings: Map[String, String] = Map.empty)(
    task: Episode => Unit): Unit = {
    val parent = Files.createDirectories(Path.of("target/sm-workflow/work/compiler-repair").toAbsolutePath)
    val root = Files.createTempDirectory(parent, entry.toString.toLowerCase + "-").toRealPath()
    val (input, preparation) = _input(entry, adoption(root), composition, if (retain) _request_document(root) else _authority)
    val selection = take(preparation(Map("input" -> "selected.json", "selection-id" -> "compiler-selection",
      "participant" -> "participant", "origin" -> "ExplicitHuman", "idempotency-key" -> "compiler-start",
      "selection-collection" -> "entity:smworkflow.cli.goal_selection")))
    _with_runtime_(root, scenario, hostParameters = BoundedWorkExecutionAdmissionFixture.parameters ++ settings ++
        (if (retain) _evidence(root) else Map.empty[String, String])) { (owner, component, actor, prepare) =>
      provider.foreach(_install(component, _))
      prepare(call => call.setupC(_setup_commands_(root, scenario).size).flatMap { _ =>
        val row = selection.getVector("datastore").get.head.asInstanceOf[Record].getVector("records").get.head.asInstanceOf[Record]
        call.createC("goal_selection", row.getString("id").get, row.removeKeys(Set("id")))
      })
      val episode = new Episode(root, entry, (operation, properties) => owner.executeOperationResponseInContext(
        Request.of(component = component.name, service = entry.service, operation = operation, properties = properties), actor), prepare)
      if (entry == Entry.Fix) change(episode)
      val started = take(owner.executeOperationResponseInContext(Request.of(component = component.name, service = entry.service,
        operation = entry.start, properties = List(Property("input", input, None), Property("selectionId", "compiler-selection", None),
          Property("participant", "participant", None), Property("idempotencyKey", "compiler-start", None))), actor))
      episode.session = entry match {
        case Entry.Fix | Entry.ReviewFix => read_value[V.StandaloneFixView](started).sessionId
        case Entry.GoalTask => read_value[V.GoalTaskView](started).sessionId
        case Entry.DelegateTask => read_value[V.DelegateTaskView](started).sessionId
      }
      if (entry != Entry.Fix) {
        val issued = episode.until(3)((view, _) => view.kind == "Request")._1.issued.get
        change(episode)
        episode.submit(issued, if (entry != Entry.ReviewFix) Vector.empty else Vector(V.StandaloneReviewFixDisposition(
          "finding-1", "fixed", "mechanical", "The operation uses the adopted term", Vector(_library), Vector("test-only"))),
          submitted)
      }
      task(episode)
    }
  }

  /** The request as a readable file. A provider review needs the content of every source. */
  private def _request_document(root: Path): NonEmptyVector[V.WorkflowArtifactReference] = {
    val document = Files.createDirectories(root.resolve("sources")).resolve("request.md")
    Files.writeString(document, "Rename the library operation and keep every use compiling.\n")
    NonEmptyVector.one(V.WorkflowArtifactReference(document.toUri.toString, "1"))
  }

  /** Managed evidence keeps the source documents that a provider receives. */
  private def _evidence(root: Path): Map[String, String] = {
    Files.createDirectories(root.resolve("repository"))
    val path = Files.createDirectories(root.resolve("evidence")).toRealPath()
    val collection = EntityCollectionId("smworkflow", "cli", "requirement_evidence").print
    val component = Json.fromString(org.simplemodeling.textus.smworkflow.SmWorkflowComponent.componentId.name)
    val workspace = Json.fromString("requirement-evidence")
    def _added_(fields: io.circe.JsonObject, name: String, value: Json): io.circe.JsonObject =
      fields.add(name, Json.fromValues(fields(name).get.asArray.get :+ value))
    val storage = ThreeWorkflowNormalHostFixture.storagePlan.mapObject(fields => _added_(fields, "records", Json.obj(
      "componentId" -> component, "storeName" -> Json.fromString("workflow"), "collection" -> Json.fromString(collection))))
    // The candidate initialization names every ordinary workspace as its source.
    val process = NativeCommonDelegateTaskFixture.processPlan(root).mapObject(fields => _added_(_added_(fields, "workspaces",
      Json.obj("identity" -> workspace, "root" -> Json.fromString(path.toString))), "workspaceGrants",
      Json.obj("componentId" -> component, "workspaceId" -> workspace, "access" -> Json.fromString("manage")))
      .add("workspaceInitializations", fields("workspaceInitializations").get.mapArray(_.map(_.mapObject(policy =>
        policy.add("sources", policy("sources").get.mapArray(_ :+ workspace)))))))
    Map(CommonEvidence.declaration.name -> Json.obj("schemaVersion" -> Json.fromString(CommonEvidence.schemaVersion),
      "storeName" -> Json.fromString("workflow"), "collection" -> Json.fromString(collection),
      "hostIdentity" -> Json.fromString("spec-host"), "workspaceIdentity" -> workspace,
      "directory" -> Json.fromString("entries")).noSpaces,
      // The source documents are outside the repository, which is the only root by default.
      "textus.resource.url.file.roots" -> root.toRealPath().toString,
      "textus.subsystem.storage.plan" -> storage.noSpaces, "textus.subsystem.process-execution.plan" -> process.noSpaces)
  }

  private def _install(component: Component, provider: Provider): Unit = {
    val identity = ComponentId("org.example.CompilerRepairAi")
    val socket = component.port.entries.collectFirst { case value: AiRunnerSocketSet => value }.getOrElse {
      val created = new AiRunnerSocketSet {}
      component.withPort(Component.Port.input(created).orElse(component.port))
      created
    }
    socket.installSpiMembers(Vector(ResolvedSpiMember[AiRunner](provider,
      SpiMemberMetadata("ai-runner", identity.name, ComponentInstanceId.default(identity),
        capabilities = Set("textus-ai.generic-dispatch.v1", "textus-ai.phase-25.4-routing.v1"), isDefault = true))))
  }

  private def _validated(value: BoundedWorkRuntime.Payload): Boolean =
    value.state.receipts.size == value.state.selected.size && value.state.receipts.forall(r =>
      r.externalCapture.fold(r.exitCode)(_.exitCode).contains(0))
  private val _both = (_: Int, _: String) => Answer("completed", Vector(_rename(_first), _rename(_second)))
  /** A later independent review may use the same offline provider. */
  private def _repairs(provider: Provider): Vector[String] = provider.prompts.toVector.filter(_.contains("compilerCause"))

  "An actual compiler failure" should {
    Entry.values.foreach { entry =>
      s"use the shared cause repair and the original checks through $entry" in {
        Given("a renamed definition and two uses that no longer compile")
        val provider = new Provider(Route.Local, _both)
        _with_failure(entry, Some(provider)) { episode =>
          val head = episode.head
          When("ordinary Advance compiles, repairs the one cause and compiles again")
          // A later review of a Task replaces the attempt of the repair.
          var decision = Option.empty[Json]
          val (_, value) = episode.until(8) { (_, current) =>
            decision = current.includedAi.flatMap(_.selection).orElse(decision)
            _validated(current)
          }
          Then("one bounded local request corrects both uses and the original checks pass on the new candidate")
          val repairs = _repairs(provider)
          repairs.size shouldBe 1
          repairs.head should include ("def renamed(value: Int)")
          repairs.head should include ("value original is not a member of object Library")
          repairs.head should not include _far_marker
          Vector("sourceReferences", "candidateFiles", "sameCause").foreach(name => repairs.head should include (name))
          And("facts of the same candidate are beside the cause, and the attempt keeps the decision about them")
          repairs.head should include ("Edit only inside sourceRanges")
          val selection = decision.getOrElse(fail("No decision was retained"))
          selection.hcursor.get[String]("status").toOption shouldBe Some("selected")
          selection.hcursor.get[String]("cause").toOption shouldBe Some("compiler-error")
          selection.noSpaces should not include "def renamed"
          And("the repaired files pass through formatting selection before the checks without another repair attempt")
          value.formatting.toVector.flatMap(_.paths) should contain allOf (_first, _second)
          episode.text(_first) shouldBe _use("FirstUse", "renamed")
          episode.text(_second) shouldBe _use("SecondUse", "renamed")
          episode.text(_library) shouldBe _library_renamed
          value.state.receipts.map(_.identity) shouldBe _checks.toVector
          value.state.candidate.map(_.paths.toSet) shouldBe Some(_paths.toSet)
          value.state.ordinaryCount shouldBe (if (entry == Entry.ReviewFix) 2 else 1)
          if (entry.standalone) {
            episode.head shouldBe head
            value.state.commit shouldBe None
          }
          if (entry == Entry.ReviewFix) {
            And("the original finding keeps its identity, criteria and attribution")
            value.state.input.reviewOrigin.get.findings.map(_.identity) shouldBe Vector("finding-1")
            value.state.reviewDispositions.get.map(_.identity) shouldBe Vector("finding-1")
            value.state.reviewDispositions.get.flatMap(_.changedPaths).toSet shouldBe _paths.toSet
          }
        }
      }
    }

    "send the former request without any selected evidence when the setting disables it" in {
      Given("the disabled setting and the same failure")
      val provider = new Provider(Route.Local, _both)
      _with_failure(Entry.Fix, Some(provider), settings = Map(GoalPhaseApiReview.evidenceSelection.name -> "disabled")) { episode =>
        When("ordinary Advance repairs the cause")
        val (_, value) = episode.until(8)((_, current) => _validated(current))
        Then("the repair succeeds, and neither its request nor its attempt has evidence")
        val repairs = _repairs(provider)
        repairs.size shouldBe 1
        repairs.head should include ("value original is not a member of object Library")
        repairs.head should not include "Edit only inside sourceRanges"
        value.includedAi.flatMap(_.selection) shouldBe None
        value.state.ordinaryCount shouldBe 1
      }
    }

    /** The renaming comes from an investigation proposal with a recorded approval. */
    def _approved_proposal_ : V.WorkflowRequirementAdoption = {
      val proposal = V.WorkflowArtifactReference("investigation-proposal-4", "1")
      val approval = V.WorkflowProposalApproval(proposal, V.WorkflowArtifactReference("proposal-approval", "1"),
        NonEmptyVector.one("src/main/scala"), NonEmptyVector.one("behavior"))
      V.WorkflowRequirementAdoption(NonEmptyVector.one(V.WorkflowRequirementSource("investigation-proposal", proposal)),
        NonEmptyVector.one(V.WorkflowAdoptedRequirement("behavior", NonEmptyVector.one(proposal))), Vector(approval))
    }

    Vector(Entry.Fix, Entry.GoalTask).foreach { entry =>
      s"give the caller the approved proposal and the limit of the request of $entry" in {
        Given("an approved proposal and a provider that declines the work")
        val adoption = _approved_proposal_
        _with_failure(entry, Some(new Provider(Route.Declined, _both)), adoption = _ => Some(adoption)) { episode =>
          When("ordinary Advance returns the repair to the caller")
          val (view, value) = episode.until(8)((current, _) => current.kind == "Request")
          Then("the work request names the approval and excludes text that was not adopted")
          value.state.stage shouldBe "Repair"
          view.message should include ("Text of a source that no adopted condition states is not a requirement")
          val work = take(view.work.get.toJsonStringC)
          Vector("requirementAdoption", "investigation-proposal-4", "proposal-approval").foreach(text => work should include (text))
        }
      }

      s"name the approved proposal and its scope in the repair request of $entry" in {
        Given("an approved investigation proposal that states the renaming")
        val adoption = _approved_proposal_
        val provider = new Provider(Route.Local, _both)
        _with_failure(entry, Some(provider), adoption = _ => Some(adoption)) { episode =>
          When("the shared repair corrects the failed compilation")
          val (_, value) = episode.until(8)((_, current) => _validated(current))
          Then("the bounded request names the proposal and excludes text that was not adopted")
          val repair = _repairs(provider).head
          repair should include ("Text of a source that no adopted condition states is not a requirement")
          Vector("requirementAdoption", "investigation-proposal-4", "proposal-approval").foreach(text => repair should include (text))
          And("the result keeps the approval and stays inside the approved paths")
          value.state.input.requirementAdoption.get.proposalApprovals.map(_.approval.identity) shouldBe Vector("proposal-approval")
          value.state.candidate.get.paths.forall(_.startsWith("src/main/scala/")) shouldBe true
        }
      }
    }

    "use the verified OpenAI allowance after the local route is unavailable" in {
      Given("a provider whose local route declines before its daily route completes")
      val provider = new Provider(Route.Daily, _both)
      _with_failure(Entry.Fix, Some(provider)) { episode =>
        When("ordinary Advance repairs the failure")
        val (_, value) = episode.until(6)((_, current) => _validated(current))
        Then("one dispatch completes and its usage and route remain attributable")
        _repairs(provider).size shouldBe 1
        episode.text(_second) shouldBe _use("SecondUse", "renamed")
        value.state.ordinaryCount shouldBe 1
        val log = Files.readString(episode.repository.resolve("target/sm-workflow/logs").resolve(GoalPhaseRepairExecutionLog.FILENAME))
        log should include ("openai-daily")
        // The log names the route. The retained attempt keeps the reservation basis.
        value.includedAi.flatMap(_.evidence).flatMap(_.hcursor.get[String]("ai.usage.reservation_basis").toOption) shouldBe
          Some("verified-daily-reservation")
      }
    }

    "leave the source unchanged and issue ordinary work when no route is available" in {
      for (provider <- Vector(None, Some(new Provider(Route.Declined, _both)))) {
        Given("no provider, or one whose local and included routes both decline")
        _with_failure(Entry.Fix, provider) { episode =>
          When("ordinary Advance reaches the compiler failure")
          val (view, value) = episode.until(4)((current, _) => current.kind == "Request")
          Then("the retained failure becomes ordinary work without another provider call or a file change")
          provider.foreach(_.prompts.size shouldBe 1)
          value.state.stage shouldBe "Repair"
          value.state.ordinaryCount shouldBe 0
          view.issued should not be empty
          episode.text(_first) shouldBe _use("FirstUse", "original")
          episode.advance().issued shouldBe view.issued
          provider.foreach(_.prompts.size shouldBe 1)
        }
      }
    }

    "request only the missing lines once before it accepts a proposal" in {
      Given("a provider that first asks for one line outside its context")
      val provider = new Provider(Route.Local, (call, _) =>
        if (call == 1) Answer("insufficient-context", Vector.empty, Vector((_library, 1, 1)))
        else Answer("completed", Vector(_rename(_first), _rename(_second))))
      _with_failure(Entry.Fix, Some(provider)) { episode =>
        When("ordinary Advance repairs the failure")
        val (_, value) = episode.until(6)((_, current) => _validated(current))
        Then("the second request adds that line and only one repair attempt is counted")
        val repairs = _repairs(provider)
        repairs.size shouldBe 2
        repairs.head should not include _far_marker
        repairs(1) should include (_far_marker)
        value.state.ordinaryCount shouldBe 1
      }
    }

    "compile again before it issues the remaining use, and create no work for a cleared diagnostic" in {
      Given("a provider that corrects one use in each request")
      val provider = new Provider(Route.Local, (call, _) =>
        Answer("completed", Vector(_rename(if (call == 1) _first else _second))))
      _with_failure(Entry.Fix, Some(provider)) { episode =>
        When("ordinary Advance continues until the original checks pass")
        val (_, value) = episode.until(8)((_, current) => _validated(current))
        Then("the second request names only the use that the new compilation still reports")
        val repairs = _repairs(provider)
        repairs.size shouldBe 2
        repairs.head should include ("FirstUse.scala")
        repairs(1) should include ("SecondUse.scala")
        repairs(1) should not include "object FirstUse"
        value.state.ordinaryCount shouldBe 2
      }
    }

    "keep an independent error out of the request until a new compilation reports it" in {
      Given("a renamed definition and an unrelated type error in the second use")
      val otherline = _use_line + 21
      val extra = "  // unrelated line\n" * 20 + "  val other: Int = \"deferred text\"\n}\n"
      val provider = new Provider(Route.Local, (call, _) => Answer("completed",
        if (call == 1) Vector(_rename(_first), _rename(_second))
        else Vector(CompilerCauseRepair.Edit(_second, otherline, otherline, "\"deferred text\"", "2"))))
      _with_failure(Entry.Fix, Some(provider), change = episode => {
        episode.write(_library, _library_renamed)
        episode.write(_second, _use("SecondUse", "original").stripSuffix("}\n") + extra)
      }) { episode =>
        When("ordinary Advance continues until the original checks pass")
        val (_, value) = episode.until(8)((_, current) => _validated(current))
        Then("the first request only counts the other error, and the second request repairs it")
        val repairs = _repairs(provider)
        repairs.size shouldBe 2
        // The prompt carries its packet as encoded JSON text.
        repairs.head should include ("\\\"deferredCauses\\\":1")
        repairs.head should not include "deferred text"
        repairs.head should not include s"SecondUse.scala:$otherline"
        repairs(1) should include ("deferred text")
        value.state.ordinaryCount shouldBe 2
      }
    }

    "keep a partly written repair unresolved and never write it again" in {
      Given("a repair of two files whose second write fails after the first one succeeds")
      var seal: () => Unit = () => ()
      val provider = new Provider(Route.Local, (call, prompt) => { seal(); _both(call, prompt) })
      _with_failure(Entry.Fix, Some(provider)) { episode =>
        val directory = episode.repository.resolve(_second).getParent.toFile
        seal = () => { val _ = directory.setWritable(false) }
        When("ordinary Advance installs the returned repair")
        val (_, value) = try episode.until(6)((view, current) =>
          view.kind == "Wait" && current.includedAi.exists(_.status.toString == "WriteIntent"))
          finally { val _ = directory.setWritable(true) }
        Then("the first file is changed, the second is not, and the write intent is retained")
        episode.text(_first) shouldBe _use("FirstUse", "renamed")
        episode.text(_second) shouldBe _use("SecondUse", "original")
        When("ordinary Advance runs again after the cause of the failure is gone")
        val repeated = episode.advance()
        Then("no file is written, no request is sent and the same intent remains")
        repeated.kind shouldBe "Wait"
        episode.text(_second) shouldBe _use("SecondUse", "original")
        _repairs(provider).size shouldBe 1
        episode.payload.includedAi shouldBe value.includedAi
        episode.payload.state.ordinaryCount shouldBe value.state.ordinaryCount
      }
    }

    "stop repeated repairs without progress and keep their evidence and counters" in {
      Given("a provider whose edits never correct the reported cause")
      val provider = new Provider(Route.Local, (call, _) => Answer("completed", Vector(CompilerCauseRepair.Edit(_first, _use_line, _use_line,
        if (call == 1) "Library.original(1)" else s"Library.original(1) // attempt ${call - 1}", s"Library.original(1) // attempt $call"))))
      _with_failure(Entry.Fix, Some(provider)) { episode =>
        When("ordinary Advance repeats compilation and repair")
        val (_, value) = episode.until(2 * GoalPhaseRuntimeRepairControl.window + 4)((view, current) =>
          view.kind == "Human" && current.state.stage == "Human")
        Then("the existing trend rule stops before the repair limit and retains the failure")
        value.state.repairControl.stop should not be empty
        value.state.automaticCount should be < 10
        value.state.automaticCount shouldBe _repairs(provider).size
        value.state.receipts.last.exitCode should not be Some(0)
        episode.advance().kind shouldBe "Human"
        value.state.automaticCount shouldBe _repairs(provider).size
      }
    }

    "apply a proven built-in correction without any AI request or repair attempt" in {
      Given("the supported circe message error as the only failure")
      val broken = "object FirstUse {\n  private def fail(message: String): Int = message.length\n" +
        "  def read(value: Either[io.circe.Error, Int]): Int = value\n    .fold(error => fail(error.message), identity)\n}\n"
      val provider = new Provider(Route.Local, _both)
      _with_failure(Entry.Fix, Some(provider), change = _.write(_first, broken)) { episode =>
        When("ordinary Advance compiles the candidate")
        val (_, value) = episode.until(6)((_, current) => _validated(current))
        Then("the exact correction passes the original checks")
        episode.text(_first) shouldBe broken.replace("error.message", "error.getMessage")
        _repairs(provider) shouldBe empty
        value.state.automaticCount shouldBe 0
        value.state.ordinaryCount shouldBe 0
      }
    }
  }

  "A failed test whose complete files are too large for the local model" should {
    "be repaired through the ranges that its evidence selects" in {
      Given("a changed limit in a large file and a test outside the owned files that fails, in work with an independent review")
      val large = _library_base.replace("def value: Int = 3", "def value: Int = 4") + "// unrelated line\n" * 3500
      val line = large.linesIterator.indexWhere(_.contains("def value: Int = 4")) + 1
      val provider = new Provider(Route.Local, (_, _) =>
        Answer("completed", Vector(CompilerCauseRepair.Edit(_library, line, line, "value: Int = 4", "value: Int = 3"))))
      _with_failure(Entry.DelegateTask, Some(provider), change = _.write(_library, large), retain = true) { episode =>
        When("ordinary Advance runs the tests, repairs the failure and runs them again")
        var decision = Option.empty[Json]
        val (_, value) = episode.until(8) { (_, current) =>
          decision = current.includedAi.flatMap(_.selection).orElse(decision)
          _validated(current)
        }
        Then("the local model receives the failed case and the changed declaration, but no complete file")
        val repairs = provider.prompts.toVector.filter(_.contains("failedTest"))
        repairs.size shouldBe 1
        repairs.head.getBytes("UTF-8").length should be < GoalPhaseBoundedContext.localInputBytes
        Vector("keep the limit", "limits.Limits.value == 3", "def value: Int = 4").foreach(text => repairs.head should include (text))
        repairs.head should not include _far_marker
        And("the original checks accept the exact edit as one counted repair")
        episode.text(_library) shouldBe large.replace("value: Int = 4", "value: Int = 3")
        value.state.ordinaryCount shouldBe 1
        decision.flatMap(_.hcursor.get[String]("cause").toOption) shouldBe Some("failed-test")
      }
    }

    "leave the reason with its attempt when no request can be sent" in {
      Given("a changed declaration that alone is larger than every route")
      val large = _library_base.replace("def value: Int = 3", "def value: Int = 4 // " + "x" * 600000)
      val provider = new Provider(Route.Local, _both)
      _with_failure(Entry.DelegateTask, Some(provider), change = _.write(_library, large), retain = true) { episode =>
        When("ordinary Advance reaches the failed test")
        val (_, value) = episode.until(6)((view, current) => view.kind == "Request" && current.state.stage == "Repair")
        Then("the failure becomes ordinary work, nothing is sent, and the attempt says why")
        provider.prompts shouldBe empty
        val decision = value.includedAi.flatMap(_.selection).getOrElse(fail("No decision was retained"))
        decision.hcursor.get[String]("cause").toOption shouldBe Some("failed-test")
        decision.hcursor.get[String]("status").toOption shouldBe Some("ordinary-input")
      }
    }
  }

  "A Task with a dependent work unit" should {
    "repair and check each unit, then create one reviewed commit" in {
      Given("a second unit that needs the renamed operation of the first unit")
      def _unit_(name: String, objective: String, condition: String, paths: NonEmptyVector[String], dependencies: String*) =
        V.GoalTaskWorkUnit(name, objective, paths, NonEmptyVector.one(condition), dependencies.toVector)
      val composition = V.GoalTaskComposition(Vector(
        _unit_("description", "Describe the renamed operation at its use", "described", NonEmptyVector.one(_second), "rename"),
        _unit_("rename", "Rename the library operation", "behavior", NonEmptyVector.fromVectorUnsafe(_paths))), Vector.empty)
      val provider = new Provider(Route.Local, _both, prompt =>
        Vector("behavior" -> true, "described" -> prompt.contains("Independently review")))
      _with_failure(Entry.GoalTask, Some(provider), composition = Some(composition), retain = true,
        submitted = Vector("behavior" -> true, "described" -> false)) { episode =>
        val base = episode.head
        When("the first unit fails its compilation and the shared repair corrects it")
        val (next, first) = episode.until(8)((view, current) => view.kind == "Request" && current.state.finishedUnits.nonEmpty)
        Then("only then the dependent unit is requested, with the repair count retained and no review or commit")
        first.state.stage shouldBe "Implement"
        next.message should include ("Work only on unit 2, description")
        _repairs(provider).size shouldBe 1
        _repairs(provider).head should include ("Work only on unit 1, rename")
        provider.prompts.size shouldBe 1
        first.state.automaticCount shouldBe 1
        episode.head shouldBe base
        When("the second unit is submitted and ordinary Advance finishes the Task")
        episode.write(_second, episode.text(_second) + "// Library.renamed returns its argument.\n")
        episode.submit(next.issued.get, conditions = Vector("behavior" -> true, "described" -> true), identity = "description-implementation")
        val (_, done) = episode.until(12)((_, current) => current.state.commit.nonEmpty)
        Then("one integrated review covers both units and one commit contains their changes")
        val reviews = provider.prompts.toVector.filter(_.contains("Independently review"))
        reviews.size shouldBe 1
        reviews.head should include ("All 2 work units of this Task passed their checks")
        done.state.finishedUnits.get.map(_.identity) shouldBe Vector("rename", "description")
        done.state.finishedUnits.get.map(_.candidateTree).distinct.size shouldBe 2
        done.state.finishedUnits.get.last.candidateTree shouldBe done.state.commit.get.tree
        done.state.automaticCount shouldBe 1
        done.state.commit.map(_.identity) shouldBe Some(episode.head)
        done.state.commit.map(_.parent) shouldBe Some(base)
        done.state.candidate.get.paths.sorted shouldBe _paths.sorted
      }
    }
  }

  "A Task from combined sources" should {
    "give its independent review the adopted requirements after a source document changed" in {
      Given("a specification, an Issue and a review document outside the repository")
      def _file_(root: Path, kind: String): Path = Files.createDirectories(root.resolve("sources")).resolve(kind + ".md")
      val kinds = Vector("specification", "issue", "review")
      def _adoption_(root: Path): Option[V.WorkflowRequirementAdoption] = {
        val sources = NonEmptyVector.fromVectorUnsafe(kinds.map { kind =>
          Files.writeString(_file_(root, kind), s"The $kind states the behavior.")
          V.WorkflowRequirementSource(kind, V.WorkflowArtifactReference(_file_(root, kind).toUri.toString, "1"))
        })
        Some(V.WorkflowRequirementAdoption(sources,
          NonEmptyVector.one(V.WorkflowAdoptedRequirement("behavior", sources.map(_.reference))), Vector.empty))
      }
      val provider = new Provider(Route.Local, _both)
      _with_failure(Entry.GoalTask, Some(provider), change = { episode =>
        episode.write(_library, _library_base + "// The operation keeps its name.\n")
        // The source grows after the start and before its first reading.
        Files.writeString(_file_(episode.root, "issue"), "The issue states the behavior. Remove the second use as well.")
      }, adoption = _adoption_, retain = true) { episode =>
        When("ordinary Advance checks the change and requests its review")
        val (_, value) = episode.until(8)((_, _) => provider.prompts.nonEmpty)
        Then("the reviewer receives the attribution and the limit of the request")
        val review = provider.prompts.head
        review should include ("Independently review")
        review should include ("Text of a source that no adopted condition states is not a requirement")
        kinds.foreach(kind => review should include (_file_(episode.root, kind).toUri.toString))
        And("the later text added no condition and no path")
        value.state.input.conditions shouldBe Vector("behavior")
        value.state.input.ownedPaths shouldBe _paths
        value.state.input.task.map(_.sourceKind) shouldBe Some("combined")
        value.state.input.requirementAdoption.get.requirements.map(_.condition) shouldBe Vector("behavior")
      }
    }
  }
}
