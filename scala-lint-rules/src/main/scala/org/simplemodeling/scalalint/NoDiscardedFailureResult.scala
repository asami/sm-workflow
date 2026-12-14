package org.simplemodeling.scalalint

import scalafix.v1._

/** Generic Either/Try result handling; ordinary mutation results remain valid.
  * @since   Nov. 19, 2026
  * @version Dec. 14, 2026
  * @author ASAMI, Tomoharu
  */
final class NoDiscardedFailureResult extends SemanticRule("NoDiscardedFailureResult") {
  override def fix(implicit doc: SemanticDocument): Patch = {
    implicit val analysis: SafetySemantic.Analysis = new SafetySemantic.Analysis(doc.synthetics)
    SafetyDiscarded.patches(Set("scala/util/Either#", "scala/util/Try#"))
  }
}
