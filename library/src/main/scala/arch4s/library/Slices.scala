package arch4s.library

import arch4s.core.{Package, PackagePattern, ScalaTypes}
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

  /** No cyclic dependencies between types (optionally restricted to types in packages matching `packagePattern`).
    * Violations report one concrete cycle per cyclic group.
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
          .flatMap(c => c.dependencies.map(d => (c.ref.fullName, d.target.fullName)))
          // ignore edges between a type and the types nested in it (and vice versa): they are
          // containment, not a dependency cycle
          .filter { case (a, b) =>
            a != b && names.contains(b) && !b.startsWith(a + ".") && !a.startsWith(b + ".")
          }
          .distinct
        val graph: Map[String, Set[String]] =
          edges.groupBy(_._1).map((k, v) => k -> v.map(_._2).toSet)
        val cycles = CycleFinder.findCycles(graph)
        EvaluationResult(
          description,
          cycles.map(c => Violation(s"class dependency cycle: ${c.mkString(" -> ")}")),
          types.size
        )
    )
end Slices
