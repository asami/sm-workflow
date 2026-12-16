package org.simplemodeling.textus.smworkflow.admission

import io.circe.{Decoder, Encoder, Json}
import io.circe.generic.semiauto.{deriveDecoder, deriveEncoder}
import io.circe.syntax.*
import org.goldenport.Consequence
import org.goldenport.cncf.processexecution.GitObjectId
import RepositorySyncNativeProgressStore as N

/** The old CLI returned a typed Git failure but did not retain its capture.
  * A trusted host may retain that observation against the original intent.
  */
private[smworkflow] object RepositorySyncLegacyCommitFailure {
  val purpose = "repository-sync-legacy-commit-failure"
  val schema = "sm-workflow.repository-sync-legacy-commit-failure.v1"

  final case class Scope(component: String, session: String, participant: String,
    intent: String, revision: Long, root: String, parent: String, mergeHead: String, tree: String)
  object Scope {
    given Encoder[Scope] = deriveEncoder
    given Decoder[Scope] = deriveDecoder
  }
  final case class Observation(schemaVersion: String, scope: Scope, trace: String, launcherPid: Long, exitCode: Int)
  object Observation {
    given Encoder[Observation] = deriveEncoder
    given Decoder[Observation] = deriveDecoder
  }

  def key(scope: Scope): String =
    ThreeWorkflowExternalEvidencePorts.key(scope.session, scope.intent, scope.revision.toString)

  def scopeC(store: N.Store, intent: N.Stage): Consequence[Scope] = for {
    component <- store.core.component.map(Consequence.success)
      .getOrElse(N.invalid("Legacy commit evidence requires its owning component"))
    parent <- intent.payload.mergeHead.map(Consequence.success)
      .getOrElse(N.invalid("Legacy commit evidence requires the selected second parent"))
    tree <- intent.payload.indexTree.map(Consequence.success)
      .getOrElse(N.invalid("Legacy commit evidence requires the retained index tree"))
    scope = Scope(component.core.instanceId.canonicalKey, store.identity, store.context.participantIdentity,
      intent.record.causation.value, intent.record.revision.value.toLong, intent.payload.root,
      intent.payload.before.head, parent, tree)
    _ <- if (validScope(scope)) Consequence.unit else N.invalid("Legacy pending merge scope is not canonical")
  } yield scope

  private def exact(value: String): Boolean =
    value != null && value.nonEmpty && value.trim == value && !value.exists(_.isControl)

  def validScope(scope: Scope): Boolean = scope != null && scope.revision > 0 &&
    Vector(scope.component, scope.session, scope.participant, scope.intent, scope.root).forall(exact) &&
    scope.root.startsWith("/") && scope.intent.startsWith("native-repository:" + scope.session + ":") &&
    scope.intent.endsWith("commit-intent") &&
    Vector(scope.parent, scope.mergeHead, scope.tree).forall(oid => GitObjectId.parseC(oid).isSuccess)

  private def validTrace(value: String): Boolean = exact(value) && scala.util.Try(java.net.URI.create(value)).toOption.exists { uri =>
    uri.getScheme == "file" && uri.getAuthority == null && Option(uri.getPath).exists(_.startsWith("/")) &&
      uri.getRawQuery == null && uri.getRawFragment == null
  }

  def valid(value: Observation): Boolean = value != null && value.schemaVersion == schema &&
    validScope(value.scope) && validTrace(value.trace) && value.launcherPid > 0 && value.exitCode > 0 && value.exitCode <= 255

  def fromJson(value: Json): Either[String, Observation] =
    value.as[Observation].left.map(_.message).filterOrElse(o => valid(o) && o.asJson == value,
      "Legacy commit observation is not canonical")

  def select(value: Json): Either[String, Json] = fromJson(value).map(_.asJson)

  def observedC(scope: Scope, trace: String, contents: String): Consequence[Observation] = {
    val launch = """^\[cncf-runtime-event\] \{"state":"runtime-started","pid":([0-9]+)\}$""".r
    val terminal = """.*;actual:operation=commit-pending;outcome=failed\(exitCode=([0-9]+)\);termination=exited\(exitCode=([0-9]+)\);stdout=\{[^}]+\};stderr=\{[^}]+\};source:GitExecution\.scala\[[^]]+\]$""".r
    val lines = contents.linesIterator.toVector
    val launches = lines.zipWithIndex.collect { case (launch(pid), index) => pid.toLongOption -> index }
    val terminals = lines.zipWithIndex.filter(_._1.contains(";actual:operation=commit-pending;"))
    (launches, terminals) match {
      case (Vector((Some(pid), start)), Vector((terminal(outcome, exit), end))) if start < end && outcome == exit =>
        exit.toIntOption.map(code => Observation(schema, scope, trace, pid, code)).filter(valid)
          .map(Consequence.success).getOrElse(N.invalid("Legacy Git terminal observation is outside the selected merge scope"))
      case _ => N.invalid("Legacy trace requires one CNCF invocation and one actual typed nonzero commit-pending exit")
    }
  }
}
