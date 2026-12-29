package org.simplemodeling.textus.smworkflow.testing

import java.nio.file.Path
import org.goldenport.cncf.validation.{ValidationDiscoveryV1 as D, ValidationMetadataV1 as M,
  ValidationExecutionModeV1 as E, ValidationInputsV1 as I}
import org.scalatest.DoNotDiscover
import org.simplemodeling.textus.smworkflow.admission.{ValidationTestPolicy, CompiledValidationInventory}

/** Java-only handback for the Scala 2 SBT build, using the Scala 3 CNCF producer.
  * This adapter owns no suite catalog, annotation interpreter or metadata merge.
  * @since   Oct. 24, 2026
  *  version Oct. 31, 2026
  *  version Nov. 27, 2026
  * @version Dec. 29, 2026
  */
object LabelledTestSelection {
  def inventory(root: String, revision: String): String = {
    val scope = D.DiscoveryScope("sm-workflow-tests", "1", Vector(D.ArtifactScope(
      "component:sm-workflow", "sm-workflow-tests", revision, "compiled-working-source",
      Path.of(root).toRealPath(), "org.simplemodeling.textus.smworkflow")))
    val discovered = D.discoverC(scope, getClass.getClassLoader).fold(
      failure => throw new IllegalStateException(s"Canonical CNCF discovery failed: $failure"), identity)
    CompiledValidationInventory.encode(discovered)
  }
  private def _select(root: String, revision: String, purpose: String, suites: Array[String],
    exact: Array[String], containing: Array[String], explicitSuites: Array[String], properties: Array[String],
    withInventory: Boolean): Array[Array[String]] = {
    val loader = getClass.getClassLoader
    val scope = D.DiscoveryScope("sm-workflow-tests", "1", Vector(D.ArtifactScope(
      "component:sm-workflow", "sm-workflow-tests", revision, "working-tree",
      Path.of(root).toRealPath(), "org.simplemodeling.textus.smworkflow")))
    val explicit = if (Set("EXPLICIT", "FOCUSED")(purpose)) explicitSuites.toSet.intersect(suites.toSet) else Set.empty[String]
    val inventory = D.discoverC(scope, loader, explicit).fold(
      failure => throw new IllegalStateException(s"Canonical CNCF test discovery failed: $failure"), identity)
    // DoNotDiscover excludes automatic purpose discovery, not a caller's actual
    // explicit suite selection. Metadata and nonempty-operation admission still
    // apply to every explicitly selected suite below.
    val candidates = suites.toSet.filter(name =>
      !Class.forName(name, false, loader).isAnnotationPresent(classOf[DoNotDiscover]) ||
        explicit(name))
    val relevant = inventory.operations.filter(operation => candidates(operation.selector.suiteClassName))
    val missing = candidates -- relevant.map(_.selector.suiteClassName).toSet
    val diagnostics = inventory.diagnostics.filter(d => candidates(d.source) ||
      Set("enumeration", "truncated")(d.code)) ++ relevant.flatMap(_.diagnostics)
    require(missing.isEmpty && diagnostics.isEmpty,
      s"Incomplete selected test discovery: missing=$missing diagnostics=$diagnostics")
    require(relevant.forall(_.metadata.nonEmpty),
      "Runnable test has invalid canonical metadata; ordinary tests need no purpose label")
    val focused = Set("EXPLICIT", "FOCUSED")(purpose) && (explicit.nonEmpty || exact.nonEmpty || containing.nonEmpty)
    val query = D.SelectionQuery(
      purposes = if (Set("EXPLICIT", "FOCUSED", "FULL")(purpose)) Set.empty else Set(M.Purpose.valueOf(purpose)),
      standardFramework = true, includeSlow = focused || purpose == "HEAVY", explicitSuites = explicit)
    // Select only the explicit SBT candidate projection. Negative metadata fixtures
    // outside it cannot invalidate a normal run. Keep the original completeness;
    // this projection makes no claim that the global inventory is COMPLETE.
    val candidateinventory = inventory.copy(operations = relevant, diagnostics = diagnostics)
    // The producer remains responsible for query semantics and class/operation composition.
    val candidatesSelected = D.selectC(candidateinventory, query).fold(
      failure => throw new IllegalStateException(s"Canonical CNCF test selection failed: $failure"), identity)
    // Admission is a shorter ordinary run and must retain the same HEAVY and
    // external-service exclusions as FULL, even when metadata includes both.
    val ordinary = if (Set("FULL", "ADMISSION")(purpose))
      ValidationTestPolicy.fullC(candidatesSelected).toOption.getOrElse(throw new IllegalArgumentException(
        "Contradictory ordinary validation metadata")) else candidatesSelected
    val selected = if (purpose == "ADMISSION") {
      val excluded = Set("org.goldenport.tags.ManualSpec", "org.goldenport.tags.TimingSpec")
      ordinary.filterNot(_.framework.exists(_.tags.exists(excluded)))
    } else ordinary
    require(ValidationTestPolicy.admitC(query, selected).toOption.isDefined,
      "FULL classification conflict: HEAVY/external-service work must be a separate explicit selection")
    if (purpose == "ADMISSION" && selected.isEmpty && exact.isEmpty && containing.isEmpty && properties.isEmpty) {
      require(inventory.completeness != D.Completeness.UNKNOWN, "Admission discovery did not complete")
      return if (withInventory) Array(Array("SM-WORKFLOW-ADMISSION-INVENTORY-V1", relevant.size.toString,
        "0", if (inventory.completeness == D.Completeness.COMPLETE) "complete" else "partial"))
      else Array.empty[Array[String]]
    }
    val executions = ValidationTestPolicy.executionsC(selected, exact.toSet, containing.toVector).toOption
      .getOrElse(throw new IllegalArgumentException("No labelled runnable operation selected; an empty run is not PASS"))
    val operations = executions.flatMap(_.operations)
    if (properties.nonEmpty || operations.exists(_.metadata.exists(_.executionModes.nonEmpty))) {
      require(properties.length <= 18 && properties.forall(value => value != null && value.length <= 1024 &&
        value.matches("-Dcncf\\.validation\\.(mode|provider|input\\.[a-z][a-z0-9-]{0,63})=.+") && !value.exists(_.isControl)),
        "Invalid shared ConfigMap properties")
      val entries = properties.toVector.map(value => value.substring(2).split("=", 2)).map(pair => pair(0) -> pair(1))
      require(entries.map(_._1).distinct.size == entries.size, "Duplicate shared ConfigMap property")
      val config: Map[String, Any] = entries.toMap
      val mode = entries.toMap.get(E.modeKey)
      val provider = entries.toMap.get(E.providerKey)
      require(mode.nonEmpty == provider.nonEmpty && provider.forall(Set("fixture", "live")) &&
        mode.forall(value => E.normalizeC(Set(value)).toOption.contains(Set(value))), "Mode/provider must be a canonical shared pair")
      operations.foreach { operation =>
        val metadata = operation.metadata.getOrElse(throw new NoSuchElementException("None.get"))
        require(metadata.executionModes.forall(required => mode.exists(required)),
          "Selected mode conflicts with the source test's required execution modes")
        require(!metadata.executionRequirement.exists(_.capabilities.exists(_.identity == ValidationTestPolicy.externalServiceCapability)) ||
          provider.contains("live"), "Source requires a live provider; fixture mode cannot satisfy it")
        require(I.fromConfigMapC(metadata.inputSchema, config).isSuccess,
          "Selected ConfigMap inputs differ from the exact source schema")
      }
    }
    val rows = operations.map { operation =>
      val row = Array(operation.selector.suiteClassName,
        operation.selector.testName, ValidationTestPolicy.requiresRuntime(operation).toString)
      if (operation.metadata.exists(_.executionRequirement.exists(_.capabilities.exists(
        _.identity == "sm-workflow.packaged-car")))) row :+ "true" else row
    }.toArray
    if (withInventory) Array(Array("SM-WORKFLOW-ADMISSION-INVENTORY-V1", relevant.size.toString,
      rows.length.toString, if (inventory.completeness == D.Completeness.COMPLETE) "complete" else "partial")) ++ rows
    else rows
  }

  def selectWithInventory(root: String, revision: String, purpose: String, suites: Array[String],
    exact: Array[String], containing: Array[String], explicitSuites: Array[String], properties: Array[String]): Array[Array[String]] = {
    require(purpose == "ADMISSION", "Inventory observation is only defined for Admission")
    _select(root, revision, purpose, suites, exact, containing, explicitSuites, properties, true)
  }

  def select(root: String, revision: String, purpose: String, suites: Array[String],
    exact: Array[String], containing: Array[String], explicitSuites: Array[String], properties: Array[String]): Array[Array[String]] =
    _select(root, revision, purpose, suites, exact, containing, explicitSuites, properties, false)

  def select(root: String, revision: String, purpose: String, suites: Array[String],
    exact: Array[String], containing: Array[String], explicitSuites: Array[String]): Array[Array[String]] =
    select(root, revision, purpose, suites, exact, containing, explicitSuites, Array.empty[String])

  def select(root: String, revision: String, purpose: String, suites: Array[String],
    exact: Array[String], containing: Array[String]): Array[Array[String]] =
    select(root, revision, purpose, suites, exact, containing,
      if (Set("EXPLICIT", "FOCUSED")(purpose)) suites.filterNot(_.contains("*")) else Array.empty[String])

  def select(root: String, revision: String, purpose: String, suites: Array[String]): Array[Array[String]] =
    select(root, revision, purpose, suites, Array.empty[String], Array.empty[String])
}

/** Reports ScalaTest success identities for CNCF's Admission protocol, and prints
  * each failure like the ScalaTest console. The run has no other failure text:
  * sbt suppresses its own reporter for this check and prints counts only. */
final class AdmissionSuccessReporter extends org.scalatest.Reporter {
  private val _frames = 10

  override def apply(event: org.scalatest.events.Event): Unit = event match {
    case success: org.scalatest.events.TestSucceeded =>
      def token(value: String): String = java.util.Base64.getUrlEncoder.withoutPadding()
        .encodeToString(value.getBytes(java.nio.charset.StandardCharsets.UTF_8))
      success.suiteClassName.foreach { suite =>
        Console.println("CNCF-ADMISSION-V1 succeeded " + token(suite) + ":" + token(success.testName))
      }
    case failure: org.scalatest.events.TestFailed =>
      _print(failure.suiteClassName.getOrElse(failure.suiteName), failure.testName + " *** FAILED ***", failure.message, failure.throwable)
    case abort: org.scalatest.events.SuiteAborted =>
      _print(abort.suiteClassName.getOrElse(abort.suiteName), abort.suiteName + " *** ABORTED ***", abort.message, abort.throwable)
    case _ => ()
  }

  /** The suite line stands before each entry, because success identities can stand between two entries. */
  private def _print(suite: String, title: String, message: String, cause: Option[Throwable]): Unit = {
    val site = cause.collect { case located: org.scalatest.exceptions.StackDepth => located }
      .flatMap(_.failedCodeFileNameAndLineNumberString)
    val text = if (site.nonEmpty) message else cause.fold(message)(_.getClass.getName + ": " + message)
    val frames = if (site.nonEmpty) Vector.empty else cause.toVector.flatMap(_.getStackTrace.take(_frames)).map(frame =>
      s"at ${frame.getClassName}.${frame.getMethodName}(${Option(frame.getFileName).getOrElse("Unknown Source")}:${frame.getLineNumber})")
    val block = (text + site.fold("")(" (" + _ + ")")).linesIterator.toVector ++ frames
    Console.println((Vector(suite + ":", "- " + title) ++ block.map("  " + _)).mkString("\n"))
  }
}
