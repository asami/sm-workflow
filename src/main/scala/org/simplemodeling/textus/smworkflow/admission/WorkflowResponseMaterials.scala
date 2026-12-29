package org.simplemodeling.textus.smworkflow.admission

import org.goldenport.Consequence
import org.goldenport.cncf.action.ActionCall
import org.goldenport.cncf.workflow.{WorkflowComponentStorage, WorkflowMechanicalTransition}
import org.goldenport.cncf.workflow.WorkflowInstancePersistence.{InstanceRecord, HistoryEntry}
import org.goldenport.record.Record
import org.simplemodeling.textus.smworkflow.value as V

/** Field references to native retained state, selected without executing
  * any Workflow continuation. Small current business observations remain inline.
  * @since   Nov.  8, 2026
  * @version Nov. 29, 2026
  */
private[smworkflow] object WorkflowResponseMaterials {
  def referencesC(record: Record, call: ActionCall.Core,
    fields: Set[String] = Set("state", "completion", "validation", "selectedPlan")): Consequence[Vector[V.WorkflowRetainedFieldReference]] = {
    val service = Option(call.action).flatMap(_.request.service)
    val owner = service.collect {
      case "GoalPhaseService" => "GoalPhaseWorkflow"
      case "GoalTaskService" => "GoalTaskWorkflow"
      case "DelegateTaskService" => "DelegateTaskWorkflow"
      case "StandaloneFixService" => "StandaloneFixWorkflow"
      case "SplitPhaseService" => "SplitPhaseWorkflow"
    }
    def _value_(name: String): Option[Record] = record.getRecord(name).orElse(
      Option.when(name == "validation" && owner.contains("GoalPhaseWorkflow"))(
        record.getRecord("work").flatMap(_.getRecord("checkFailure")).flatMap(_.getRecord("validation"))).flatten)
    val selected = Vector("state", "completion", "validation", "selectedPlan")
      .filter(fields).flatMap(name => _value_(name).map(name -> _))
    if (owner.isEmpty || selected.isEmpty) Consequence.success(Vector.empty)
    else for {
      identity <- record.getString("sessionId").map(Consequence.success).getOrElse(invalid("response has no owning Session"))
      session <- WorkflowRetainedSnapshot.sessionC(owner.get, identity, call)
      (storage, current, core) = session
      references <- selected.foldLeft(Consequence.success(Vector.empty[V.WorkflowRetainedFieldReference])) { case (prior, (field, value)) => for {
        values <- prior
        reference <- if (field == "validation" && owner.contains("GoalPhaseWorkflow"))
          _goal_validation_c(value, current, storage, core) else selectC(field, value, current, core).map(Some(_))
        // Completion can append Evidence references or projection warnings to
        // the saved state after the business response was formed. Publish that
        // native source; its reader owns material access, not a duplicate read
        // and full-body comparison against the earlier response copy.
      } yield values ++ reference.map(r => V.WorkflowRetainedFieldReference(field, WorkflowRetainedSnapshot.publicReference(r))) }
    } yield references
  }

  private def _goal_validation_c(value: Record, current: InstanceRecord, storage: WorkflowComponentStorage,
    core: ActionCall.Core): Consequence[Option[WorkflowRetainedSnapshot.Reference]] = {
    val subject = for {
      source <- value.getString("sourceRevision").flatMap(_.toLongOption).filter(_ > 0)
      step <- value.getString("scopeIdentity").orElse(value.getString("step"))
      candidate <- value.getRecord("candidate")
      head <- candidate.getString("head")
      tree <- candidate.getString("tree")
    } yield (source, step, head, tree)
    subject.fold(Consequence.success(Option.empty[WorkflowRetainedSnapshot.Reference])) { (source, step, head, tree) =>
      val identity = current.identity.value
      val prefix = "ordered-validation:"
      val keys = if (value.getString("outcome").nonEmpty) Vector("validation")
        else current.history.reverseIterator.filter(_.revision.value > source)
          .map(_.causation.value).filter(_.startsWith(prefix)).map(_.stripPrefix(prefix)).toVector.distinct
      val carried = current.history.find(_.revision.value == source).filter(e =>
        GoalPhaseNativeValidation.isCarriedPrefix(e.causation.value)).map { saved =>
        if (saved.causation.value.startsWith(GoalPhaseNativeValidation.fixCheckResumeCause))
          GoalPhaseNativeValidation.fixCheckResumeKey
        else if (saved.causation.value.startsWith(GoalPhaseNativeValidation.resumeCause))
          GoalPhaseNativeValidation.resumeKey
        else GoalPhaseNativeValidation.admissionReassessmentKey
      }
      for {
        adapter <- storage.bindMechanicalC(GoalPhaseNativeRun.advanceOperation, GoalPhaseNativeValidation.codec)
        selected <- {
          def _find_c_(remaining: List[String]): Consequence[Option[WorkflowRetainedSnapshot.Reference]] = remaining match {
            case Nil => Consequence.success(None)
            case key :: rest =>
              val exact = WorkflowMechanicalTransition.Reference(s"$identity:ordered-validation:$source:$key", "1")
              adapter.loadRetainedC(exact)(using core.executionContext).flatMap {
                case Some(saved) if saved.receipt.next.identity == current.identity &&
                    saved.receipt.next.definition == current.definition &&
                    current.history.lift(saved.receipt.next.history.size - 1).contains(saved.receipt.next.history.last) &&
                    saved.receipt.payload.value.sourceRevision == source.toString &&
                    saved.receipt.payload.value.step == step &&
                    saved.receipt.payload.value.candidate.head == head && saved.receipt.payload.value.candidate.tree == tree =>
                  Consequence.success(Some(WorkflowRetainedSnapshot.Reference(WorkflowRetainedSnapshot.schema,
                    core.component.get.core.instanceId.canonicalKey, current.definition.workflowIdentity.value,
                    current.definition.workflowRevision.value, identity, exact.identity, exact.revision,
                    saved.receipt.next.revision.value.toString, "goal-validation", "json")))
                case _ => _find_c_(rest)
              }
          }
          _find_c_((keys ++ carried).distinct.toList)
        }
      } yield selected
    }
  }

  private def selectC(field: String, value: Record, current: InstanceRecord, core: ActionCall.Core):
      Consequence[WorkflowRetainedSnapshot.Reference] = {
    val identity = current.identity.value
    val owner = current.definition.workflowIdentity.value
    def entry(predicate: HistoryEntry => Boolean): Consequence[HistoryEntry] =
      current.history.reverse.find(predicate).map(Consequence.success).getOrElse(invalid("selected " + field + " has no native history source"))
    def reference(saved: HistoryEntry, key: String, kind: String): WorkflowRetainedSnapshot.Reference =
      WorkflowRetainedSnapshot.Reference(WorkflowRetainedSnapshot.schema, core.component.get.core.instanceId.canonicalKey,
        owner, current.definition.workflowRevision.value, identity, key, "1", saved.revision.value.toString, kind, "json")
    (owner, field) match {
      case ("GoalTaskWorkflow" | "DelegateTaskWorkflow", "state") if value.getRecord("localClosure").nonEmpty => for {
        revision <- value.getRecord("localClosure").flatMap(_.getRecord("target")).flatMap(_.getString("terminalRevision"))
          .filter(_.matches("[1-9][0-9]*")).map(Consequence.success)
          .getOrElse(invalid("bounded closure state has no original terminal revision"))
        saved <- entry(e => e.causation.value.startsWith("completion-records:") ||
          e.causation.value == "completion-records-continuation:" + revision)
        role = if (saved.causation.value.startsWith("completion-records-continuation:")) "admitted"
          else saved.causation.value.stripPrefix("completion-records:")
      } yield reference(saved, identity + ":completion-records:" + revision + ":" + role, "bounded-local-closure-state")
      case ("GoalTaskWorkflow" | "DelegateTaskWorkflow" | "StandaloneFixWorkflow", "state") =>
        entry(_.causation.value.startsWith("standalone-state:")).map(saved =>
          reference(saved, identity + ":standalone-state:" + saved.revision.value, "bounded-state"))
      case ("GoalPhaseWorkflow", "completion") =>
        current.history.find(_.causation.value == "ordered-local-completion:" + identity) match {
          case Some(saved) => Consequence.success(reference(saved, GoalPhasePostCompletionSync.reference(identity).identity, "goal-local-completion"))
          case None => for {
            intent <- entry(_.causation.value.startsWith("ordered-repository-intent:"))
            saved <- entry(_.causation.value.startsWith("ordered-repository-closed:"))
            source <- current.history.find(_.revision.value == intent.revision.value - 1).map(Consequence.success)
              .getOrElse(invalid("repository completion has no original adjacent source"))
          } yield reference(saved, identity + ":ordered-repository-closure:" + source.revision.value + ":closed", "goal-repository-completion")
        }
      case ("SplitPhaseWorkflow", "selectedPlan") => for {
        p <- GoalPhaseRuntimeParameters.decodeC(core.component.get.initializationParameters)
        declaration = SplitPhaseManagedStartAssembly.Declaration(p.configuration, p.instances, p.continuations)
        frontier <- SplitPhaseExecutionFrontierDataStorePort.bindForCallC(core, declaration)
        actual <- frontier.loadForCallC(current.identity, current.revision, core)
        selected <- actual match {
          case Some(SplitPhaseExecutionFrontier.Value.SelectedPreview(native)) =>
            entry(_.causation.value == "selected-preview-prepared:" + identity).map(saved =>
              reference(saved, native.identity, "split-selected-preview").copy(revision = native.revision))
          case Some(SplitPhaseExecutionFrontier.Value.SelectedApply(native)) =>
            entry(_.causation.value == "selected-application-intent:" + identity).map(saved =>
              reference(saved, native.identity, "split-selected-apply").copy(revision = native.revision))
          case _ => invalid("selected Split plan has no retained native frontier reference")
        }
      } yield selected
      case _ => invalid("public field has no supported native retained owner")
    }
  }
  private def invalid[A](reason: String): Consequence[A] = Consequence.stateConflict("Workflow response material " + reason)
}
