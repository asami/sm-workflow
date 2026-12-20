package org.simplemodeling.textus.smworkflow.admission

import io.circe.Json
import io.circe.parser.parse
import java.nio.file.{Files, Path}
import org.goldenport.cncf.subsystem.GenericSubsystemDescriptor
import org.scalatest.GivenWhenThen
import org.scalatest.wordspec.AnyWordSpec
import org.simplemodeling.textus.smworkflow.testing.PackagedRuntimeTestDeclaration
import org.simplemodeling.textus.smworkflow.value as V
import SplitPhaseExplicitPartitionFixture.take

@org.scalatest.tags.Slow
@org.goldenport.cncf.validation.annotation.ValidationSpecification(
  declaration = classOf[PackagedRuntimeTestDeclaration])
final class NativeRepositorySyncDirectoryOnlyCliSpec extends AnyWordSpec with GivenWhenThen
    with Phase69ConfiguredRepositoryFixture {
  "The installed directory-only command" should {
    "hand a dirty checkout to the runtime's configured policy" in {
      val scenario = NativeWorkflowCliFixture.fresh("directory-only-policy")
      val root = scenario.root
      val repository = root.resolve("repository")
      val component = Path.of(Files.readString(Path.of("target/sm-workflow/packaged-test-car.txt")).trim)
      val descriptor = take(GenericSubsystemDescriptor.loadComponentArchive(component))
      val (_, version) = take(descriptor.componentDescriptorOverrides.head.requireCanonicalIdentityC)
      val command = NativeWorkflowCliFixture.candidateCommand(component)
      val companion = sys.env.get("SM_WORKFLOW_SPEC_AI_RUNTIME_CAR").map(Path.of(_)).getOrElse(
        Path.of(System.getProperty("user.home"), ".cncf/local/repository/car/org/simplemodeling/textus/textus-ai-runtime/0.2.3-SNAPSHOT/textus-ai-runtime-0.2.3-SNAPSHOT.car"))
      val configuration = root.resolve(".textus/config.json")
      val assembly = root.resolve(".textus/assembly.yaml")
      Files.writeString(assembly, Files.readString(assembly)
        .replaceFirst("(?m)^    version: [^\\r\\n]+", "    version: " + version)
        .replace("security:", "  - namespace: org.simplemodeling.textus\n    id: AiRuntime\n    version: 0.2.3-SNAPSHOT\nsecurity:"))
      val original = parse(Files.readString(configuration)).fold(error => fail(error.message), identity)
      val plan = process_plan(root, "Equal", scenario.host.goal)
      Files.writeString(configuration, original.mapObject(_.add("textus.component.file", Json.fromString(component.toString))
        .add("textus.subsystem.process-execution.plan", Json.fromString(plan.noSpaces))
        .add("textus.ai.profile", Json.fromString("codex-cli"))
        .add("textus.ai.bounded-task.local-ollama", Json.False)
        .add("textus.ai.bounded-task.openai", Json.False)
        .add(RepositorySyncPolicies.uncommittedPolicy.name, Json.fromString("confirm"))
        .remove("textus.import.data.file")
        .remove(RepositorySyncDirectoryList.declaration.name)
        .remove(ThreeWorkflowRuntimeParameters.definition.name)).noSpaces)
      val selection = root.resolve("directory-selection.json")
      Files.writeString(selection, Json.obj(RepositorySyncDirectoryList.declaration.name ->
        Json.arr(Json.fromString(repository.toString))).noSpaces)
      val home = Files.createDirectories(root.resolve("isolated-home/.textus")).getParent
      val working = repository.resolve("value.txt")
      val revision = Files.readString(repository.resolve(".git/refs/heads/main"))
      val dirty = "Changed by the specification before invoking the public command.\n"
      Given("an admitted checkout with a dirty file and a host confirmation policy")
      Files.writeString(working, dirty)

      When("the caller supplies only the selected directory through the ordinary CLI")
      val result = scenario.callInstalledCar(Path.of(command.head), component, command(2),
        "RepositorySyncService", RepositorySyncDirectoryList.syncOperation,
        Vector("--component-file=" + companion, "--textus.config.file=" + selection, "--textus.test.home.path=" + home,
          "--textus.test.home.inherit.runtime=false", "--textus.test.home.inherit.repositories=true",
          "--textus.test.home.inherit.local-data=false"))
      val outcome = result.business[V.RepositoryDirectoryBatchResult]

      Then("the runtime issues its own decision without changing the checkout or starting validation")
      outcome.outcome shouldBe "AttentionRequired"
      outcome.repositories.map(_.kind) shouldBe Vector("Human")
      Files.readString(working) shouldBe dirty
      Files.readString(repository.resolve(".git/refs/heads/main")) shouldBe revision
      Files.exists(root.resolve("sbt-executions.txt")) shouldBe false
    }
  }
}
