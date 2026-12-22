package arch4s.library

import arch4s.core.{ScalaType, ScalaTypes, TypeName}
import arch4s.lang.{ArchRule, EvaluationResult, Violation}

/** Modules defined by an annotation, a simplified equivalent of ArchUnit's `modules().definedByAnnotation(...)`.
  *
  * A module is the package subtree of each class carrying the annotation: a class belongs to the module of the
  * annotated class whose package is the longest prefix of its own package. Module dependencies are class dependencies
  * between types of different modules.
  */
object Modules:

  /** Maps module name (the annotated class's package) to the types of that module. */
  def modulesByAnnotation(model: ScalaTypes, annotation: TypeName): Map[String, List[ScalaType]] =
    val modulePackages = model.types
      .filter(_.annotations.exists(a => annotation.matchesFullName(a.ref.fullName)))
      .map(_.packageName)
      .distinct
    model.types.groupBy(c => moduleOf(c, modulePackages))

  private def moduleOf(c: ScalaType, modulePackages: List[String]): String =
    modulePackages
      .filter(p => c.packageName == p || c.packageName.startsWith(p + "."))
      .sorted
      .lastOption
      .getOrElse("<unmoduled>")

  /** No cyclic dependencies between modules (class dependencies rolled up to module level). */
  def noCyclicModuleDependencies(annotation: TypeName): ArchRule =
    val description = s"modules defined by @${annotation.value} should not form dependency cycles"
    ArchRule(
      description,
      model =>
        val modules = modulesByAnnotation(model, annotation)
        val ownerOf: Map[String, String] =
          modules.flatMap((m, cs) => cs.map(_.ref.fullName -> m))
        val edges = model.types
          .flatMap(c => c.dependencies.map(d => (ownerOf.get(c.ref.fullName), ownerOf.get(d.target.fullName))))
          .collect { case (Some(a), Some(b)) if a != b => (a, b) }
          .distinct
        val graph = edges.groupBy(_._1).map((k, v) => k -> v.map(_._2).toSet)
        val cycles = CycleFinder.findCycles(graph)
        EvaluationResult(
          description,
          cycles.map(c => Violation(s"module dependency cycle: ${c.mkString(" -> ")}")),
          model.types.size
        )
    )
end Modules
