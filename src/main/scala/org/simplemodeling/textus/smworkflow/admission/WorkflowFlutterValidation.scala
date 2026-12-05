/**
 * @since   Dec.  5, 2026
 * @version Dec.  5, 2026
 */
package org.simplemodeling.textus.smworkflow.admission

import io.circe.Json
import io.circe.syntax.*
import org.goldenport.Consequence
import org.goldenport.cncf.processexecution.*
import org.goldenport.cncf.workspace.{WorkspaceId, WorkspaceRelativePath}

/** Retained Flutter evidence is separate from an SBT or fixed-program receipt.
  * A decoded observation is not itself evidence that the process completed.
  */
private[smworkflow] object WorkflowFlutterValidation {
  final case class Receipt(operation: String, profile: String, evidence: Json)

  def bindingValid(request: WorkflowValidation.Request): Boolean = request != null &&
    request.fixedBinding.exists { fixed =>
      val operation = request.purpose match {
        case WorkflowValidation.Purpose.Analyze => "analyze"
        case WorkflowValidation.Purpose.Test => "test"
        case WorkflowValidation.Purpose.Build => "build"
        case _ => ""
      }
      operation.nonEmpty && fixed.hcursor.get[String]("target").contains(request.workspace) &&
        request.profile.exists(p => fixed.hcursor.get[String]("profile").contains(p)) &&
        fixed.hcursor.get[String]("operation").contains(operation) &&
        fixed.hcursor.get[String]("identity").contains(request.binding)
    } && targetC(request).isSuccess

  def encode(receipt: Receipt): Json = Json.obj(
    "operation" -> Json.fromString(receipt.operation),
    "profile" -> Json.fromString(receipt.profile),
    "evidence" -> receipt.evidence)

  def decode(json: Json): Either[String, Receipt] = {
    val cursor = json.hcursor
    for {
      _ <- Either.cond(cursor.keys.exists(_.toSet == Set("operation", "profile", "evidence")), (), "Invalid Flutter receipt fields")
      operation <- cursor.get[String]("operation").left.map(_.message)
      profile <- cursor.get[String]("profile").left.map(_.message)
      evidence <- cursor.get[Json]("evidence").left.map(_.message)
      _ <- Either.cond(Set("analyze", "test", "build")(operation) && profile.nonEmpty && evidence.isObject,
        (), "Invalid Flutter receipt")
    } yield Receipt(operation, profile, evidence)
  }

  def targetC(request: WorkflowValidation.Request): Consequence[FlutterTarget] = {
    import WorkflowValidation.*
    for {
      workspace <- WorkspaceId.parseC(request.workspace)
      profile <- request.profile.filter(_.nonEmpty).map(Consequence.success)
        .getOrElse(Consequence.configurationInvalid("Flutter profile is required"))
      target <- request.purpose match {
        case Purpose.Analyze if request.selection == Selection(SelectionKind.NotApplicable, Vector.empty) && request.target.isEmpty =>
          Consequence.success(FlutterAnalyzeTarget(workspace, profile))
        case Purpose.Test if request.selection.kind == SelectionKind.All && request.selection.targets.isEmpty && request.selection.input.isEmpty && request.target.isEmpty =>
          Consequence.success(FlutterTestTarget(workspace, profile, FlutterTestSelection.All))
        case Purpose.Test if request.selection.kind == SelectionKind.Selected && request.selection.targets.nonEmpty &&
            request.selection.targets.distinct == request.selection.targets && request.selection.input.isEmpty && request.target.isEmpty =>
          request.selection.targets.foldLeft(Consequence.success(Vector.empty[WorkspaceRelativePath])) { (prior, path) => for {
            paths <- prior
            parsed <- WorkspaceRelativePath.parseC(path)
          } yield paths :+ parsed }.map(paths => FlutterTestTarget(workspace, profile, FlutterTestSelection.Files(paths)))
        case Purpose.Build if request.selection == Selection(SelectionKind.NotApplicable, Vector.empty) && request.target.contains("web/release") =>
          Consequence.success(FlutterBuildTarget(workspace, profile, FlutterBuildTargetKind.Web, FlutterBuildMode.Release))
        case _ => Consequence.configurationInvalid("Unsupported Flutter target or selection")
      }
    } yield target
  }

  def observedC(request: WorkflowValidation.Request, result: FlutterExecutionResult): Consequence[WorkflowValidation.NativeObservation] = for {
    target <- targetC(request)
    operation = target match {
      case _: FlutterAnalyzeTarget => FlutterOperation.Analyze
      case _: FlutterTestTarget => FlutterOperation.Test
      case _: FlutterBuildTarget => FlutterOperation.Build
    }
    _ <- if (result != null && result.target == target && result.operation == operation && result.processResult != null) Consequence.unit
      else Consequence.stateConflict("Flutter returned a different target or operation")
    facts = result.observation match {
      case FlutterObservation.Analysis(value) => Json.obj("kind" -> "analysis".asJson,
        "diagnostics" -> Json.fromValues(value.diagnostics.map(d => Json.obj("severity" -> d.severity.asJson,
          "message" -> d.message.asJson, "path" -> d.path.asJson, "line" -> d.line.asJson,
          "column" -> d.column.asJson, "length" -> d.length.asJson, "code" -> d.code.asJson))),
        "report" -> (result.output match {
          case FlutterOutput.AnalysisReport(bytes) => bytes.asJson
          case _ => Json.Null
        }))
      case FlutterObservation.Test(value) if target.isInstanceOf[FlutterTestTarget] &&
          target.asInstanceOf[FlutterTestTarget].selection == value.selection => Json.obj("kind" -> "test".asJson,
        "cases" -> Json.fromValues(value.cases.map(c => Json.obj("file" -> c.file.asJson, "name" -> c.name.asJson, "result" -> c.result.asJson))),
        "passed" -> value.passed.asJson, "failed" -> value.failed.asJson, "skipped" -> value.skipped.asJson,
        "selectionCovered" -> value.selectionCovered.asJson, "successful" -> value.successful.asJson)
      case FlutterObservation.Build(value) => Json.obj("kind" -> "build".asJson,
        "target" -> value.target.toString.asJson, "mode" -> value.mode.toString.asJson,
        "files" -> Json.fromValues(value.files.map(f => Json.obj("path" -> f.relativePath.asJson, "size" -> f.size.asJson, "sha256" -> f.sha256.asJson))),
        "outputMatches" -> (result.output == FlutterOutput.BuildFiles(value.files)).asJson)
      case FlutterObservation.Unverified(reason) => Json.obj("kind" -> "unverified".asJson, "reason" -> reason.asJson)
      case _ => Json.obj("kind" -> "unverified".asJson, "reason" -> "observation-target-mismatch".asJson)
    }
    receipt = Receipt(operation.toString.toLowerCase, target.profile, facts)
    observation <- observationC(request, result.processResult, receipt)
  } yield observation

  /** Until the operation-specific output is verified, a zero exit cannot
    * establish successful diagnostics, selected tests, or fresh artifacts. */
  def observationC(request: WorkflowValidation.Request, process: ProcessExecutionResult,
    receipt: Receipt): Consequence[WorkflowValidation.NativeObservation] = {
    import WorkflowValidation.*
    val operation = Option(request).map(_.purpose).flatMap {
      case Purpose.Analyze => Some("analyze")
      case Purpose.Test => Some("test")
      case Purpose.Build => Some("build")
      case _ => None
    }
    val valid = bindingValid(request) && process != null && receipt != null && request.profile.contains(receipt.profile) &&
      operation.contains(receipt.operation) && process.safeProgramIdentity == request.binding &&
      WorkflowSbtCapture.decode(WorkflowSbtCapture.encode(process)).isRight && decode(encode(receipt)).contains(receipt)
    if (!valid) Consequence.stateConflict("Flutter observation differs from its declared target or program")
    else {
      val termination = WorkflowSbtValidation.commonProcess(process.termination)
      val complete = WorkflowSbtCapture.text(process.stdout).textStatus == "complete" &&
        WorkflowSbtCapture.text(process.stderr).textStatus == "complete"
      val cursor = receipt.evidence.hcursor
      val facts = cursor.get[String]("kind").toOption
      val fields = receipt.evidence.asObject.map(_.keys.toSet)
      val diagnostics = cursor.get[Vector[Json]]("diagnostics").toOption.filter(_.forall { row =>
        row.asObject.exists(_.keys.toSet == Set("severity", "message", "path", "line", "column", "length", "code")) &&
          row.hcursor.get[String]("severity").toOption.exists(Set("error", "warning", "info")) &&
          row.hcursor.get[String]("message").toOption.exists(_.nonEmpty) &&
          row.hcursor.get[String]("path").toOption.exists(p => WorkspaceRelativePath.parseC(p).isSuccess) &&
          row.hcursor.get[Int]("line").toOption.exists(_ > 0) && row.hcursor.get[Int]("column").toOption.exists(_ > 0)
      })
      val cases = cursor.get[Vector[Json]]("cases").toOption.filter(_.forall { row =>
        row.asObject.exists(_.keys.toSet == Set("file", "name", "result")) &&
          row.hcursor.get[String]("file").toOption.exists(p => WorkspaceRelativePath.parseC(p).isSuccess) &&
          row.hcursor.get[String]("name").toOption.exists(_.nonEmpty) &&
          row.hcursor.get[String]("result").toOption.exists(Set("success", "failure", "error", "skipped"))
      })
      val passed = cursor.get[Int]("passed").toOption
      val failed = cursor.get[Int]("failed").toOption
      val skipped = cursor.get[Int]("skipped").toOption
      val covered = cursor.get[Boolean]("selectionCovered").toOption
      val success = cursor.get[Boolean]("successful").toOption
      val testvalid = cases.exists { rows =>
        val ids = rows.map(row => (row.hcursor.get[String]("file").toOption, row.hcursor.get[String]("name").toOption))
        val files = ids.flatMap(_._1).toSet
        val expected = request.selection.kind match {
          case SelectionKind.All => request.selection.targets.isEmpty
          case SelectionKind.Selected => request.selection.targets.nonEmpty && files == request.selection.targets.toSet
          case _ => false
        }
        ids.distinct.size == ids.size && passed.contains(rows.count(_.hcursor.get[String]("result").contains("success"))) &&
          failed.contains(rows.count(row => row.hcursor.get[String]("result").toOption.exists(Set("failure", "error")))) &&
          skipped.contains(rows.count(_.hcursor.get[String]("result").contains("skipped"))) && covered.contains(expected)
      }
      val files = cursor.get[Vector[Json]]("files").toOption.filter(rows => rows.nonEmpty && rows.forall { row =>
        row.asObject.exists(_.keys.toSet == Set("path", "size", "sha256")) &&
          row.hcursor.get[String]("path").toOption.exists(p => WorkspaceRelativePath.parseC(p).isSuccess) &&
          row.hcursor.get[Long]("size").toOption.exists(_ >= 0) &&
          row.hcursor.get[String]("sha256").toOption.exists(_.matches("[0-9a-f]{64}"))
      } && rows.flatMap(_.hcursor.get[String]("path").toOption).distinct.size == rows.size)
      val verified = request.successPolicy == "flutter-verified" && (receipt.operation match {
        case "analyze" => facts.contains("analysis") && fields.contains(Set("kind", "diagnostics", "report")) &&
          diagnostics.exists(rows => rows.distinct.size == rows.size) && cursor.get[Vector[Byte]]("report").isRight
        case "test" => facts.contains("test") && fields.contains(Set("kind", "cases", "passed", "failed", "skipped", "selectionCovered", "successful")) && testvalid && covered.contains(true) && success.contains(true) &&
          passed.exists(_ > 0) && failed.contains(0)
        case "build" => facts.contains("build") && fields.contains(Set("kind", "target", "mode", "files", "outputMatches")) && request.target.contains("web/release") &&
          cursor.get[String]("target").contains("Web") && cursor.get[String]("mode").contains("Release") &&
          cursor.get[Boolean]("outputMatches").contains(true) && files.nonEmpty
        case _ => false
      })
      val verdict = termination match {
        case Process(ProcessState.Exited, Some(code)) if code != 0 => Verdict.Failed
        case Process(ProcessState.NotStarted | ProcessState.LaunchFailed, _) => Verdict.NotExecuted
        case Process(ProcessState.Exited, Some(0)) if !complete => Verdict.Incomplete
        case Process(ProcessState.Exited, Some(0)) if verified => Verdict.Passed
        case Process(ProcessState.Exited, Some(0)) => Verdict.Unverified
        case _ => Verdict.Incomplete
      }
      val coverage = Option.when(testvalid)(Coverage(None, cases.map(_.size.toLong), skipped.map(_.toLong), covered))
      val evidence = Evidence(diagnostics.toVector.flatten.map(_.noSpaces), files.toVector.flatten.map(_.noSpaces), Vector.empty, coverage, request.binding,
        Json.obj("flutter" -> encode(receipt)))
      Consequence.success(NativeObservation(request, process, Attempt(request, termination, verdict, evidence), Some(receipt)))
    }
  }
}
