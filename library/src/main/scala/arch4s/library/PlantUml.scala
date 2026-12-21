package arch4s.library

import arch4s.core.{Package, PackagePattern, ScalaTypes}
import arch4s.lang.{ArchRule, EvaluationResult, Violation}

/** PlantUML-style dependency diagrams, a minimal equivalent of ArchUnit's PlantUML support.
  *
  * Each non-empty, non-comment line of the form `A --> B` declares an allowed dependency, where `A` and `B` are package
  * patterns (ArchUnit-style `..` wildcards allowed), e.g.:
  * {{{
  * com.myapp..web --> com.myapp..service
  * com.myapp..service --> com.myapp..infra
  * }}}
  * The rule then fails for every package dependency in the model that no diagram line allows.
  */
object PlantUml:

  private val Edge = """^\s*\[?"?([\w.*]+?)"?\]?\s*--+>\s*\[?"?([\w.*]+?)"?\]?\s*$""".r

  /** Parses `A --> B` lines into (fromPattern, toPattern) pairs. */
  def parseEdges(diagram: String): List[(Package, Package)] =
    diagram.linesIterator
      .map(_.trim)
      .filter(l => l.nonEmpty && !l.startsWith("'") && !l.startsWith("@"))
      .flatMap { l =>
        l match
          case Edge(from, to) => Some((Package(from), Package(to))) // validated; throws on malformed pattern
          case _              => None
      }
      .toList

  /** Rule: every package-to-package dependency inside the model must be allowed by the diagram. */
  def checkDependencies(diagram: String): ArchRule =
    val edges = parseEdges(diagram)
    val description = s"package dependencies should be allowed by the PlantUML diagram (${edges.size} edges)"
    ArchRule(
      description,
      model =>
        val deps = model.types
          .flatMap(c => c.dependencies.map(d => (c.packageName, model.packageOf(d.target))))
          .filter { case (a, b) => a != b && model.packages.contains(b) }
          .distinct
        val violations = deps
          .filterNot { case (a, b) =>
            edges.exists { case (f, t) => PackagePattern.matches(f, a) && PackagePattern.matches(t, b) }
          }
          .map { case (a, b) => Violation(s"package '$a' depends on package '$b', which the diagram does not allow") }
        EvaluationResult(description, violations, model.types.size)
    )
end PlantUml
