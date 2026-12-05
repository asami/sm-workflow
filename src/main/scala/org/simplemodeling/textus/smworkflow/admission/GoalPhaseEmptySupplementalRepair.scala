package org.simplemodeling.textus.smworkflow.admission

import io.circe.Json
import org.goldenport.Consequence
import org.goldenport.cncf.action.ActionCall
import java.nio.charset.StandardCharsets.UTF_8
import org.goldenport.cncf.processexecution.{GitObjectId, GitOperation, GitPath, GitSelectionId, GitSelectionParameters}
import GoalPhaseNativeRun as F
import GoalPhaseNativeValidation as N
import GoalPhaseValidationRecovery as R

/** Terminal provenance for a test-source correction to an empty Phase qualification. */
private[admission] object GoalPhaseEmptySupplementalRepair {
  final case class SuiteSource(path: String, blob: String, suites: Vector[String]) derives io.circe.Codec.AsObject
  private val _maximum_source_bytes = 262144
  def targetC(source: GoalPhaseFailedPhaseRepairAdoption.Source, d: F.Declaration,
    core: ActionCall.Core): Consequence[R.RecoveryTarget] = {
    val from = source.from
    val state = source.controller
    val failed = source.failed
    for {
      _ <- if (from == failed.record && source.candidate.payload.candidate.contains(failed.payload.candidate) &&
          state.candidate == source.candidate.payload.candidate && from.suspension.isEmpty &&
          source.candidate.payload.selectedPaths == source.candidate.payload.stagedPaths &&
          state.plan.phasePathsOwned(source.candidate.payload.stagedPaths) &&
          from.currentProgression.exists(_.value == "phase.Decision")) Consequence.unit
        else F.invalid("Empty supplemental repair requires the exact failed Phase candidate and Decision")
      suites <- N.emptySupplementalSuites(failed.payload).map(Consequence.success)
        .getOrElse(F.invalid("Supplemental TestOnly has no complete original zero-test result"))
      proof <- N.emptySupplementalAttemptC(source.session, d, core, source.candidate, state, failed, source.dependencyChain)
      check = failed.payload.selected.last
      target = R.RecoveryTarget(from.identity.value, state.plan.identity, state.plan.revision,
        source.session.started.receipt.payload.value.base, failed.payload.candidate, failed.payload.sourceRevision,
        from.revision.value.toString, failed.payload.step, check.identity, check.ordinal, 0,
        proof._1.record.revision.value.toString, emptySupplemental = Some(R.EmptySupplemental(
          source.session.participantIdentity, proof._2.record.revision.value.toString, suites,
          source.candidate.payload.stagedPaths)))
      _ <- if (R.validTarget(target)) Consequence.unit else F.invalid("Empty supplemental repair target is incomplete")
    } yield target
  }

  /** The previously staged Release contribution is carried byte-for-byte. */
  def candidateC(core: ActionCall.Core, target: R.RecoveryTarget, sourcePath: String, proof: Option[SuiteSource],
    candidate: GoalPhaseNativeCandidate.Payload): Consequence[Unit] = for {
    subject <- target.emptySupplemental.map(Consequence.success)
      .getOrElse(F.invalid("Supplemental repair has no actual retained source"))
    selected <- candidate.candidate.map(Consequence.success)
      .getOrElse(F.invalid("Supplemental repair has no new candidate"))
    _ <- if (selected.head == target.candidate.head && selected.tree != target.candidate.tree &&
        candidate.selectedPaths.toSet == (subject.carriedPaths :+ sourcePath).toSet)
      Consequence.unit else F.invalid("Supplemental correction must keep the old base and affect only its owned test source")
    before <- GitObjectId.parseC(target.candidate.tree)
    after <- GitObjectId.parseC(selected.tree)
    changes <- WorkflowManagedProcessExecution.executeGitC(core, GitOperation.TreeChanges(before, after)).flatMap(_.valueC)
    _ <- changes match {
      case Vector(change) if change.path.value == sourcePath && change.oldMode == change.newMode &&
          Set("100644", "100755")(change.oldMode) && change.oldBlob.nonEmpty && change.newBlob.nonEmpty &&
          change.oldBlob != change.newBlob && proof.forall(p => change.oldBlob.exists(_.value == p.blob)) => Consequence.unit
      case _ => F.invalid("Supplemental correction must change only the existing suite source and preserve carried Release bytes")
    }
  } yield ()

  def legacySourcePathAllowed(path: String, suites: Vector[String]): Boolean =
    RepositorySyncNativeConflictInput.relative(path) && suites.exists { suite =>
      val expected = "src/test/scala/" + suite.replace('.', '/') + ".scala"
      path == expected || path.endsWith("/" + expected)
    }

  def sourcePathAllowed(path: String): Boolean = RepositorySyncNativeConflictInput.relative(path) &&
    path.endsWith(".scala") && !path.exists(c => c == '*' || c == '?' || c == '[' || c == ']') &&
    path.split('/').toVector.dropRight(1).sliding(3).count(_ == Vector("src", "test", "scala")) == 1

  def correctiveSourcePath(owned: Vector[String], carried: Vector[String]): Option[String] =
    if (!carried.forall(owned.contains)) None else owned.filterNot(carried.contains) match {
      case Vector(path) if sourcePathAllowed(path) => Some(path)
      case _ => None
    }

  def sourceC(core: ActionCall.Core, candidateTree: String, name: String, suites: Vector[String],
    registered: Vector[String]): Consequence[SuiteSource] = for {
    ordinal <- Option.when(sourcePathAllowed(name))(registered.indexOf(name) + 1).filter(_ > 0)
      .map(Consequence.success).getOrElse(F.invalid("Corrective suite source is not an exact registered test path"))
    identity <- GitSelectionId.parseC("goal-path-" + ordinal)
    path <- GitPath.parseC(name)
    tree <- GitObjectId.parseC(candidateTree)
    selection = GitSelectionParameters(identity, Vector(path))
    rows <- WorkflowManagedProcessExecution.executePurposeC(core, GitOperation.TreeEntries(tree, identity), selection).flatMap(_.valueC)
    entry <- rows match {
      case Vector(row) if row.path == path =>
        row.entry.filter(e => Set("100644", "100755")(e.mode)).map(Consequence.success)
          .getOrElse(F.invalid("Corrective suite source is not a regular file in the retained candidate tree"))
      case _ => F.invalid("Corrective suite source lookup returned a different path")
    }
    blob <- WorkflowManagedProcessExecution.executeGitC(core, GitOperation.BlobContent(entry.blob)).flatMap(_.valueC)
    text <- blob.text.filter(t => blob.bytes.size <= _maximum_source_bytes && t.getBytes(UTF_8).toVector == blob.bytes)
      .map(Consequence.success).getOrElse(F.invalid("Corrective suite source is not complete bounded UTF-8 text"))
    selected = suites.filter(GoalPhaseReleaseFocusedTests.declaresSuite(text, _))
    _ <- if (selected.nonEmpty) Consequence.unit else F.invalid("Corrective source does not declare a selected suite in its actual package")
  } yield SuiteSource(name, entry.blob.value, selected)

  private[admission] def program(plan: Json, check: N.Check): Option[Json] =
    plan.hcursor.get[Vector[Json]]("sbtPrograms").toOption.flatMap(_.filter { row =>
      row.hcursor.get[String]("target").contains(check.workspaceIdentity) &&
        row.hcursor.get[String]("operation").contains("test-only")
    } match {
      case Vector(row) => Some(row)
      case _ => None
    })
}
