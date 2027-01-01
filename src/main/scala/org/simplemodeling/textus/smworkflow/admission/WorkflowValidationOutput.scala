package org.simplemodeling.textus.smworkflow.admission

import org.goldenport.Consequence
import org.goldenport.cncf.action.ActionCall
import org.goldenport.cncf.processexecution.*
import RepositorySyncNativeMergeValidation as V
import WorkflowProcessOutput.Slice

/** Receipt selection is separate from the authenticated workflow and process readers. */
private[admission] object WorkflowValidationOutput {
  enum Scope {
    case IssuedWork
    case Snapshot(step: Option[String], revision: Long)
  }
  final case class Subject(session: String, tree: String, head: Option[String], scope: Scope)
  final case class Selector(check: String, executionId: Option[StoredProcessExecutionId] = None)
  enum Selected {
    case Managed(reference: WorkflowSbtCompletion.Reference)
    case External(reference: WorkflowSbtCapture.ExternalReference, facts: WorkflowSbtValidation.Facts)
    case Inline(process: ProcessExecutionResult)
    case Legacy(stdout: String, stderr: String)
  }

  def selectC(subject: Subject, checks: Vector[V.Receipt], selected: Selector): Consequence[Selected] = {
    val choices = checks.filter(_.identity == selected.check).flatMap(_occurrences(subject, _))
      .filter {
        case Selected.Managed(reference) => selected.executionId.forall(_ == reference.intent.executionId)
        case _ => selected.executionId.isEmpty
      }
    // Some producers retain the same managed receipt both as a group member
    // and as the failed check. These entries name one execution.
    val (managed, other) = choices.partition { case Selected.Managed(_) => true; case _ => false }
    (managed.distinct ++ other) match {
      case Vector(value) => Consequence.success(value)
      case Vector() => Consequence.stateConflict("No retained output occurrence matches the selected check and candidate")
      case _ => Consequence.stateConflict("Retained check has multiple output occurrences; select its executionId")
    }
  }

  private def _occurrences(subject: Subject, receipt: V.Receipt): Vector[Selected] = {
    def _managed_(reference: WorkflowSbtCompletion.Reference, occurrence: Option[String]): Option[Selected] = {
      val context = reference.intent.ownerContext
      val inscope = subject.scope match {
        case Scope.IssuedWork => occurrence.forall(context.step.contains)
        case Scope.Snapshot(step, revision) =>
          context.step == occurrence.orElse(step) && context.sourceRevision.value < revision
      }
      Option.when(reference.valid && context.session.value == subject.session &&
        context.candidateTree.value == subject.tree && subject.head.forall(_ == context.candidateHead.value) &&
        context.check == receipt.identity && inscope)(Selected.Managed(reference))
    }
    def _inline_(process: Option[ProcessExecutionResult]): Vector[Selected] =
      process.toVector.map(Selected.Inline.apply)

    receipt.group match {
      case Some(group) if group.sourceTree == subject.tree && group.valid =>
        val built = group.build.toVector.flatMap(build => build.managed match {
          case Some(reference) => _managed_(reference, Some("build")).toVector
          case None => _inline_(build.process)
        })
        built ++ group.batches.zipWithIndex.flatMap { (batch, index) =>
          batch.managed match {
            case Some(reference) => _managed_(reference, Some("batch-" + index)).toVector
            case None => _inline_(batch.process)
          }
        }
      case Some(_) => Vector.empty
      case None => receipt.managedSbt match {
        case Some(reference) if V.storedProductOutputValid(receipt) => _managed_(reference, None).toVector
        case Some(_) => Vector.empty
        case None => receipt.externalCapture match {
          case Some(external) => receipt.sbt.filter(_ => external.association.session == subject.session &&
            external.association.candidateTree == subject.tree && external.association.check == receipt.identity)
            .map(facts => Selected.External(external, facts)).toVector
          case None => receipt.processObservation.orElse(receipt.carLint.map(_.process)).orElse(
            receipt.native.filter(_.request.check == receipt.identity).map(_.process)) match {
            case some @ Some(_) => _inline_(some)
            case None if receipt.native.isEmpty => Vector(Selected.Legacy(receipt.stdout, receipt.stderr))
            case None => Vector.empty
          }
        }
      }
    }
  }

  def rangeC(core: ActionCall.Core, selected: Selected, stream: ProcessExecutionStream,
    offset: Long, length: Int): Consequence[Slice] = selected match {
    case Selected.Managed(reference) =>
      WorkflowProcessOutput.rangeC(core, WorkflowSbtCompletion.capture(reference), stream, offset, length)
    case Selected.External(reference, facts) => WorkflowSbtCapture.rangeC(core, reference, facts, stream, offset, length)
    case Selected.Inline(process) =>
      WorkflowProcessOutput.requireCompleteC(WorkflowSbtCapture.termination(process),
        process.stdout.truncated || process.stderr.truncated).flatMap(_ =>
        WorkflowProcessOutput.inlineRangeC(_stream_(process, stream), offset, length))
    case Selected.Legacy(_, _) => WorkflowProcessOutput.unavailable("reference-absent")
  }

  private def _stream_(process: ProcessExecutionResult, stream: ProcessExecutionStream): ProcessExecutionCapture =
    stream match {
      case ProcessExecutionStream.Stdout => process.stdout
      case ProcessExecutionStream.Stderr => process.stderr
    }
}
