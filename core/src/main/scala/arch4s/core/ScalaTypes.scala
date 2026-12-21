package arch4s.core

/** The imported code model: a set of types plus package-level selectors. */
final case class ScalaTypes(types: List[ScalaType]):
  def all: List[ScalaType] = types
  def isEmpty: Boolean = types.isEmpty

  def inPackage(pattern: Package): ScalaTypes =
    ScalaTypes(types.filter(c => PackagePattern.matches(pattern, c.packageName)))

  def byFullName(name: TypeName): Option[ScalaType] =
    types.find(_.ref.fullName == name.value)

  /** Low-level lookup by raw full name (model data, not a validated literal). */
  private[arch4s] def byFullNameString(fullName: String): Option[ScalaType] =
    types.find(_.ref.fullName == fullName)

  def dependencies: List[Dependency] = types.flatMap(_.dependencies)

  def packages: List[String] = types.map(_.packageName).distinct.sorted

  /** The package of a dependency target: resolved through the model when the target is an imported type (nested types
    * like `app.Outer.Inner` then report `app`, not `app.Outer`), otherwise the best-effort package derived from the
    * name (external types, opaque types - which have no `ScalaType` of their own - are named so that their package is
    * the text before the last dot).
    */
  def packageOf(ref: TypeRef): String =
    byFullNameString(ref.fullName).map(_.packageName).getOrElse(ref.packageName)

  def filter(p: ScalaType => Boolean): ScalaTypes = ScalaTypes(types.filter(p))

  /** Classes that have at least one dependency targeting `c` (the reverse of `c.dependencies`). */
  def dependentsOf(c: ScalaType): List[ScalaType] =
    types.filter(o => o.ref != c.ref && o.dependencies.exists(_.target == c.ref))

  /** All types reachable from `c` through dependency edges inside this model (excluding `c` itself). */
  def transitiveDependenciesOf(c: ScalaType): Set[ScalaType] =
    val seen = scala.collection.mutable.Set[ScalaType]()
    val queue = scala.collection.mutable.Queue[ScalaType]()
    byFullNameString(c.ref.fullName).foreach(queue.enqueue(_))
    while queue.nonEmpty do
      val cur = queue.dequeue()
      cur.dependencies.flatMap(d => byFullNameString(d.target.fullName)).filterNot(seen.contains).foreach { t =>
        seen += t
        queue.enqueue(t)
      }
    seen.toSet

  def ++(other: ScalaTypes): ScalaTypes =
    ScalaTypes((types ++ other.types).distinctBy(_.ref.fullName))
end ScalaTypes
