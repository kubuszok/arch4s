package arch4s.lang

import arch4s.core.{ExactPackage, Package, PackagePattern, ScalaType, TypeFlag, TypeName}

import scala.annotation.targetName

/** A described predicate over the imported model: `predicate` is a plain `ScalaType => Boolean` function; `description`
  * is used in rule descriptions and violation messages.
  */
object TypeSelector:
  val all: TypeSelector = TypeSelector(_ => true, "types")

  /** A `theType[T]` root is also a selector for that class: `access(theType[com.x.Foo])`. (Lives in this companion so
    * it is found through the implicit scope of `TypeSelector`.)
    */
  given Conversion[TypesRoot, TypeSelector] =
    _.selectedType match
      case Some(t) => TypeSelector.all.in(t)
      case None    => TypeSelector.all

final case class TypeSelector(predicate: ScalaType => Boolean, description: String):
  /** `types in pkg"com.myapp..web"` - the `pkg"..."` interpolator validates the literal at compile time;
    * `Package("...")` validates at runtime. Overloads share erasure (all opaque types are Strings), so they are
    * disambiguated with `@targetName`.
    */
  @targetName("inPkg")
  infix def in(p: Package): TypeSelector =
    TypeSelector(
      c => predicate(c) && PackagePattern.matches(p, c.packageName),
      s"$description in package '${p.value}'"
    )

  /** `types in typeName"com.myapp.Foo"` - exact class by name. */
  @targetName("inTypeName")
  infix def in(t: TypeName): TypeSelector =
    TypeSelector(c2 => predicate(c2) && c2.ref.fullName == t.value, s"$description in type '${t.value}'")

  /** `types in exactly(pkg"com.myapp.orders")` - only that one package, without its sub-packages. */
  @targetName("inExactPackage")
  infix def in(ep: ExactPackage): TypeSelector =
    TypeSelector(
      c => predicate(c) && PackagePattern.matchesExactly(Package(ep.value), c.packageName),
      s"$description in exactly package '${ep.value}'"
    )

  def that(p: ScalaType => Boolean, predicateDescription: String): TypeSelector =
    TypeSelector(c => predicate(c) && p(c), s"$description that $predicateDescription")

  def and(other: TypeSelector): TypeSelector =
    TypeSelector(c => predicate(c) && other.predicate(c), s"$description and ${other.description}")

  def or(other: TypeSelector): TypeSelector =
    TypeSelector(c => predicate(c) || other.predicate(c), s"$description or ${other.description}")

  def annotatedWith(annotation: TypeName): TypeSelector =
    that(
      c => c.annotations.exists(a => annotation.matchesFullName(a.ref.fullName)),
      s"annotated with ${annotation.value}"
    )

  def haveNameMatching(regex: String): TypeSelector =
    that(c => regex.r.findFirstIn(c.name).isDefined, s"have name matching '$regex'")

  def withFlag(flag: TypeFlag): TypeSelector =
    that(_.flags(flag), s"have modifier $flag")

  def matchesType(c: ScalaType): Boolean = predicate(c)
end TypeSelector
