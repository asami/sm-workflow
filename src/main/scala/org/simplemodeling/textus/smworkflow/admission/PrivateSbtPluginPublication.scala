package org.simplemodeling.textus.smworkflow.admission

import io.circe.Json
import io.circe.generic.auto.*
import io.circe.syntax.*
import java.nio.file.Path
import scala.util.Try
import scala.util.control.NonFatal
import org.goldenport.Consequence
import org.goldenport.cncf.action.ActionCall
import org.goldenport.cncf.processexecution.*
import org.goldenport.cncf.resource.ResourceReadLimits
import org.goldenport.cncf.workspace.*
import org.simplemodeling.textus.smworkflow.SmWorkflowComponent

/** Scoped publication of a real sbt plugin for an accepted DelegateTask commit.
  * @since Dec. 3, 2026
  * @version Dec. 3, 2026
  */
private[smworkflow] object PrivateSbtPluginPublication {
  val marker = "SM_WORKFLOW_PRIVATE_PLUGIN_PUBLISHED_V1 "
  private val _result_schema = "sm-workflow.private-sbt-plugin-result.v1"
  private val _parser = io.circe.jawn.JawnParser(allowDuplicateKeys = false)
  private val _scope = "private-sbt-plugin"
  private val _legacy_prefix = "Use a destination-owned task-private publication scoped to "
  private val _legacy_suffix = "; no shared fallback."

  final case class Binding(ownerWorkspace: String, repository: String, repositoryRoot: String, staging: String,
    program: String, requestIdentity: String, destinationSession: String, coordinate: String, scalaBinary: String, sbtBinary: String)

  final case class Artifact(path: String, sha256: String, byteCount: Int) derives io.circe.Codec.AsObject
  final case class Receipt(schema: String, publication: String, commit: String, tree: String,
    coordinate: String, repositoryRoot: String, scalaBinary: String, sbtBinary: String, jar: Artifact, pom: Artifact) derives io.circe.Codec.AsObject

  private def _invalid[A](reason: String): Consequence[A] =
    Consequence.stateConflict("Private sbt plugin publication: " + reason)
  private def _identifier(value: String): Boolean =
    value != null && value.matches("[A-Za-z0-9][A-Za-z0-9_.-]{0,127}")
  private def _coordinate(value: String): Boolean =
    Option(value).exists { text =>
      val pieces = text.split(":", -1)
      pieces.length == 3 && pieces.forall(_identifier) &&
        pieces(0).split("\\.", -1).forall(_identifier) && pieces(2).endsWith("-SNAPSHOT")
    }
  private def _absolute(value: String): Boolean =
    Try(Path.of(value)).toOption.exists(p => p.isAbsolute && p.getNameCount > 0 && p.normalize().toString == value)
  private def _disjoint(left: Path, right: Path): Boolean =
    !left.startsWith(right) && !right.startsWith(left)
  private def _canonical_directory(path: Path): Boolean =
    Try(path.toRealPath()).toOption.contains(path) && java.nio.file.Files.isDirectory(path)
  def valid(binding: Binding): Boolean =
    binding != null && WorkspaceId.parseC(binding.ownerWorkspace).isSuccess &&
      WorkspaceRelativePath.parseC(binding.repository).isSuccess &&
      WorkspaceRelativePath.parseC(binding.staging).isSuccess &&
      _disjoint(Path.of(binding.repository), Path.of(binding.staging)) &&
      _absolute(binding.repositoryRoot) && _identifier(binding.program) &&
      Option(binding.destinationSession).exists(_.matches("[A-Za-z0-9][A-Za-z0-9:_.-]{0,511}")) &&
      _identifier(binding.requestIdentity) && _coordinate(binding.coordinate) &&
      Option(binding.scalaBinary).exists(_.matches("[0-9]+(?:\\.[0-9]+)?")) &&
      Option(binding.sbtBinary).exists(_.matches("[0-9]+\\.[0-9]+"))

  /** The already-issued plugin request used one explicit, finite legacy
    * clause. Keep its exact approved directory without rewriting Task input.
    */
  def contractRootC(contract: DelegateTask.Contract): Consequence[Option[String]] = {
    val text = contract.consumerInstructions
    if (!text.startsWith(_legacy_prefix)) Consequence.success(None)
    else {
      val end = text.indexOf(_legacy_suffix, _legacy_prefix.length)
      val root = Option.when(end >= 0)(text.substring(_legacy_prefix.length, end))
        .filter(path => _absolute(path) && !path.exists(character => character.isControl || character == ';'))
      root.map(value => Consequence.success(Some(value))).getOrElse(_invalid("invalid retained private repository clause"))
    }
  }

  def admissionC(binding: Binding, contract: DelegateTask.Contract, input: StandaloneFixExecution.Input,
    session: String): Consequence[Unit] = contractRootC(contract).flatMap { root =>
    if (valid(binding) && root.contains(binding.repositoryRoot) &&
        contract.role == "destination" && contract.permittedOperations.contains("publishLocal") &&
        input.requestIdentity == binding.requestIdentity && session == binding.destinationSession &&
        contract.artifactCoordinates == Vector(binding.coordinate))
      Consequence.unit
    else _invalid("host declaration differs from the admitted destination, private repository or coordinates")
  }

  def legacyNonstartC(previous: Option[LocalPublication.Result], source: LocalPublication.Source): Consequence[Unit] =
    if (previous.forall(value => value.status == "admission-rejected" && value.request.source == source &&
        value.process.isEmpty && value.nextPreparation.isEmpty && value.request.target.privatePlugin.isEmpty))
      Consequence.unit
    else _invalid("previous ordinary publication does not prove a matching prelaunch admission rejection")

  private def _publication(source: LocalPublication.Source): String = "plugin-" + source.head

  private def _layout(binding: Binding): (String, String, String) = {
    val p = binding.coordinate.split(":")
    val module = p(1) + "_" + binding.scalaBinary + "_" + binding.sbtBinary
    val folder = p(0).replace('.', '/') + "/" + module + "/" + p(2) + "/"
    (p(0), module, folder + module + "-" + p(2))
  }

  private def _result_matches(request: LocalPublication.Request, binding: Binding, receipt: Receipt): Boolean = {
    def artifact(value: Artifact, expected: String, maximum: Int): Boolean = value != null &&
      value.path == expected && Option(value.sha256).exists(_.matches("[a-f0-9]{64}")) &&
      value.byteCount > 0 && value.byteCount <= maximum
    val base = _layout(binding)._3
    receipt != null && receipt.schema == _result_schema && receipt.publication == _publication(request.source) &&
      receipt.commit == request.source.head && receipt.tree == request.source.tree &&
      receipt.coordinate == binding.coordinate && receipt.repositoryRoot == binding.repositoryRoot &&
      receipt.scalaBinary == binding.scalaBinary && receipt.sbtBinary == binding.sbtBinary &&
      artifact(receipt.jar, base + ".jar", 32 * 1024 * 1024) && artifact(receipt.pom, base + ".pom", 1024 * 1024)
  }

  def retainedValid(result: LocalPublication.Result): Boolean = result.request.target.privatePlugin match {
    case None => result.privatePlugin.isEmpty
    case Some(binding) if result.status == "published" =>
      valid(binding) && result.request.source.clean && result.request.input.ownerSessionId.contains(binding.destinationSession) &&
        result.privatePlugin.exists(_result_matches(result.request, binding, _)) &&
        result.artifact.isEmpty && result.applicability.isEmpty && result.process.exists(raw =>
          WorkflowSbtCapture.decode(raw).toOption.exists(p => p.safeProgramIdentity == binding.program &&
            p.termination == ProcessExecutionTermination.Exited(0) &&
            receiptC(result.request, binding, p).toOption == result.privatePlugin))
    case Some(_) => result.privatePlugin.isEmpty && result.status != "unnecessary"
  }

  private[admission] def receiptC(request: LocalPublication.Request, binding: Binding,
    actual: ProcessExecutionResult): Consequence[Receipt] = {
    val capture = WorkflowSbtCapture.text(actual.stdout)
    val lines = capture.value.linesIterator.map(_.stripPrefix("[info] ").trim).filter(_.startsWith(marker)).toVector
    if (actual.termination != ProcessExecutionTermination.Exited(0) || actual.safeProgramIdentity != binding.program ||
        capture.textStatus != "complete" || lines.size != 1 || lines.head.length > 8192)
      _invalid("no unique complete successful producer receipt")
    else _parser.parse(lines.head.stripPrefix(marker)).flatMap(json =>
      json.as[Receipt].filterOrElse(_.asJson == json, io.circe.DecodingFailure("undeclared producer receipt fields", Nil)))
      .fold(error => _invalid(error.getMessage), receipt =>
        if (_result_matches(request, binding, receipt)) Consequence.success(receipt)
        else _invalid("producer receipt crosses the selected source, root, coordinate or layout"))
  }

  private[admission] def envelope(request: LocalPublication.Request, binding: Binding, owner: Path, build: Path): Json = {
    val publication = _publication(request.source)
    Json.obj("schema" -> "cncf.scoped-sbt-input.v1".asJson, "kind" -> "producer".asJson,
      "component" -> SmWorkflowComponent.componentId.name.asJson, "buildWorkspace" -> request.target.workspace.asJson,
      "ownerWorkspace" -> binding.ownerWorkspace.asJson, "scope" -> _scope.asJson, "selection" -> publication.asJson,
      "publication" -> publication.asJson, "repository" -> binding.repository.asJson, "staging" -> binding.staging.asJson,
      "privatePlugin" -> Json.obj("schema" -> "sm-workflow.private-sbt-plugin.v1".asJson,
        "buildRoot" -> build.toString.asJson, "ownerRoot" -> owner.toString.asJson,
        "repositoryRoot" -> binding.repositoryRoot.asJson, "stagingRoot" -> owner.resolve(binding.staging).toString.asJson,
        "target" -> request.target.identity.asJson, "destinationComponent" -> request.target.component.asJson,
        "commit" -> request.source.head.asJson, "tree" -> request.source.tree.asJson, "coordinate" -> binding.coordinate.asJson,
        "scalaBinary" -> binding.scalaBinary.asJson, "sbtBinary" -> binding.sbtBinary.asJson))
  }

  private def _roots_c(core: ActionCall.Core, workspace: String, binding: Binding): Consequence[(Path, Path)] = for {
    roots <- ManagedDevelopmentRuntime.rootsC(core)
    owner <- roots.get(binding.ownerWorkspace).filter(_absolute).map(value => Consequence.success(Path.of(value)))
      .getOrElse(_invalid("private publication owner workspace is missing"))
    build <- roots.get(workspace).filter(_absolute).map(value => Consequence.success(Path.of(value)))
      .getOrElse(_invalid("plugin build workspace is missing"))
    _ <- if (_canonical_directory(owner) && _canonical_directory(build) && _disjoint(owner, build) &&
      owner.resolve(binding.repository).toString == binding.repositoryRoot) Consequence.unit
      else _invalid("workspace plan differs from the exact private repository or crosses the build root")
  } yield (owner, build)

  def preflightC(core: ActionCall.Core, target: LocalPublication.Target, binding: Binding): Consequence[Unit] =
    _execution_roots_c(core, target.workspace, binding).map(_ => ())

  private def _execution_roots_c(core: ActionCall.Core, workspace: String, binding: Binding): Consequence[(Path, Path)] = for {
    roots <- _roots_c(core, workspace, binding)
    plan <- LocalPublicationSourceApplicability.processPlanC(core)
    programs <- plan.hcursor.get[Vector[Json]]("sbtPrograms")
      .fold(error => _invalid(error.message), Consequence.success)
    matches = programs.filter(row => row.hcursor.get[String]("target").contains(workspace) &&
      row.hcursor.get[String]("operation").contains("scoped-publish"))
    _ <- if (matches.map(_.hcursor.get[String]("identity").toOption) == Vector(Some(binding.program)))
      Consequence.unit else _invalid("no unique host-bound ScopedPublish program for this plugin; publication has not started")
  } yield roots

  def executeC(core: ActionCall.Core, request: LocalPublication.Request, binding: Binding): Consequence[SbtExecutionAttempt] = for {
    build <- WorkspaceId.parseC(request.target.workspace)
    owner <- WorkspaceId.parseC(binding.ownerWorkspace)
    repository <- WorkspaceRelativePath.parseC(binding.repository)
    staging <- WorkspaceRelativePath.parseC(binding.staging)
    publication = _publication(request.source)
    folder = binding.staging + "/" + publication
    path <- WorkspaceFilePath.parseC(folder + "/input.json")
    relative <- WorkspaceRelativePath.parseC(path.value)
    target = SbtTarget(build, scopedInput = Some(SbtScopedInput(SmWorkflowComponent.componentId, build, owner,
      _scope, publication, relative, Some(SbtScopedPublication(publication, repository, staging)))))
    prepared = for {
      roots <- _execution_roots_c(core, request.target.workspace, binding)
      files = FileTarget(owner)
      _ <- _directory_c(core, files, binding.repository)
      _ <- _directory_c(core, files, folder)
      _ <- if (_canonical_directory(roots._1.resolve(binding.repository)) &&
        _canonical_directory(roots._1.resolve(binding.staging))) Consequence.unit
        else _invalid("publication and staging must resolve to the declared canonical directories")
      written <- WorkflowFileExecution.writeTextC(core, files, path, envelope(request, binding, roots._1, roots._2).noSpaces, FileWriteMode.CreateNew)
      _ <- if (written.outcome == FileWriteOutcome.Created) Consequence.unit
        else _invalid("selection file already exists; no publication replay")
    } yield ()
    result <- prepared match {
      case Consequence.Failure(reason) =>
        Consequence.success[SbtExecutionAttempt](SbtExecutionAttempt.AdmissionRejected(target, SbtOperation.ScopedPublish, reason))
      case Consequence.Success(_) => new ManagedDevelopmentRuntime.ExecutionCall(core).runC(target, SbtOperation.ScopedPublish)
    }
    _ <- WorkflowManagedProcessExecution.attemptTargetC(result, target, SbtOperation.ScopedPublish)
  } yield result

  private def _directory_c(core: ActionCall.Core, target: FileTarget, path: String): Consequence[Unit] =
    path.split('/').scanLeft("")((parent, name) => if (parent.isEmpty) name else parent + "/" + name)
      .tail.foldLeft(Consequence.unit)((prior, part) => for {
        _ <- prior
        value <- WorkspaceFilePath.parseC(part)
        actual <- WorkflowFileExecution.prepareDirectoryC(core, target, value)
        _ <- if (actual.target == target && actual.path == value &&
          actual.outcome != FilePrepareDirectoryOutcome.Conflict) Consequence.unit
          else _invalid("directory result crossed the admitted private workspace")
      } yield ())

  def observeC(core: ActionCall.Core, request: LocalPublication.Request, binding: Binding, actual: ProcessExecutionResult):
      Consequence[Receipt] = for {
    receipt <- receiptC(request, binding, actual)
    _ <- verifyFilesC(core, request, binding, receipt)
  } yield receipt

  def verifyFilesC(core: ActionCall.Core, request: LocalPublication.Request, binding: Binding, receipt: Receipt): Consequence[Unit] = for {
    roots <- _roots_c(core, request.target.workspace, binding)
    _ <- if (_result_matches(request, binding, receipt) && _canonical_directory(roots._1.resolve(binding.repository)))
      Consequence.unit else _invalid("retained plugin receipt or repository root changed")
    owner <- WorkspaceId.parseC(binding.ownerWorkspace)
    jar <- _read_c(core, FileTarget(owner), binding, receipt.jar)
    pom <- _read_c(core, FileTarget(owner), binding, receipt.pom)
    _ <- if (_plugin_jar(jar, request.target.component) && _maven_pom(binding, pom)) Consequence.unit
      else _invalid("published JAR or POM does not identify the selected sbt plugin")
  } yield ()

  private def _read_c(core: ActionCall.Core, target: FileTarget, binding: Binding, artifact: Artifact): Consequence[Vector[Byte]] = for {
    path <- WorkspaceFilePath.parseC(binding.repository + "/" + artifact.path)
    actual <- WorkflowFileExecution.readBytesC(core, target, path, FileRepresentation.Identity,
      FileReadPolicy(ResourceReadLimits(artifact.byteCount)))
    result <- actual.bytes.filter(bytes => actual.target == target && actual.path == path &&
      bytes.size == artifact.byteCount && java.util.HexFormat.of().formatHex(java.security.MessageDigest
        .getInstance("SHA-256").digest(bytes.toArray)) == artifact.sha256)
      .map(Consequence.success).getOrElse(_invalid("published file is absent or differs from its producer receipt"))
  } yield result

  private def _plugin_jar(bytes: Vector[Byte], component: String): Boolean = try {
    scala.util.Using.resource(new java.util.zip.ZipInputStream(new java.io.ByteArrayInputStream(bytes.toArray))) { zip =>
      val buffer = new Array[Byte](8192)
      var remainder = 96 * 1024 * 1024
      var plugins = Vector.empty[String]
      val classes = scala.collection.mutable.Set.empty[String]
      var entry = zip.getNextEntry()
      while (entry != null) {
        if (!entry.isDirectory && entry.getName.endsWith(".class")) classes += entry.getName
        if (!entry.isDirectory && entry.getName == "sbt/sbt.autoplugins") {
          val content = zip.readNBytes(65537)
          if (content.length > 65536) throw new java.io.IOException("Oversized plugin descriptor")
          remainder -= content.length
          plugins :+= java.nio.charset.StandardCharsets.UTF_8.newDecoder()
            .decode(java.nio.ByteBuffer.wrap(content)).toString
        }
        var count = zip.read(buffer)
        while (count > 0 && remainder >= 0) {
          remainder -= count
          count = zip.read(buffer)
        }
        if (remainder < 0) throw new java.io.IOException("Oversized expanded plugin JAR")
        entry = zip.getNextEntry()
      }
      val names = plugins.flatMap(_.linesIterator.map(_.trim).filter(_.nonEmpty).toVector)
      plugins.size == 1 && names.contains(component) && names.forall { name =>
        name.matches("[A-Za-z_$][A-Za-z0-9_$.]*") &&
          classes(name.replace('.', '/') + "$.class")
      }
    }
  } catch { case NonFatal(_) => false }

  private def _maven_pom(binding: Binding, bytes: Vector[Byte]): Boolean = try {
    val factory = javax.xml.parsers.DocumentBuilderFactory.newInstance()
    factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
    factory.setAttribute(javax.xml.XMLConstants.ACCESS_EXTERNAL_DTD, "")
    factory.setAttribute(javax.xml.XMLConstants.ACCESS_EXTERNAL_SCHEMA, "")
    val doc = factory.newDocumentBuilder().parse(new java.io.ByteArrayInputStream(bytes.toArray)).getDocumentElement()
    def direct(parent: org.w3c.dom.Node, name: String): Vector[org.w3c.dom.Node] =
      Vector.tabulate(parent.getChildNodes.getLength)(parent.getChildNodes.item).filter(_.getNodeName == name)
    def values(name: String): Vector[String] = direct(doc, name).map(_.getTextContent.trim)
    def properties(name: String): Vector[String] =
      direct(doc, "properties").flatMap(direct(_, name)).map(_.getTextContent.trim)
    val (group, module, _) = _layout(binding)
    doc.getNodeName == "project" && values("groupId") == Vector(group) &&
      values("artifactId") == Vector(module) && values("version") == Vector(binding.coordinate.split(":").last) &&
      values("packaging") == Vector("jar") && properties("scalaVersion") == Vector(binding.scalaBinary) &&
      properties("sbtVersion") == Vector(binding.sbtBinary)
  } catch { case NonFatal(_) => false }
}
