package org.simplemodeling.textus.smworkflow.admission

import org.goldenport.Consequence
import org.goldenport.cncf.processexecution.{GitObjectId, GitOperation, GitPath, GitTreeChange}
import RepositorySyncManagedFetch as F
import RepositorySyncManagedGitObservation as G
import RepositorySyncMergeCheckContinuation as M
import RepositorySyncNativeMergeValidation as C
import RepositorySyncNativeProgressStore as N
import RepositorySyncPurposeContentContinuation.exact

/** Staged amendments after confirmed FixCheck nonexecution, timeout or stopped repair.
  * @since   Dec. 14, 2026
  *  version Dec. 14, 2026
  * @version Dec. 16, 2026
  */
private[smworkflow] object RepositorySyncRevisedMergeCandidate {
  val revisedChoice = "AuthorizeRevisedMergeValidation"
  private val _revised_message = "The selected FixCheck cannot produce a result for the previous candidate. The current index contains a revised candidate. " +
    "Authorize this exact tree and its listed amendments to run fresh validation in the same Session. Defer writes nothing."

  final case class RevisedCandidate(actual: G.Native, indexTree: String, paths: Vector[String])

  def message(target: M.Target, timeoutMessage: String): String =
    if (target.canDeferFixCheck)
      "The selected FixCheck exited with a recorded failure. DeferFailedFixCheck retains that result and authorizes the remaining checks on the same candidate. Defer writes nothing."
    else if (target.repairStopped)
      "FixCheck exited with a recorded failure and its deterministic repair stopped. Authorize the exact revised staged tree and listed amendments for fresh validation in the same Session. Defer writes nothing."
    else if (target.revised.nonEmpty) _revised_message else if (target.timedOut) timeoutMessage else M.message

  def availableChoices(target: M.Target): Vector[String] =
    if (target.canDeferFixCheck) Vector(M.deferFailedFixCheck, "Defer")
    else if (target.revised.nonEmpty) Vector(revisedChoice, "Defer") else M.choices

  def knownChoice(choice: String): Boolean =
    M.choices.contains(choice) || choice == revisedChoice || choice == M.deferFailedFixCheck

  def checkDirectionUsesNoConflictPaths(operation: String, progression: Option[String]): Boolean =
    Set(RepositorySyncValidationContinuation.describeOperation, RepositorySyncValidationContinuation.adoptionOperation)(operation) &&
      progression.exists(Set("sync.ValidationChecking", "sync.ValidationPreparationRejected", "sync.ValidationRepairRequired",
        "sync.RepairDecisionRequired"))

  def pathDiscoveryRequiresOriginalIndex(progression: Option[String]): Boolean =
    !progression.contains("sync.MergeCheckContinuationAdmitted")

  def valid(target: M.Target, resolved: G.Observed => Boolean): Boolean =
    Option(target.revised).exists(values => values.forall(value => Option(value).exists(revised =>
      _eligible_revision(target.timedOut || target.repairStopped || target.preparationRefusal.nonEmpty, target.check, target.context) &&
        _valid_revision(target.actual, target.indexTree, revised, resolved))))

  def observeC(store: N.Store, pending: N.Stage, original: G.Native, originalTree: String, actual: G.Native,
    tree: String, settledFixCheck: Boolean, check: C.Check, resolved: G.Observed => Boolean): Consequence[Option[RevisedCandidate]] =
    if (tree == originalTree) C.preconditionsC(store, pending).map(_ => None)
    else if (_eligible_revision(settledFixCheck, check, store.context) && _same_merge(original, actual) && resolved(actual.observed)) for {
      before <- GitObjectId.parseC(originalTree)
      after <- GitObjectId.parseC(tree)
      changes <- WorkflowManagedProcessExecution.executeGitC(store.core, GitOperation.TreeChanges(before, after)).flatMap(_.valueC)
      paths <- amendmentPathsC(changes)
      value = RevisedCandidate(actual, tree, paths)
      _ <- C.preconditionsC(store, pending.copy(payload = _revised_payload(pending.payload, value)))
    } yield Some(value)
    else N.invalid("a changed index requires a confirmed FixCheck outcome or nonexecution and the same fully staged Full State merge")

  private def _eligible_revision(ended: Boolean, check: C.Check, context: F.StartContext): Boolean =
    (ended, check.kind, context.syncMode) match {
      case (true, WorkflowSbtValidation.Kind.FixCheck, "FULL_STATE") => true
      case _ => false
    }

  private def _same_merge(original: G.Native, actual: G.Native): Boolean = {
    val branch: String = original.observed.branch
    val head: String = original.observed.head
    val tracking: Option[String] = original.observed.trackingTip
    val merge: Option[String] = original.mergeHead
    val observedbranch: String = actual.observed.branch
    val observedhead: String = actual.observed.head
    val observedtracking: Option[String] = actual.observed.trackingTip
    val observedmerge: Option[String] = actual.mergeHead
    branch == observedbranch && head == observedhead && tracking == observedtracking && merge == observedmerge
  }

  private def _valid_revision(original: G.Native, tree: String, revised: RevisedCandidate, resolved: G.Observed => Boolean): Boolean =
    Option(revised.actual).exists(actual => resolved(actual.observed) && _same_merge(original, actual)) &&
      GitObjectId.parseC(revised.indexTree).isSuccess && revised.indexTree != tree && Option(revised.paths).exists(paths =>
        paths.nonEmpty && paths.forall(path => exact(path) && GitPath.parseC(path).isSuccess) && paths == paths.distinct.sorted)

  private[admission] def amendmentPathsC(changes: Vector[GitTreeChange]): Consequence[Vector[String]] = {
    val paths: Vector[String] = changes.map(_.path.value)
    if (paths.nonEmpty && paths.distinct.size == paths.size && changes.forall { change =>
        val oldmode: String = change.oldMode
        val newmode: String = change.newMode
        Set("100644", "100755")(newmode) && change.newBlob.nonEmpty && ((change.status, oldmode) match {
          case ("A", "000000") => change.oldBlob.isEmpty
          case ("M", _) => oldmode == newmode && change.oldBlob.exists(old => !change.newBlob.contains(old))
          case _ => false
        })
      })
      Consequence.success(paths.sorted)
    else N.invalid("revised merge requires only ordinary file additions and content changes")
  }

  private def _revised_payload(original: N.Payload, revised: RevisedCandidate): N.Payload =
    original.copy(indexTree = Some(revised.indexTree), after = Some(revised.actual.observed), assessment = None,
      requiredLint = None, reviewInputs = None, reviewSupplemental = None, formalFailure = None, validationPreparation = None)

  private[admission] def successorPayload(original: N.Payload, direction: M.Direction): N.Payload =
    direction.target.revised.fold(original)(_revised_payload(original, _))
      .copy(validation = None, mergeCheckContinuation = Some(direction))

  private[admission] def successfulSeed(target: M.Target): Vector[C.Receipt] =
    if (target.revised.nonEmpty) Vector.empty else target.successfulPrefix
}
