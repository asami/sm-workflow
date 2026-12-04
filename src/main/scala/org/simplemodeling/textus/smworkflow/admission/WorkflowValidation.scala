/**
 * @since   Dec.  4, 2026
 * @version Dec.  4, 2026
 */
package org.simplemodeling.textus.smworkflow.admission

import io.circe.{Decoder, Encoder, Json}
import io.circe.generic.semiauto.{deriveDecoder, deriveEncoder}

/** Tool-neutral vocabulary and retained evidence; execution remains tool-specific. */
private[smworkflow] object WorkflowValidation {
  enum Purpose { case Compile, Analyze, Test, Build, FixCheck }
  enum SelectionKind { case All, Selected, NotApplicable }
  enum ProcessState { case NotStarted, LaunchFailed, Exited, TimedOut, Cancelled, Unconfirmed, OutputLimitExceeded, ArtifactLimitExceeded }
  enum Verdict { case Passed, Failed, NotExecuted, Incomplete, Unverified, Empty }

  private def enumEncoder[A](name: A => String): Encoder[A] = Encoder.encodeString.contramap(name)
  private def enumDecoder[A](values: Array[A]): Decoder[A] = Decoder.decodeString.emap(s =>
    values.find(_.toString == s).toRight("Unknown validation value: " + s))
  given Encoder[Purpose] = enumEncoder(_.toString)
  given Decoder[Purpose] = enumDecoder(Purpose.values)
  given Encoder[SelectionKind] = enumEncoder(_.toString)
  given Decoder[SelectionKind] = enumDecoder(SelectionKind.values)
  given Encoder[ProcessState] = enumEncoder(_.toString)
  given Decoder[ProcessState] = enumDecoder(ProcessState.values)
  given Encoder[Verdict] = enumEncoder(_.toString)
  given Decoder[Verdict] = enumDecoder(Verdict.values)

  final case class Selection(kind: SelectionKind, targets: Vector[String])
  final case class Request(check: String, purpose: Purpose, selection: Selection,
    binding: String, workspace: String, environment: Option[String], profile: Option[String],
    target: Option[String], successPolicy: String)
  final case class Process(state: ProcessState, exitCode: Option[Int])
  final case class Coverage(discovered: Option[Long], executed: Option[Long], skipped: Option[Long],
    selectionVerified: Option[Boolean])
  final case class Evidence(diagnostics: Vector[String], artifacts: Vector[String], logs: Vector[String],
    coverage: Option[Coverage], tool: String, toolFacts: Json)
  final case class Attempt(request: Request, process: Process, verdict: Verdict, evidence: Evidence)

  /** Declarations refer to registered bindings; they do not authorize arbitrary commands. */
  final case class Declaration(check: String, applicableInputs: Vector[String], binding: String,
    workspace: String, environment: Option[String], targets: Vector[String], successPolicy: String)

  given Encoder[Selection] = deriveEncoder
  given Decoder[Selection] = deriveDecoder
  given Encoder[Request] = deriveEncoder
  given Decoder[Request] = deriveDecoder
  given Encoder[Process] = deriveEncoder
  given Decoder[Process] = deriveDecoder
  given Encoder[Coverage] = deriveEncoder
  given Decoder[Coverage] = deriveDecoder
  given Encoder[Evidence] = deriveEncoder
  given Decoder[Evidence] = deriveDecoder
  given Encoder[Attempt] = deriveEncoder
  given Decoder[Attempt] = deriveDecoder
  given Encoder[Declaration] = deriveEncoder
  given Decoder[Declaration] = deriveDecoder
}
