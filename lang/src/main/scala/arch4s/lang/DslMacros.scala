package arch4s.lang

import hearth.MacroCommons

import scala.quoted.Quotes

/** Macro implementations behind the DSL interpolators (`pkg"..."`, `theType"..."`, `typeName"..."`, `method"..."`) and
  * `theType[T]`, all declared in `object dsl` (Dsl.scala). Written against Hearth's `MacroCommons` API; the literal
  * validation rules live in `arch4s.core.NameValidation` and are shared with the runtime smart constructors.
  */
private[arch4s] trait DslMacrosImpl { this: MacroCommons =>

  // ---- literal interpolators ----

  def pkgImpl(sc: Expr[StringContext]): Expr[arch4s.core.Package] = {
    val lit = checked(sc, "pkg", arch4s.core.NameValidation.validatePackagePattern)
    Expr.quote(arch4s.core.Package.fromValidated(Expr.splice(Expr(lit))))
  }

  def theClassLiteralImpl(sc: Expr[StringContext]): Expr[TypeRoot] = {
    val lit = checked(sc, "theType", arch4s.core.NameValidation.validateTypeName)
    Expr.quote(new TypeRoot(arch4s.core.TypeName.fromValidated(Expr.splice(Expr(lit)))))
  }

  def typeNameImpl(sc: Expr[StringContext]): Expr[arch4s.core.TypeName] = {
    val lit = checked(sc, "typeName", arch4s.core.NameValidation.validateTypeName)
    Expr.quote(arch4s.core.TypeName.fromValidated(Expr.splice(Expr(lit))))
  }

  def methodImpl(sc: Expr[StringContext]): Expr[arch4s.core.MethodName] = {
    val lit = checked(sc, "method", arch4s.core.NameValidation.validateMethodName)
    Expr.quote(arch4s.core.MethodName.fromValidated(Expr.splice(Expr(lit))))
  }

  // ---- theType[T] ----

  /** `theType[T]`: for a concrete `T` the model name is computed at compile time (opaque types keep their own name -
    * unlike `ClassTag`, which erases them; primitives map to `scala.Int` etc.; arrays to `scala.Array`; objects to
    * their module name). If `T` is an abstract type parameter (e.g. `theType[A]` inside a generic method or a
    * `foreach`-built rule collection), the name is resolved at runtime via Hearth's runtime-aware
    * `hearth.typename.TypeName[T]` (derived at the call site, so it even prints opaque types correctly) - the enclosing
    * method needs a `using hearth.typename.TypeName[T]`. Applied types like `theType[Foo[A]]` erase statically to `Foo`
    * and need no given.
    */
  def theClassImpl[T: Type]: Expr[TypeRoot] =
    staticModelName[T] match {
      case Some(name) => Expr.quote(new TypeRoot(arch4s.core.TypeName.fromValidated(Expr.splice(Expr(name)))))
      case None       =>
        implicit val TypeNameT: Type[hearth.typename.TypeName[T]] = Type.of[hearth.typename.TypeName[T]]
        Expr.summonImplicit[hearth.typename.TypeName[T]].toOption match {
          case Some(tn) =>
            Expr.quote(new TypeRoot(arch4s.core.TypeName.fromRuntimePrint(Expr.splice(tn).plainPrint)))
          case None =>
            val shown = Type[T].plainPrint
            Environment.reportErrorAndAbort(
              s"theType[$shown]: the type is not concrete at this call site and no hearth.typename.TypeName is in scope - " +
                s"add a `using hearth.typename.TypeName[$shown]` to the enclosing method (runtime-aware fallback), or use the theType\"...\" literal"
            )
        }
    }

  /** The dependency-model name of a type whose class is known at compile time (applied types erase their arguments,
    * like the model does), or None for abstract types - those take the runtime `TypeName` fallback.
    *
    * The model names a type by its class symbol (`com.example.Outer.Inner` also for a path-dependent `outer.Inner`). An
    * intersection has no single class; the model records each component separately, so it takes the first one. A union
    * takes the first class (in the linearization of its first member) that every member extends.
    */
  protected def staticModelName[T: Type]: Option[String] =
    (Type.intersectionMembers[T], Type.unionMembers[T]) match {
      case (Some(first :: _), _) =>
        import first.Underlying as First
        staticModelName[First]
      case (_, Some(members)) =>
        val baseClassNames = members.map(member => member.Underlying.asUntyped.baseClasses.flatMap(_.symbolFullName))
        baseClassNames.headOption.flatMap(_.find(name => baseClassNames.forall(_.contains(name))))
      case _ => Type.symbolFullName[T]
    }

  // `args` needs no separate check: a single-part StringContext implies zero interpolation arguments
  private def checked(
      sc: Expr[StringContext],
      what: String,
      validate: String => Either[arch4s.core.ValidationErrors, String]
  ): String = {
    def abort(msg: String): Nothing = sc.position match {
      case Some(position) => Environment.reportErrorAndAbort(msg, position)
      case None           => Environment.reportErrorAndAbort(msg)
    }
    val lit = sc.value.map(_.parts.toList) match {
      case Some(List(single)) => single
      case Some(other)        =>
        abort(s"""$what"..." accepts a single string literal, got ${other.size} parts - no interpolation allowed""")
      case None => abort(s"expected a string literal, term=${sc.plainPrint}")
    }
    validate(lit) match {
      case Right(valid) => valid
      case Left(errs)   =>
        abort(s"""invalid $what"..." literal "$lit":\n${errs.messages.map(m => s"  - $m").mkString("\n")}""")
    }
  }
}

final private[arch4s] class DslMacros(q: Quotes) extends hearth.MacroCommonsScala3(using q), DslMacrosImpl

private[arch4s] object DslMacros:
  def pkgImpl(sc: scala.quoted.Expr[StringContext])(using q: Quotes): scala.quoted.Expr[arch4s.core.Package] =
    new DslMacros(q).pkgImpl(sc)

  def theClassLiteralImpl(sc: scala.quoted.Expr[StringContext])(using q: Quotes): scala.quoted.Expr[TypeRoot] =
    new DslMacros(q).theClassLiteralImpl(sc)

  def typeNameImpl(sc: scala.quoted.Expr[StringContext])(using q: Quotes): scala.quoted.Expr[arch4s.core.TypeName] =
    new DslMacros(q).typeNameImpl(sc)

  def methodImpl(sc: scala.quoted.Expr[StringContext])(using q: Quotes): scala.quoted.Expr[arch4s.core.MethodName] =
    new DslMacros(q).methodImpl(sc)

  def theClassImpl[T: scala.quoted.Type](using q: Quotes): scala.quoted.Expr[TypeRoot] =
    new DslMacros(q).theClassImpl[T]
end DslMacros
