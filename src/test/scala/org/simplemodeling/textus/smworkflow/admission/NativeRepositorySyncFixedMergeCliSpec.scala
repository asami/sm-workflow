package org.simplemodeling.textus.smworkflow.admission

import io.circe.Json
import io.circe.parser.parse
import java.nio.file.{Files, Path}
import org.goldenport.cncf.subsystem.GenericSubsystemDescriptor
import org.scalatest.GivenWhenThen
import org.scalatest.wordspec.AnyWordSpec
import org.simplemodeling.textus.smworkflow.testing.PackagedRuntimeTestDeclaration
import org.simplemodeling.textus.smworkflow.value as V
import scala.sys.process.Process
import SplitPhaseExplicitPartitionFixture.take

@org.scalatest.tags.Slow
@org.goldenport.cncf.validation.annotation.ValidationSpecification(
  declaration = classOf[PackagedRuntimeTestDeclaration])
final class NativeRepositorySyncFixedMergeCliSpec extends AnyWordSpec with GivenWhenThen
    with Phase69ConfiguredRepositoryFixture {
  "The installed directory sync with an explicit fixed validation policy" should {
    "continue a retained two-parent merge when the exact Test binding becomes available" in {
      val scenario = NativeWorkflowCliFixture.fresh("fixed-directory-merge",
        sbtRepair = Some(TypedSbtHostPlanFixture.normalExecutable))
      val root = scenario.root
      val repository = root.resolve("repository")
      val remote = root.resolve("separate-remote-writer")
      def git(directory: Path, args: String*): String =
        Process(Vector("/usr/bin/git", "-c", "user.name=Fixture", "-c", "user.email=fixture@example.invalid",
          "-c", "commit.gpgsign=false", "-c", "core.hooksPath=/dev/null") ++ args, directory.toFile).!!.trim
      def commitScala(directory: Path, name: String): String = {
        val source = Files.createDirectories(directory.resolve("src/main/scala")).resolve(name + ".scala")
        Files.writeString(source, s"object $name { def value: Int = 42 }\n")
        git(directory, "add", "--", "src/main/scala/" + name + ".scala")
        if (directory == repository) {
          Files.writeString(repository.resolve("value.txt"), "expected\n")
          git(directory, "add", "--", "value.txt")
        }
        git(directory, "commit", "-m", s"Add the $name source")
        git(directory, "rev-parse", "HEAD")
      }

      Given("a real clean two-way merge of Scala sources in an admitted checkout")
      git(root, "clone", scenario.host.target.endpoint, remote.toString)
      val localTip = commitScala(repository, "LocalSide")
      val remoteTip = commitScala(remote, "RemoteSide")
      git(remote, "push", "origin", "main")

      val component = Path.of(Files.readString(Path.of("target/sm-workflow/packaged-test-car.txt")).trim)
      val descriptor = take(GenericSubsystemDescriptor.loadComponentArchive(component))
      val (_, version) = take(descriptor.componentDescriptorOverrides.head.requireCanonicalIdentityC)
      val command = NativeWorkflowCliFixture.candidateCommand(component)
      val companion = sys.env.get("SM_WORKFLOW_SPEC_AI_RUNTIME_CAR").map(Path.of(_)).getOrElse(
        Path.of(System.getProperty("user.home"),
          ".cncf/local/repository/car/org/simplemodeling/textus/textus-ai-runtime/0.2.3-SNAPSHOT/textus-ai-runtime-0.2.3-SNAPSHOT.car"))
      val configuration = root.resolve(".textus/config.json")
      val assembly = root.resolve(".textus/assembly.yaml")
      Files.writeString(assembly, Files.readString(assembly)
        .replaceFirst("(?m)^    version: [^\\r\\n]+", "    version: " + version)
        .replace("security:", "  - namespace: org.simplemodeling.textus\n    id: AiRuntime\n    version: 0.2.3-SNAPSHOT\nsecurity:"))
      val policy = RepositorySyncNativeMergeValidation.Policy("fixture-fixed-test", 1, "required",
        "Validate the combined Scala sources with the registered whole-repository Test",
        Vector(RepositorySyncNativeMergeValidation.Check("test", 1)))
      val definition = scenario.host.copy(repository = scenario.host.repository.copy(validation = policy))
      val original = parse(Files.readString(configuration)).fold(error => fail(error.message), identity)
      val basePlan = process_plan(root, "Equal", scenario.host.goal)
      val testPlan = TypedSbtHostPlanFixture.plan(root, TypedSbtHostPlanFixture.normalExecutable, Vector(1))
      val program = testPlan.hcursor.get[Vector[Json]]("sbtPrograms").toOption.get.head
      val capability = program.hcursor.get[Json]("capability").toOption.get
      val registeredPlan = basePlan.mapObject(fields => fields.add("sbtPrograms", Json.arr(program))
        .add("grants", fields("grants").get.mapArray(_.map(_.mapObject(grant =>
          grant.add("capabilities", grant("capabilities").get.mapArray(_ :+ capability)))))))
      val stableConfig = original.mapObject(_.add("textus.component.file", Json.fromString(component.toString))
        .add(ThreeWorkflowRuntimeParameters.definition.name, Json.fromString(ThreeWorkflowRuntimeParameters.encode(definition).noSpaces))
        .add("textus.ai.profile", Json.fromString("codex-cli"))
        .add("textus.ai.bounded-task.local-ollama", Json.False)
        .add("textus.ai.bounded-task.openai", Json.False)
        .remove("textus.import.data.file")
        .remove(RepositorySyncDirectoryList.declaration.name))
      def configure(plan: Json): Unit = {
        Files.writeString(configuration, stableConfig.mapObject(_.add("textus.subsystem.process-execution.plan",
          Json.fromString(plan.noSpaces))).noSpaces)
        ()
      }
      val selection = root.resolve("directory-selection.json")
      Files.writeString(selection, Json.obj(RepositorySyncDirectoryList.declaration.name ->
        Json.arr(Json.fromString(repository.toString))).noSpaces)
      val home = Files.createDirectories(root.resolve("isolated-home/.textus")).getParent
      val args = Vector("--component-file=" + companion, "--textus.config.file=" + selection, "--textus.test.home.path=" + home,
        "--textus.test.home.inherit.runtime=false", "--textus.test.home.inherit.repositories=true",
        "--textus.test.home.inherit.local-data=false")
      def call(operation: String, parameters: String*) =
        scenario.callInstalledCar(Path.of(command.head), component, command(2), "RepositorySyncService",
          operation, args ++ parameters)

      When("the explicit Test check lacks its host program")
      configure(basePlan)
      val batch = call(RepositorySyncDirectoryList.syncOperation).business[V.RepositoryDirectoryBatchResult]
      val child = batch.repositories.head
      child.kind shouldBe "Wait"
      child.condition shouldBe Some("ValidationSetupRequired")
      val diagnostic = child.diagnostic.orElse(child.work.map(_.message)).get
      diagnostic should include("fixture-fixed-test")
      diagnostic should include("sm-workflow-repository-validation-1")
      diagnostic should include("needs one fixed SBT program")
      val marker = root.resolve("sbt-executions.txt")
      Files.exists(marker) shouldBe false
      git(repository, "rev-parse", "HEAD") shouldBe localTip
      git(repository, "rev-parse", "MERGE_HEAD") shouldBe remoteTip
      val candidate = git(repository, "write-tree")

      When("the ordinary child Advance resolves the exact registered Test")
      configure(registeredPlan)
      def advance() = call("advanceRepositorySync", "--sessionId", child.sessionId).business[V.RepositorySyncAdvanceResult]
      val next = advance()
      Then("the retained merge has passed the real Test and continues to independent review")
      next.sessionId shouldBe child.sessionId
      next.submitOperation shouldBe Some("submitNativeMergeReview")
      git(repository, "write-tree") shouldBe candidate
      git(repository, "rev-parse", "HEAD") shouldBe localTip
      git(repository, "rev-parse", "MERGE_HEAD") shouldBe remoteTip
      val first = Files.readString(marker)
      first.linesIterator.size shouldBe 1
      advance().submitOperation shouldBe next.submitOperation
      Files.readString(marker) shouldBe first
    }
  }
}
