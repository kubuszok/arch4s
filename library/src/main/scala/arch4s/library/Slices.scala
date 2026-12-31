package arch4s.library

import arch4s.core.{Package, PackagePattern, ScalaTypes, TypeRef}
import arch4s.lang.{ArchRule, EvaluationResult, Violation}

/** Slice-based rules, the equivalent of ArchUnit's `SlicesRuleDefinition`. */
object Slices:

  /** No cyclic dependencies between packages matching `pattern` (default: all packages). Violations report one concrete
    * cycle per cyclic group, e.g. `a -> b -> c -> a`.
    */
  def noPackageCycles(pattern: Package = Package("..")): ArchRule =
    val description = s"packages matching '${pattern.value}' should not form dependency cycles"
    ArchRule(
      description,
      model =>
        val pkgs = model.packages.filter(p => PackagePattern.matches(pattern, p))
        val edges = model.types
          .filter(c => pkgs.contains(c.packageName))
          .flatMap(c => c.dependencies.map(d => (c.packageName, model.packageOf(d.target))))
          .filter { case (a, b) => a != b && pkgs.contains(b) }
          .distinct
        val graph: Map[String, Set[String]] =
          edges.groupBy(_._1).map((k, v) => k -> v.map(_._2).toSet)
        val cycles = CycleFinder.findCycles(graph)
        EvaluationResult(
          description,
          cycles.map(c => Violation(s"package dependency cycle: ${c.mkString(" -> ")}")),
          model.types.size
        )
    )

  /** No cyclic dependencies between slices, where the slice of a package is named by `sliceOfPackage` - the equivalent
    * of ArchUnit's `slices().should().beFreeOfCycles()` with a custom grouping, e.g.
    * `Slices.noCyclesBy("features")(pkg => ...)`.
    */
  def noCyclesBy(description: String)(sliceOfPackage: String => Option[String]): ArchRule =
    ArchRule(
      description,
      model =>
        val edges = model.types
          .flatMap(c =>
            sliceOfPackage(c.packageName).toList.flatMap { a =>
              c.dependencies.flatMap { d =>
                val targetPkg =
                  model.byFullNameString(d.target.fullName).map(_.packageName).getOrElse(d.target.packageName)
                sliceOfPackage(targetPkg).map(b => (a, b))
              }
            }
          )
          .filter { case (a, b) => a != b }
          .distinct
        val graph: Map[String, Set[String]] =
          edges.groupBy(_._1).map((k, v) => k -> v.map(_._2).toSet)
        val cycles = CycleFinder.findCycles(graph)
        EvaluationResult(
          description,
          cycles.map(c => Violation(s"slice dependency cycle: ${c.mkString(" -> ")}")),
          model.types.size
        )
    )

  /** No cyclic dependencies between slices matched by a package pattern with a capture, e.g.
    * `Slices.noCycles("app.(*)..")` groups `app.orders.services` and `app.orders.domain` into the slice `app.orders` -
    * ArchUnit's `slices().matching("app.(*)..").should().beFreeOfCycles()`.
    */
  def noCycles(pattern: String): ArchRule =
    noCyclesBy(s"slices matching '$pattern' should not form dependency cycles")(sliceOfPackage(pattern, _))

  /** Matches a package against a slice pattern with a `(*)` capture: `app.(*)..` maps `app.orders.services` to the
    * slice `app.orders`. `..` matches any number of segments, `(*)` captures exactly one.
    */
  private[library] def sliceOfPackage(pattern: String, packageName: String): Option[String] =
    val pat = pattern.split("\\.", -1).toList.map(t => if t.isEmpty then ".." else t)
    val segs = packageName.split("\\.", -1).toList.filter(_.nonEmpty)
    def go(p: List[String], s: List[String]): Option[List[String]] =
      (p, s) match
        case (Nil, Nil)                                         => Some(Nil)
        case (t :: pt, seg :: ss) if t == "(*)" || t == "(...)" => go(pt, ss).map(seg :: _)
        case (".." :: pt, _)                  => go(pt, s).orElse(if s.nonEmpty then go(p, s.tail) else None)
        case (t :: pt, seg :: ss) if t == seg => go(pt, ss).map(t :: _)
        case _                                => None
    go(pat, segs).map(_.mkString("."))

  /** No cyclic dependencies between types (optionally restricted to types in packages matching `packagePattern`).
    * Violations report one concrete cycle per cyclic group.
    *
    * A type and its companion object are two nodes here, although the model merges them: a trait whose companion builds
    * one of its implementations is not a cycle. A cycle has to involve at least two types, so a type and its companion
    * using each other is fine.
    */
  def noTypeCycles(packagePattern: Option[Package] = None): ArchRule =
    val description = packagePattern match
      case Some(p) => s"types in packages matching '${p.value}' should not form dependency cycles"
      case None    => "types should not form dependency cycles"
    ArchRule(
      description,
      model =>
        val types = packagePattern match
          case Some(p) => model.types.filter(c => PackagePattern.matches(p, c.packageName))
          case None    => model.types
        val names = types.map(_.ref.fullName).toSet
        val edges = types
          .flatMap(c => c.dependencies.map(_.copy(origin = c.ref)))
          // ignore edges between a type and the types nested in it (and vice versa): they are
          // containment, not a dependency cycle
          .filter { d =>
            val (a, b) = (d.origin.fullName, d.target.fullName)
            a != b && names.contains(b) && !b.startsWith(a + ".") && !a.startsWith(b + ".")
          }
          .appendedAll(types.flatMap(_.companionDependencies))
          .map(d => (node(d.origin, d.fromCompanion), node(d.target, d.toCompanion)))
          .distinct
        val graph: Map[String, Set[String]] =
          edges.groupBy(_._1).map((k, v) => k -> v.map(_._2).toSet)
        val cycles = CycleFinder.findCycles(graph, _.stripSuffix(companionSuffix))
        EvaluationResult(
          description,
          cycles.map(c => Violation(s"class dependency cycle: ${c.mkString(" -> ")}")),
          types.size
        )
    )

  private val companionSuffix = " (companion)"

  private def node(ref: TypeRef, companion: Boolean): String =
    if companion then ref.fullName + companionSuffix else ref.fullName
end Slices
