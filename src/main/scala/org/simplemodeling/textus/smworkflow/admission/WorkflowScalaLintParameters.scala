package org.simplemodeling.textus.smworkflow.admission

import com.typesafe.config.{Config, ConfigFactory, ConfigResolveOptions, ConfigValueFactory}
import org.goldenport.Consequence
import org.goldenport.cncf.config.ResolvedParameters
import org.goldenport.configuration.ConfigurationValue
import org.simplemodeling.scalalint.ScalaLintProfiles

/** Per-call source selection consumes CNCF's resolved values; it does not execute lint.
  * @since   Nov. 19, 2026
  *  version Nov. 22, 2026
  * @version Dec. 12, 2026
  * @author  ASAMI, Tomoharu
  */
private[smworkflow] object WorkflowScalaLintParameters {
  val sourceKey = ScalaLintProfiles.sourceKey

  /** A caller supplies the version of the selected build target, never a
    * repository-wide guess. Project leaves override defaults and HOCON list
    * values replace inherited lists. */
  private[admission] def formatterC(scalaVersion: String, project: Option[Config],
    verifyVersionByEngine: Boolean = false): Consequence[Config] =
    scala.util.Try {
      val dialect = Option(scalaVersion) match {
        case Some(v) if v.matches("3\\.[0-9]+\\.[0-9]+(?:[-+].*)?") => "scala3"
        case Some(v) if v.matches("2\\.13\\.[0-9]+(?:[-+].*)?") => "scala213"
        case Some(v) if v.matches("2\\.12\\.[0-9]+(?:[-+].*)?") => "scala212"
        case _ => throw new IllegalArgumentException("unsupported or missing selected Scala target version")
      }
      _formatter(project, Some(dialect), verifyVersionByEngine)
    }.fold(error => _invalid(error.getMessage), Consequence.success)

  private[admission] def formatterExplicitC(project: Option[Config]): Consequence[Option[Config]] =
    scala.util.Try {
      project.filter(_.hasPathOrNull("runner.dialect")).map { config =>
        val effective = _formatter(Some(config), None, verifyVersionByEngine = false)
        require(effective.getString("runner.dialect").nonEmpty, "formatter dialect must be nonempty")
        effective
      }
    }.fold(error => _invalid(error.getMessage), Consequence.success)

  /** The rewrites that sm-workflow supplies. FixCheck does not use them. */
  private[admission] def rewriteDefaults(): Config = ConfigFactory.parseURL(
    Option(getClass.getClassLoader.getResource("scala-lint/scalafix/v1/default.conf"))
      .getOrElse(throw new IllegalArgumentException("packaged Scalafix rewrite defaults are unavailable")))

  private def _formatter(project: Option[Config], dialect: Option[String], verifyVersionByEngine: Boolean): Config = {
    val resource = Option(getClass.getClassLoader.getResource("scala-lint/scalafmt/v1/default.conf"))
      .getOrElse(throw new IllegalArgumentException("packaged Scalafmt defaults are unavailable"))
    val base = ConfigFactory.parseURL(resource)
    val defaults = dialect.fold(base)(value => base.withValue("runner.dialect", ConfigValueFactory.fromAnyRef(value)))
    val effective = project.getOrElse(ConfigFactory.empty()).withFallback(defaults)
      .resolve(ConfigResolveOptions.defaults().setUseSystemEnvironment(false))
    val version = effective.getString("version")
    require(if (verifyVersionByEngine) version.matches("[0-9][A-Za-z0-9.+-]*") else version == "3.8.6",
      "unsupported Scalafmt engine version")
    effective
  }

  def selectionC(parameters: ResolvedParameters): Consequence[ScalaLintProfiles.Selection] = for {
    _ <- if (parameters != null) Consequence.unit else _invalid("resolved parameters are required")
    _ <- scala.util.Try(ScalaLintProfiles.rejectObsoleteHistoryKeys(key => parameters.get(key).nonEmpty)).fold(
      error => _invalid(error.getMessage), _ => Consequence.unit)
    source <- _string_c(parameters, sourceKey)
    history <- _string_c(parameters, ScalaLintProfiles.historyKey)
    selected <- scala.util.Try(ScalaLintProfiles.selection(source, history)).fold(
      error => _invalid(error.getMessage), Consequence.success)
  } yield selected

  /** Caller supplies project configuration only after its ordinary authorized read.
    * The resulting data still needs the native SLP-4 validation binding/retention.
    */
  def resolveC(parameters: ResolvedParameters, project: Option[Config]): Consequence[ScalaLintProfiles.Effective] =
    selectionC(parameters).flatMap(resolveSelectionC(_, project))

  def resolveSelectionC(selection: ScalaLintProfiles.Selection, project: Option[Config]): Consequence[ScalaLintProfiles.Effective] =
    scala.util.Try(ScalaLintProfiles.resolve(selection, project, ScalaLintProfiles.getClass.getClassLoader))
      .fold(error => _invalid(error.getMessage), Consequence.success)

  private def _string_c(parameters: ResolvedParameters, key: String): Consequence[Option[String]] =
    parameters.get(key).map(_.value) match {
      case None => Consequence.success(None)
      case Some(ConfigurationValue.StringValue(value)) if value != null => Consequence.success(Some(value))
      case _ => _invalid(key + " must be an exact string style")
    }

  private def _invalid[A](message: String): Consequence[A] =
    Consequence.configurationInvalid("Scala lint parameters: " + message)
}
