package arch4s.importer

import arch4s.core.TypeRef

import scala.quoted.Quotes

/** The type a dependency edge points to. `module` tells an object from the class of the same name, which the model
  * merges into one entry.
  */
final private case class Target(ref: TypeRef, module: Boolean):
  /** Annotations the compiler adds for itself (`SourceFile`, `Child`, ...) - nobody wrote them in the source. */
  def isCompilerInternal: Boolean = ref.fullName.startsWith("scala.annotation.internal.")

private object Target:
  def ofSymbol(using q: Quotes)(s: q.reflect.Symbol): Target =
    Target(TypeRef(Names.normalize(s.fullName)), s.flags.is(q.reflect.Flags.Module))

  def ofType(using q: Quotes)(tp: q.reflect.TypeRepr): Option[Target] =
    import q.reflect.*
    // opaque types must be checked BEFORE dealias: dealias ignores the opaque scope and would
    // erase the alias to its underlying type
    val ts0 = tp.typeSymbol
    if ts0.exists && ts0.flags.is(Flags.Opaque) then Some(ofSymbol(ts0))
    else
      val t = tp.dealias
      t.classSymbol
        .filter(_.exists)
        .orElse(Some(t.typeSymbol).filter(s => s.exists && s.isClassDef))
        .map(ofSymbol(_))
end Target
