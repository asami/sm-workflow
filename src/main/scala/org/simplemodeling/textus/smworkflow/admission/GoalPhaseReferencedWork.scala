package org.simplemodeling.textus.smworkflow.admission

import java.text.Normalizer
import java.util.{Locale, UUID}
import java.util.function.BiPredicate
import org.goldenport.Consequence
import org.goldenport.cncf.action.ActionCall
import org.goldenport.cncf.processexecution.GitPath
import org.goldenport.cncf.resource.ResourceReadLimits
import org.goldenport.cncf.workspace.*
import GoalPhaseReviewRouteAdmission.{FileReference, FileScope}

/** Stages owner-selected review and repair material for the Claude File bridge.
  * Source entries remain in the issued candidate workspace. */
private[admission] object GoalPhaseReferencedWork {
  private val _directory = "target/sm-workflow/host/claude-work-orders"
  private val _allocation = "[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}".r
  private val _private_segments = Set(".git", ".aws", ".ssh", ".gnupg", ".textus", ".cncf", ".codex",
    ".codex-workflow", ".claude", ".config", ".kube", "credentials", "secrets", ".netrc", ".npmrc",
    ".pypirc", ".git-credentials", "id_rsa", "id_dsa", "id_ecdsa", "id_ed25519")
  private val _key_suffixes = Vector(".pem", ".key", ".p12", ".pfx", ".jks")
  private val _credential_markers =
    "(?i)-----BEGIN |gh[pousr]_|github_pat_|sk-|AKIA|ASIA|authorization|api[_-]?key|password|passwd|secret|token|://".r
  private val _manifest_file_limit = 256
  private val _write_policy = FileWritePolicy(ResourceReadLimits(WorkflowSbtCapture.maximumArtifactBytes))

  val contentMatcherProperty = "textus-ai.claude-file-work-order.admitted-text"

  final class Issued private[GoalPhaseReferencedWork] (val scope: FileScope, contents: Map[String, String]) {
    def contentMatcher: BiPredicate[String, String] =
      (path: String, text: String) => contents.get(path).contains(text)
  }

  def admitSourceContentsC(contents: Vector[String]): Consequence[Unit] =
    if (contents.forall(_material_allowed)) Consequence.unit
    else _invalid_c("Claude WorkOrder source contains a credential-like value")

  def readSourcesC(core: ActionCall.Core, paths: Vector[String]): Consequence[Vector[(String, String)]] = for {
    workspace <- _workspace_c(core)
    _ <- if (paths.forall(_source_allowed)) Consequence.unit else _invalid_c("Claude WorkOrder crosses its source scope")
    values <- paths.foldLeft(Consequence.success(Vector.empty[(String, String)])) { (prior, name) => for {
      retained <- prior
      path <- WorkspaceFilePath.parseC(name)
      file <- WorkflowFileExecution.readTextC(core, FileTarget(workspace), path,
        FileReadPolicy(ResourceReadLimits(WorkflowSbtCapture.maximumArtifactBytes)))
      text <- file.text.map(Consequence.success).getOrElse(_invalid_c("Referenced worktree source is unavailable"))
    } yield retained :+ (name -> text) }
  } yield values

  def stageC(core: ActionCall.Core, originalWorkBytes: Long, source: Vector[(String, String)],
    editable: Set[String], diff: String, evidence: String): Consequence[Issued] = for {
    workspace <- _workspace_c(core)
    _ <- if (source != null && editable != null && diff != null && evidence != null &&
        source.forall(_._2 != null)) Consequence.unit else _invalid_c("Claude WorkOrder material is missing")
    sourcePaths = source.map(_._1)
    _ <- if (originalWorkBytes > WorkflowAiDispatch.reviewMaximumBytes &&
        sourcePaths.forall(_source_allowed) && editable.subsetOf(sourcePaths.toSet) &&
        sourcePaths.map(_alias).distinct.size == sourcePaths.size) Consequence.unit
      else _invalid_c("Claude WorkOrder source scope or original byte measurement is invalid")
    _ <- admitSourceContentsC(source.map(_._2))
    _ <- if (_material_allowed(diff) && _material_allowed(evidence))
        Consequence.unit
      else _invalid_c("Claude WorkOrder material contains a credential-like value")
    sources = sourcePaths.map(path => FileReference(path, "source", editable(path)))
    artifacts = Vector(("candidate.diff", "diff", diff), ("work-evidence.txt", "evidence", evidence))
      .filter(_._3.nonEmpty)
    count = sources.size + artifacts.size
    _ <- if (count >= 1 && count <= _manifest_file_limit) Consequence.unit
      else _invalid_c("Claude WorkOrder requires 1 to 256 owner-selected files")
    staged <- if (artifacts.isEmpty) Consequence.success(Vector.empty[FileReference])
      else _stage_c(core, FileTarget(workspace), artifacts)
    contents = (source ++ staged.zip(artifacts).map((file, artifact) => file.path -> artifact._3)).toMap
  } yield new Issued(FileScope(workspace.value, originalWorkBytes, sources ++ staged), contents)

  /** The caller may discard a staging allocation after proven prelaunch refusal. */
  def discardC(core: ActionCall.Core, scope: FileScope): Consequence[Unit] = for {
    workspace <- _workspace_c(core)
    _ <- if (scope != null && scope.workspaceId == workspace.value && scope.files != null &&
        scope.files.forall(_ != null)) Consequence.unit
      else _invalid_c("Claude WorkOrder cleanup crosses the issued workspace")
    artifacts = scope.files.filterNot(_.kind == "source")
    _ <- if (artifacts.forall(_owned_artifact) && artifacts.map(_.path).distinct.size == artifacts.size &&
        artifacts.map(_.path.split("/").dropRight(1).mkString("/")).distinct.size <= 1)
        Consequence.unit
      else _invalid_c("Claude WorkOrder cleanup crosses the created artifact inventory")
    _ <- _discard_c(core, FileTarget(workspace), artifacts)
  } yield ()

  private def _workspace_c(core: ActionCall.Core): Consequence[WorkspaceId] =
    if (core == null || core.executionContext == null)
      _invalid_c("Claude WorkOrder staging requires its owning call")
    else WorkspaceId.parseC(RepositorySyncDirectoryList.workspace(core, "sm-workflow-repository"))

  private def _stage_c(core: ActionCall.Core, target: FileTarget,
    artifacts: Vector[(String, String, String)]): Consequence[Vector[FileReference]] = for {
    allocation <- WorkspaceFilePath.parseC(s"${_directory}/${UUID.randomUUID()}")
    directory <- WorkflowFileExecution.prepareDirectoryC(core, target, allocation)
    _ <- if (directory.target == target && directory.path == allocation &&
        directory.outcome == FilePrepareDirectoryOutcome.Created) Consequence.unit
      else _invalid_c("Claude WorkOrder could not prepare a new managed artifact directory")
    staged <- artifacts.foldLeft(Consequence.success(Vector.empty[FileReference])) { (previous, entry) =>
      previous.flatMap { created =>
        val (name, kind, text) = entry
        val path = s"${allocation.value}/$name"
        val next = for {
          file <- WorkspaceFilePath.parseC(path)
          written <- WorkflowFileExecution.writeTextC(core, target, file, text, FileWriteMode.CreateNew, _write_policy)
          _ <- if (written.target == target && written.path == file && written.outcome == FileWriteOutcome.Created)
              Consequence.unit
            else _invalid_c("Claude WorkOrder could not create its pending " + kind + " file")
        } yield created :+ FileReference(path, kind, editable = false)
        next.recoverWith { cause =>
          _discard_c(core, target, created).flatMap(_ => Consequence.Failure(cause))
        }
      }
    }
  } yield staged

  private def _discard_c(core: ActionCall.Core, target: FileTarget,
    files: Vector[FileReference]): Consequence[Unit] =
    files.foldLeft(Consequence.unit) { (previous, reference) => previous.flatMap { _ =>
      for {
        path <- WorkspaceFilePath.parseC(reference.path)
        deleted <- WorkflowFileExecution.deleteC(core, target, path)
        _ <- if (deleted.target == target && deleted.path == path &&
            (deleted.outcome == FileDeleteOutcome.Deleted || deleted.outcome == FileDeleteOutcome.Absent))
            Consequence.unit
          else _invalid_c("Claude WorkOrder could not discard its created " + reference.kind + " file")
      } yield ()
    } }

  private def _owned_artifact(reference: FileReference): Boolean =
    reference.path != null && reference.path.startsWith(_directory + "/") && !reference.editable &&
      (reference.path.stripPrefix(_directory + "/").split("/", -1).toVector match {
        case Vector(id, "candidate.diff") if reference.kind == "diff" => _allocation.matches(id)
        case Vector(id, "work-evidence.txt") if reference.kind == "evidence" => _allocation.matches(id)
        case _ => false
      })

  private def _source_allowed(path: String): Boolean =
    WorkspaceRelativePath.parseC(path).isSuccess && path.length <= 512 && !path.contains(':') &&
      GitPath.parseC(path).isSuccess && {
        val alias = _alias(path)
        alias != _directory && !alias.startsWith(_directory + "/") &&
          alias.split("/", -1).forall(segment => !_private_segments(segment) && !segment.startsWith(".env") &&
            !_key_suffixes.exists(segment.endsWith))
      }

  // Keep the existing review credential detector on a bounded context around
  // likely markers, including URL user info immediately after the separator.
  private def _material_allowed(text: String): Boolean =
    _credential_markers.findAllMatchIn(text).forall { hit =>
      val end = hit.end + 384.min(text.length - hit.end)
      GoalPhaseReviewMaterial.maySupply(text.substring((hit.start - 128).max(0), end))
    }

  private def _alias(path: String): String =
    Normalizer.normalize(path, Normalizer.Form.NFC).toLowerCase(Locale.ROOT)

  private def _invalid_c[A](reason: String): Consequence[A] =
    Consequence.stateConflict(reason)
}
