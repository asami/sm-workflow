package org.simplemodeling.textus.smworkflow.admission

import cats.data.NonEmptyVector
import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.{Files, Path}
import org.goldenport.protocol.{Property, Request}
import org.goldenport.protocol.operation.OperationResponse
import org.goldenport.record.Record
import org.goldenport.record.io.RecordDecoder
import org.scalatest.GivenWhenThen
import org.scalatest.wordspec.AnyWordSpec
import org.simplemodeling.textus.smworkflow.value as V
import SplitPhaseExplicitPartitionFixture.take

@org.goldenport.cncf.validation.annotation.ValidationSpecification(
  declaration = classOf[org.simplemodeling.textus.smworkflow.testing.LocalTestDeclaration])
class DelegateTaskExistingChangesOperationSpec extends AnyWordSpec with GivenWhenThen
    with ThreeWorkflowManagedRepositoryFixture {
  private val _document = "docs/phase.md"

  override protected def _setup_commands_(root: Path, scenario: String): Vector[Vector[String]] =
    super._setup_commands_(root, scenario).patch(2,
      Vector(Vector("-C", root.resolve("repository").toString, "add", "--", _document)), 0)

  "DelegateTask destination Start" should {
    "accept an explicit owned change selection while preserving staged and unstaged versions" in {
      Given("a real repository with staged and unstaged versions of the owned file")
      val root = Files.createTempDirectory("delegate-task-owned-changes-").toRealPath()
      val repository = root.resolve("repository")
      val file = repository.resolve(_document)
      Files.createDirectories(file.getParent)
      Files.writeString(file, "Committed\n")
      val original = DelegateTaskRequesterRoutingFixture.input("adopt-existing-changes")
      val input = original.copy(repositoryIdentity = "sm-workflow", ownedPaths = NonEmptyVector.one(_document),
        checks = NonEmptyVector.one("test"), kind = "documentation", scalaLint = "off",
        delegation = original.delegation.copy(role = "destination", validationScope = "documentation", publicationTarget = None,
          artifactCoordinates = Vector.empty))
      val existing = V.DelegateTaskExistingChanges(NonEmptyVector.one(_document),
        V.WorkflowArtifactReference("SPECIFICATION-OWNED-adopt-dirty-path", "1"))
      val inputfile = root.resolve("input.json")
      Files.writeString(inputfile, take(input.toRecord().toJsonStringC))
      _with_runtime_(root, "ExistingChanges", hostParameters = BoundedWorkExecutionAdmissionFixture.logicalParameters ++
        Map("textus.resource.url.file.roots" -> inputfile.toString)) { (owner, component, actor, provision) =>
        def _call_(service: String, operation: String, properties: List[Property]) =
          owner.executeOperationResponseInContext(
            Request.of(component = component.name, service = service, operation = operation, properties = properties), actor)
        def _register_(selection: String, changes: Option[V.DelegateTaskExistingChanges]): Unit = {
          val preparation = V.WorkflowDelegateTaskStartPreparationInput(inputfile.toUri.toASCIIString,
            selection, "participant", "ExplicitHuman", "same-start-key", "entity:smworkflow.cli.goal_selection", changes)
          val importer = take(_call_("NativeWorkflowPreparationService", "prepareDelegateTaskStart",
            List(Property("input", preparation, None), Property("preparationFormat", "legacy-full", None)))) match {
            case OperationResponse.Json(json) => take(new RecordDecoder().json(json.noSpaces))
            case other => fail("Expected passive preparation import: " + other)
          }
          val collection = importer.getVector("datastore").get.head.asInstanceOf[Record]
          val row = collection.getVector("records").get.head.asInstanceOf[Record]
          provision(setup => setup.createC("goal_selection", selection, row.removeKeys(Set("id"))))
        }
        def _start_(selection: String, changes: Option[V.DelegateTaskExistingChanges]) =
          _call_("DelegateTaskService", "startDelegateTask", List(Property("input", input, None),
            Property("selectionId", selection, None), Property("participant", "participant", None),
            Property("idempotencyKey", "same-start-key", None)) ++ changes.map(value => Property("existingChanges", value, None)))
        provision(_.setupC(_setup_commands_(root, "ExistingChanges").size, scenario = "ExistingChanges"))
        Files.writeString(file, "Staged version\n")
        take(_run_setup_command_(Vector("-C", repository.toString, "add", "--", _document)))
        Files.writeString(file, "Unstaged version\n")
        _register_("clean-selection", None)
        _register_("existing-selection", Some(existing))

        When("the destination starts with its own explicit selection for the inherited changes")
        _start_("clean-selection", None).isSuccess shouldBe false
        _start_("clean-selection", Some(existing)).isSuccess shouldBe false
        val started = read_value[V.DelegateTaskView](take(_start_("existing-selection", Some(existing))))

        Then("the same Task starts with its ordinary next request and leaves both versions in Git")
        started.kind shouldBe "Started"
        val issued = read_control_value[V.DelegateTaskView](take(_call_("DelegateTaskService", "advanceDelegateTask",
          List(Property("sessionId", started.sessionId, None)))))
        issued.kind shouldBe "Request"
        issued.sessionId shouldBe started.sessionId
        val index = new ProcessBuilder("git", "-C", repository.toString, "show", ":" + _document).start()
        val staged = new String(index.getInputStream.readAllBytes(), UTF_8)
        index.waitFor() shouldBe 0
        staged shouldBe "Staged version\n"
        Files.readString(file) shouldBe "Unstaged version\n"
      }
    }
  }
}
