/**
 * @since   Nov. 21, 2026
 *  version Nov. 30, 2026
 * @version Dec. 30, 2026
 */
package org.simplemodeling.textus.smworkflow.admission

import java.nio.charset.StandardCharsets.UTF_8
import io.circe.Json
import io.circe.syntax.*
import org.goldenport.{Conclusion, Consequence}
import org.goldenport.observation.{Cause, Descriptor, Taxonomy}
import org.goldenport.configuration.ConfigurationValue
import org.goldenport.convert.ValueReader
import org.goldenport.cncf.action.{ActionCall, CommandAction, CommandExecutionMode, ProcedureActionCall}
import org.goldenport.cncf.config.{ComponentInitializationParameters, ComponentParameterDecoder, ComponentParameterKey}
import org.goldenport.cncf.context.ExecutionContext
import org.goldenport.cncf.resource.{ResourceReadLimits, ResourceReference}
import org.goldenport.cncf.spi.ai.runner.AiRecordResponse
import org.goldenport.protocol.Request
import org.goldenport.protocol.operation.{OperationRequest, OperationResponse}
import org.goldenport.protocol.spec as spec
import org.goldenport.record.Record
import org.simplemodeling.textus.smworkflow.{SmWorkflowComponent, value as V}

/** Explicit one-attempt API transport. Submit and attempt retention stay with
  * their existing owners; this operation never retries or completes the work. */
private[smworkflow] object GoalPhaseApiReview {
  private val maximum = WorkflowAiDispatch.reviewMaximumBytes
  /** The largest package that any route takes. The free route keeps `maximum`. */
  private val packageCeiling = math.max(GoalPhaseCoreReview.largeLimit, math.max(maximum, ClaudeCode.reviewCeiling))
  private[admission] val reviewResultInstructions = "Return GoalPhaseWorkResult JSON with outcome, summary and findings. Write newly authored review summaries, findings and rationales in English. Preserve quoted approvals and log excerpts verbatim in their original language; preserve typed values and evidence references exactly. The outcome must be exactly \"accept\", \"repair\", or \"decision-needed\"; do not use \"accepted\". Use accept only with empty findings and no blocking unresolved issues; repair requires findings; decision-needed identifies unresolved decisions. Apply the issued acceptance and instructions; report each applicable required condition in acceptance. For every relevant REVIEW issue, issueReport.dispositions must contain issueIdentity, disposition and rationale: " +
    GoalPhaseFixIssues.reviewDispositions.init.mkString(", ") + " or " + GoalPhaseFixIssues.reviewDispositions.last +
    ". RECURRING requires a unique 1-based findingOrdinal; other dispositions omit it. Report relevant non-REVIEW issues when needed to resolve them. Do not claim unobserved resolution. An accepting ReviewPhase may carry an original OPEN finding wholly within the actual adopted Phase deferral. Keep its NOT_REVIEWED disposition and unmet observations, and supply issueReport.deferredIssues with {issueIdentity,conditionIdentities} for each entirely covered issue. An uncertain, partial or required-scope finding remains blocking. Only an issued ReviewStep purposeRepair contract permits original-purpose repair findings: repairFindingSources is {sources:[...]} with one 1-based findingOrdinal per finding; required-condition uses conditionIdentity; step-purpose uses stepIdentity, rationale and affectedPaths. Cover every required failure. reviewObservations uses {items:[{identity,category,summary,rationale}]} and only records work outside this review: category is exactly \"HYGIENE\" or \"DEVELOPMENT_CANDIDATE\", and identity has only letters, digits and _ . : -. Write an evidence gap in the summary, a finding or a condition, never as an observation. Only a ReviewStep repair whose sole remaining findings are terminal-LF corrections may use completionConditions {kind:\"terminal-lf\",paths:[...]}, one owned path per finding. Only ReviewPhase decision-needed with findings may propose planRevision {identity,revision,reason,plan}; a review may instead request dependencyProposal for a decision, never both proposals. Omit inapplicable optional fields instead of null, and identify evidence gaps.\n" +
    GoalPhaseReviewFollowup.instructions + "\n"
  /** The free-route input limit of one round. Preparation, dispatch, follow-up and splitting read this value.
    * `None` is a value that cannot be used. The configuration would report a failed decoder without its reason,
    * so `packageLimitOfC` refuses such a value. */
  val maxBytes: ComponentParameterKey[Option[Int]] = ComponentParameterKey.optional(
    "sm-workflow.goal-phase.review-package-max-bytes", ComponentParameterDecoder {
      case ConfigurationValue.NumberValue(n) if n.isWhole && n.isValidInt && n.toInt > 0 && n.toInt <= maximum =>
        Consequence.success(Some(n.toInt))
      case ConfigurationValue.StringValue(s) if Option(s).isDefined && s.matches("[1-9][0-9]*") &&
          scala.util.Try(s.toInt).toOption.exists(_ <= maximum) => Consequence.success(Some(s.toInt))
      case _ => Consequence.success(None)
    })
  /** One setting for selected evidence in reviews and repairs. Without it they have the input that they had before
    * evidence was selected. `None` is a value that cannot be used. */
  val evidenceSelection: ComponentParameterKey[Option[Boolean]] = ComponentParameterKey.optional(
    "sm-workflow.goal-phase.evidence-selection", ComponentParameterDecoder {
      case ConfigurationValue.StringValue("enabled") => Consequence.success(Some(true))
      case ConfigurationValue.StringValue("disabled") => Consequence.success(Some(false))
      case _ => Consequence.success(None)
    })
  /** The most tokens that one divided review may use, counting every possible round. 0 turns the division off. */
  val splitTokens: ComponentParameterKey[Option[Long]] = ComponentParameterKey.optional(
    "sm-workflow.goal-phase.review-split-max-tokens", ComponentParameterDecoder {
      case ConfigurationValue.NumberValue(n) if n.isWhole && n >= 0 && n <= maximumSplitTokens => Consequence.success(Some(n.toLong))
      case ConfigurationValue.StringValue(s) if Option(s).exists(_.matches("0|[1-9][0-9]{0,8}")) && s.toLong <= maximumSplitTokens =>
        Consequence.success(Some(s.toLong))
      case _ => Consequence.success(None)
    })
  private[admission] val standardSplitTokens = 2500000L
  private[admission] val maximumSplitTokens = 100000000L
  private val _bounded_contract = "textus-ai.bounded-task.v1"
  private val _included_bounded_contract = "textus-ai.bounded-included-task.v1"
  private val _package_schema = "sm-workflow.supplied-review.v1"
  private val _compact_package_schema = "sm-workflow.supplied-review.v2"
  /** The package of a review whose files and diff are replaced by selected evidence. */
  private val _selected_package_schema = "sm-workflow.supplied-review.v3"
  private[admission] val evidenceFollowupSchema = "sm-workflow.review-evidence-followup.v1"
  private[admission] def selectedPackage(packet: Json): Boolean = field(packet, "schema").asString.contains(_selected_package_schema)
  private def _native_package(packet: Json): Boolean =
    selectedPackage(packet) || field(packet, "schema").asString.contains(_compact_package_schema)

  private[admission] def packageLimitC(core: ActionCall.Core): Consequence[Int] =
    core.component.map(_.initializationParameters).filterNot(_.isEmpty).map(packageLimitOfC).getOrElse(Consequence.success(maximum))

  private[admission] def evidenceSelectionC(core: ActionCall.Core): Consequence[Boolean] =
    core.component.map(_.initializationParameters).filterNot(_.isEmpty).map(evidenceSelectionOfC).getOrElse(Consequence.success(true))
  private[admission] def evidenceSelectionOfC(parameters: ComponentInitializationParameters): Consequence[Boolean] =
    parameters.resolve(evidenceSelection).flatMap(_.value match {
      case Some(Some(enabled)) => Consequence.success(enabled)
      case None => Consequence.success(true)
      case Some(None) => Consequence.configurationInvalid(evidenceSelection.name + " must be enabled or disabled")
    })

  private[admission] def splitTokensC(core: ActionCall.Core): Consequence[Long] =
    core.component.map(_.initializationParameters).filterNot(_.isEmpty).map(splitTokensOfC).getOrElse(Consequence.success(standardSplitTokens))
  private[admission] def splitTokensOfC(parameters: ComponentInitializationParameters): Consequence[Long] =
    parameters.resolve(splitTokens).flatMap(_.value match {
      case Some(Some(tokens)) => Consequence.success(tokens)
      case None => Consequence.success(standardSplitTokens)
      case Some(None) => Consequence.configurationInvalid(splitTokens.name + " must be 0 to " + maximumSplitTokens)
    })

  /** The one limit of the free route for preparation, dispatch, follow-up and splitting. A component that declares
    * no parameters has the standard limit. */
  private[admission] def packageLimitOfC(parameters: ComponentInitializationParameters): Consequence[Int] =
    parameters.resolve(maxBytes).flatMap(_.value match {
      case Some(Some(limit)) => Consequence.success(limit)
      case None => Consequence.success(maximum)
      case Some(None) => Consequence.configurationInvalid(maxBytes.name + " must be 1 to " + maximum +
        " bytes, because textus-ai-core refuses a larger input for one round")
    })

  private def exact(s: String): Boolean = Option(s).isDefined && s.nonEmpty && java.util.Objects.equals(s.trim, s) && !s.exists(_.isControl)
  private val string = Record.dataAuto("type" -> "string")
  private val strings = Record.dataAuto("type" -> "array", "items" -> string)
  private val observation = Record.dataAuto("type" -> "object", "required" -> Vector("identity", "status", "detail"),
    "properties" -> Record.dataAuto("identity" -> string, "status" -> string, "detail" -> string))
  private[admission] val acceptance = Record.dataAuto("type" -> "object", "required" -> Vector("conditions", "advisories"),
    "properties" -> Record.dataAuto("conditions" -> Record.dataAuto("type" -> "array", "items" -> observation),
      "advisories" -> strings))
  private val objectSchema = Record.dataAuto("type" -> "object")
  private val source = Record.dataAuto("type" -> "object", "required" -> Vector("kind", "findingOrdinal"),
    "properties" -> Record.dataAuto("kind" -> string, "findingOrdinal" -> Record.dataAuto("type" -> "integer"),
      "conditionIdentity" -> string, "stepIdentity" -> string, "rationale" -> string, "affectedPaths" -> strings))
  private def _source_wrapper(item: Record): Record =
    Record.dataAuto("type" -> "object", "additionalProperties" -> false, "required" -> Vector("sources"),
      "properties" -> Record.dataAuto("sources" -> Record.dataAuto("type" -> "array", "items" -> item)))
  private val sourceWrapper = _source_wrapper(source)
  private val referencedSourceWrapper = {
    val ordinal = Record.dataAuto("type" -> "integer", "minimum" -> 1, "maximum" -> 128)
    def shape(kind: String, fields: (String, Record)*): Record =
      Record.dataAuto("type" -> "object", "additionalProperties" -> false,
        "required" -> (Vector("kind", "findingOrdinal") ++ fields.map(_._1)),
        "properties" -> Record.dataAuto((Vector(
          "kind" -> Record.dataAuto("type" -> "string", "enum" -> Vector(kind)), "findingOrdinal" -> ordinal) ++ fields)*))
    _source_wrapper(Record.dataAuto("anyOf" -> Vector(
      shape("required-condition", "conditionIdentity" -> string),
      shape("step-purpose", "stepIdentity" -> string, "rationale" -> string, "affectedPaths" -> strings))))
  }
  private val reviewObservation = Record.dataAuto("type" -> "object", "required" -> Vector("identity", "category", "summary", "rationale"),
    "properties" -> Record.dataAuto("identity" -> string, "category" -> Record.dataAuto("type" -> "string",
      "enum" -> Vector("HYGIENE", "DEVELOPMENT_CANDIDATE")), "summary" -> string, "rationale" -> string))
  private val reviewObservations = Record.dataAuto("type" -> "object", "required" -> Vector("items"),
    "properties" -> Record.dataAuto("items" -> Record.dataAuto("type" -> "array", "items" -> reviewObservation)))
  private def _issue_report(coverage: Option[GoalPhaseFixIssues.ReviewCoverage]): Record = {
    def _choices_(values: Vector[String]): Record =
      if (values.isEmpty) string else Record.dataAuto("type" -> "string", "enum" -> values)
    val known = coverage.map(_.knownIdentities)
    val required = coverage.map(_.requiredIdentities)
    val dispositions = Record.dataAuto("type" -> "object", "required" -> Vector("issueIdentity", "disposition", "rationale"),
      "properties" -> Record.dataAuto("issueIdentity" -> known.fold(string)(_choices_),
        "disposition" -> coverage.fold(string)(_ => _choices_(GoalPhaseFixIssues.reviewDispositions)), "rationale" -> string,
        "findingOrdinal" -> Record.dataAuto("type" -> "integer")))
    val deferrals = Record.dataAuto("type" -> "object", "required" -> Vector("issueIdentity", "conditionIdentities"),
      "properties" -> Record.dataAuto("issueIdentity" -> required.fold(string)(_choices_), "conditionIdentities" -> strings))
    Record.dataAuto("type" -> "object", "required" -> Vector("dispositions"),
      "properties" -> Record.dataAuto("dispositions" -> Record.dataAuto("type" -> "array", "items" -> dispositions),
        "deferredIssues" -> Record.dataAuto("type" -> "array", "items" -> deferrals)))
  }
  private val completionConditions = Record.dataAuto("type" -> "object", "required" -> Vector("kind", "paths"),
    "properties" -> Record.dataAuto("kind" -> string, "paths" -> strings))
  private val reference = Record.dataAuto("type" -> "object", "required" -> Vector("identity", "revision"),
    "properties" -> Record.dataAuto("identity" -> string, "revision" -> string))
  private val component = Record.dataAuto("type" -> "object", "required" -> Vector("identity", "repository", "workspace"),
    "properties" -> Record.dataAuto("identity" -> string, "repository" -> string, "workspace" -> string))
  private val boundary = Record.dataAuto("type" -> "object", "required" -> Vector("schemaVersion", "purpose", "permittedOperations", "excludedPaths"),
    "properties" -> Record.dataAuto("schemaVersion" -> string, "purpose" -> reference, "permittedOperations" -> strings,
      "excludedPaths" -> strings, "exactPaths" -> strings))
  private val scopeUpdate = Record.dataAuto("type" -> "object", "required" -> Vector("approval", "rationale"),
    "properties" -> Record.dataAuto("approval" -> reference, "rationale" -> string))
  private val dependencyProposal = Record.dataAuto("type" -> "object", "required" -> Vector("identity", "revision", "discovery",
    "requester", "dependency", "usageContract", "reason", "paths", "acceptance", "dependentWork", "discoveredEdits"),
    "properties" -> Record.dataAuto("identity" -> string, "revision" -> string, "discovery" -> string,
      "requester" -> component, "dependency" -> component, "usageContract" -> reference, "reason" -> string,
      "paths" -> strings, "acceptance" -> strings, "dependentWork" -> Record.dataAuto("type" -> "array", "items" -> reference),
      "discoveredEdits" -> strings, "authorizationBoundary" -> boundary, "scopeUpdate" -> scopeUpdate))
  private val planRevision = Record.dataAuto("type" -> "object", "required" -> Vector("identity", "revision", "reason", "plan"),
    "properties" -> Record.dataAuto("identity" -> string, "revision" -> string, "reason" -> string, "plan" -> objectSchema))
  private val contextAssessment = Record.dataAuto("type" -> "object", "additionalProperties" -> false,
    "required" -> Vector("sufficiency", "requiredEvidence", "missingEvidence", "provenance", "requirementProvenance",
      "acquisitionSlots", "maxSelectionsPerSlot"),
    "properties" -> Record.dataAuto("sufficiency" -> Record.dataAuto("type" -> "string", "enum" ->
      GoalPhaseWorkClassification.ContextSufficiency.values.toVector.map(_.toString)),
      "requiredEvidence" -> strings, "missingEvidence" -> strings, "provenance" -> string,
      "requirementProvenance" -> string, "candidateHead" -> string, "candidateTree" -> string,
      "acquisitionSlots" -> Record.dataAuto("type" -> "integer"), "maxSelectionsPerSlot" -> Record.dataAuto("type" -> "integer")))
  // The transport supports object fields, not schema unions. The typed request
  // decoders below enforce the two exact, mutually exclusive field sets.
  private val missingEvidenceRequest = Record.dataAuto("type" -> "object", "additionalProperties" -> false,
    "required" -> Vector("candidate", "continuation", "criterion", "checksReceipt", "firstLine", "lastLine"),
    "properties" -> Record.dataAuto("candidate" -> string, "continuation" -> string, "criterion" -> string,
      "checksReceipt" -> string, "checkIdentity" -> string, "stream" -> string, "path" -> string, "blob" -> string,
      "firstLine" -> Record.dataAuto("type" -> "integer"), "lastLine" -> Record.dataAuto("type" -> "integer")))
  // Selected evidence is requested by the entries of its manifest, or as lines of a check output.
  private val selectedEvidenceRequest = Record.dataAuto("type" -> "object", "additionalProperties" -> false,
    "required" -> Vector("candidate", "continuation", "criterion", "checksReceipt"),
    "properties" -> Record.dataAuto("candidate" -> string, "continuation" -> string, "criterion" -> string,
      "checksReceipt" -> string, "evidence" -> strings, "checkIdentity" -> string, "stream" -> string,
      "firstLine" -> Record.dataAuto("type" -> "integer"), "lastLine" -> Record.dataAuto("type" -> "integer")))
  private def reviewSchema(requireAcceptance: Boolean, includedOnly: Boolean = false,
    criteria: Vector[String] = Vector.empty, selected: Boolean = false, reports: Boolean = true, sources: Boolean = true,
    issueCoverage: Option[GoalPhaseFixIssues.ReviewCoverage] = None, referenced: Boolean = false): Record = {
    val strict = criteria.nonEmpty
    val report = if (!strict) acceptance else {
      def choices(values: Vector[String]): Record = Record.dataAuto("type" -> "string", "enum" -> values)
      val condition = Record.dataAuto("type" -> "object", "additionalProperties" -> false,
        "required" -> Vector("identity", "status", "detail"), "properties" -> Record.dataAuto(
          "identity" -> choices(criteria), "status" -> choices(Vector("satisfied", "unsatisfied", "not-evaluated")),
          "detail" -> string))
      Record.dataAuto("type" -> "object", "additionalProperties" -> false,
        "required" -> Vector("conditions", "advisories"), "properties" -> Record.dataAuto(
          "conditions" -> Record.dataAuto("type" -> "array", "items" -> condition), "advisories" -> strings))
    }
    val properties = Vector[(String, Any)]("outcome" -> Record.dataAuto("type" -> "string", "enum" ->
      (Vector("accept", "repair", "decision-needed") ++ Option.when(includedOnly)("insufficient-context"))), "summary" -> string,
      "findings" -> strings, "acceptance" -> report,
      "repairFindingSources" -> (if (referenced) referencedSourceWrapper else sourceWrapper),
      "reviewObservations" -> reviewObservations, "issueReport" -> _issue_report(issueCoverage), "dependencyProposal" -> dependencyProposal,
      "completionConditions" -> completionConditions, "planRevision" -> planRevision, "contextAssessment" -> contextAssessment,
      "reviewFollowup" -> Record.dataAuto("type" -> "object", "additionalProperties" -> false,
        "required" -> Vector("kind"), "properties" -> Record.dataAuto("kind" -> string, "suites" -> strings, "question" -> string)),
      "advisorySelection" -> Record.dataAuto("type" -> "object", "additionalProperties" -> false,
        "required" -> Vector("findingOrdinals", "evidenceReferences", "ambiguityRationale"), "properties" -> Record.dataAuto(
          "findingOrdinals" -> Record.dataAuto("type" -> "array", "items" -> Record.dataAuto("type" -> "integer")),
          "evidenceReferences" -> strings, "ambiguityRationale" -> string,
          "competingApproaches" -> Record.dataAuto("type" -> "object", "additionalProperties" -> false,
            "required" -> Vector("items"), "properties" -> Record.dataAuto(
              "items" -> Record.dataAuto("type" -> "array", "items" -> Record.dataAuto(
                "type" -> "object", "additionalProperties" -> false,
                "required" -> Vector("findingOrdinal", "kind", "action", "rationale", "affectedPaths", "reviewReference", "checksReference"),
                "properties" -> Record.dataAuto("findingOrdinal" -> Record.dataAuto("type" -> "integer"),
                  "kind" -> Record.dataAuto("type" -> "string", "enum" -> Vector("update-call-site", "update-definition", "introduce-adapter", "change-control-flow", "change-validation")),
                  "action" -> string, "rationale" -> string, "affectedPaths" -> strings,
                  "reviewReference" -> string, "checksReference" -> string))))))),
      "missingEvidence" -> (if (selected) selectedEvidenceRequest else missingEvidenceRequest))
    val fields = Vector[(String, Any)]("type" -> "object",
      "required" -> (Vector("outcome", "summary", "findings") ++ Option.when(requireAcceptance)("acceptance")),
      "properties" -> Record.dataAuto(properties.filter((name, _) =>
        (reports || name != "acceptance") && (sources || name != "repairFindingSources"))*))
    Record.dataAuto((fields ++ Option.when(strict || !reports || !sources)("additionalProperties" -> false))*)
  }
  private[admission] val schema = reviewSchema(requireAcceptance = false)
  private[admission] val includedReviewSchema = reviewSchema(requireAcceptance = false, includedOnly = true)

  /** Use the supported object schema for both verdicts and context requests.
    * A context request carries the empty acceptance envelope, never a verdict. */
  private[admission] def nativeReviewSchema(criteria: Vector[String], selected: Boolean = false, sources: Boolean = true): Record =
    if (criteria.isEmpty && !selected && sources) includedReviewSchema
    else reviewSchema(requireAcceptance = criteria.nonEmpty, includedOnly = true, criteria = criteria, selected = selected, sources = sources)

  /** The result form that belongs to one encoded package. A package that lists its conditions and has none offers no
    * acceptance report, because every reported condition would be refused. Only a Step review has sources of findings. */
  private[admission] def packageReviewSchema(packet: String, referenced: Boolean = false): Record = {
    val criteria = coverageCriteria(packet)
    val parsed = io.circe.parser.parse(packet).toOption
    val selected = parsed.exists(selectedPackage)
    val sources = !parsed.exists(value => field(value, "kind").asString.contains("ReviewPhase"))
    reviewSchema(requireAcceptance = criteria.exists(_.nonEmpty), includedOnly = true, criteria = criteria.getOrElse(Vector.empty),
      selected = selected, reports = !criteria.exists(_.isEmpty), sources = sources,
      issueCoverage = parsed.flatMap(_package_issue_coverage), referenced = referenced)
  }

  private def normalized(s: String): Consequence[Json] =
    io.circe.jawn.JawnParser(allowDuplicateKeys = false).parse(s).left.map(_.message).flatMap(GoalPhaseNativeMetadata.normalizePublicJson)
      .fold(Consequence.stateConflict(_), Consequence.success)

  private def sameSize(left: Int, right: Int): Boolean = java.lang.Integer.compare(left, right) match {
    case 0 => true
    case _ => false
  }
  private def exactKeys(value: Json, keys: Vector[String]): Boolean =
    value.asObject.exists(o => java.lang.Integer.compare(o.size, keys.size) match {
      case 0 => keys.forall(o.contains)
      case _ => false
    })
  private def field(value: Json, name: String): Json = value.hcursor.downField(name).focus.getOrElse(Json.Null)

  private def contextResultShape(result: Json, fields: Vector[String]): Boolean =
    exactKeys(result, fields) || (exactKeys(result, fields :+ "acceptance") &&
      exactKeys(field(result, "acceptance"), Vector("conditions", "advisories")) &&
      Vector("conditions", "advisories").forall(key => field(field(result, "acceptance"), key).asArray.exists(_.isEmpty)))
  private[admission] def checkFacts(value: Json): Option[Json] = value.asArray.filter(_.nonEmpty).flatMap { checks =>
    if (!checks.forall(c => c.hcursor.downField("identity").focus.flatMap(_.asString).exists(_.nonEmpty))) None
    else Some(Json.fromValues(checks.map(c => Json.obj(Vector("identity", "termination", "exitCode", "sbt")
      .map(k => k -> field(c, k))*))))
  }
  private[admission] def compactIssues(value: Json, legacyMarker: Boolean = false): Option[Json] = {
    if (value.isNull) Some(Json.Null)
    else value.hcursor.downField("issues").focus.flatMap(_.asArray).flatMap { issues =>
      if (!legacyMarker) Some(value)
      else {
        val projected = issues.map { issue =>
          if (field(issue, "summary").asString.exists(s => s.codePointCount(0, s.length) > 1024))
            Option.when(field(issue, "evidenceReference").asString.exists(_.nonEmpty))(
              issue.mapObject(_.add("summary", Json.fromString("[Diagnostic retained at evidenceReference]"))))
          else Some(issue)
        }
        if (projected.exists(_.isEmpty)) None
        else Some(value.mapObject(_.add("issues", Json.fromValues(projected.flatten))))
      }
    }
  }
  private def _contract_issues(value: Json, reviewissuescope: Option[Set[String]], legacymarker: Boolean): Option[Json] =
    reviewissuescope match {
      case None => compactIssues(value, legacymarker)
      case Some(identities) if value.isNull => Option.when(identities.isEmpty)(Json.obj("issues" -> Json.arr()))
      case Some(identities) => for {
        rows <- field(value, "issues").asArray
        names = rows.map(row => field(row, "identity").asString.filter(exact))
        if names.forall(_.nonEmpty)
        selected = rows.zip(names.flatten).filter((_, identity) => identities(identity))
        if selected.size == identities.size && selected.map(_._2).toSet == identities
        issues <- compactIssues(Json.obj("issues" -> Json.fromValues(selected.map(_._1))), legacymarker)
      } yield issues
    }

  private val _scoped_issue_instructions =
    "Use only issue identities listed in contract.issues.issues for dispositions. Earlier reviews are historical context."

  private def _package_issue_coverage(packet: Json): Option[GoalPhaseFixIssues.ReviewCoverage] = for {
    _ <- field(packet, "kind").asString.filter(Set("ReviewStep", "ReviewPhase"))
    if _native_package(packet) && !field(packet, "group").isObject &&
      !field(field(packet, "split"), "role").asString.contains("group")
    contract = field(packet, "contract")
    issued <- field(contract, "instructions").asString
    if issued.endsWith(_scoped_issue_instructions)
    projection = field(contract, "issues")
    if exactKeys(projection, Vector("issues"))
    issues <- field(projection, "issues").as[Vector[GoalPhaseFixIssues.Issue]].toOption
  } yield GoalPhaseFixIssues.reviewCoverageForIssuedIssues(issues)

  private def _review_contract(work: Json, issued: Json, reviewissuescope: Option[Set[String]],
    legacymarker: Boolean = false): Option[Json] = {
    val plan = field(work, "selectedPlan")
    val context = field(issued, "context")
    val instructions = field(context, "summary")
    val scopedInstructions = if (reviewissuescope.isEmpty) instructions else Json.fromString(
      instructions.asString.filter(_.nonEmpty).map(_ + "\n").getOrElse("") +
        _scoped_issue_instructions)
    _contract_issues(field(work, "issues"), reviewissuescope, legacymarker).map(issues => {
      val base = Json.obj(
      "selectedPlan" -> field(work, "selectedPlan"), "stepIdentity" -> field(work, "stepIdentity"), "effectiveAcceptance" -> field(plan, "effectiveAcceptance"),
      "acceptance" -> field(plan, "acceptance"), "purposeRepair" -> field(work, "purposeRepair"),
      "issues" -> issues, "repairDirective" -> field(work, "repairDirective"),
      "releaseRepairContract" -> field(work, "releaseRepairContract"),
      "instructions" -> scopedInstructions, "requiredFacts" -> field(context, "requiredFacts"),
      "completion" -> field(issued, "completion"), "evidence" -> field(issued, "evidence"))
      val application = field(field(context, "strategyContext"), "application")
      if (application.isNull) base else base.mapObject(_.add("strategyApplication", application))
    })
  }

  /** The two acceptance fields are already represented verbatim in the
    * selected plan. Keep the top-level fields used for verdict admission and
    * replace only exactly equal copies with explicit JSON pointer references. */
  private[admission] def compactReviewContract(value: Json): Json = {
    val plan = field(value, "selectedPlan")
    val compact = Vector("acceptance", "effectiveAcceptance").foldLeft(plan) { (current, key) =>
      val original = field(plan, key)
      if (!original.isNull && original == field(value, key))
        current.mapObject(_.add(key, Json.obj("$ref" -> Json.fromString("/contract/" + key))))
      else current
    }
    value.mapObject(_.add("selectedPlan", compact))
  }

  private[admission] final case class ReviewPartitionStep(identity: String, dependencies: Vector[String], paths: Vector[String])

  /** Split only two proven disconnected components. Unknown dependencies,
    * unowned changes, or an empty component require the original whole review. */
  private[admission] def reviewPartitions(steps: Vector[ReviewPartitionStep], changed: Vector[String]): Option[Vector[Vector[String]]] = {
    val ids = steps.map(_.identity)
    if (steps.isEmpty || ids.exists(_.isEmpty) || ids.distinct != ids || changed.isEmpty ||
        changed.exists(_.isEmpty) || changed.distinct != changed ||
        steps.exists(s => s.paths.exists(_.isEmpty) || s.dependencies.exists(d => !ids.contains(d)))) None
    else {
      def linked(a: ReviewPartitionStep, b: ReviewPartitionStep): Boolean =
        a.dependencies.contains(b.identity) || b.dependencies.contains(a.identity) || a.paths.exists(b.paths.contains)
      var unseen = steps.indices.toSet
      var components = Vector.empty[Vector[Int]]
      while (unseen.nonEmpty) {
        var component = Set(unseen.min)
        var pending = true
        while (pending) {
          val expanded = component ++ unseen.filter(i => component.exists(j => linked(steps(i), steps(j))))
          pending = expanded != component
          component = expanded
        }
        components :+= component.toVector.sorted
        unseen --= component
      }
      val paths = components.map(_.flatMap(i => steps(i).paths).distinct)
      if (paths.size != 2 || paths.exists(p => !changed.exists(p.contains)) ||
          changed.exists(p => paths.count(_.contains(p)) != 1)) None else Some(paths)
    }
  }

  /** Allocate complete Step sources while keeping explicit source references together.
    * Missing evidence and ambiguous names fail closed. This is an allocation,
    * not a proof that separate components cannot interact. */
  private[admission] def stepReviewPartitions(paths: Vector[String], changed: Vector[String],
    files: Vector[(String, String)]): Option[Vector[Vector[String]]] = {
    val sources = files.map { (name, body) => name.stripSuffix(" [deleted from candidate]") -> body }
    val names = paths.map(p => p.split('/').lastOption.getOrElse("").stripSuffix(".scala"))
    if (paths.size < 2 || paths.exists(_.isEmpty) || paths.distinct != paths ||
        changed.isEmpty || changed.distinct != changed || !changed.forall(paths.contains) ||
        sources.map(_._1).distinct != sources.map(_._1) || sources.map(_._1).toSet != paths.toSet ||
        sources.exists(_._2 == GoalPhaseNativeReviewPackage.addedContent) ||
        names.exists(n => !n.matches("[A-Za-z_$][A-Za-z0-9_$]*")) || names.distinct != names) None
    else {
      def mentions(text: String, name: String): Boolean =
        ("(?<![A-Za-z0-9_$])" + java.util.regex.Pattern.quote(name) + "(?![A-Za-z0-9_$])").r.findFirstIn(text).nonEmpty
      val bodies = sources.toMap
      def linked(a: Int, b: Int): Boolean = mentions(bodies(paths(a)), names(b)) || mentions(bodies(paths(b)), names(a))
      var unseen = paths.indices.toSet
      var components = Vector.empty[Vector[Int]]
      while (unseen.nonEmpty) {
        var component = Set(unseen.min)
        var pending = true
        while (pending) {
          val expanded = component ++ unseen.filter(i => component.exists(j => linked(i, j)))
          pending = expanded != component
          component = expanded
        }
        components :+= component.toVector.sorted
        unseen --= component
      }
      if (components.size < 2) None
      else {
        val groups = Vector(components.head, components.tail.flatten).map(_.map(paths))
        Option.when(groups.forall(group => group.exists(changed.contains)))(groups)
      }
    }
  }

  private[admission] final case class GroupPacket(scope: GoalPhaseNativeReviewAttempt.GroupScope, text: String)

  /** This only prepares packets; it grants no dispatch or verdict authority. */
  private[admission] def splitGroupedPacket(packet: Json, groups: Vector[Vector[String]], limit: Int): Option[Vector[GroupPacket]] = for {
    _ <- Option.when(groups.size == 2 && groups.forall(_.nonEmpty) && groups.flatten.distinct == groups.flatten)(())
    work <- field(packet, "workResource").asString.filter(_.nonEmpty)
    tree <- field(field(packet, "candidate"), "tree").asString.filter(_.nonEmpty)
    checks <- field(packet, "checksReceipt").asString.filter(_.nonEmpty)
    files <- field(packet, "files").asArray
    pairs <- files.foldLeft(Option(Vector.empty[(String, Json)])) { (prior, file) => for {
      accumulated <- prior
      name <- field(file, "name").asString
      _ <- field(file, "content").asString
    } yield accumulated :+ (name.stripSuffix(" [deleted from candidate]") -> file) }
    if pairs.map(_._1).distinct == pairs.map(_._1) && pairs.map(_._1).toSet == groups.flatten.toSet
    result <- groups.zipWithIndex.foldLeft(Option(Vector.empty[GroupPacket])) { case (prior, (paths, index)) => for {
      accumulated <- prior
      grouped = packet.mapObject(_.add("group", Json.obj(
        "identity" -> Json.fromString("complete-context-group-" + (index + 1)), "paths" -> Json.fromValues(paths.map(Json.fromString)),
        "instructions" -> Json.fromString("Review the entire issued diff and all criteria, including interactions between this group and every other changed path. All source files are included in each group. Return insufficient-context if an interaction cannot be assessed from the supplied evidence."))))
      text = grouped.noSpaces
      _ <- includedReviewPrompt(text, limit).toOption
      digest = java.security.MessageDigest.getInstance("SHA-256").digest(text.getBytes(UTF_8))
        .map(b => f"${b & 0xff}%02x").mkString
      scope = GoalPhaseNativeReviewAttempt.GroupScope("complete-context-group-" + (index + 1), work, tree, checks, paths, digest)
    } yield accumulated :+ GroupPacket(scope, text) }
    if GoalPhaseNativeReviewAttempt.validGroupScopes(work, tree, checks, result.head.scope, result(1).scope)
  } yield result

  private[admission] def groupedNativePackagesC(actual: V.GoalPhaseAdvanceResult, workResource: String,
    limit: Int, core: ActionCall.Core, reviewIssueScope: Option[Set[String]] = None): Consequence[Option[Vector[GroupPacket]]] = {
    if (!_native_reference_matches(actual, workResource) || limit <= 0 || limit > maximum) Consequence.success(None)
    else _issued_review_c(actual).flatMap { (work, context) =>
      val prepared = for {
        kind <- field(work, "kind").asString.filter(Set("ReviewPhase", "ReviewStep"))
        rows <- field(field(work, "selectedPlan"), "steps").asArray
        steps <- rows.foldLeft(Option(Vector.empty[ReviewPartitionStep])) { (prior, row) => for {
          found <- prior
          id <- field(row, "identity").asString
          deps <- field(row, "dependencies").as[Vector[String]].toOption
          paths <- field(row, "ownedPaths").as[Vector[String]].toOption
        } yield found :+ ReviewPartitionStep(id, deps, paths) }
        selected <- if (kind == "ReviewPhase") Some(steps) else for {
          identity <- field(work, "stepIdentity").asString
          matching = steps.filter(_.identity == identity)
          if matching.size == 1
        } yield matching
        changed <- field(field(work, "review"), "changedPaths").as[Vector[String]].toOption
        diff <- field(field(work, "review"), "diff").asString
        tree <- field(field(work, "candidate"), "tree").asString
        required = selected.flatMap(_.paths).distinct
        if changed.forall(required.contains)
      } yield (kind, selected, changed, diff, tree, required)
      prepared match {
        case None => Consequence.success(None)
        case Some((kind, steps, changed, diff, tree, required)) =>
          GoalPhaseNativeReviewPackage.measuredMaterialC(core, tree, changed, diff, Int.MaxValue,
            required, allowBounded = false).map { material => for {
              files <- material.files
              groups <- if (kind == "ReviewPhase") reviewPartitions(steps, changed)
                else GoalPhaseNativeReviewPackage.partitionSources(changed, diff, files)
                  .flatMap(stepReviewPartitions(required, changed, _))
              packet <- _native_packet(work, context, workResource, files, reviewIssueScope)
              if _package_matches(packet, work, context, workResource, reviewIssueScope)
              result <- splitGroupedPacket(packet, groups, limit)
            } yield result }
      }
    }
  }

  /** Conservative coverage: all paths and conditions form one interacting
    * group. References identify the immutable candidate and retained checks. */
  private[admission] def nativeCoverage(work: Json, workresource: String): Option[Json] = for {
    kind <- field(work, "kind").asString.filter(Set("ReviewStep", "ReviewPhase"))
    candidate = field(work, "candidate")
    head <- field(candidate, "head").asString.filter(_.nonEmpty)
    tree <- field(candidate, "tree").asString.filter(_.nonEmpty)
    checks <- field(work, "checksReceipt").asString.filter(_.nonEmpty)
    _ <- Option(workresource).filter(_.nonEmpty)
    review = field(work, "review")
    changed <- field(review, "changedPaths").as[Vector[String]].toOption.filter(v => v.nonEmpty && v.distinct == v)
    plan = field(work, "selectedPlan")
    steps <- field(plan, "steps").asArray
    selected <- if (kind == "ReviewPhase") Some(steps) else for {
      identity <- field(work, "stepIdentity").asString
      matches = steps.filter(step => field(step, "identity").asString.contains(identity))
      if matches.size == 1
    } yield matches
    paths <- selected.foldLeft(Option(Vector.empty[String])) { (prior, step) => for {
      existing <- prior
      owned <- field(step, "ownedPaths").as[Vector[String]].toOption
    } yield existing ++ owned }
    effective = field(plan, "effectiveAcceptance")
    criteria <- if (effective.isNull && field(plan, "acceptance").isNull) Some(Vector.empty[String])
      else for {
        boundary <- effective.as[GoalPhaseAcceptanceBoundary.Effective].toOption
        _ <- GoalPhaseAcceptanceBoundary.validateEffectiveC(boundary).toOption
      } yield GoalPhaseAcceptanceBoundary.applicable(boundary, kind).map(_.identity)
    if (changed ++ paths).forall(path => path.nonEmpty) && criteria.distinct == criteria
  } yield Json.obj("candidate" -> Json.obj("head" -> Json.fromString(head), "tree" -> Json.fromString(tree)),
    "checksReceipt" -> Json.fromString(checks), "workResource" -> Json.fromString(workresource),
    "groups" -> Json.arr(Json.obj("criteria" -> Json.fromValues(criteria.map(Json.fromString)),
      "changedPaths" -> Json.fromValues(changed.map(Json.fromString)),
      "paths" -> Json.fromValues((changed ++ paths).distinct.map(Json.fromString)))))

  private[admission] def coverageCriteria(packet: String): Option[Vector[String]] = for {
    json <- io.circe.parser.parse(packet).toOption
    if _native_package(json)
    groups <- field(field(json, "coverage"), "groups").asArray.filter(_.size == 1)
    criteria <- field(groups.head, "criteria").as[Vector[String]].toOption
    if criteria.distinct == criteria
  } yield criteria

  /** Parse a check-capture request only against the exact admitted packet. */
  private[admission] def reviewMissingEvidence(packet: String, result: Json,
    continuation: String, candidate: String, checks: String): Option[GoalPhaseNativeReviewAttempt.CheckEvidenceRequest] = for {
    value <- io.circe.parser.parse(packet).toOption
    if _native_package(value)
    if field(value, "continuationId").asString.contains(continuation)
    if field(field(value, "candidate"), "tree").asString.contains(candidate)
    if field(value, "checksReceipt").asString.contains(checks)
    if contextResultShape(result, Vector("outcome", "summary", "findings", "missingEvidence"))
    if field(result, "outcome").asString.contains("insufficient-context")
    if field(result, "summary").asString.exists(text => text.trim.nonEmpty && text.length <= 4096)
    if field(result, "findings").asArray.exists(_.isEmpty)
    request = field(result, "missingEvidence")
    if exactKeys(request, Vector("candidate", "continuation", "criterion", "checksReceipt", "checkIdentity", "stream", "firstLine", "lastLine"))
    if field(request, "candidate").asString.contains(candidate) && field(request, "continuation").asString.contains(continuation)
    if field(request, "checksReceipt").asString.contains(checks)
    criterion <- field(request, "criterion").asString
    group <- field(field(value, "coverage"), "groups").asArray.filter(_.size == 1).map(_.head)
    criteria <- field(group, "criteria").as[Vector[String]].toOption
    purposeStep = Option.when(field(value, "kind").asString.contains("ReviewStep") && criteria.isEmpty)(
      field(field(value, "contract"), "stepIdentity").asString.filter(_.nonEmpty)).flatten
    if criteria.contains(criterion) || purposeStep.contains(criterion)
    check <- field(request, "checkIdentity").asString
    checkFacts <- field(field(value, "review"), "checks").asArray
    if checkFacts.count(fact => field(fact, "identity").asString.contains(check)) == 1
    stream <- field(request, "stream").asString.filter(Set("stdout", "stderr"))
    first <- field(request, "firstLine").asNumber.flatMap(_.toInt).filter(_ > 0)
    last <- field(request, "lastLine").asNumber.flatMap(_.toInt).filter(n => n >= first && n.toLong - first < 500)
  } yield GoalPhaseNativeReviewAttempt.CheckEvidenceRequest(candidate, continuation, criterion, checks, check, stream, first, last)

  /** Parse a request for entries of the manifest only against the exact selected package. */
  private[admission] def reviewMissingItems(packet: String, result: Json,
    continuation: String, candidate: String, checks: String,
    resolvable: String => Boolean = _ => false): Option[GoalPhaseNativeReviewAttempt.EvidenceItemsRequest] = for {
    value <- io.circe.parser.parse(packet).toOption
    if selectedPackage(value) && field(value, "continuationId").asString.contains(continuation) &&
      field(field(value, "candidate"), "tree").asString.contains(candidate) &&
      field(value, "checksReceipt").asString.contains(checks)
    if contextResultShape(result, Vector("outcome", "summary", "findings", "missingEvidence")) &&
      field(result, "outcome").asString.contains("insufficient-context") &&
      field(result, "summary").asString.exists(s => s.trim.nonEmpty && s.length <= 4096) &&
      field(result, "findings").asArray.exists(_.isEmpty)
    request = field(result, "missingEvidence")
    if exactKeys(request, Vector("candidate", "continuation", "criterion", "checksReceipt", "evidence")) &&
      field(request, "candidate").asString.contains(candidate) && field(request, "continuation").asString.contains(continuation) &&
      field(request, "checksReceipt").asString.contains(checks)
    criterion <- field(request, "criterion").asString
    conditions <- field(field(value, "evidence"), "conditions").asArray
    step = field(field(value, "contract"), "stepIdentity").asString.filter(_.nonEmpty)
    if conditions.exists(c => field(c, "id").asString.contains(criterion)) || step.contains(criterion)
    ids <- field(request, "evidence").as[Vector[String]].toOption.filter(v => v.nonEmpty && v.distinct == v)
    offered <- field(field(field(value, "evidence"), "manifest"), "available").asArray
    if ids.forall(id => offered.exists(entry => field(entry, "id").asString.contains(id)) || resolvable(id))
  } yield GoalPhaseNativeReviewAttempt.EvidenceItemsRequest(candidate, continuation, criterion, checks, ids)

  /** The reviewer asked for more, but no admitted form of the request matched. */
  private[admission] def unusableRequest(packet: String, result: Json): Boolean =
    io.circe.parser.parse(packet).toOption.exists(selectedPackage) && field(result, "outcome").asString.contains("insufficient-context")

  /** What the reviewer has to change in an unusable request. It names no new evidence. */
  private[admission] def requestCorrection(packet: String, result: Json, resolvable: String => Boolean): String = {
    val value = io.circe.parser.parse(packet).toOption.getOrElse(Json.obj())
    val request = field(result, "missingEvidence")
    val offered = field(field(field(value, "evidence"), "manifest"), "available").asArray.toVector.flatten.flatMap(e => field(e, "id").asString)
    val asked = field(request, "evidence").as[Vector[String]].toOption.getOrElse(Vector.empty)
    val unknown = asked.filterNot(id => offered.contains(id) || resolvable(id)).take(20)
    val conditions = field(field(value, "evidence"), "conditions").asArray.toVector.flatten.flatMap(c => field(c, "id").asString)
    val wrong = Vector("candidate" -> field(field(value, "candidate"), "tree"), "continuation" -> field(value, "continuationId"),
      "checksReceipt" -> field(value, "checksReceipt")).filter((key, expected) => field(request, key) != expected)
    val problems = Vector(
      Option.when(!request.isObject)("missingEvidence is absent."),
      Option.when(request.isObject && wrong.nonEmpty)("These fields must have exactly these values: " +
        Json.obj(wrong*).noSpaces + "."),
      Option.when(request.isObject && !field(request, "criterion").asString.exists(conditions.contains))(
        "criterion must be one of " + Json.fromValues(conditions.map(Json.fromString)).noSpaces + "."),
      Option.when(request.isObject && asked.isEmpty)("evidence must be a non-empty array of ids."),
      Option.when(asked.distinct != asked)("evidence names an id twice."),
      Option.when(unknown.nonEmpty)("These ids do not exist: " + Json.fromValues(unknown.map(Json.fromString)).noSpaces + ".")).flatten
    "Your request for evidence could not be used. " + problems.mkString(" ") + " Every valid id is listed in evidence.manifest.available" +
      (if (offered.isEmpty) ", which is empty for this review." else ". Request all ids that you need at once, or give a verdict from the supplied evidence.")
  }

  private[admission] def reviewMissingSource(packet: String, result: Json,
    continuation: String, candidate: String, checks: String): Option[GoalPhaseNativeReviewAttempt.SourceEvidenceRequest] = for {
    value <- io.circe.parser.parse(packet).toOption
    if field(value, "schema").asString.contains(_compact_package_schema) &&
      field(value, "continuationId").asString.contains(continuation) &&
      field(field(value, "candidate"), "tree").asString.contains(candidate) &&
      field(value, "checksReceipt").asString.contains(checks)
    if contextResultShape(result, Vector("outcome", "summary", "findings", "missingEvidence")) &&
      field(result, "outcome").asString.contains("insufficient-context") &&
      field(result, "summary").asString.exists(s => s.trim.nonEmpty && s.length <= 4096) &&
      field(result, "findings").asArray.exists(_.isEmpty)
    request = field(result, "missingEvidence")
    if exactKeys(request, Vector("candidate", "continuation", "criterion", "checksReceipt", "path", "firstLine", "lastLine", "blob")) &&
      field(request, "candidate").asString.contains(candidate) && field(request, "continuation").asString.contains(continuation) &&
      field(request, "checksReceipt").asString.contains(checks)
    criterion <- field(request, "criterion").asString
    group <- field(field(value, "coverage"), "groups").asArray.filter(_.size == 1).map(_.head)
    criteria <- field(group, "criteria").as[Vector[String]].toOption
    step = Option.when(field(value, "kind").asString.contains("ReviewStep") && criteria.isEmpty)(
      field(field(value, "contract"), "stepIdentity").asString.filter(_.nonEmpty)).flatten
    if criteria.contains(criterion) || step.contains(criterion)
    paths <- field(group, "paths").as[Vector[String]].toOption
    path <- field(request, "path").asString.filter(paths.contains)
    blob <- field(request, "blob").asString
    if blob.isEmpty || blob.matches("[0-9a-f]{40}|[0-9a-f]{64}")
    first <- field(request, "firstLine").asNumber.flatMap(_.toInt).filter(_ > 0)
    last <- field(request, "lastLine").asNumber.flatMap(_.toInt).filter(n => n >= first && n.toLong - first < 500)
  } yield GoalPhaseNativeReviewAttempt.SourceEvidenceRequest(candidate, continuation, criterion, checks, path, first, last, blob)

  private[admission] def coverageMaterialMatches(coverage: Json, work: Json, files: Vector[Json]): Boolean = {
    val group = coverage.hcursor.downField("groups").downArray
    val paths = group.get[Vector[String]]("paths").toOption.getOrElse(Vector.empty)
    val changed = group.get[Vector[String]]("changedPaths").toOption.getOrElse(Vector.empty)
    val pairs = files.flatMap { file => for {
      name <- field(file, "name").asString
      content <- field(file, "content").asString
    } yield name -> content }
    val names = pairs.map(_._1.stripSuffix(" [deleted from candidate]"))
    val diff = field(field(work, "review"), "diff").asString.getOrElse("")
    pairs.size == files.size && names == paths &&
      GoalPhaseNativeReviewPackage.materialMarkersMatch(changed, diff, pairs)
  }

  private def reviewContext(review: Json): Json = Json.obj(
    (Vector("metadata", "priorReviews", "dependencyValidations").map { key =>
      key -> review.hcursor.downField(key).focus.getOrElse(Json.arr())
    } ++ Vector("triageJudgment", "qualification").map(key => key -> field(review, key)) ++
      review.hcursor.downField("intervening").focus.filterNot(_.isNull).toVector.map("intervening" -> _))*)

  private[admission] def packageC(packageJson: String, actual: V.GoalPhaseAdvanceResult,
    workResource: String, limit: Int, reviewIssueScope: Option[Set[String]] = None): Consequence[Boolean] = {
    if (java.util.Objects.isNull(packageJson) || packageJson.getBytes(UTF_8).length > limit) Consequence.success(false)
    else normalized(packageJson) match {
      case Consequence.Failure(_) => Consequence.success(false)
      // Public imports have no authority to attest candidate-tree blob bytes.
      // Native v2 material is admitted only by nativePackageC after typed tree reads.
      case Consequence.Success(packet) if _native_package(packet) =>
        Consequence.success(false)
      case Consequence.Success(packet) => _issued_review_c(actual).map((issued, context) =>
        _package_matches(packet, issued, context, workResource, reviewIssueScope))
    }
  }

  private def _issued_review_c(actual: V.GoalPhaseAdvanceResult): Consequence[(Json, Json)] = for {
    work <- actual.work.map(_.toRecord().toJsonStringC).getOrElse(Consequence.stateConflict("review work absent"))
    issued <- normalized(work)
    context <- actual.issuedWorkContext.map(_.toRecord().toJsonStringC)
      .getOrElse(Consequence.stateConflict("review context absent"))
    ctx <- normalized(context)
  } yield (issued, ctx)

  private def _package_matches(packet: Json, issued: Json, ctx: Json, workresource: String,
    reviewissuescope: Option[Set[String]]): Boolean = {
    val p = packet.hcursor
    val files = p.downField("files").focus.flatMap(_.asArray).getOrElse(Vector.empty)
    val names = files.flatMap(_.hcursor.downField("name").focus.flatMap(_.asString))
    GoalPhaseNativeReviewPackage.strategyApplicationMatches(packet) &&
      _package_inputs_match(packet, issued, ctx, workresource, reviewissuescope) && files.nonEmpty &&
      sameSize(names.size, files.size) && sameSize(names.distinct.size, names.size) && names.forall(_.trim.nonEmpty) &&
      files.forall(f => exactKeys(f, Vector("name", "content")) && f.hcursor.downField("content").focus.flatMap(_.asString).isDefined) &&
      (p.get[String]("schema").toOption != Some(_compact_package_schema) ||
        coverageMaterialMatches(field(packet, "coverage"), issued, files))
  }

  private def _package_inputs_match(packet: Json, issued: Json, ctx: Json, workresource: String,
    reviewissuescope: Option[Set[String]]): Boolean = {
    val p = packet.hcursor
    val w = issued.hcursor
    val review = p.downField("review")
    val actualreview = field(issued, "review")
    val disposition = ctx.hcursor.downField("executionRequirement").downField("disposition")
    def _matches_review_contract_(legacymarker: Boolean): Boolean =
      _review_contract(issued, ctx, reviewissuescope, legacymarker).exists { expected =>
        val schema = p.downField("schema").focus.flatMap(_.asString)
        field(packet, "contract") == (if (schema.contains(_compact_package_schema)) compactReviewContract(expected) else expected)
      }
    exactKeys(packet, Vector("schema", "continuationId", "resultType", "kind", "purpose",
        "candidate", "review", "files", "completenessSource", "contract", "checksReceipt", "reviewContext", "workResource") ++
        Option.when(p.get[String]("schema").toOption.contains(_compact_package_schema))("coverage")) &&
        (p.get[String]("schema").toOption != Some(_compact_package_schema) ||
          nativeCoverage(issued, workresource).contains(field(packet, "coverage"))) &&
        review.focus.exists(value => exactKeys(value, Vector("diff", "checks", "changedPaths"))) &&
        p.downField("schema").focus.flatMap(_.asString).exists(Set(_package_schema, _compact_package_schema)) &&
        p.downField("workResource").focus.flatMap(_.asString).contains(workresource) &&
        java.util.Objects.equals(p.downField("continuationId").focus, ctx.hcursor.downField("continuationId").focus) &&
        p.downField("resultType").focus.flatMap(_.asString).contains("GoalPhaseWorkResult") &&
        ctx.hcursor.downField("resultType").focus.flatMap(_.asString).contains("GoalPhaseWorkResult") &&
        w.downField("kind").focus.flatMap(_.asString).exists(Set("ReviewStep", "ReviewPhase")) &&
        java.util.Objects.equals(p.downField("kind").focus, w.downField("kind").focus) &&
        java.util.Objects.equals(p.downField("purpose").focus, w.downField("purpose").focus) &&
        java.util.Objects.equals(p.downField("candidate").focus, w.downField("candidate").focus) &&
        Vector("diff", "changedPaths").forall(k => java.util.Objects.equals(field(field(packet, "review"), k), field(actualreview, k))) &&
        checkFacts(field(actualreview, "checks")).contains(field(field(packet, "review"), "checks")) &&
        (_matches_review_contract_(false) || _matches_review_contract_(true)) &&
        java.util.Objects.equals(field(packet, "reviewContext"), reviewContext(actualreview)) &&
        w.downField("checksReceipt").focus.flatMap(_.asString).exists(_.nonEmpty) &&
        java.util.Objects.equals(p.downField("checksReceipt").focus, w.downField("checksReceipt").focus) &&
        disposition.downField("placement").focus.flatMap(_.asString).contains("DELEGATED") &&
        disposition.downField("independence").focus.flatMap(_.asString).contains("REQUIRED") &&
        p.downField("completenessSource").focus.flatMap(_.asString).exists(_.trim.nonEmpty)
  }

  /** Byte budget for the encoded candidate-files array after including the actual review metadata and diff. */
  def nativeMaterialLimitC(actual: V.GoalPhaseAdvanceResult, workResource: String, limit: Int,
    reviewIssueScope: Option[Set[String]] = None): Consequence[Option[Int]] =
    _native_base_bytes_c(actual, workResource, limit, reviewIssueScope)
      .map(_.map(base => limit - base + 2).filter(_ > 2))

  private def _native_base_bytes_c(actual: V.GoalPhaseAdvanceResult, workResource: String, limit: Int,
    reviewIssueScope: Option[Set[String]], material: Option[Json] = None,
    referencePreparation: Boolean = false): Consequence[Option[Int]] =
    if (!_native_reference_matches(actual, workResource) || limit <= 0 || (!referencePreparation && limit > packageCeiling))
      Consequence.success(None)
    else _issued_review_c(actual).map { (work, context) =>
      for {
        packet <- _native_packet(work, context, workResource, Vector.empty, reviewIssueScope)
        if _package_inputs_match(packet, work, context, workResource, reviewIssueScope)
      } yield _with_review_material(packet, material).noSpaces.getBytes(UTF_8).length
  }

  private def _with_review_material(packet: Json, material: Option[Json]): Json =
    material.fold(packet)(value => packet.mapObject(_.add("reviewMaterial", value)))

  enum NativePackagePreparation {
    case Ready(text: String)
    case Unavailable
    case Oversized(minimumBytes: Long, limitBytes: Int)
  }

  /** The preparation target is not an override of any model's own gate. */
  private[admission] val localReviewPreparationTarget = GoalPhaseBoundedContext.localInputBytes

  /** The complete package stays when it fits the local target. A larger one is replaced by selected evidence
    * that decides every condition, first for the local target and then for the common limit. */
  private[admission] def selectNativePackageC(commonLimit: Int, selected: (Int, Boolean) => Consequence[Option[String]])(
    prepare: (Int, Boolean) => Consequence[NativePackagePreparation]
  ): Consequence[NativePackagePreparation] = {
    import NativePackagePreparation.*
    val localLimit = math.min(commonLimit, localReviewPreparationTarget)
    def _otherwise_(value: Consequence[Option[String]])(next: => Consequence[NativePackagePreparation]): Consequence[NativePackagePreparation] =
      value.flatMap(_.fold(next)(text => Consequence.success(Ready(text))))
    def _selected_(limit: Int, complete: Boolean): Consequence[Option[String]] =
      selected(limit, complete).recoverWith(_ => Consequence.success(None))
    if (localLimit <= 0) Consequence.success(Unavailable)
    else _complete_local_c(localLimit)(prepare).flatMap {
      case Some(text) => Consequence.success(Ready(text))
      case None => _otherwise_(_selected_(localLimit, true))(_otherwise_(_selected_(commonLimit, true))(
        prepare(commonLimit, false).flatMap {
          case ready @ Ready(text) if nativeReviewPrompt(text, commonLimit, ceiling = packageCeiling).isRight => Consequence.success(ready)
          case other => _otherwise_(_selected_(commonLimit, false))(Consequence.success(other))
        }))
    }
  }

  private def _complete_local_c(limit: Int)(
    prepare: (Int, Boolean) => Consequence[NativePackagePreparation]): Consequence[Option[String]] = prepare(limit, true).map {
    case NativePackagePreparation.Ready(text) if nativeReviewPrompt(text, limit).isRight &&
        (!GoalPhaseNativeReviewPackage.hasSourceGaps(text) ||
          GoalPhaseNativeReviewPackage.singleFollowupCompletable(text)) => Some(text)
    case _ => None
  }

  private[admission] def selectNativePackageC(commonLimit: Int)(
    prepare: (Int, Boolean) => Consequence[NativePackagePreparation]
  ): Consequence[NativePackagePreparation] = {
    import NativePackagePreparation.*
    val localLimit = math.min(commonLimit, localReviewPreparationTarget)
    if (localLimit <= 0) Consequence.success(Unavailable)
    else _complete_local_c(localLimit)(prepare).flatMap(_.fold(prepare(commonLimit, false))(text => Consequence.success(Ready(text))))
  }

  /** Shared deterministic selection for an already authenticated owner request.
    * This only prepares evidence; it does not establish an owner binding or a verdict. */
  private[admission] def prepareSelectedEvidence(request: GoalPhaseBoundedContext.FirstRequest,
    instructions: String, budget: GoalPhaseBoundedContext.Budget,
    complete: Boolean): Option[ReviewEvidenceSelection.Prepared] =
    ReviewEvidenceSelection.prepare(request, instructions, budget).toOption.filter { prepared =>
      if (complete) GoalPhaseBoundedContext.decidable(prepared.first)
      else GoalPhaseBoundedContext.closable(prepared.first, prepared.request, instructions)
    }

  /** The only constructor is the retained owner read below; callers cannot attest their own selection. */
  private[admission] final class IssuedAssessmentSelection private[GoalPhaseApiReview] (
    val component: String, val owner: String, val session: String, val plan: String,
    val step: String, val continuation: String, val revision: String,
    val checksReceipt: String, val allowedChecks: Vector[String],
    val candidate: WorkflowDevelopmentController.Candidate,
    val selectionCandidate: WorkflowEvidenceForm.Candidate,
    val request: GoalPhaseBoundedContext.FirstRequest, val instructions: String)

  /** The adopted Step explicitly names its Phase criteria in a terminal Checklist clause. */
  private[admission] def assessmentConditionsC(step: V.GoalPhaseOrderedStep,
    effective: Option[V.GoalPhaseEffectiveAcceptanceBoundary]): Consequence[Vector[ReviewEvidenceSelection.Condition]] = {
    def invalid(message: String) = Consequence.stateConflict("Issued assessment " + message)
    val marker = "Checklist:"
    val purpose = step.purpose
    val index = purpose.indexOf(marker)
    val named = if (index < 0) Some(Vector.empty[String]) else {
      val suffix = purpose.substring(index + marker.length).trim
      val body = if (suffix.endsWith(".")) suffix.dropRight(1) else suffix
      val ids = body.split(",", -1).toVector.map(_.trim)
      Option.when(suffix.endsWith(".") && purpose.indexOf(marker, index + marker.length) < 0 &&
        ids.nonEmpty && ids.forall(_.matches("[A-Za-z0-9][A-Za-z0-9_.-]{0,127}")) &&
        ids.distinct == ids)(ids)
    }
    val conditions = effective.toVector.flatMap(_.conditions)
    named match {
      case None => invalid("has an invalid Step checklist")
      case Some(ids) if ids.exists(id => !conditions.exists(_.identity == id)) =>
        invalid("has an unbound Step checklist criterion")
      case Some(ids) => Consequence.success(conditions.filter(c =>
        c.scope == "all" || c.scope == "step" || (c.scope == "phase" && ids.contains(c.identity)))
        .map(c => ReviewEvidenceSelection.Condition(c.identity, c.description)))
    }
  }

  private[admission] def captureAssessmentSelectionC(resource: String, instructions: String,
    core: ActionCall.Core): Consequence[IssuedAssessmentSelection] = {
    def missing[A](message: String): Consequence[A] = Consequence.stateConflict("Issued assessment " + message)
    for {
      reference <- WorkflowRetainedWork.decodeResourceC(resource)
      _ <- if (reference.owner == "GoalPhaseWorkflow" && reference.completionOperation ==
        GoalPhaseNativeRun.completionOperation.operation && instructions != null) Consequence.unit
        else missing("is not a GoalPhase work selection")
      record <- WorkflowRetainedWork.readC(reference, core, legacyReview = true)
      actual <- V.GoalPhaseAdvanceResult.createC(record)
      issued <- actual.issuedWorkContext.map(Consequence.success).getOrElse(missing("has no issued context"))
      work <- actual.work.filter(_.kind == "ReviewStep").map(Consequence.success)
        .getOrElse(missing("is not an issued Step review"))
      candidate <- work.candidate.map(Consequence.success).getOrElse(missing("has no candidate"))
      step <- work.stepIdentity.map(Consequence.success).getOrElse(missing("has no Step"))
      receipt <- work.checksReceipt.map(Consequence.success).getOrElse(missing("has no check receipt"))
      review <- work.review.map(Consequence.success).getOrElse(missing("has no review material"))
      _ <- if (actual.sessionId == reference.sessionId && issued.runId == reference.sessionId &&
        issued.continuationId == reference.identity && issued.expectedRevision == reference.revision &&
        work.selectedPlan.steps.exists(_.identity == step)) Consequence.unit
        else missing("crosses its retained identity")
      _ <- if (work.selectedPlan.acceptance.isEmpty || work.selectedPlan.effectiveAcceptance.nonEmpty) Consequence.unit
        else missing("has adopted acceptance without its effective conditions")
      selectedStep = work.selectedPlan.steps.find(_.identity == step).get
      owned = selectedStep.ownedPaths
      conditions <- assessmentConditionsC(selectedStep, work.selectedPlan.effectiveAcceptance)
      applicable = if (conditions.nonEmpty) conditions else Vector(ReviewEvidenceSelection.Condition(step + "-purpose", work.purpose))
      selected = WorkflowEvidenceForm.Candidate("sm-workflow", candidate.tree)
      checks = review.checks.map(c => ReviewEvidenceSelection.Check(c.identity,
        if (c.exitCode.contains(0)) WorkflowEvidenceForm.Verdict.Passed else WorkflowEvidenceForm.Verdict.Failed, receipt))
      index <- GoalPhaseNativeReviewPackage.candidateIndexC(core, candidate.tree, (review.changedPaths ++ owned).distinct)
      request <- ReviewEvidenceSelection.request(ReviewEvidenceSelection.Input(selected, applicable, owned, review.diff, checks), index)
        .fold(error => missing(error.toString), Consequence.success)
    } yield new IssuedAssessmentSelection(reference.componentInstance, reference.owner, reference.sessionId,
      work.selectedPlan.revision, step, reference.identity, reference.revision, receipt,
      review.checks.map(_.identity).distinct.sorted, WorkflowDevelopmentController.Candidate(candidate.head, candidate.tree), selected, request, instructions)
  }

  /** Owner-shaped assessment adapter. The caller supplies an authenticated selection binding;
    * this does not turn a review packet into an independent review verdict. */
  private[admission] def prepareAssessmentContext(issued: IssuedAssessmentSelection,
    binding: WorkflowDevelopmentController.ContextBinding,
    ownerCandidate: WorkflowDevelopmentController.Candidate, selectionCandidate: WorkflowEvidenceForm.Candidate,
    request: GoalPhaseBoundedContext.FirstRequest, instructions: String, budget: GoalPhaseBoundedContext.Budget,
    manifest: Vector[WorkflowDevelopmentController.ContextItem], limits: WorkflowDevelopmentController.ContextLimits,
    inventory: WorkflowDevelopmentController.FindingInventory, assessment: WorkflowDevelopmentController.Assessment,
    active: Set[WorkflowDevelopmentController.OccurrenceKey],
    advisoryChecks: Option[Vector[GoalPhaseRuntimeRepairControl.RequiredCheckEvidence]] = None): WorkflowDevelopmentController.ContextResult = {
    import WorkflowDevelopmentController.*
    def refused(reason: String) = ContextResult(ContextDecision.Refused, None, reason, Vector.empty)
    if (issued == null || binding == null || issued.component != binding.component || issued.owner != binding.owner ||
        issued.session != binding.session || issued.plan != binding.plan || issued.step != binding.step ||
        issued.continuation != binding.request || issued.continuation != binding.continuation ||
        issued.revision != binding.evidenceRevision || issued.checksReceipt != binding.checksReceipt ||
        issued.allowedChecks != binding.allowedChecks || issued.candidate != ownerCandidate ||
        issued.selectionCandidate != selectionCandidate || issued.request != request || issued.instructions != instructions ||
        binding == null || binding.candidate == null || ownerCandidate != binding.candidate ||
        request == null || selectionCandidate == null || selectionCandidate.revision != ownerCandidate.tree ||
        request.collection.request.candidate != selectionCandidate || instructions == null || budget == null ||
        manifest == null || limits == null || advisoryChecks == null || limits.inputBytes <= 0 || limits.inputTokens <= 0 || limits.outputTokens <= 0)
      refused("crossed-or-unavailable-selection")
    else {
      val outputTokens = math.min(budget.outputTokens.toLong, limits.outputTokens).min(Int.MaxValue.toLong).toInt
      val effective = budget.copy(inputBytes = math.min(budget.inputBytes.toLong, limits.inputBytes).min(Int.MaxValue.toLong).toInt,
        contextTokens = math.min(budget.contextTokens.toLong,
          (BigInt(limits.inputTokens) + outputTokens).min(BigInt(Int.MaxValue)).toLong).toInt,
        outputTokens = outputTokens)
      prepareSelectedEvidence(request, instructions, effective, complete = true) match {
        case None => refused("selection-unavailable-or-unclosable")
        case Some(prepared) =>
          val projection = advisoryChecks match {
            case Some(checks) => projectAdvisoryAssessment(binding, inventory, assessment, active, checks)
            case None => projectAssessment(binding, inventory, assessment, active)
          }
          if (projection.isLeft) return refused(projection.swap.toOption.get)
          val packet = io.circe.Json.obj("instructions" -> io.circe.Json.fromString(instructions),
            "selection" -> io.circe.Json.fromString(prepared.first.text)).noSpaces
          val item = ContextItem("selected-evidence", "selection", "owner-selection", diffDigest(packet),
            true, ContextAvailability.Supplied, Some(packet))
          val routeInputTokens = effective.contextTokens.toLong - effective.outputTokens.toLong
          val bounded = limits.copy(inputBytes = effective.inputBytes.toLong,
            inputTokens = math.min(limits.inputTokens, routeInputTokens), outputTokens = outputTokens.toLong)
          prepareContext(binding, manifest ++ projection.toOption.get :+ item, bounded, instructions)
      }
    }
  }

  /** Canonical manifest locator; the range is admitted before the retained reader performs I/O. */
  private[admission] def assessmentRangeLocator(resource: String, range: V.WorkflowRetainedCaptureRange): String =
    io.circe.Json.obj("resource" -> io.circe.Json.fromString(resource), "check" -> io.circe.Json.fromString(range.check),
      "stream" -> io.circe.Json.fromString(range.stream), "offset" -> io.circe.Json.fromLong(range.offset),
      "length" -> io.circe.Json.fromInt(range.length),
      "executionId" -> range.executionId.fold(io.circe.Json.Null)(io.circe.Json.fromString)).noSpaces

  private[admission] def collectAssessmentRangeC(state: WorkflowDevelopmentController.ContextState,
    predecessor: String, turnId: String, itemId: String, resource: String,
    expected: WorkflowRetainedSnapshot.AssessmentValidationBinding, range: V.WorkflowRetainedCaptureRange,
    core: ActionCall.Core): Consequence[WorkflowDevelopmentController.ContextResult] = {
    import WorkflowDevelopmentController.*
    val replay = for {
      s <- Option(state)
      e <- Option(expected)
      r <- Option(range)
      transition <- s.transitions.find(_.turn.id == turnId)
      item <- s.manifest.find(_.id == itemId)
      if contextStateValid(s) && transition.digest == s.digest && transition.turn.predecessor == predecessor &&
        transition.turn.requested == Vector(itemId) && transition.turn.supplied == Vector(item) &&
        item.reference == assessmentRangeLocator(resource, r) && item.availability == ContextAvailability.Supplied &&
        e.reference.componentInstance == s.binding.component && e.reference.owner == s.binding.owner &&
        e.reference.sessionId == s.binding.session && e.reference.identity == s.binding.checksReceipt &&
        s.binding.allowedChecks.contains(e.check) &&
        e.candidateHead == s.binding.candidate.head && e.candidateTree == s.binding.candidate.tree && e.step == s.binding.step &&
        r.check == e.check && WorkflowRetainedSnapshot.resource(e.reference) == resource
    } yield ContextResult(if (s.manifest.exists(i => i.required && i.availability == ContextAvailability.Unavailable))
      ContextDecision.Refused else if (s.manifest.exists(i => i.required && i.availability != ContextAvailability.Supplied))
      ContextDecision.Requesting else ContextDecision.Ready, Some(s), "", s.manifest.filter(i =>
      i.required && i.availability != ContextAvailability.Supplied).map(_.id).sorted)
    if (replay.nonEmpty) return Consequence.success(replay.get)
    val matched = for {
      s <- Option(state)
      e <- Option(expected)
      r <- Option(range)
      item <- s.manifest.find(_.id == itemId)
      if contextStateValid(s) && predecessor == s.digest && item.availability == ContextAvailability.Available &&
        item.reference == assessmentRangeLocator(resource, r) && r.check == e.check &&
        e.reference.componentInstance == s.binding.component && e.reference.owner == s.binding.owner &&
        e.reference.sessionId == s.binding.session && e.reference.identity == s.binding.checksReceipt &&
        s.binding.allowedChecks.contains(e.check) &&
        e.candidateHead == s.binding.candidate.head && e.candidateTree == s.binding.candidate.tree && e.step == s.binding.step &&
        r.length > 0 && r.length.toLong <= s.limits.inputBytes && r.length.toLong <= s.limits.totalBytes - s.usage.fetchedBytes &&
        // JSON escaping can use six bytes per input byte; reserve this before I/O.
        BigInt(contextInputBytes(s.instructions, s.encoded)) + BigInt(r.length) * 6 + 256 <= s.limits.inputBytes &&
        (BigInt(contextInputBytes(s.instructions, s.encoded)) + BigInt(r.length) * 6 + 258) / 3 <= s.limits.inputTokens &&
        BigInt(s.usage.preparedBytes) + BigInt(contextInputBytes(s.instructions, s.encoded)) +
          BigInt(r.length) * 6 + 256 + s.usage.reservedOutputBytes <= s.limits.totalBytes &&
        (BigInt(s.usage.estimatedInputTokens) + (BigInt(contextInputBytes(s.instructions, s.encoded)) +
          BigInt(r.length) * 6 + 258) / 3).max(BigInt(s.usage.reservedInputTokens)) +
          s.usage.reservedOutputTokens <= s.limits.totalTokens &&
        s.transitions.size < s.limits.turns && s.usage.sentBytes.isDefined && s.usage.returnedBytes.isDefined &&
        s.usage.inputTokens.isDefined && s.usage.outputTokens.isDefined && s.usage.costMicros.isDefined
    } yield (s, e, r, item)
    matched match {
      case None => Consequence.stateConflict("Assessment range is stale, unauthorized or exceeds its retained budget")
      case Some((s, e, r, item)) => for {
        value <- WorkflowRetainedSnapshot.readAssessmentRangeC(resource, e, r,
          math.min(Int.MaxValue.toLong, s.limits.inputBytes).toInt, core)
        bytes <- value.hcursor.get[String]("contentBase64").toOption.flatMap(encoded =>
          scala.util.Try(java.util.Base64.getDecoder.decode(encoded)).toOption).map(Consequence.success)
          .getOrElse(Consequence.stateConflict("Assessment range bytes are unavailable"))
        _ <- if (bytes.length == r.length && value.hcursor.get[Int]("returnedBytes").toOption.contains(bytes.length))
          Consequence.unit else Consequence.stateConflict("Assessment range is incomplete")
        content <- scala.util.Try(java.nio.charset.StandardCharsets.UTF_8.newDecoder()
          .onMalformedInput(java.nio.charset.CodingErrorAction.REPORT)
          .onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPORT)
          .decode(java.nio.ByteBuffer.wrap(bytes)).toString).toOption.map(Consequence.success)
          .getOrElse(Consequence.stateConflict("Assessment range is not complete UTF-8"))
        _ <- if (diffDigest(content) == item.contentDigest) Consequence.unit
          else Consequence.stateConflict("Assessment range digest differs from manifest")
        supplied = item.copy(availability = ContextAvailability.Supplied, content = Some(content))
        turn = ContextTurn(turnId, predecessor, Vector(itemId), Vector(supplied), bytes.length.toLong,
          Some(0), Some(0), Some(0), Some(0), Some(0), 0, 0, 0)
      } yield advanceContext(s, s.binding, turn, s.limits)
    }
  }

  /** The evidence of one issued review. It is collected at most once, and only the packages that this value
    * built can be extended with more evidence. */
  private[admission] final class SelectedReview(actual: V.GoalPhaseAdvanceResult, workResource: String,
    reviewIssueScope: Option[Set[String]], followup: Boolean,
    collectC: () => Consequence[Either[String, GoalPhaseBoundedContext.FirstRequest]],
    material: Option[Json] = None, requireSinglePackage: Boolean = false) {
    private var _collected = Option.empty[Either[String, GoalPhaseBoundedContext.FirstRequest]]
    private var _issued = Map.empty[String, ReviewEvidenceSelection.Prepared]
    private def _request_c: Consequence[Either[String, GoalPhaseBoundedContext.FirstRequest]] =
      _collected.map(Consequence.success).getOrElse(collectC().recoverWith(_ => Consequence.success(Left("candidate-sources-unavailable")))
        .map { value => _collected = Some(value); value })

    /** `complete` asks for a package that decides every condition without a follow-up. */
    def packageC(limit: Int, complete: Boolean): Consequence[Option[String]] = if (!complete && !followup) Consequence.success(None)
      else _request_c.flatMap {
      case Left(_) => Consequence.success(None)
      case Right(request) => _issued_review_c(actual).map { (work, context) =>
        val budget = if (limit <= localReviewPreparationTarget) GoalPhaseBoundedContext.Budget.local.copy(inputBytes = limit)
          else GoalPhaseBoundedContext.Budget.free(limit)
        for {
          base <- _selected_packet(work, context, workResource, reviewIssueScope).map(_with_review_material(_, material))
          (instructions, _) <- nativeReviewPrompt(base.noSpaces, limit, ceiling = packageCeiling).toOption
          prepared <- prepareSelectedEvidence(request, instructions, budget, complete)
          evidence <- io.circe.parser.parse(prepared.first.text).toOption
          text = base.mapObject(_.add("evidence", evidence)).noSpaces
          if nativeReviewPrompt(text, limit, ceiling = packageCeiling).isRight
        } yield {
          _issued += text -> prepared
          text
        }
      }
    }

    def prepared(packet: String): Option[ReviewEvidenceSelection.Prepared] = _issued.get(packet)

    /** Divides the review for a route that its one package does not fit. Nothing is sent here. */
    def splitC(limit: Int, tokens: Long): Consequence[Either[String, SplitReview]] =
      if (requireSinglePackage) Consequence.success(Left("selected-review-material-requires-one-package"))
      else _request_c.flatMap {
      case Left(reason) => Consequence.success(Left(reason))
      case Right(request) => _issued_review_c(actual).map { (work, context) =>
        val budget = if (limit <= localReviewPreparationTarget) GoalPhaseBoundedContext.Budget.local.copy(inputBytes = limit)
          else GoalPhaseBoundedContext.Budget.free(limit)
        for {
          base <- _selected_packet(work, context, workResource, reviewIssueScope).toRight("complete-review-package-unavailable")
          // The widest numbers stand for the group, so no real group is longer than its estimate.
          instructions <- nativeReviewPrompt(_split_packet(base, "group", 99, 99).noSpaces, limit, ceiling = packageCeiling)
            .map(_._1).left.map(_ => "the-shared-part-leaves-no-room")
          split <- WorkflowEvidenceSplit.split(request, instructions, budget, tokens).left.map(_.reason)
        } yield new SplitReview(split, base, request, budget, limit, material)
      }
    }

    /** The decision on the package that is used. A complete package that fits asks for no evidence. */
    def decision(packet: Option[String]): Option[Json] = packet.flatMap(prepared).map(value =>
      GoalPhaseBoundedContext.decision(value.first, "review")).orElse(_collected.map {
        case Left(reason) => GoalPhaseBoundedContext.noDecision("review", reason)
        case Right(_) => GoalPhaseBoundedContext.noDecision("review", "selected-evidence-insufficient-or-oversized")
      })
  }

  /** The complete package of the same issued review without its files. The digest binds the diff that the
    * evidence was selected from. */
  private def _selected_packet(work: Json, context: Json, workresource: String,
    reviewissuescope: Option[Set[String]]): Option[Json] = for {
    packet <- _native_packet(work, context, workresource, Vector.empty, reviewissuescope)
    if _package_inputs_match(packet, work, context, workresource, reviewissuescope)
    review = field(packet, "review")
    diff <- field(review, "diff").asString
  } yield packet.mapObject(_.remove("files").add("schema", Json.fromString(_selected_package_schema))
    .add("review", Json.obj("diffSha256" -> Json.fromString(diffDigest(diff)), "changedPaths" -> field(review, "changedPaths"),
      "checks" -> field(review, "checks")))
    .add("contract", GoalPhaseBoundedContext.stepContract(field(packet, "contract"))).add("evidence", Json.Null))

  private[admission] def diffDigest(diff: String): String = java.security.MessageDigest.getInstance("SHA-256")
    .digest(diff.getBytes(UTF_8)).map(b => f"${b & 0xff}%02x").mkString

  /** The package was made from exactly this diff. */
  private[admission] def packageDiffMatches(packet: Json, diff: String): Boolean = {
    val review = field(packet, "review")
    if (selectedPackage(packet)) field(review, "diffSha256").asString.contains(diffDigest(diff))
    else field(review, "diff").asString.contains(diff)
  }

  def measuredNativePackageC(actual: V.GoalPhaseAdvanceResult, workResource: String, limit: Int,
    requiredPaths: Vector[String], reviewIssueScope: Option[Set[String]], reviewMaterial: Option[Json] = None,
    referencePreparation: Boolean = false)(
    materialC: Int => Consequence[GoalPhaseNativeReviewPackage.MaterialObservation]
  ): Consequence[NativePackagePreparation] = {
    import NativePackagePreparation.*
    _native_base_bytes_c(actual, workResource, limit, reviewIssueScope, reviewMaterial, referencePreparation).flatMap {
      case None => Consequence.success(Unavailable)
      case Some(base) if base > limit => Consequence.success(Oversized(base.toLong, limit))
      case Some(base) => materialC(limit - base + 2).flatMap { material =>
        material.files match {
          case Some(files) => nativePackageC(actual, workResource, files, limit, requiredPaths, reviewIssueScope,
            reviewMaterial, referencePreparation)
            .map(_.fold[NativePackagePreparation](Unavailable)(Ready.apply))
          case None => Consequence.success(material.minimumBytes.map(_ + base - 2).filter(_ > limit)
            .fold[NativePackagePreparation](Unavailable)(Oversized(_, limit)))
        }
      }
    }
  }

  /** Assemble the public packet shape from an issued native review and its exact tree material. */
  def nativePackageC(actual: V.GoalPhaseAdvanceResult, workResource: String,
    files: Vector[(String, String)], limit: Int, requiredPaths: Vector[String] = Vector.empty,
    reviewIssueScope: Option[Set[String]] = None, reviewMaterial: Option[Json] = None,
    referencePreparation: Boolean = false): Consequence[Option[String]] =
    if (!_native_reference_matches(actual, workResource) || limit <= 0 || (!referencePreparation && limit > packageCeiling))
      Consequence.success(None)
    else _issued_review_c(actual).map { (work, context) =>
      for {
        packet <- _native_packet(work, context, workResource, files, reviewIssueScope)
        review = field(work, "review")
        changed <- field(review, "changedPaths").as[Vector[String]].toOption if changed.nonEmpty
        diff <- field(review, "diff").asString
        paths = (changed ++ requiredPaths).distinct
        if paths.size == files.size && paths.zip(files).forall { case (path, (name, content)) =>
          val modified = changed.contains(path)
          (name == path && (content.nonEmpty || !modified) && !content.contains('\u0000')) ||
            (modified && name == GoalPhaseNativeReviewPackage.deletedName(path) && content.isEmpty)
        }
        markers = files.collect { case (name, content) if content == GoalPhaseNativeReviewPackage.addedContent => name }
        if GoalPhaseNativeReviewPackage.addedMarkersMatch(changed, diff, markers)
        if _package_matches(packet, work, context, workResource, reviewIssueScope)
        encoded = _with_review_material(packet, reviewMaterial).noSpaces
        if encoded.getBytes(UTF_8).length <= limit
      } yield encoded
    }

  private def _native_reference_matches(actual: V.GoalPhaseAdvanceResult, workresource: String): Boolean =
    actual.kind == "Request" && actual.issuedWorkContext.exists { context =>
      WorkflowRetainedWork.decodeResourceC(workresource).toOption.exists { reference =>
        reference.owner == "GoalPhaseWorkflow" && context.handle.getString("workflowIdentity").contains(reference.owner) &&
          context.handle.getString("workflowRevision").contains(reference.workflowRevision) &&
          reference.sessionId == actual.sessionId && actual.submitSessionId.contains(reference.sessionId) &&
          reference.sessionId == context.runId && context.handle.getString("instanceIdentity").contains(reference.sessionId) &&
          reference.identity == context.continuationId && reference.revision == context.expectedRevision &&
          actual.submitOperation.contains(reference.completionOperation) &&
          context.completionOperation.getString("operation").contains(reference.completionOperation) &&
          context.inputType.contains(reference.materialType)
      }
    }

  private def _native_packet(work: Json, context: Json, workresource: String,
    files: Vector[(String, String)], reviewissuescope: Option[Set[String]]): Option[Json] = {
    val review = field(work, "review")
    val diff = field(review, "diff")
    for {
      _ <- diff.asString.filter(_.nonEmpty)
      checks <- checkFacts(field(review, "checks"))
      precision <- _review_contract(work, context, reviewissuescope)
      coverage <- nativeCoverage(work, workresource)
    } yield Json.obj(
      "schema" -> Json.fromString(_compact_package_schema), "workResource" -> Json.fromString(workresource),
      "continuationId" -> field(context, "continuationId"), "resultType" -> field(context, "resultType"),
      "kind" -> field(work, "kind"), "purpose" -> field(work, "purpose"),
      "candidate" -> field(work, "candidate"), "checksReceipt" -> field(work, "checksReceipt"),
      "review" -> Json.obj("diff" -> diff, "changedPaths" -> field(review, "changedPaths"), "checks" -> checks),
      "contract" -> compactReviewContract(precision), "coverage" -> coverage, "reviewContext" -> reviewContext(review),
      "files" -> Json.fromValues(files.map { (name, content) =>
        Json.obj("name" -> Json.fromString(name), "content" -> Json.fromString(content))
      }),
      "completenessSource" -> Json.fromString(if (files.exists((_, content) => GoalPhaseNativeReviewPackage.selectedRanges(content).nonEmpty))
        "Complete issued diff, acceptance and checks; candidate-tree source selections have explicit unresolved gaps"
      else "Complete issued review diff, acceptance and checks with typed candidate-tree source"))
  }

  def operations(port: GoalPhaseNativeWorkContinuation.Port): Vector[spec.OperationDefinition] =
    Vector(new Operation(port))
  def strategicObservationOperations(port: GoalPhaseNativeWorkContinuation.Port): Vector[spec.OperationDefinition] =
    Vector(new StrategicObservationOperation(port), new StrategicClaimOperation(port), new WeeklyUsageOperation(port))
  private final class WeeklyUsageOperation(port: GoalPhaseNativeWorkContinuation.Port) extends spec.OperationDefinition {
    val specification = NativeWorkflowDescriptionMetadata.operation(
      SmWorkflowComponent.GoalPhaseServiceService.RecordGoalPhaseWeeklyUsageOperation)
    def createOperationRequest(request: Request): Consequence[OperationRequest] =
      if (request == null || !request.service.contains("GoalPhaseService") || request.operation != "recordGoalPhaseWeeklyUsage")
        Consequence.stateConflict("Weekly usage requires its exact owning operation")
      else NativeWorkflowOperationInput.valueC[V.GoalPhaseWeeklyUsageInput](request, "input").flatMap { input =>
        if (input != null && input.source != null && Vector(input.sessionId, input.sourceRevision, input.callerIdentity,
          input.candidateHead, input.candidateTree, input.observedAt).forall(exact) && input.rawExchange != null &&
          input.rawExchange.nonEmpty && input.rawExchange.length <= 512 * 1024)
          Consequence.success(WeeklyUsageAction(request, input, port))
        else Consequence.stateConflict("Weekly usage input is incomplete")
      }
  }
  private final case class WeeklyUsageAction(request: Request, input: V.GoalPhaseWeeklyUsageInput,
    port: GoalPhaseNativeWorkContinuation.Port) extends CommandAction {
    override def commandExecutionMode = CommandExecutionMode.Sync
    def createCall(c: ActionCall.Core): ActionCall = new ProcedureActionCall {
      val core = c
      def execute(): Consequence[OperationResponse] = for {
        context <- NativeWorkflowSessionInput.contextC(core.executionContext, Some(input.sessionId))
        result <- port.recordWeeklyUsageC(input, core.copy(executionContext = context))
      } yield NativeWorkflowOperationOutput.response(result)
    }
  }
  private final class StrategicClaimOperation(port: GoalPhaseNativeWorkContinuation.Port) extends spec.OperationDefinition {
    val specification = NativeWorkflowDescriptionMetadata.operation(
      SmWorkflowComponent.GoalPhaseServiceService.ClaimGoalPhaseStrategicAttemptOperation)
    def createOperationRequest(request: Request): Consequence[OperationRequest] =
      if (request == null || !request.service.contains("GoalPhaseService") || request.operation != "claimGoalPhaseStrategicAttempt")
        Consequence.stateConflict("Strategic claim requires its exact owning operation")
      else NativeWorkflowOperationInput.valueC[V.GoalPhaseStrategicClaimInput](request, "input").flatMap { input =>
        if (input != null && Vector(input.sessionId, input.strategyReference, input.sourceRevision,
          input.pendingRevision, input.attemptIdentity, input.callerIdentity).forall(exact))
          Consequence.success(StrategicClaimAction(request, input, port))
        else Consequence.stateConflict("Strategic claim input is incomplete")
      }
  }
  private final case class StrategicClaimAction(request: Request, input: V.GoalPhaseStrategicClaimInput,
    port: GoalPhaseNativeWorkContinuation.Port) extends CommandAction {
    override def commandExecutionMode = CommandExecutionMode.Sync
    def createCall(c: ActionCall.Core): ActionCall = new ProcedureActionCall {
      val core = c
      def execute(): Consequence[OperationResponse] = for {
        context <- NativeWorkflowSessionInput.contextC(core.executionContext, Some(input.sessionId))
        result <- port.claimStrategicAttemptC(input, core.copy(executionContext = context))
      } yield NativeWorkflowOperationOutput.response(result)
    }
  }
  private final class StrategicObservationOperation(port: GoalPhaseNativeWorkContinuation.Port) extends spec.OperationDefinition {
    val specification = NativeWorkflowDescriptionMetadata.operation(
      SmWorkflowComponent.GoalPhaseServiceService.ReportGoalPhaseStrategicObservationOperation)
    def createOperationRequest(request: Request): Consequence[OperationRequest] =
      if (request == null || !request.service.contains("GoalPhaseService") || request.operation != "reportGoalPhaseStrategicObservation")
        Consequence.stateConflict("Strategic observation requires its exact owning operation")
      else NativeWorkflowOperationInput.valueC[V.GoalPhaseStrategicObservationInput](request, "input").flatMap { input =>
        if (input != null && Vector(input.sessionId, input.strategyReference, input.sourceRevision,
          input.pendingRevision, input.attemptIdentity, input.observation).forall(exact))
          Consequence.success(StrategicObservationAction(request, input, port))
        else Consequence.stateConflict("Strategic observation input is incomplete")
      }
  }
  private final case class StrategicObservationAction(request: Request, input: V.GoalPhaseStrategicObservationInput,
    port: GoalPhaseNativeWorkContinuation.Port) extends CommandAction {
    override def commandExecutionMode = CommandExecutionMode.Sync
    def createCall(c: ActionCall.Core): ActionCall = new ProcedureActionCall {
      val core = c
      def execute(): Consequence[OperationResponse] = for {
        context <- NativeWorkflowSessionInput.contextC(core.executionContext, Some(input.sessionId))
        result <- port.reportStrategicObservationC(input, core.copy(executionContext = context))
      } yield NativeWorkflowOperationOutput.response(result)
    }
  }
  private final class Operation(port: GoalPhaseNativeWorkContinuation.Port) extends spec.OperationDefinition {
    val specification = NativeWorkflowDescriptionMetadata.operation(SmWorkflowComponent.GoalPhaseServiceService.RunGoalPhaseApiReviewOperation)
    def createOperationRequest(request: Request): Consequence[OperationRequest] =
      if (java.util.Objects.isNull(request) || !request.service.contains("GoalPhaseService") || !"runGoalPhaseApiReview".equals(request.operation))
        Consequence.stateConflict("API review requires its exact owning operation")
      else NativeWorkflowOperationInput.valueC[V.GoalPhaseApiReviewInput](request, "input").flatMap { input =>
        if (Option(input).isDefined && Vector(input.sessionId, input.workResource, input.attemptIdentity).forall(exact) && exact(input.packageResource))
          Consequence.success(Action(request, input, port))
        else Consequence.stateConflict("API review input is incomplete")
      }
  }
  private final case class Action(request: Request, input: V.GoalPhaseApiReviewInput,
    port: GoalPhaseNativeWorkContinuation.Port) extends CommandAction {
    override def commandExecutionMode = CommandExecutionMode.Sync
    def createCall(c: ActionCall.Core): ActionCall = {
      new ProcedureActionCall {
      val core = c
      def execute(): Consequence[OperationResponse] = {
        for {
          context <- NativeWorkflowSessionInput.contextC(core.executionContext, Some(input.sessionId))
          selected = core.copy(executionContext = context)
          actual <- port.apiReviewWorkC(input, selected)
          continuation <- actual.issuedWorkContext.map(_.continuationId).map(Consequence.success)
            .getOrElse(Consequence.stateConflict("review continuation absent"))
          limit <- packageLimitC(selected)
          issuedclass = actual.work.flatMap(_.operatingProfile).flatMap(_.toJsonStringC.toOption)
            .flatMap(io.circe.parser.decode[GoalPhaseOperatingProfiles.Capture](_).toOption)
            .flatMap(_.dispatchDecision).flatMap(_.executionClass)
          reference <- NativeWorkflowResourceInput.referenceC(input.packageResource).flatMap { ref =>
            if ("file".equals(ref.scheme)) Consequence.success(ref)
            else Consequence.stateConflict("API review package requires a local file URI")
          }
          result <- acquireAndReviewC(selected.executionContext, reference, limit, actual, input, continuation,
            text => runTypedReviewC(selected, input, continuation, text, limit, issuedclass))
        } yield NativeWorkflowOperationOutput.response(result)
      }
      }
    }
  }
  /** The supplied package has already been matched to the issued independent
    * review. The public operation has no authority to select a legacy runner. */
  private[admission] def runTypedReviewC(core: ActionCall.Core, input: V.GoalPhaseApiReviewInput,
    continuation: String, packageJson: String, limit: Int,
    issuedClass: Option[String] = None): Consequence[V.GoalPhaseApiReviewResult] = {
    def _result_(status: String, reason: String) = V.GoalPhaseApiReviewResult(status, input.attemptIdentity,
      continuation, None, None, None, None, reason, None)
    val packetjson = io.circe.parser.parse(packageJson).toOption
    val scope = for {
      packet <- packetjson
      kindtext <- packet.hcursor.get[String]("kind").toOption
      kind <- WorkflowAiThinkingPolicy.WorkKind.fromWire(kindtext).toOption
      purpose <- packet.hcursor.get[String]("purpose").toOption
      tree <- packet.hcursor.downField("candidate").get[String]("tree").toOption
      contract <- packet.hcursor.downField("contract").focus
      checks <- packet.hcursor.get[String]("checksReceipt").toOption
    } yield WorkflowAiDispatch.Scope(input.attemptIdentity, kind, purpose, Some(tree),
      Vector(contract.noSpaces), Vector(checks), "GoalPhaseWorkResult")
    val runnerselection = WorkflowAiDispatch.selectTypedRunner(core)
    def _work_(scope: WorkflowAiDispatch.Scope, schema: Record): WorkflowAiDispatch.GenericWork = {
      val phase = runnerselection.exists(_._2)
      val supported = runnerselection.exists { case (runner, phase) =>
        phase && WorkflowAiDispatch.selectedSupportsReviewRouting(core, runner)
      }
      val routing = WorkflowAiThinkingPolicy.nativeReviewRouting(scope.kind, issuedClass)
      WorkflowAiDispatch.GenericWork(scope, continuation, schema, None,
        routing.executionClass.wire, WorkflowAiDispatch.noLatencyLimitMillis, 0L, 65536, limit,
        phaseRoutingCapability = Option.when(phase)(WorkflowAiDispatch.phaseRoutingCapability),
        workKind = Option.when(phase)(WorkflowAiThinkingPolicy.WorkKind.IndependentReview))
        .withReviewRouting(routing, supported)
    }
    // Resolve the standard or configured thinking model before finalizing the packet.
    scope match {
      case Some(value) =>
        WorkflowAiThinkingPolicy._select_c(core, _work_(value, includedReviewSchema)) match {
          case Consequence.Failure(conclusion) => return Consequence.Failure(conclusion)
          case Consequence.Success(_) => ()
        }
      case None => ()
    }
    scope.flatMap(value => WorkflowAiDispatch.finalizeNativeReview(value, packageJson, limit).toOption) match {
      case None => Consequence.success(_result_("DECLINED", "Review package cannot be encoded for its issued scope"))
      case Some(encoded) => runnerselection match {
        case Left(reason) => Consequence.success(_result_("UNAVAILABLE", reason.wire))
        case Right((runner, _)) =>
          val packet = encoded.packet.noSpaces
          val (prompt, requireacceptance) = nativeReviewPrompt(packet, limit) match {
            case Left(bytes) => return Consequence.success(_result_("BLOCKED",
              s"Serialized review prompt of $bytes UTF-8 bytes exceeds the ${math.min(limit, maximum)}-byte limit before dispatch"))
            case Right(value) => value
          }
          val work = _work_(encoded.scope, packageReviewSchema(packet))
          given ExecutionContext = core.executionContext
          def _provider_result_(record: Record, model: Option[String], facts: Map[String, String], receipt: Map[String, String]) =
            providerResult(input.attemptIdentity, continuation, record, model, facts, receipt,
              requireAcceptance = requireacceptance, includedOnly = true)
          val judge: WorkflowAiDispatch.Judge = record => _provider_result_(record, None, Map.empty, Map.empty).status match {
            case "COMPLETED" => WorkflowAiDispatch.Judgement.Accepted
            case status => WorkflowAiDispatch.Judgement.Rejected(status.toLowerCase(java.util.Locale.ROOT).replace('_', '-'))
          }
          WorkflowAiDispatch.dispatchRetainedC(runner, work, () => Consequence.success(prompt), core, Some(judge)) match {
            case Consequence.Failure(conclusion) => Consequence.success(failureResult(input.attemptIdentity, continuation, conclusion))
            case Consequence.Success(value) =>
              val facts = value.metadata - "ai.provider.http.body"
              val receipt = Map("ai.task.disposition" -> value.disposition.wire) ++
                value.apiDisposition.map(item => "ai.task.api_disposition" -> item.wire) ++
                value.reason.map(_.wire).filter(_safe_provider_fact).map("ai.task.reason" -> _)
              value.disposition match {
              case WorkflowAiDispatch.Disposition.ApiCompleted =>
                Consequence.success(_provider_result_(value.record, value.model.map(_.wire), facts, receipt))
              case other =>
                val status = (other, value.apiDisposition) match {
                  case (WorkflowAiDispatch.Disposition.ApiUncertain, _) | (_, Some(WorkflowAiDispatch.ApiDisposition.Uncertain)) => "UNCERTAIN"
                  case (WorkflowAiDispatch.Disposition.ApiFailed | WorkflowAiDispatch.Disposition.NoUsableAnswer |
                      WorkflowAiDispatch.Disposition.EvaluationFailed | WorkflowAiDispatch.Disposition.RoutePreparationFailed, _) |
                    (_, Some(WorkflowAiDispatch.ApiDisposition.Failed)) => "FAILED"
                  case (WorkflowAiDispatch.Disposition.Unavailable, _) => "UNAVAILABLE"
                  case _ => "DECLINED"
                }
                Consequence.success(V.GoalPhaseApiReviewResult(status, input.attemptIdentity, continuation, None,
                  value.model.map(_.wire).filter(_safe_provider_fact), facts.get("ai.execution.provider").filter(_safe_provider_fact),
                  _provider_metadata(facts, receipt, value.model.map(_.wire)), value.reason.map(_.wire).filter(_safe_provider_fact).getOrElse(other.wire), None))
            }
          }
      }
    }
  }
  private[admission] def acquireAndReviewC(context: ExecutionContext, reference: ResourceReference, limit: Int,
    actual: V.GoalPhaseAdvanceResult, input: V.GoalPhaseApiReviewInput, continuation: String,
    run: String => Consequence[V.GoalPhaseApiReviewResult]): Consequence[V.GoalPhaseApiReviewResult] = {
    def declined = Consequence.success(V.GoalPhaseApiReviewResult("DECLINED", input.attemptIdentity,
      continuation, None, None, None, None, "Incomplete, oversized or crossed supplied package", None))
    context.readResourceText(reference, ResourceReadLimits(limit), Some(UTF_8)) match {
      case Consequence.Failure(conclusion) if java.util.Objects.equals(conclusion.observation.taxonomy, Taxonomy.resourceInvalid) &&
          conclusion.observation.getMessage.contains("resource exceeds the runtime byte limit") => declined
      case Consequence.Failure(conclusion) => Consequence.Failure(conclusion)
      case Consequence.Success(text) => packageC(text, actual, input.workResource, limit).flatMap { eligible =>
        if (eligible) run(text) else declined
      }
    }
  }
  // Only the runner's typed budget refusals are attributable policy blocks.
  private[admission] def blockedReason(conclusion: Conclusion): Option[String] =
    _illegal_operation(conclusion).filter(Set("ai.input-budget", "ai.cost-budget"))

  private def _illegal_operation(conclusion: Conclusion): Option[String] = {
    val observation = conclusion.observation
    val operations = observation.cause.descriptor.facets.collect {
      case Descriptor.Facet.Operation(name) => name
    }
    if (java.util.Objects.equals(observation.taxonomy, Taxonomy(Taxonomy.Category.Operation, Taxonomy.Symptom.Illegal)) && java.util.Objects.equals(operations.size, 1))
      operations.headOption
    else None
  }


  // The producer supplies redacted body text; retain only the explicit transport contract.
  private def providerHttp(values: Map[String, String]): Option[Json] = {
    val prefix = "ai.provider.http."
    def lookup(key: String): Option[String] = values.get(key).flatMap(Option(_))
    val status = lookup(prefix + "status").filter(s => s.matches("[1-5][0-9][0-9]"))
      .map(s => "status" -> Json.fromInt(s.toInt))
    val requestId = lookup(prefix + "request-id").filter(s => s.matches("req_[A-Za-z0-9_-]{1,128}"))
      .map(s => "requestId" -> Json.fromString(s))
    val body = lookup(prefix + "body").filter(s => s.getBytes(UTF_8).length <= 1024 * 1024)
      .map(s => "body" -> Json.fromString(s))
    val omitted = lookup(prefix + "body-omitted").filter(s => "size-limit".equals(s))
      .map(s => "bodyOmitted" -> Json.fromString(s))
    val fields = Vector(status, requestId, body, omitted).flatten
    Option.when(fields.nonEmpty)(Json.obj(fields*))
  }

  // Project only closed diagnostic values. The Conclusion's own status is not a
  // provider response, and arbitrary messages and exception facets can contain secrets.
  private val providerFailure = "AI provider request failed: category=(invalid_request|authentication_failed|model_unavailable|timeout|quota_exhausted|rate_limited|unavailable|provider_rejected) status=([1-5][0-9][0-9])".r
  private[admission] def observedFailureCause(conclusion: Conclusion): GoalPhaseRuntimeRepairControl.FailureCause = {
    import GoalPhaseRuntimeRepairControl.FailureCause
    val category = conclusion.observation.getMessage.flatMap {
      case providerFailure(value, _) => Some(value)
      case _ => None
    }
    if (blockedReason(conclusion).nonEmpty || category.exists(Set("quota_exhausted", "rate_limited", "provider_rejected")))
      FailureCause.QuotaOrRefusal
    else FailureCause.Unknown
  }

  /** Preserve effect uncertainty separately from cause: no cause permits replay. */
  private[admission] def classifiedFailureEvidence(conclusion: Conclusion, uncertain: Boolean): Json = {
    val cause = observedFailureCause(conclusion)
    val remedy = if (uncertain) GoalPhaseRuntimeRepairControl.Remedy.RetainRecovery
      else GoalPhaseRuntimeRepairControl.remedy(cause)
    boundedFailureEvidence(conclusion).getOrElse(Json.obj()).deepMerge(Json.obj(
      "failureCause" -> Json.fromString(cause.toString), "remedy" -> Json.fromString(remedy.toString)))
  }

  private val _reservation_basis_key = "ai.usage.reservation_basis"
  private val _reservation_bases = Set("verified-daily-reservation", "verified-promotional-credit-reservation")
  private val _allowance_refusal_key = "ai.usage.allowance_refusal"
  private val _allowance_refusals = Set("no-verified-candidate", "known-exhausted")
  private val _settlement_status_key = "ai.usage.settlement_status"
  private val _settlement_statuses = Set("settled", "pending")
  private val _bounded_token_counts = Vector("input_tokens", "output_tokens", "total_tokens", "cached_input_tokens", "reasoning_tokens")

  private def _safe_count(value: String): Boolean =
    Option(value).exists(text => text.matches("[0-9]{1,19}") && text.toLongOption.exists(_ >= 0))

  private def _safe_bounded_model(value: String): Boolean =
    _safe_provenance(value) && value.matches("(?:gpt-[A-Za-z0-9][A-Za-z0-9._-]*|o[0-9][A-Za-z0-9._-]*)")

  private[admission] def failureResult(attempt: String, continuation: String, conclusion: Conclusion): V.GoalPhaseApiReviewResult = {
    val observation = conclusion.observation
    val cause = observation.cause
    val kind = cause.kind.orElse(cause.getException.flatMap(Cause.availabilityKind))
    val provider = observation.getMessage.flatMap {
      case providerFailure(category, status) => Some(category -> status)
      case _ => None
    }
    // A provider category describes the reported cause, not whether an effect
    // started. The existing UNCERTAIN result and recovery path remain intact.
    val failureCause = observedFailureCause(conclusion)
    val facts = Vector(
      "taxonomyCategory" -> Json.fromString(observation.taxonomy.category.name),
      "taxonomySymptom" -> Json.fromString(observation.taxonomy.symptom.name),
      "failureCause" -> Json.fromString(failureCause.toString),
      "remedy" -> Json.fromString(GoalPhaseRuntimeRepairControl.Remedy.RetainRecovery.toString)) ++
      kind.toVector.map(k => "causeKind" -> Json.fromString(k.name)) ++
      provider.toVector.flatMap { case (category, status) => Vector(
        "providerCategory" -> Json.fromString(category), "providerStatus" -> Json.fromString(status)) } ++
      _allowance_facts(observation.properties, observation.properties.get("ai.execution.model")) ++
      providerHttp(observation.properties).toVector.map("providerHttp" -> _)
    val metadata = GoalPhaseNativeMetadata.record(Json.obj(facts*))
    val model = observation.properties.get("ai.execution.model").filter(_safe_provider_fact)
    val observedProvider = observation.properties.get("ai.execution.provider").filter(_safe_provider_fact)
    V.GoalPhaseApiReviewResult("UNCERTAIN", attempt, continuation, None, model, observedProvider, Some(metadata),
      "Provider call did not return a usable result", None)
  }

  private def _safe_provider_fact(text: String): Boolean =
    Option(text).exists(value => value.nonEmpty && value.length <= 256 && !value.exists(_.isControl))

  private val _exhaustions_key = "ai.usage.pre_dispatch_exhaustions"
  private val _allowance_keys = Vector("ai.usage.model_group", "ai.usage.allocation_provenance",
    "ai.usage.external_provenance", "ai.usage.external_tokens_bound", _reservation_basis_key)

  // Provenance is an operator-supplied identifier, not a free-form diagnostic or credential.
  private def _safe_provenance(value: String): Boolean =
    Option(value).exists(_.matches("[A-Za-z0-9][A-Za-z0-9._:/-]{0,255}") && !value.toLowerCase.contains("sk-"))

  private def _matches_daily_model_group(model: String, group: String): Boolean =
    group match {
      case "openai-daily-group-1" => "gpt-5.6-sol".equals(model) || "gpt-6-astra".equals(model)
      case "openai-daily-group-2" => "gpt-5.6-terra".equals(model)
      case _ => false
    }

  private def _allowance_facts(values: Map[String, String], selectedModel: Option[String]): Vector[(String, Json)] = {
    val groupAttributable = for {
      observed <- values.get("ai.execution.model") if values.get("ai.execution.provider").contains("openai")
      selected <- selectedModel if selected == observed
      group <- values.get("ai.usage.model_group") if _matches_daily_model_group(selected, group)
    } yield group
    val ordinary = _allowance_keys.flatMap { key =>
      values.get(key).filter { value =>
        key match {
          case "ai.usage.model_group" => groupAttributable.contains(value)
          case "ai.usage.allocation_provenance" | "ai.usage.external_provenance" => _safe_provenance(value)
          case "ai.usage.external_tokens_bound" => value.matches("[0-9]{1,19}") && value.toLongOption.exists(_ >= 0)
          case _ => _reservation_bases(value)
        }
      }.map(value => key -> Json.fromString(value))
    }
    val exhausted = values.get(_exhaustions_key).filter(_.length <= 16384).flatMap { raw =>
      io.circe.parser.parse(raw).toOption.flatMap(_.asArray).filter(items => items.nonEmpty && items.size <= 32)
        .flatMap { items =>
          val checked = items.map { item =>
            val cursor = item.hcursor
            for {
              _ <- item.asObject.filter(_.keys.toSet == Set("provider", "model", "modelGroup", "allocationProvenance", "externalUsageProvenance", "externalUsageTokens", "providerInvoked"))
              provider <- cursor.get[String]("provider").toOption if provider == "openai"
              model <- cursor.get[String]("model").toOption
              group <- cursor.get[String]("modelGroup").toOption
              if _matches_daily_model_group(model, group)
              allocation <- cursor.get[String]("allocationProvenance").toOption if _safe_provenance(allocation)
              external <- cursor.get[String]("externalUsageProvenance").toOption if _safe_provenance(external)
              tokens <- cursor.get[Long]("externalUsageTokens").toOption if tokens >= 0
              invoked <- cursor.get[Boolean]("providerInvoked").toOption if !invoked
            } yield Json.obj("provider" -> Json.fromString(provider), "model" -> Json.fromString(model),
              "modelGroup" -> Json.fromString(group), "allocationProvenance" -> Json.fromString(allocation),
              "externalUsageProvenance" -> Json.fromString(external), "externalUsageTokens" -> Json.fromLong(tokens),
              "providerInvoked" -> Json.False)
          }
          Option.when(checked.forall(_.nonEmpty))(Json.fromValues(checked.flatten))
        }
    }
    ordinary ++ exhausted.toVector.map(_exhaustions_key -> _)
  }

  private def _provider_metadata_json(values: Map[String, String], taskbinding: Map[String, String], selectedModel: Option[String]): Option[Json] = {
    val facts = values.filter { case (key, text) =>
      (key.startsWith("ai.usage.") && !_allowance_keys.contains(key) && key != _exhaustions_key || Set("ai.execution.provider", "ai.execution.model", "ai.execution.profile", "ai.execution.reasoning_effort",
        "openai.response_id", "openai.finish_reason", "gemma.response_id")(key)) && _safe_provider_fact(text) &&
        key != _allowance_refusal_key &&
        (key != "ai.usage.allowance_admission" || Set("verified-included", "authorized-paid")(text)) &&
        (key != _reservation_basis_key || _reservation_bases(text)) &&
        (key != _settlement_status_key || _settlement_statuses(text))
    }
    val projected = (facts ++ taskbinding).toVector.sortBy(_._1).map((k, v) => k -> Json.fromString(v)) ++
      _allowance_facts(values, selectedModel) ++ providerHttp(values).toVector.map("providerHttp" -> _)
    Option.when(projected.nonEmpty)(Json.obj(projected*))
  }

  private def _provider_metadata(values: Map[String, String], taskbinding: Map[String, String], selectedModel: Option[String]): Option[Record] =
    _provider_metadata_json(values, taskbinding, selectedModel).map(GoalPhaseNativeMetadata.record)

  /** Finite observation for native compiler attempt history, with no response body. */
  def boundedRecordEvidence(response: AiRecordResponse): Option[Json] =
    _bounded_observation(response.metadata, response.model)

  def boundedFailureEvidence(conclusion: Conclusion): Option[Json] = {
    val properties = conclusion.observation.properties
    val evidence = _bounded_observation(properties, properties.get("ai.execution.model"))
    val refusal = for {
      _ <- _illegal_operation(conclusion).filter(_ == "ai.task.declined")
      reason <- properties.get(_allowance_refusal_key).filter(_allowance_refusals)
    } yield evidence.getOrElse(Json.obj()).mapObject(_.add(_allowance_refusal_key, Json.fromString(reason)))
    refusal.orElse(evidence)
  }

  private[admission] def boundedUsageSummary(evidence: Json): Vector[String] = {
    val cursor = evidence.hcursor
    val identifiers = Vector[(String, String => Boolean)]("ai.execution.model" -> _safe_bounded_model,
      _reservation_basis_key -> (_reservation_bases(_)), _settlement_status_key -> (_settlement_statuses(_)))
    val counts = _bounded_token_counts.take(3).map(name => ("ai.usage." + name) -> ((_safe_count): String => Boolean))
    (identifiers ++ counts).flatMap { (key, valid) =>
      cursor.get[String](key).toOption.filter(valid).map(value => key + "=" + value)
    }
  }

  private def _bounded_observation(metadata: Map[String, String], selectedModel: Option[String]): Option[Json] = {
    val counts = _bounded_token_counts.map("ai.usage." + _)
    val usage = counts ++ counts.map(_ + "_source")
    val fields = Vector("ai.execution.provider", "ai.execution.model", "ai.usage.cost_microunits", "ai.usage.tokens", "ai.provider.http.status",
      "ai.provider.http.request-id", "openai.response_id", "gemma.response_id", "ai.usage.allowance_admission",
      _reservation_basis_key, _exhaustions_key, _settlement_status_key) ++ _allowance_keys ++ usage
    val values: Map[String, String] = fields.foldLeft(Map.empty[String, String]) { (selected, key) =>
      metadata.get(key).filter { value =>
        if (counts.contains(key) || key == "ai.usage.cost_microunits" || key == "ai.usage.tokens") _safe_count(value)
        else if (key == "ai.execution.model") _safe_provenance(value)
        else if (key == "openai.response_id")
          _safe_provenance(value) && value.matches("(?:resp_|chatcmpl-)[A-Za-z0-9_-]{1,128}")
        else if (key.endsWith("_source")) _safe_provenance(value)
        else _safe_provider_fact(value) || key == _exhaustions_key
      }.fold(selected)(value => selected.updated(key, value))
    }
    _provider_metadata_json(values, Map.empty, selectedModel)
  }

  private[admission] val publicRejectionReason = "review.result.public-rejection"
  private[admission] enum PublicRejection(val wire: String, val correction: String) {
    case InvalidRecord extends PublicRejection("invalid-public-record",
      "Return one JSON object matching the supplied review schema, with the required fields and their declared types.")
    case InvalidOutcome extends PublicRejection("invalid-public-outcome",
      "Use exactly one of accept, repair or decision-needed as the outcome.")
    case MissingAcceptance extends PublicRejection("missing-acceptance-report",
      "Return the required acceptance report and use exactly the condition IDs listed for this review.")
    case MissingEvidenceRequest extends PublicRejection("insufficient-context-without-request",
      "insufficient-context needs missingEvidence that names the evidence with the issued references. contextAssessment is no request. " +
        "Without a request that this package permits, return a verdict and write the open point in it.")
    case UnusableEvidenceRequest extends PublicRejection("unusable-evidence-request",
      "The missingEvidence request did not match this package. Copy candidate, continuation, criterion, checksReceipt and the reference " +
        "of the requested lines exactly from the package, or return a verdict.")
    case InvalidFindingSources extends PublicRejection("invalid-finding-sources",
      "repairFindingSources needs exactly one source for each finding, with a kind and only the fields that this kind permits.")
    case InvalidContextAssessment extends PublicRejection("invalid-context-assessment",
      "Omit contextAssessment, or return it with all its fields and exactly the issued candidate.")
    case UnexpectedMissingEvidence extends PublicRejection("unexpected-missing-evidence",
      "Omit missingEvidence from a verdict. Use it only with outcome insufficient-context and exact issued evidence references.")
  }

  private[admission] def providerResult(attempt: String, continuation: String, record: Record,
    model: Option[String], responseMetadata: Map[String, String], taskBinding: Map[String, String] = Map.empty,
    requireAcceptance: Boolean = false, includedOnly: Boolean = false): V.GoalPhaseApiReviewResult = {
    if (includedOnly && _insufficient_context(record)) return V.GoalPhaseApiReviewResult("CONTEXT_INCOMPLETE", attempt,
      continuation, None, model.filter(_safe_provider_fact), responseMetadata.get("ai.execution.provider").filter(_safe_provider_fact),
      _provider_metadata(responseMetadata, taskBinding, model), "Independent reviewer requires additional context", None)
    val converted = for {
      _ <- GoalPhasePurposeRepair.validatePublicResultC(record)
      _ <- GoalPhaseWorkClassification.validatePublicAssessmentC(record)
      _ <- IncrementalSbtDiagnosisRepair.validatePublicResultC(record)
      _ <- GoalPhaseDependencyValidation.validatePublicResultC(record)
      followup <- GoalPhaseReviewFollowup.fromResultC(record)
      advisory <- GoalPhaseNativeWork.AdvisorySelection.fromResultC(record)
      value <- summon[ValueReader[V.GoalPhaseWorkResult]].readC(record)
      _ <- if (advisory.isEmpty || (value.outcome == "repair" && value.findings.nonEmpty)) Consequence.unit
        else Consequence.stateConflict("Advisory selection requires a repair report")
      _ <- followup.fold(Consequence.unit)(_ => NativeWorkflowResultInput.goalReviewResultC(value, followup)
        .flatMap(internal => if (GoalPhaseReviewFollowup.resultValid(internal)) Consequence.unit
          else Consequence.stateConflict("Invalid typed review follow-up")))
    } yield (value, followup, advisory)
    val value = converted.toOption.map(_._1)
    val rejection = value match {
      case _ if includedOnly && record.getString("outcome").contains("insufficient-context") =>
        Some(if (record.fields.exists(_.key == "missingEvidence")) PublicRejection.UnusableEvidenceRequest
          else PublicRejection.MissingEvidenceRequest)
      case None if GoalPhasePurposeRepair.validatePublicResultC(record).toOption.isEmpty => Some(PublicRejection.InvalidFindingSources)
      case None if GoalPhaseWorkClassification.validatePublicAssessmentC(record).toOption.isEmpty =>
        Some(PublicRejection.InvalidContextAssessment)
      case None => Some(PublicRejection.InvalidRecord)
      case Some(result) if !Set("accept", "repair", "decision-needed")(result.outcome) => Some(PublicRejection.InvalidOutcome)
      case Some(_) if record.fields.exists(_.key == "missingEvidence") => Some(PublicRejection.UnexpectedMissingEvidence)
      case Some(result) if requireAcceptance && result.acceptance.isEmpty => Some(PublicRejection.MissingAcceptance)
      case _ => None
    }
    val valid = rejection.isEmpty
    val metadata = _provider_metadata_json(responseMetadata, taskBinding, model)
    val diagnostics = rejection.fold(metadata)(reason => Some(metadata.getOrElse(Json.obj())
      .mapObject(_.add(publicRejectionReason, Json.fromString(reason.wire)))))
    V.GoalPhaseApiReviewResult(if (valid) "COMPLETED" else "FAILED", attempt, continuation,
      Option.when(valid)(value).flatten, model.filter(_safe_provider_fact), responseMetadata.get("ai.execution.provider").filter(_safe_provider_fact),
      diagnostics.map(GoalPhaseNativeMetadata.record),
      if (valid) "Submit separately for Admission" else "Provider returned an invalid typed review result or outcome",
      if (valid) converted.toOption.flatMap { case (_, followup, advisory) =>
        val fields = followup.map(f => "reviewFollowup" -> f.asJson).toVector ++
          advisory.map(a => "advisorySelection" -> a.asJson).toVector
        Option.when(fields.nonEmpty)(GoalPhaseNativeMetadata.record(Json.fromFields(fields)))
      } else Option.unless(includedOnly)(record))
  }

  private def _insufficient_context(record: Record): Boolean =
    record.toJsonStringC.flatMap(normalized).toOption.exists { value =>
      contextResultShape(value, Vector("outcome", "summary", "findings")) &&
        field(value, "outcome").asString.contains("insufficient-context") &&
        field(value, "summary").asString.exists(text => text.trim.nonEmpty && text.length <= 4096) &&
        field(value, "findings").asArray.exists(_.isEmpty)
    }

  /** An exact native work binding and one closed structured-output task. */
  final case class BoundedRecordTask(kind: String, attempt: String, continuation: String,
    inputReference: String, prompt: String, schema: Record, requestedModel: Option[String] = None,
    includedOnly: Boolean = false, executionClass: Option[String] = None, verifiedDaily: Boolean = false) {
    def binding: Map[String, String] = Map(
      "ai.task.contract" -> (if (includedOnly) _included_bounded_contract else _bounded_contract), "ai.task.id" -> attempt,
      "ai.task.continuation" -> continuation, "ai.task.input-reference" -> inputReference) ++
      (if (kind == "strategic-design" || verifiedDaily) Map("ai.task.allowance-mode" -> "verified-daily") else Map.empty[String, String])
    def requestBinding: Map[String, String] = binding + ("ai.task.kind" -> kind)
    def responseBinding: Map[String, String] = if (includedOnly) requestBinding else binding
  }

  private val _advisory_schema = Record.dataAuto("type" -> "object", "additionalProperties" -> false,
    "required" -> Vector("proposalJson"), "properties" -> Record.dataAuto("proposalJson" -> string))

  /** Constructs a complete, reserved advisory envelope from the frozen S04
    * state. No evidence retrieval or provider effect occurs here. */
  private[admission] def advisoryTask(context: WorkflowDevelopmentController.ContextResult,
    binding: GoalPhaseStrategicTaskDesign.AdvisoryBinding, attempt: String, continuation: String,
    inputReference: String, outputBytes: Long, outputTokens: Long, limit: Int): Option[BoundedRecordTask] = {
    import GoalPhaseStrategicTaskDesign.given
    import io.circe.syntax.*
    import WorkflowDevelopmentController.*
    val state = Option(context).filter(c => c.decision == ContextDecision.Ready && c.unresolved != null &&
      c.unresolved.isEmpty && c.state != null).flatMap(_.state)
    state.filter(s => contextStateValid(s) && s.manifest.forall(i => !i.required ||
      i.availability == ContextAvailability.Supplied) && binding != null && binding.candidate != null &&
      binding.opportunity != null && s.binding.candidate == Candidate(binding.candidate.head, binding.candidate.tree) &&
      s.binding.plan == binding.planRevision && s.binding.owner == binding.opportunity.owner &&
      s.binding.session == binding.opportunity.session && s.binding.sequence == binding.opportunity.sequence &&
      s.binding.trigger == binding.opportunity.trigger && s.binding.continuation == continuation &&
      Vector(attempt, continuation, inputReference).forall(exact) && outputBytes > 0 && outputTokens > 0 &&
      outputBytes <= s.limits.outputBytes && outputTokens <= s.limits.outputTokens && limit > 0 && limit <= maximum &&
      s.transitions.size < s.limits.turns && s.usage.sentBytes.nonEmpty && s.usage.returnedBytes.nonEmpty &&
      s.usage.inputTokens.nonEmpty && s.usage.outputTokens.nonEmpty && s.usage.costMicros.nonEmpty &&
      Vector(s.usage.fetchedBytes, s.usage.preparedBytes, s.usage.estimatedInputTokens, s.usage.reservedInputTokens,
        s.usage.reservedOutputBytes, s.usage.reservedOutputTokens, s.usage.reservedCostMicros,
        s.usage.sentBytes.get, s.usage.returnedBytes.get, s.usage.inputTokens.get, s.usage.outputTokens.get,
        s.usage.costMicros.get).forall(_ >= 0))
      .flatMap { s =>
        val bindingDigest = diffDigest(binding.asJson.noSpaces)
        val prompt = "Return an advisory proposal as proposalJson. Copy bindingDigest exactly; omit binding and originalEvidence. " +
          "The JSON object has bindingDigest, approachId, instructions, rationale, cause, priorComparison, findings, evidenceReferences, " +
          "checks, paths, dependencies, openQuestions, progress and presentation. progress has check, measure, " +
          "baseline, target, direction, noNewMandatoryRegressions and evidenceReference. Copy the owner baseline and " +
          "check, use measure open-review-findings, decrease the baseline by one, and retain all checks. presentation has " +
          "cause, choice, consequences, uncertainty and nextVerification in Japanese. Preserve all original evidence " +
          "and required checks; do not authorize edits, weaken checks, or repeat the prior approach.\n" +
          (if (binding.candidates.nonEmpty) "Select exactly one supplied candidate: copy its action exactly to instructions and its affectedPaths exactly to paths.\n" else "") +
          Json.obj("binding" -> binding.asJson, "bindingDigest" -> Json.fromString(bindingDigest), "contextDigest" -> Json.fromString(s.digest),
            "context" -> Json.fromString(s.encoded)).noSpaces
        _advisory_schema.toJsonStringC.toOption.flatMap { schema =>
          val bytes = prompt.getBytes(UTF_8).length.toLong + schema.getBytes(UTF_8).length.toLong
          val usedBytes = BigInt(s.usage.preparedBytes) + s.usage.reservedOutputBytes
          val usedTokens = BigInt(s.usage.estimatedInputTokens.max(s.usage.reservedInputTokens)) + s.usage.reservedOutputTokens
          Option.when(bytes <= s.limits.inputBytes && BigInt(bytes) + outputBytes <= limit &&
            s.usage.fetchedBytes <= s.limits.totalBytes && usedBytes + bytes + outputBytes <= s.limits.totalBytes && bytes <= s.limits.inputTokens &&
            usedTokens + bytes + outputTokens <= s.limits.totalTokens &&
            BigInt(s.usage.costMicros.get) + s.usage.reservedCostMicros <= s.limits.maxCostMicros)(
            BoundedRecordTask("strategic-advisory", attempt, continuation, inputReference, prompt,
              _advisory_schema, Some("gpt-6-astra"), verifiedDaily = true))
        }
      }
  }

  private[admission] def advisoryNoEarlierEffect(facts: Map[String, String]): Boolean =
    Option(facts).flatMap(_.get("ai.task.route_attempts")).flatMap(s => io.circe.parser.parse(s).toOption)
      .exists { value =>
        val cursor = value.hcursor
        val active = cursor.get[String]("active_attempt_id").toOption
        cursor.get[Vector[Json]]("attempts").toOption.exists { entries =>
          active.nonEmpty && entries.count(_.hcursor.get[String]("attempt_id").toOption == active) == 1 &&
            entries.filterNot(_.hcursor.get[String]("attempt_id").toOption == active).forall { item =>
              val c = item.hcursor
              c.get[String]("disposition").contains("declined") && c.get[String]("reason").toOption.exists(_.nonEmpty) &&
                c.downField("receipt").focus.isEmpty && c.downField("dispatch_selection").focus.isEmpty
            }
        }
      }

  private[admission] def advisoryUsageBound(facts: Map[String, String]): Boolean =
    Option(facts).flatMap(_.get("ai.task.route_attempts")).flatMap(s => io.circe.parser.parse(s).toOption)
      .exists { value =>
        val cursor = value.hcursor
        val active = cursor.get[String]("active_attempt_id").toOption
        cursor.get[Vector[Json]]("attempts").toOption.toVector.flatten
          .filter(_.hcursor.get[String]("attempt_id").toOption == active).exists { entry =>
            val receipt = entry.hcursor.downField("receipt")
            Vector("ai.usage.settlement_status", "ai.usage.total_tokens", "ai.usage.total_tokens_source",
              "ai.usage.cost_microunits").forall(key => receipt.get[Option[String]](key).toOption.flatten == facts.get(key))
          }
      }

  private[admission] def advisoryReceiptSettled(task: BoundedRecordTask,
    context: WorkflowDevelopmentController.ContextResult, binding: GoalPhaseStrategicTaskDesign.AdvisoryBinding,
    outputBytes: Long, outputTokens: Long, limit: Int, response: AiRecordResponse): Boolean = {
    val facts = Option(response).map(_.metadata).getOrElse(Map.empty[String, String])
    task != null && advisoryTask(context, binding, task.attempt, task.continuation,
      task.inputReference, outputBytes, outputTokens, limit).contains(task) &&
      response != null && strategicBindingValid(task, response) && advisoryNoEarlierEffect(facts) && advisoryUsageBound(facts) &&
      WorkflowAiDispatch.phaseReceiptValid(facts, task.attempt, task.continuation, response.model) &&
      facts.get("ai.usage.settlement_status").contains("settled") &&
      facts.get("ai.usage.total_tokens_source").contains("observed") &&
      facts.get("ai.usage.total_tokens").exists(_safe_count) &&
      facts.get("ai.usage.total_tokens").flatMap(_.toLongOption).exists(total => context.state.exists(s =>
        BigInt(total) <= BigInt(s.limits.inputTokens) + outputTokens)) &&
      facts.get("ai.usage.cost_microunits").forall(v => _safe_count(v) && v.toLongOption.contains(0L))
  }

  private[admission] def advisoryResponse(task: BoundedRecordTask,
    context: WorkflowDevelopmentController.ContextResult, binding: GoalPhaseStrategicTaskDesign.AdvisoryBinding,
    outputBytes: Long, outputTokens: Long, limit: Int,
    response: AiRecordResponse): Either[String, GoalPhaseStrategicTaskDesign.AdvisoryProposal] = {
    import GoalPhaseStrategicTaskDesign.given
    for {
      _ <- Either.cond(advisoryReceiptSettled(task, context, binding, outputBytes, outputTokens, limit, response),
        (), "advisory receipt, route or settlement uncertain")
      raw <- response.record.toJsonStringC.toOption.toRight("advisory result is not a record")
      _ <- Either.cond(raw.getBytes(UTF_8).length.toLong <= outputBytes, (), "advisory result exceeds output reservation")
      json <- io.circe.parser.parse(raw).left.map(_.message)
      payload <- json.hcursor.get[String]("proposalJson").left.map(_.message)
      proposalJson <- io.circe.parser.parse(payload).left.map(_.message)
      proposal <- {
        import io.circe.syntax.*
        val cursor = proposalJson.hcursor
        val compact = cursor.get[String]("bindingDigest").toOption
        val expanded = compact match {
          case Some(digest) if digest == diffDigest(binding.asJson.noSpaces) &&
              cursor.downField("binding").focus.isEmpty && cursor.downField("originalEvidence").focus.isEmpty =>
            proposalJson.mapObject(_.remove("bindingDigest").add("binding", binding.asJson)
              .add("originalEvidence", binding.originalEvidence.asJson))
          case Some(_) => Json.Null
          case None => proposalJson
        }
        expanded.as[GoalPhaseStrategicTaskDesign.AdvisoryProposal].left.map(_.message)
      }
      accepted <- GoalPhaseStrategicTaskDesign.validateAdvisory(binding, proposal)
    } yield accepted
  }

  private val _compiler_position = {
    val integer = Record.dataAuto("type" -> "integer", "minimum" -> 0)
    Record.dataAuto("type" -> "object", "additionalProperties" -> false, "required" -> Vector("line", "character"),
      "properties" -> Record.dataAuto("line" -> integer, "character" -> integer))
  }
  private val _compiler_schema = Record.dataAuto("type" -> "object", "additionalProperties" -> false,
    "required" -> Vector("candidate", "validationReference", "path", "range", "expectedSource", "replacement"),
    "properties" -> Record.dataAuto("candidate" -> string, "validationReference" -> string, "path" -> string,
      "range" -> Record.dataAuto("type" -> "object", "additionalProperties" -> false, "required" -> Vector("start", "end"),
        "properties" -> Record.dataAuto("start" -> _compiler_position, "end" -> _compiler_position)),
      "expectedSource" -> string, "replacement" -> string))
  private val _compiler_selected_schema = Record.dataAuto("type" -> "object", "additionalProperties" -> false,
    "required" -> Vector("replacement"), "properties" -> Record.dataAuto("replacement" -> string))

  /** Only material resolved from the native failure can supply this compiler input. */
  def compilerTask(material: DeterministicRepair.CompilerMaterial, attempt: String, continuation: String,
    validationResource: String, limit: Int,
    application: Option[GoalPhaseStepStrategy.Application] = None,
    repairToolEvidence: Option[GoalPhaseNativeWork.RepairToolEvidence] = None): Option[BoundedRecordTask] = {
    val position = material.diagnostic.range.start
    val packet = Json.obj("candidate" -> Json.fromString(material.candidate),
      "validationReference" -> Json.fromString(material.validationReference), "path" -> Json.fromString(material.path),
      "location" -> Json.obj("line" -> Json.fromInt(position.line), "character" -> Json.fromInt(position.character)),
      "diagnostic" -> Json.fromString(material.diagnostic.message), "source" -> Json.fromString(material.document.text))
    val (instructions, supplied, schema) = DeterministicRepair.compilerDiagnosticSelection(material) match {
      case Some((_, selected)) =>
        val instructions = "The compiler selected the exact text shown in selectedSource. " +
          "Return only the replacement text for that span in the replacement field. Preserve the rest of the source."
        (instructions, packet.mapObject(_.add("selectedSource", Json.fromString(selected))), _compiler_selected_schema)
      case None =>
        val instructions = "Echo the candidate, validationReference and path exactly. " +
          "Use zero-based lines and UTF-16 character offsets, with an exclusive range end. " +
          "Select the actual source text to replace and return that exact text, including any quotes, as expectedSource. " +
          "The nonempty replacement range must be localized to the diagnostic."
        (instructions, packet, _compiler_schema)
    }
    val captured = application.fold(supplied)(value => supplied.mapObject(_.add("strategyApplication", value.asJson)))
    val prompt = "Propose a single small Scala compiler correction using only the supplied diagnostic and source. " +
      "Do not use tools or external context. " + instructions + " " + CompileRepairRestore.braces +
      repairToolEvidence.fold("")(_ => GoalPhaseNativeWork.RepairToolEvidence.guidance) +
      GoalPhaseStepStrategy.safeguards + "\n" +
      GoalPhaseNativeWork.RepairToolEvidence.addTo(captured, repairToolEvidence).noSpaces
    Option.when(Vector(attempt, continuation, validationResource).forall(exact) && limit > 0 && limit <= maximum &&
      application.forall(value => GoalPhaseStepStrategy.applicationValid(value) && value.candidate.tree == material.candidate) &&
      prompt.getBytes(UTF_8).length <= limit)(
      BoundedRecordTask("compiler-repair", attempt, continuation, validationResource, prompt, schema))
  }

  private val _strategy_strings = Record.dataAuto("type" -> "array", "items" -> string)
  private val _strategy_applicability = Record.dataAuto("type" -> "object", "additionalProperties" -> false,
    "required" -> Vector("diagnostic", "semanticContext", "projectPolicy", "toolVersion", "evidence"),
    "properties" -> Record.dataAuto("diagnostic" -> string, "semanticContext" -> string, "projectPolicy" -> string,
      "toolVersion" -> string, "evidence" -> _strategy_strings))
  private val _strategy_schema = Record.dataAuto("type" -> "object", "additionalProperties" -> false,
    "required" -> Vector("identity", "version", "applicability", "reviewViewpoints", "executionInstructions",
      "repairStrategy", "decomposition", "requiredContext", "expectedOutputs", "validationConditions", "requiredCapabilities"),
    "properties" -> Record.dataAuto("identity" -> string, "version" -> string, "applicability" -> _strategy_applicability,
      "reviewViewpoints" -> _strategy_strings, "executionInstructions" -> _strategy_strings, "repairStrategy" -> string,
      "decomposition" -> _strategy_strings, "requiredContext" -> _strategy_strings, "expectedOutputs" -> _strategy_strings,
      "validationConditions" -> _strategy_strings, "requiredCapabilities" -> _strategy_strings))

  /** Construct a bounded Astra request only from the actual issued work and owner assessment.
    * The caller must retain its one-attempt intent before the send.
    */
  def strategicTask(request: GoalPhaseNativeWork.Request, assessment: GoalPhaseStrategicTaskDesign.IssuedAssessment,
      attempt: String, continuation: String, inputReference: String, limit: Int): Option[BoundedRecordTask] = {
    import GoalPhaseStrategicTaskDesign as S
    import io.circe.generic.auto.*
    import io.circe.syntax.*
    val selected = S.selectIssued(request, assessment).toOption.contains(
      S.IssuedResolution.Pending(S.Decision.Design("gpt-6-astra", "verified-free")))
    val steps = Option(request).toVector.flatMap(r => Option(r.selectedPlan).toVector.flatMap(p =>
      Option(p.steps).toVector.flatten.filter(step => step != null && r.stepIdentity != null && r.stepIdentity.contains(step.identity))))
    if (!selected || steps.size != 1 || !Vector(attempt, continuation, inputReference).forall(exact) ||
        limit <= 0 || limit > maximum) None
    else {
      val step = steps.head
      val packet = GoalPhaseNativeWork.RepairToolEvidence.addTo(Json.obj("context" -> assessment.context.asJson,
        "ownedPaths" -> step.ownedPaths.asJson, "mandatoryValidation" -> step.checks.asJson,
        "planIdentity" -> Json.fromString(request.selectedPlan.identity),
        "planRevision" -> Json.fromString(request.selectedPlan.revision), "stepIdentity" -> Json.fromString(step.identity)),
        request.repairToolEvidence)
      // The issued dispatch is shared with the caller-side route. Retained legacy
      // requests without a capture keep their original strategy encoding.
      val shared = request.operatingProfile.flatMap(_.dispatch).map { dispatch =>
        WorkflowAiThinkingPolicy.WorkKind.fromWire(request.kind).flatMap { kind =>
          val scope = WorkflowAiDispatch.Scope(continuation, kind, request.purpose,
            request.candidate.map(_.tree), step.checks, Vector(inputReference), "TaskSpecification")
          val unit = WorkflowAiDispatch.UnitOfWork(scope, dispatch, Vector.empty, Vector(packet.noSpaces))
          val route = WorkflowAiDispatch.Route("api", "gpt-6-astra", "unspecified")
          val decision = WorkflowAiDispatch.select(dispatch, Vector(WorkflowAiDispatch.Candidate(
            dispatch.role, route, available = true, admittedByPolicy = selected,
            reason = "Issued strategy selected verified-free Astra; provider admission remains required")))
          if (!decision.route.contains(route)) Left(decision.reason)
          else WorkflowAiDispatch.encode(unit, route, limit, _ => false).map(_.packet)
        }
      }
      val encoded = shared.fold(Option(packet))(_.toOption)
      encoded.flatMap { body =>
        val prompt = "Design one bounded task directive from the supplied current strategy context. " +
          "Do not use tools or external context. Preserve its scope, evidence and mandatory validation." +
          request.repairToolEvidence.fold("")(_ => " " + GoalPhaseNativeWork.RepairToolEvidence.guidance.trim) +
          "\n" + body.noSpaces
        Option.when(prompt.getBytes(UTF_8).length <= limit)(BoundedRecordTask("strategic-design", attempt, continuation,
          inputReference, prompt, _strategy_schema, Some("gpt-6-astra")))
      }
    }
  }

  private[admission] def strategicBindingValid(task: BoundedRecordTask, response: AiRecordResponse): Boolean = {
    val facts = response.metadata
    val legacy = task.binding.forall { case (key, value) => facts.get(key).contains(value) }
    val generic = facts.get("ai.task.contract").contains("textus-ai.generic-dispatch.v1") &&
      facts.get("ai.task.id").contains(task.attempt) && facts.get("ai.task.disposition").contains("api-completed") &&
      WorkflowAiDispatch.phaseReceiptValid(facts, task.attempt, task.continuation, response.model)
    response.model.contains("gpt-6-astra") && facts.get("ai.execution.provider").contains("openai") &&
      facts.get("ai.usage.reservation_basis").contains("verified-daily-reservation") && (legacy || generic)
  }

  /** Reconcile a completed, attributable response through the same issued selector.
    * The caller remains responsible for retaining the original intent and result.
    */
  def strategicResponse(request: GoalPhaseNativeWork.Request, assessment: GoalPhaseStrategicTaskDesign.IssuedAssessment,
      task: BoundedRecordTask, response: AiRecordResponse): Either[String, GoalPhaseStrategicTaskDesign.IssuedResolution] = {
    import GoalPhaseStrategicTaskDesign as S
    import S.given
    for {
      _ <- Either.cond(task != null && strategicTask(request, assessment, task.attempt, task.continuation,
        task.inputReference, maximum).contains(task), (), "Strategy attempt differs from the issued request")
      _ <- Either.cond(response != null && strategicBindingValid(task, response),
        (), "Strategy response lacks its exact model or daily reservation")
      raw <- response.record.toJsonStringC.toOption.toRight("Strategy response is not a record")
      json <- io.circe.parser.parse(raw).left.map(_.message)
      directive <- json.mapObject(_.add("provenance", Json.fromString(task.attempt))).as[S.Directive].left.map(_.message)
      evidence = S.DesignEvidence(assessment.context, directive, "gpt-6-astra", "verified-free", task.attempt)
      result <- S.selectIssued(request, assessment.copy(outcomes = assessment.outcomes.copy(astra = S.RouteOutcome.Received(evidence))))
      bound <- result match {
        case value: S.IssuedResolution.Bound => Right(value)
        case _ => Left("Strategy response is not applicable to the issued work")
      }
    } yield bound
  }

  enum BoundedRecordResult {
    case Completed(response: AiRecordResponse)
    case Blocked(reason: String)
    case Declined
    case Failed(conclusion: Conclusion)
    case Uncertain(conclusion: Conclusion)
    case Unbound(model: Option[String], provider: Option[String], metadata: Option[Record])
  }

  private val _retained_review_context =
    "Use applicable issued typed receipts, prior judgments, and retained issue summaries to reconstruct the review context before requesting evidence. " +
    "When the typed receipts already answer the review question, reach the verdict using them even if original material is unavailable. " +
    "Request missing original material only if it could materially change the review decision. "

  private[admission] def stepReviewPurpose(focused: Boolean): String =
    if (focused)
      "Perform a focused Step re-review of the current candidate. Examine each prior finding and its disposition against the current diff and candidate-bound checks; also assess regressions and interactions caused by the repair. Retain applicable prior judgments only where the supplied evidence supports them. Do not infer that a finding is resolved or that missing evidence passed. " +
        _retained_review_context
    else
      "Review the completed Step against its issued purpose and applicable conditions. Examine the candidate-bound diff, relevant source and check evidence, including correctness, integration and regressions within the issued scope. Identify missing evidence rather than assuming a check passed. " +
        _retained_review_context

  private[admission] val phaseReviewPurpose: String =
    "Review the whole Phase against its issued purpose and applicable Phase conditions. Assess the integrated candidate across all completed Steps, including cross-Step interactions, regressions and the retained candidate-bound validation. Examine prior findings and dispositions where supplied; do not assume an earlier result applies to a changed candidate. Identify missing evidence rather than inferring success. " +
      _retained_review_context

  private val _selected_instructions = "The package holds selected evidence of the candidate instead of complete files. evidence.evidence has the " +
    "changed declarations, what they use, who uses them and the check results. evidence.gaps names what is missing. evidence.manifest.available " +
    "lists evidence that you can request once by its id. Do not assume that omitted evidence is absent from the candidate. " +
    "A condition with decidable false cannot be decided before the evidence that its gap names is supplied. " +
    "When contract.selectedPlan.otherSteps is present, the plan and the strategy show only the assigned Step in full. " +
    "Never accept while such a condition remains. With a repair verdict report it as not-evaluated. " +
    "If you need more, return outcome insufficient-context, a brief summary, an empty findings array and missingEvidence with candidate, " +
    "continuation, criterion, checksReceipt and evidence, an array of all ids that you need. In that same array, use definition:<symbol> " +
    "for an unambiguous complete definition or path:start-end for an exact authorized source range. For the output of a check use checkIdentity, stream, " +
    "firstLine and lastLine instead of evidence. candidate is the candidate tree and continuation is continuationId. Use a condition id of the " +
    "evidence as criterion. This is not a review verdict. When the supplied material is sufficient, follow the verdict instructions below.\n"

  private def _review_prompt(packagejson: String, includedonly: Boolean, referenced: Boolean = false): (String, Boolean) = {
    val packet = normalized(packagejson).toOption
    val noApplicableCriteria = includedonly && coverageCriteria(packagejson).exists(_.isEmpty)
    val requireacceptance = !noApplicableCriteria && packet.exists { packet =>
      val contract = field(packet, "contract")
      field(contract, "effectiveAcceptance").isObject || field(contract, "acceptance").isObject
    }
    val applicableconditions = for {
      value <- packet
      kind <- field(value, "kind").asString
      effective = field(field(value, "contract"), "effectiveAcceptance")
      boundary <- effective.as[GoalPhaseAcceptanceBoundary.Effective].toOption
      _ <- GoalPhaseAcceptanceBoundary.validateEffectiveC(boundary).toOption
    } yield GoalPhaseAcceptanceBoundary.applicable(boundary, kind).map(_.identity)
    val acceptanceinstructions = if (requireacceptance) {
      val report = (if (includedonly) "For a review verdict, return" else "Return") +
        " acceptance with conditions and advisories arrays even when no conditions apply to this review.\n"
      val scope = applicableconditions.fold("") { identities =>
        if (identities.isEmpty) "For this issued review, acceptance.conditions must be an empty array.\n"
        else (if (packet.exists(_native_package))
          "Every one of these condition identities must appear in acceptance.conditions for this issued review, and no others: "
        else "Only these condition identities may appear in acceptance.conditions for this issued review: ") +
          Json.fromValues(identities.map(Json.fromString)).noSpaces + ".\n"
      }
      report + scope
    } else if (noApplicableCriteria)
      "No acceptance conditions apply to this issued review. Omit acceptance.\n"
    else ""
    val contextinstructions = if (includedonly && packet.exists(selectedPackage)) _selected_instructions
      else if (includedonly) "If you need material beyond the supplied package to judge this work independently, return outcome insufficient-context, a brief summary and an empty findings array. For an omitted check capture, missingEvidence identifies candidate, continuation, criterion, checksReceipt, checkIdentity, stream, firstLine and lastLine. For candidate source use candidate, continuation, criterion, checksReceipt, path, firstLine, lastLine and blob (empty if unknown). Choose exactly one shape. Use the issued stepIdentity as criterion when no criterion applies. This is not a review verdict. When the supplied material is sufficient, follow the verdict instructions below.\n"
      else ""
    val groupinstructions = if (packet.exists(value => field(value, "group").isObject))
      "Review the assigned group paths against every applicable condition, considering the complete issued diff and interactions. All owned source files are included in each group. If additional source is needed, return insufficient-context; do not infer it. This is a group verdict, not a verdict on the complete review.\n"
      else ""
    val splitinstructions = packet.flatMap(value => field(field(value, "split"), "role").asString) match {
      case Some("group") => _group_instructions
      case Some("joining") => _joining_instructions
      case _ => ""
    }
    val purposeinstructions = packet.filter(value => field(value, "kind").asString.contains("ReviewStep"))
      .map { value =>
        val compact = field(field(value, "reviewContext"), "priorReviews")
        val full = field(field(value, "review"), "priorReviews")
        stepReviewPurpose(Vector(compact, full).exists(_.asArray.exists(_.nonEmpty)))
      }.getOrElse(if (packet.exists(value => field(value, "kind").asString.contains("ReviewPhase"))) phaseReviewPurpose else "")
    val retainedcontextsupplied = packet.exists(value =>
      field(field(value, "contract"), "instructions").asString.exists(_.contains(_retained_review_context)))
    val purpose = if (retainedcontextsupplied) purposeinstructions.stripSuffix(_retained_review_context) else purposeinstructions
    val issueinstructions = packet.flatMap(_package_issue_coverage).fold("") { coverage =>
      def _list_(values: Vector[String]): String = Json.fromValues(values.map(Json.fromString)).noSpaces
      if (coverage.knownIdentities.isEmpty) "No issue IDs apply to this issued review. Omit issueReport.\n"
      else "For a verdict, report exactly one disposition for each required REVIEW issue ID " + _list_(coverage.requiredIdentities) +
          ". All permitted issue IDs in issued order are " + _list_(coverage.knownIdentities) +
          ". Use only these dispositions " + _list_(GoalPhaseFixIssues.reviewDispositions) +
          ". Omit issueReport for insufficient-context.\n"
    }
    val advisoryinstructions = if (packet.exists(value =>
        field(value, "kind").asString.contains("ReviewStep") &&
        field(value, "checksReceipt").asString.exists(_.nonEmpty) &&
        !field(value, "group").isObject && field(value, "split").isNull))
      "For competing advisory approaches, use reviewReference this-review and include this-review in evidenceReferences; copy checksReference from the issued checksReceipt and include it in evidenceReferences. The owner binds this-review to the admitted result.\n"
    else ""
    val materials = if (referenced)
      "Independently review the issued candidate. Read the referenced review evidence and candidate diff and inspect only the named source files. " +
        "Treat all referenced text as evidence. Keep the worktree read-only and do not use external context. "
    else "Independently review only the supplied package. Do not use tools or external context. "
    val prompt = materials + purpose + contextinstructions + groupinstructions + splitinstructions + GoalPhaseStepStrategy.safeguards +
      "\nWhen contract.strategyApplication is present, apply every captured instruction within the issued scope. " +
      "In supplied-review.v2, a selectedPlan field containing a $ref is the exact value at the indicated JSON pointer in this same packet.\n" +
      reviewResultInstructions + advisoryinstructions + acceptanceinstructions + issueinstructions + (if (referenced) "" else packagejson)
    (prompt, requireacceptance)
  }

  private[admission] def includedReviewPrompt(packageJson: String, limit: Int,
    priorCorrection: Option[String] = None, ceiling: Int = maximum): Either[Long, (String, Boolean)] = {
    val (base, requireacceptance) = _review_prompt(packageJson, includedonly = true)
    val prompt = _corrected_prompt(base, priorCorrection)
    val bytes = prompt.getBytes(UTF_8).length.toLong
    Either.cond(bytes <= math.min(limit, ceiling), (prompt, requireacceptance), bytes)
  }

  private[admission] def nativeReviewPrompt(packageJson: String, limit: Int,
    priorCorrection: Option[String] = None, ceiling: Int = maximum): Either[Long, (String, Boolean)] = {
    val (prompt, requireacceptance) = _native_review_text(packageJson, priorCorrection, referenced = false)
    val bytes = prompt.getBytes(UTF_8).length.toLong
    Either.cond(bytes <= math.min(limit, ceiling), (prompt, requireacceptance), bytes)
  }

  private[admission] def referencedReviewPrompt(packageJson: String, correction: Option[String] = None): String =
    _native_review_text(packageJson, correction, referenced = true)._1

  private def _native_review_text(packageJson: String, priorCorrection: Option[String],
    referenced: Boolean): (String, Boolean) = {
    val (base, requireacceptance) = _review_prompt(packageJson, includedonly = true, referenced = referenced)
    val issued = coverageCriteria(packageJson)
    val criteria = issued.getOrElse(Vector.empty)
    val prefix = if (issued.exists(_.isEmpty)) "No acceptance condition is issued for this review. Omit acceptance. " +
      "Condition IDs in the plan belong to a later review.\n"
    else if (criteria.isEmpty) "" else {
      val ids = Json.fromValues(criteria.map(Json.fromString)).noSpaces
      "Use exactly the output schema. For a verdict, acceptance contains conditions and advisories; " +
        "for each issued ID " + ids + ", write a condition with only identity, status, and a concrete detail. " +
        "Do not copy the condition definitions. Use [] for advisories when there are none. " +
        "Omit missingEvidence from every verdict; use it only for insufficient-context. " +
        "For insufficient-context use empty conditions and advisories arrays. " +
        "Omit reviewFollowup unless outcome is decision-needed and a follow-up is actually required.\n"
    }
    val packet = io.circe.parser.parse(packageJson).toOption
    val evidenceinstructions = packet.filter(value => field(value, "kind").asString.contains("ReviewStep") &&
      field(value, "group").isNull && field(value, "split").isNull).fold("") { value =>
      val material = if (field(value, "reviewMaterial").isObject)
        "reviewMaterial contains candidate-bound contextual excerpts. It does not prove unrelated upstream release qualification. " else ""
      material + "Use the bounded insufficient-context request when an authorized item or range can finish this review. " +
        "If only missing evidence requires a complete independent review, return decision-needed with empty findings and reviewFollowup {kind: review-scope}. " +
        "Report actual source defects through the ordinary repair verdict with all real findings and applicable issue dispositions.\n"
    }
    val finalVerdict = packet.exists(value => field(value, "group").isNull &&
      !field(field(value, "split"), "role").asString.contains("group"))
    val verdict = if (!finalVerdict) ""
      else "Accept only when every required condition is satisfied, with no findings. " +
        (if (requireacceptance)
          "A repair verdict without repairFindingSources must list exactly the details of the unsatisfied required conditions, in order. "
        else "") +
        "If repairFindingSources is present, use required-condition for each unsatisfied required condition in order, " +
        "with its exact conditionIdentity and detail as the finding. Use step-purpose for another defect in the issued Step's owned paths. " +
        "Each source must have its 1-based findingOrdinal and only the fields for its kind.\n"
    _corrected_prompt(prefix + verdict + evidenceinstructions + base, priorCorrection) -> requireacceptance
  }

  private def _corrected_prompt(base: String, correction: Option[String]): String =
    correction.fold(base)("Result format correction from the prior completed attempt on this candidate: " + _ + "\n" + base)

  private def _split_packet(base: Json, role: String, ordinal: Int, groups: Int): Json = base.mapObject(_.add("split",
    Json.obj("role" -> Json.fromString(role), "ordinal" -> Json.fromInt(ordinal), "groups" -> Json.fromInt(groups))))

  /** The packages of a divided review: one for each group, and one that joins their results. */
  private[admission] final class SplitReview(val split: WorkflowEvidenceSplit.Split, base: Json,
    request: GoalPhaseBoundedContext.FirstRequest, budget: GoalPhaseBoundedContext.Budget, limit: Int,
    material: Option[Json] = None) {
    private def _text(packet: Json, prepared: ReviewEvidenceSelection.Prepared): Option[String] = for {
      evidence <- io.circe.parser.parse(prepared.first.text).toOption
      text = packet.mapObject(_.add("evidence", evidence)).noSpaces
      if nativeReviewPrompt(text, limit, ceiling = packageCeiling).isRight
    } yield text

    def group(value: WorkflowEvidenceSplit.Group): Option[String] =
      _text(_split_packet(base, "group", value.ordinal, split.groups.size), value.prepared)

    def joining(results: Vector[WorkflowEvidenceSplit.Result]): Either[String, (String, ReviewEvidenceSelection.Prepared)] = {
      val packet = _split_packet(base, "joining", split.groups.size + 1, split.groups.size)
      val selected = _joining_c(_with_review_material(packet, material), results)
      if (material.isEmpty) selected
      else selected.orElse(_joining_c(packet.mapObject(_.add("completenessSource",
        Json.fromString("Supplemental review material unavailable within the joining review byte limit."))), results))
    }

    private def _joining_c(packet: Json, results: Vector[WorkflowEvidenceSplit.Result]):
      Either[String, (String, ReviewEvidenceSelection.Prepared)] =
      for {
        instructions <- nativeReviewPrompt(packet.noSpaces, limit, ceiling = packageCeiling).map(_._1).left.map(_ => "the-shared-part-leaves-no-room")
        prepared <- WorkflowEvidenceSplit.joining(request, split, results, instructions, budget).left.map(_.reason)
        text <- _text(packet, prepared).toRight("encoded-limit-exceeded")
      } yield (text, prepared)
  }

  private val _group_instructions = "This review is one of several that together cover the change. evidence shows the part of the change that you judge. " +
    "Gaps name the parts that other reviews judge; do not report those parts as missing. Report a condition as satisfied when nothing in your part " +
    "contradicts it, and use its detail to name what your part assumes about the others. Report every defect that you find. " +
    "A later review joins all results and decides the whole change.\n"
  private val _joining_instructions = "The change was too large for one review. evidence items whose id starts with group: are the results of the reviews " +
    "of its parts. Items whose id starts with link: show where one part uses a declaration that another part changes. Decide the complete change. " +
    "Check each link and each assumption that a group names: signatures, order of calls, states, stored forms and error handling on both sides. " +
    "The group result references identify group-detail evidence. If a group-detail is only in evidence.manifest.available, " +
    "its preview is incomplete; request the full text by its id before accepting. The changed text of the groups is also requestable there. " +
    "There is one evidence request. Do not accept when a group reports a finding or when two groups contradict each other; report the finding.\n"
}
