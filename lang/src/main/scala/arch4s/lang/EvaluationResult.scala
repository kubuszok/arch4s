package arch4s.lang

import arch4s.core.{DepKind, SourcePos, TypeRef}

/** A single rule violation, with an optional source position and a priority.
  *
  * `origin`/`originMember`/`target`/`kind` describe the dependency edge that caused the violation when the rule knows
  * it (the DSL rules do); custom rules that do not set them leave them empty and fall back to the description for
  * [[key]].
  */
final case class Violation(
    description: String,
    pos: Option[SourcePos] = None,
    priority: Priority = Priority.MEDIUM,
    origin: Option[TypeRef] = None,
    originMember: Option[String] = None,
    target: Option[TypeRef] = None,
    kind: Option[DepKind] = None
):
  def message: String = pos.fold(description)(p => s"$description (${p.describe})")

  /** Stable identity used by the freezing violation store (position-independent). Structured when the violation carries
    * the dependency edge, so rewording a rule's description does not bring frozen violations back; otherwise the
    * description.
    */
  def key: String =
    if origin.isDefined || target.isDefined then
      s"${origin.fold("")(_.fullName)}|${originMember.getOrElse("")}|${target.fold("")(_.fullName)}|${kind.fold("")(_.toString)}"
    else description
end Violation

/** The outcome of evaluating an [[ArchRule]] against imported types.
  *
  * @param considered
  *   how many types the rule actually applied to (0 means the rule matched nothing, which fails `check` unless the rule
  *   allows empty should)
  */
final case class EvaluationResult(ruleDescription: String, violations: List[Violation] = Nil, considered: Int = 0):
  def hasViolation: Boolean = violations.nonEmpty

  def report: String =
    val header = s"Architecture rule violated: $ruleDescription"
    val sorted = violations.sortBy(v => -v.priority.rank)
    val lines = sorted.map(v => s"  - ${v.message}")
    (header +: lines).mkString("\n")
end EvaluationResult
