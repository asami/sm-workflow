/**
 * @since   Dec.  4, 2026
 * @version Dec.  4, 2026
 */
package org.simplemodeling.textus.smworkflow.admission

import io.circe.{Decoder, DecodingFailure, Encoder, Json}
import io.circe.syntax.*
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

  final case class SelectionInput(workspace: String, relativePath: String)
  final case class Selection(kind: SelectionKind, targets: Vector[String], input: Option[SelectionInput] = None)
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

  given Encoder[SelectionInput] = deriveEncoder
  given Decoder[SelectionInput] = Decoder.instance(cursor => for {
    _ <- Either.cond(cursor.keys.exists(_.toSet == Set("workspace", "relativePath")), (),
      DecodingFailure("Invalid selection input reference", cursor.history))
    workspace <- cursor.get[String]("workspace")
    path <- cursor.get[String]("relativePath")
    _ <- Either.cond(org.goldenport.cncf.workspace.WorkspaceId.parseC(workspace).isSuccess &&
      org.goldenport.cncf.workspace.WorkspaceRelativePath.parseC(path).isSuccess, (),
      DecodingFailure("Invalid selection input workspace or path", cursor.history))
  } yield SelectionInput(workspace, path))
  given Encoder[Selection] = Encoder.instance { value =>
    val base = Json.obj("kind" -> value.kind.asJson, "targets" -> value.targets.asJson)
    value.input.fold(base)(ref => base.mapObject(_.add("input", ref.asJson)))
  }
  given Decoder[Selection] = Decoder.instance(cursor => for {
    _ <- Either.cond(cursor.keys.exists(keys => Set(Set("kind", "targets"), Set("kind", "targets", "input"))(keys.toSet)), (),
      DecodingFailure("Invalid selection fields", cursor.history))
    kind <- cursor.get[SelectionKind]("kind")
    targets <- cursor.get[Vector[String]]("targets")
    input <- if (cursor.keys.exists(_.exists(_ == "input"))) cursor.get[SelectionInput]("input").map(Some(_)) else Right(None)
    _ <- Either.cond(input.isEmpty || kind == SelectionKind.Selected, (),
      DecodingFailure("Selection input requires selected mode", cursor.history))
  } yield Selection(kind, targets, input))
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
