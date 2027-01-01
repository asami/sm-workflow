package org.simplemodeling.textus.smworkflow.admission

import io.circe.{Decoder, DecodingFailure, Encoder, Json}
import io.circe.generic.semiauto.{deriveDecoder, deriveEncoder}
import io.circe.syntax.*
import java.net.URI
import java.nio.file.Path
import java.time.Instant
import org.goldenport.cncf.processexecution.GitObjectId
import org.goldenport.cncf.workflow.ContextReference
import scala.util.Try

/** A trusted attestation of a completed formal Maven release for source adoption. */
private[smworkflow] object GoalPhaseFormalReleaseEvidence {
  val purpose = "dependency-formal-release-publication"
  val schema = "sm-workflow.dependency-formal-release-evidence.v1"

  final case class Scope(componentInstance: String, sessionId: String, participant: String, binding: ContextReference)
  final case class MavenCoordinate(group: String, artifact: String, version: String) {
    def path(extension: String): String =
      group.replace('.', '/') + "/" + artifact + "/" + version + "/" + artifact + "-" + version + "." + extension
  }
  final case class PublishedArtifact(extension: String, locator: String, sha256: String, publicReadbackSha256: String)
  final case class Release(repository: String, component: String, commit: String, tree: String,
    producer: String, producerWorkspace: Option[String], route: String, sourceProvenance: ContextReference,
    terminalPublication: ContextReference, publicationOutcome: String, publicReadback: ContextReference,
    coordinate: MavenCoordinate, destination: String, artifacts: Vector[PublishedArtifact])
  final case class Receipt(schemaVersion: String, scope: Scope, release: Release)
  final case class Observation(reference: ContextReference, issuer: String, observedAt: String, receipt: Receipt)

  private given Encoder[ContextReference] = deriveEncoder
  private given Decoder[ContextReference] = deriveDecoder
  private given Encoder[Scope] = deriveEncoder
  private given Decoder[Scope] = deriveDecoder
  private given Encoder[MavenCoordinate] = deriveEncoder
  private given Decoder[MavenCoordinate] = deriveDecoder
  private given Encoder[PublishedArtifact] = deriveEncoder
  private given Decoder[PublishedArtifact] = deriveDecoder
  private given Encoder[Release] = deriveEncoder[Release].mapJsonObject(_.filter {
    case ("producerWorkspace", value) => !value.isNull
    case _ => true
  })
  private given Decoder[Release] = deriveDecoder
  given Encoder[Receipt] = deriveEncoder
  given Decoder[Receipt] = _closed(deriveDecoder, receiptValid)
  given Encoder[Observation] = deriveEncoder
  given Decoder[Observation] = _closed(deriveDecoder, valid)

  private def _closed[A: Encoder](decoder: Decoder[A], check: A => Boolean): Decoder[A] =
    Decoder.instance(c => decoder(c).flatMap(v =>
      if (check(v) && c.value == v.asJson) Right(v)
      else Left(DecodingFailure("Formal release evidence must contain its exact typed facts", c.history))))

  def select(value: Json): Either[String, Json] = value.as[Receipt].left.map(_.message).map(_.asJson)

  def context(component: String, session: String, participant: String,
    binding: GoalPhaseDependencyValidation.Binding): Scope =
    Scope(component, session, participant, ContextReference(binding.identity, binding.revision.toString))

  def valid(v: Observation): Boolean = v != null && _reference(v.reference) && _text(v.issuer) &&
    v.observedAt != null && Try(Instant.parse(v.observedAt)).isSuccess && receiptValid(v.receipt)

  def matches(v: Observation, expected: Scope, binding: GoalPhaseDependencyValidation.Binding): Boolean =
    valid(v) && v.receipt.scope == expected &&
      v.receipt.release.repository == binding.dependency.repository &&
      v.receipt.release.component == binding.dependency.identity &&
      v.receipt.release.commit == binding.base.head && v.receipt.release.tree == binding.base.tree

  def receiptValid(v: Receipt): Boolean = v != null && v.schemaVersion == schema &&
    v.scope != null && Vector(v.scope.componentInstance, v.scope.sessionId, v.scope.participant).forall(_text) &&
    _reference(v.scope.binding) && _release_valid(v.release)

  private def _release_valid(v: Release): Boolean = v != null &&
    Vector(v.repository, v.component, v.producer, v.route).forall(_text) &&
    _text(v.commit) && GitObjectId.parseC(v.commit).isSuccess && _text(v.tree) && GitObjectId.parseC(v.tree).isSuccess &&
    v.producerWorkspace != null && v.producerWorkspace.forall(_root) &&
    Vector(v.sourceProvenance, v.terminalPublication, v.publicReadback).forall(_reference) &&
    v.publicationOutcome == "published" && _coordinate_valid(v.coordinate) && _destination(v.destination) &&
    v.artifacts != null && v.artifacts.forall(_artifact_valid(_, v)) &&
    v.artifacts.map(_.extension) == Vector("jar", "pom")

  private def _artifact_valid(artifact: PublishedArtifact, release: Release): Boolean =
    artifact != null && Set("jar", "pom")(artifact.extension) &&
      artifact.locator == release.destination + release.coordinate.path(artifact.extension) &&
      artifact.sha256 != null && artifact.sha256.matches("[0-9a-f]{64}") &&
      artifact.publicReadbackSha256 == artifact.sha256

  private def _coordinate_valid(v: MavenCoordinate): Boolean = v != null && _text(v.group) &&
    v.group.split("\\.", -1).forall(_segment) && _segment(v.artifact) && _segment(v.version) &&
    !v.version.toUpperCase(java.util.Locale.ROOT).endsWith("-SNAPSHOT")

  private def _segment(v: String): Boolean = v != null && v.matches("[A-Za-z0-9_][A-Za-z0-9_.-]*")

  private def _destination(v: String): Boolean = _text(v) && Try(URI.create(v)).toOption.exists(uri =>
    uri.getScheme == "https" && uri.getHost != null && uri.getRawUserInfo == null &&
      uri.getRawQuery == null && uri.getRawFragment == null && uri.getRawPath.endsWith("/") &&
      uri.getRawPath == uri.getPath && uri.normalize() == uri)

  private def _root(v: String): Boolean = _text(v) && Try(Path.of(v)).toOption.exists(path =>
    path.isAbsolute && path.normalize().toString == v)

  private def _reference(v: ContextReference): Boolean = v != null && _text(v.identity) && _text(v.revision)
  private def _text(v: String): Boolean = v != null && v.nonEmpty && v.length <= 2048 &&
    v.trim == v && !v.exists(_.isControl)
}
