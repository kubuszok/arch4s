package arch4s.library

import arch4s.core.{Package, PackagePattern, ScalaTypes, TypeName}
import arch4s.lang.{ArchRule, EvaluationResult, Violation}

/** `@publicApi` / `@internal` checks (the equivalent of ArchUnit's Public API rules). The annotations live in
  * `arch4s.core` (`publicApi`, `internal`) and are captured by the importer on types and members.
  */
object PublicApi:

  val PublicApiAnnotation: TypeName = TypeName("arch4s.core.publicApi")
  val InternalAnnotation: TypeName = TypeName("arch4s.core.internal")

  private def classIs(c: arch4s.core.ScalaType, a: TypeName): Boolean =
    c.annotations.exists(r => a.matchesFullName(r.ref.fullName))

  private def memberIs(m: arch4s.core.Member, a: TypeName): Boolean =
    m.annotations.exists(r => a.matchesFullName(r.ref.fullName))

  /** Classes or members annotated `@publicApi` must not depend on `@internal` types (the public API must not leak
    * internal types).
    */
  def noPublicApiDependsOnInternal: ArchRule =
    val description = "@publicApi types/members must not depend on @internal types"
    ArchRule(
      description,
      model =>
        val internalTargets =
          model.types.filter(classIs(_, InternalAnnotation)).map(_.ref.fullName).toSet
        val violations = model.types.flatMap { c =>
          val publicClass = classIs(c, PublicApiAnnotation)
          val publicMembers = c.members.filter(memberIs(_, PublicApiAnnotation)).map(_.name).toSet
          c.dependencies.filter(d => internalTargets.contains(d.target.fullName)).flatMap { d =>
            val origin = d.originMember.fold(c.name)(m => s"${c.name}.$m")
            val fromPublicApi = publicClass || d.originMember.exists(publicMembers.contains)
            if fromPublicApi then
              Some(
                Violation(
                  s"$origin ${d.kind.describe} ${d.target.fullName}, which is @internal (public API must not depend on internal code)",
                  d.pos
                )
              )
            else None
          }
        }
        // edges that differ only in their arguments or enclosing call read the same
        EvaluationResult(description, violations.distinctBy(_.key), model.types.size)
    )

  /** `@internal` types may only be accessed from types in `allowed` packages. */
  def internalOnlyAccessedBy(allowed: Package*): ArchRule =
    val allowedDesc = if allowed.isEmpty then "no packages" else allowed.map(_.value).mkString(", ")
    val description = s"@internal types should only be accessed from $allowedDesc"
    ArchRule(
      description,
      model =>
        val violations = model.types
          .filter(classIs(_, InternalAnnotation))
          .flatMap { c =>
            model
              .dependentsOf(c)
              .filter(d => !allowed.exists(p => PackagePattern.matches(p, d.packageName)))
              .map { dependent =>
                val dep = dependent.dependencies.find(_.target == c.ref)
                Violation(
                  s"${dependent.name} ${dep.map(_.kind.describe).getOrElse("accesses")} ${c.name}, but @internal types should only be accessed from $allowedDesc",
                  dep.flatMap(_.pos)
                )
              }
          }
        EvaluationResult(description, violations, model.types.size)
    )
end PublicApi
