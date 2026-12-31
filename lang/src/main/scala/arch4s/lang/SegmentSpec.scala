package arch4s.lang

import arch4s.core.{MemberKind, MethodName, Package, PackagePattern, ScalaType, TypeName}

// TypeSelector is referenced in the ScalaDoc; it lives in the same package.

/** One access directive inside a segment: dependencies to `target` are allowed (`permissions`) or forbidden
  * (`prohibitions`). `originKinds` restricts the directive to dependencies originating from members of those kinds
  * (empty = all members, i.e. class-level); this is what `methods:`/`fields:`/... blocks in the DSL set. `enclosedBy`
  * restricts it to dependencies inside a lambda or by-name argument of all the given calls (the DSL's `inside`).
  */
final case class Directive(
    target: TypeSelector,
    originKinds: Set[MemberKind] = Set.empty,
    memberName: Option[MethodName] = None,
    targetMember: Option[MethodName] = None,
    enclosedBy: List[MethodName] = Nil
):
  def description: String =
    val kinds = if originKinds.isEmpty then "" else originKinds.map(_.toString.toLowerCase).mkString("/", "/", " ")
    val member = memberName.fold("")(m => s"member '${m.value}' ")
    val tmember = targetMember.fold("")(m => s"${m.value} of ")
    s"$member$kinds$tmember${target.description}$enclosingDescription"

  /** ` inside 'app.db.Transactor.inTransaction'`, or empty when the directive is not restricted to a call. */
  private[lang] def enclosingDescription: String =
    enclosedBy.map(m => s" inside '${m.value}'").mkString
end Directive

/** One segment of a rule: applies to types matching `typeName` and/or `pattern`.
  *
  * Semantics per segment, for every matching class C:
  *   - dependencies of C to a target matching a `prohibitions` directive are violations (prohibitions also match types
  *     outside the imported model, e.g. external libraries);
  *   - if `mayOnly`, dependencies to types inside the imported model, outside the segment's own package and matching no
  *     `permissions` directive, are violations (intra-package dependencies are always allowed);
  *   - every dependent of C (reverse dependencies) must match an `onlyBeAccessedBy` selector, if that list is
  *     non-empty.
  */
final case class SegmentSpec(
    pattern: Option[Package],
    typeName: Option[TypeName] = None,
    selector: Option[TypeSelector] = None,
    exactPattern: Option[Package] = None,
    permissions: List[Directive] = Nil,
    prohibitions: List[Directive] = Nil,
    onlyBeAccessedBy: List[TypeSelector] = Nil,
    /** When true, reverse dependencies are checked against `onlyBeAccessedBy` (an empty list then means "must not be
      * accessed by anyone").
      */
    checkReverse: Boolean = false,
    mayOnly: Boolean = false,
    /** When true together with `mayOnly`, dependencies to targets outside the imported model (external libraries) are
      * checked too, not just targets inside the model - ArchUnit's `onlyDependOnClassesThat`.
      */
    mayOnlyIncludesExternal: Boolean = false
):
  def description: String =
    val who = typeName
      .map(c => s"class '${c.value}'")
      .orElse(pattern.map(p => s"types in package '${p.value}'"))
      .orElse(exactPattern.map(p => s"types in exactly package '${p.value}'"))
      .orElse(selector.map(s => s.description))
      .getOrElse("all types")
    who

  def matches(c: ScalaType): Boolean =
    typeName.forall(_.value == c.ref.fullName) &&
      pattern.forall(p => PackagePattern.matches(p, c.packageName)) &&
      exactPattern.forall(p => PackagePattern.matchesExactly(p, c.packageName)) &&
      selector.forall(_.matchesType(c))

  def matchesPackage(pkg: String): Boolean =
    pattern.forall(p => PackagePattern.matches(p, pkg)) &&
      exactPattern.forall(p => PackagePattern.matchesExactly(p, pkg))
end SegmentSpec
