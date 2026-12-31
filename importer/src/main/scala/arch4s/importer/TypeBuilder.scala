package arch4s.importer

import arch4s.core.*

import scala.collection.mutable
import scala.quoted.Quotes

private[importer] object Names:
  /** Tasty binary-ish names to model names: module class `Foo$` -> `Foo`, nested `Outer$Inner` -> `Outer.Inner`, opaque
    * owned by a module `Ids$.UserId` -> `Ids.UserId`. Top-level definitions live in the compiler's synthetic per-file
    * package object `<file>$package`, which is stripped so `app.domain.Foo$package.Bar` reads as `app.domain.Bar`, the
    * way it is written in the source. (Replacing `$` before collapsing `$.` would produce a double dot - hence the
    * order.)
    */
  def normalize(fullName: String): String =
    val noModule = if fullName.endsWith("$") then fullName.dropRight(1) else fullName
    val noPackageObject = noModule.replaceAll("\\.[^.]*\\$package\\$?(?=\\.|$)", "")
    var out = noPackageObject.replace("$.", ".").replace('$', '.')
    while out.contains("..") do out = out.replace("..", ".")
    // the compiler's internal class for varargs; the method body sees a Seq
    if out == "scala.<repeated>" then "scala.collection.immutable.Seq" else out

  /** Normalizes a type as printed by `TypeRepr.show` (member signatures, return/parameter types) to the same spelling
    * the dependency model uses for `TypeRef`s.
    */
  def normalizeShown(shown: String): String = normalize(shown)

private object TypeBuilder:
  def build(using q: Quotes)(cd: q.reflect.ClassDef, sourceFile: Option[String] = None): ScalaType =
    import q.reflect.*
    import arch4s.core.TypeRef // shadow reflect.TypeRef: the model reference type
    val sym = cd.symbol
    val ref = Target.ofSymbol(sym).ref
    val deps = mutable.ListBuffer[Dependency]()
    val companionDeps = mutable.ListBuffer[Dependency]()

    // positions are taken from the tasty file being inspected: symbols unpickled from another
    // file while this one is inspected would otherwise carry the wrong source file
    given Option[String] = sourceFile

    // inheritance edges from the parents clause
    cd.parents.foreach { p =>
      parentClassRef(p).foreach(t => deps += typeEdge(ref, t, DepKind.Inheritance, treePos(p)))
    }
    // annotation edges on the class itself
    deps ++= annotationEdges(sym, ref)
    val classAnnotations = sym.annotations.flatMap(annotationRef)

    // walk the body to find member-level dependencies
    BodyWalker.walk(cd, ref, deps, companionDeps, sourceFile)

    ScalaType(
      ref = ref,
      packageName = packageOf(sym),
      flags = classFlags(sym),
      annotations = classAnnotations.distinctBy(_.ref),
      parents = cd.parents.flatMap(parentClassRef).map(_.ref).distinct,
      members = collectMembers(sym, ref),
      dependencies = distinctEdges(deps.toList),
      pos = symbolPos(sym),
      companionDependencies = distinctEdges(companionDeps.toList)
    )

  /** Builds the entry of an opaque type: its flags, annotations, underlying type and the types its definition mentions.
    * Everything it can do lives in its companion, which is merged in by the collector.
    */
  def buildOpaque(using q: Quotes)(td: q.reflect.TypeDef, sourceFile: Option[String]): ScalaType =
    import q.reflect.*
    val sym = td.symbol
    val ref = Target.ofSymbol(sym).ref
    val deps = mutable.ListBuffer[Dependency]()
    given Option[String] = sourceFile

    // `opaque type Box[A] = List[A]` is a type lambda - the underlying type is its result
    def result(tp: TypeRepr): TypeRepr = tp match
      case TypeLambda(_, _, res) => result(res)
      case other                 => other
    val underlying = result(sym.typeRef.translucentSuperType)

    deps ++= annotationEdges(sym, ref)
    // the definition's tree covers bounds and type arguments; with declared bounds (`<: B = C`) it does not
    // expose the alias, so the underlying type is recorded separately as well
    BodyWalker.walk(td, ref, deps, mutable.ListBuffer(), sourceFile)
    BodyWalker.typeEdges(underlying, ref, treePos(td)).foreach(deps += _)

    ScalaType(
      ref = ref,
      packageName = packageOf(sym),
      flags = visibilityFlags(sym) + TypeFlag.Opaque,
      annotations = sym.annotations.flatMap(annotationRef).distinctBy(_.ref),
      parents = Nil,
      members = Nil,
      dependencies = distinctEdges(deps.toList),
      pos = symbolPos(sym),
      underlying = Target.ofType(underlying).map(_.ref)
    )
  end buildOpaque

  /** Edges that differ only in their position are one edge; the first position is kept. */
  def distinctEdges(deps: List[Dependency]): List[Dependency] = deps.distinctBy(_.copy(pos = None))

  private def typeEdge(ref: TypeRef, target: Target, kind: DepKind, pos: Option[SourcePos]): Dependency =
    Dependency(ref, None, target.ref, kind, pos, toCompanion = target.module)

  private def annotationEdges(using
      q: Quotes
  )(sym: q.reflect.Symbol, ref: TypeRef)(using
      sourceFile: Option[String]
  ): List[Dependency] =
    for
      a <- sym.annotations
      t <- Target.ofType(a.tpe) if !t.isCompilerInternal
    yield typeEdge(ref, t, DepKind.Annotation, treePos(a))

  private def packageOf(using q: Quotes)(sym: q.reflect.Symbol): String =
    import q.reflect.*
    import arch4s.core.TypeRef // shadow reflect.TypeRef: the model reference type
    var o = sym.maybeOwner
    while o.exists && !o.flags.is(Flags.Package) do o = o.maybeOwner
    if o.exists then o.fullName else ""

  private def symbolPos(using q: Quotes)(sym: q.reflect.Symbol)(using sourceFile: Option[String]): Option[SourcePos] =
    import q.reflect.*
    import arch4s.core.TypeRef // shadow reflect.TypeRef: the model reference type
    sym.pos.flatMap(p => scala.util.Try(SourcePos(sourceFile.getOrElse(p.sourceFile.path), p.startLine + 1)).toOption)

  private def treePos(using q: Quotes)(tree: q.reflect.Tree)(using sourceFile: Option[String]): Option[SourcePos] =
    import q.reflect.*
    import arch4s.core.TypeRef // shadow reflect.TypeRef: the model reference type
    scala.util.Try {
      val p = tree.pos
      SourcePos(sourceFile.getOrElse(p.sourceFile.path), p.startLine + 1)
    }.toOption

  private def parentClassRef(using q: Quotes)(tree: q.reflect.Tree): Option[Target] =
    import q.reflect.*
    import arch4s.core.TypeRef // shadow reflect.TypeRef: the model reference type
    tree match
      case tt: TypeTree        => Target.ofType(tt.tpe)
      case Apply(fun, _)       => parentClassRef(fun)
      case Select(New(tpt), _) => Target.ofType(tpt.tpe)
      case sel: Select         => Target.ofType(sel.tpe)
      case _                   => None

  private def classFlags(using q: Quotes)(sym: q.reflect.Symbol): Set[TypeFlag] =
    import q.reflect.*
    import arch4s.core.TypeRef // shadow reflect.TypeRef: the model reference type
    val f = sym.flags
    val b = Set.newBuilder[TypeFlag]
    if f.is(Flags.Trait) then b += TypeFlag.Trait
    if f.is(Flags.Abstract) then b += TypeFlag.Abstract
    if f.is(Flags.Final) then b += TypeFlag.Final
    if f.is(Flags.Case) then b += TypeFlag.Case
    if f.is(Flags.Sealed) then b += TypeFlag.Sealed
    if f.is(Flags.Enum) then b += TypeFlag.Enum
    if f.is(Flags.Module) then b += TypeFlag.Object
    if f.is(Flags.Given) then b += TypeFlag.Given
    b.result() ++ visibilityFlags(sym)

  private def visibilityFlags(using q: Quotes)(sym: q.reflect.Symbol): Set[TypeFlag] =
    import q.reflect.*
    val f = sym.flags
    val b = Set.newBuilder[TypeFlag]
    // qualified private/protected (`private[db]`) is recorded via privateWithin, not the Private flag
    if f.is(Flags.Private) || sym.privateWithin.nonEmpty then b += TypeFlag.Private
    if f.is(Flags.Protected) then b += TypeFlag.Protected
    b.result()

  private def memberFlags(using q: Quotes)(f: q.reflect.Flags): Set[MemberFlag] =
    import q.reflect.*
    import arch4s.core.TypeRef // shadow reflect.TypeRef: the model reference type
    val b = Set.newBuilder[MemberFlag]
    if f.is(Flags.Final) then b += MemberFlag.Final
    if f.is(Flags.Private) then b += MemberFlag.Private
    if f.is(Flags.Protected) then b += MemberFlag.Protected
    if f.is(Flags.Mutable) then b += MemberFlag.Mutable
    if f.is(Flags.Lazy) then b += MemberFlag.Lazy
    if f.is(Flags.Override) || f.is(Flags.AbsOverride) then b += MemberFlag.Override
    if f.is(Flags.Abstract) || f.is(Flags.AbsOverride) then b += MemberFlag.Abstract
    if f.is(Flags.Given) then b += MemberFlag.Given
    if f.is(Flags.ExtensionMethod) then b += MemberFlag.Extension
    if f.is(Flags.Inline) then b += MemberFlag.Inline
    // compiler-generated members that are still listed (e.g. the super accessor of an
    // `abstract override` member) are marked Synthetic instead of being dropped
    if f.is(Flags.Synthetic) || f.is(Flags.Artifact) then b += MemberFlag.Synthetic
    b.result()

  private def collectMembers(using
      q: Quotes
  )(sym: q.reflect.Symbol, ref: TypeRef)(using
      sourceFile: Option[String]
  ): List[Member] =
    import q.reflect.*
    import arch4s.core.TypeRef // shadow reflect.TypeRef: the model reference type
    val all = sym.primaryConstructor :: (sym.declaredMethods ++ sym.declaredFields)
    all.filter(s => s.exists && !s.flags.is(Flags.Synthetic)).map { s =>
      val (kind, signature, returnType, parameterTypes) = s.tree match
        case dd: DefDef =>
          val allParams = dd.paramss.flatMap(_.params)
          val termParams = allParams.collect { case vd: ValDef => vd }
          val typeParams = allParams.collect { case td: TypeDef => td.name }
          val kind =
            if s.isClassConstructor then MemberKind.Constructor
            else if s.flags.is(Flags.ExtensionMethod) then MemberKind.Extension
            else MemberKind.Method
          val tparams = if typeParams.isEmpty then "" else typeParams.mkString("[", ", ", "]")
          (
            kind,
            s"${dd.name}$tparams(${termParams.map(p => s"${p.name}: ${Names.normalizeShown(p.tpt.tpe.show)}").mkString(", ")}): ${Names.normalizeShown(dd.returnTpt.tpe.show)}",
            Some(Names.normalizeShown(dd.returnTpt.tpe.show)),
            termParams.map(p => Names.normalizeShown(p.tpt.tpe.show))
          )
        case vd: ValDef =>
          val kind = if s.flags.is(Flags.Mutable) then MemberKind.Var else MemberKind.Val
          (
            kind,
            s"${vd.name}: ${Names.normalizeShown(vd.tpt.tpe.show)}",
            Some(Names.normalizeShown(vd.tpt.tpe.show)),
            Nil
          )
        case _ =>
          (MemberKind.Method, s.name, None, Nil)
      Member(
        name = s.name,
        kind = kind,
        owner = ref,
        signature = signature,
        returnType = returnType,
        parameterTypes = parameterTypes,
        flags = memberFlags(s.flags),
        annotations = s.annotations
          .flatMap(annotationRef)
          .filterNot(a => a.ref.fullName == "scala.throws" || a.ref.fullName == "scala.annotation.throws"),
        throwsClause = s.annotations.flatMap(a => throwsOf(a.tpe)),
        pos = symbolPos(s)
      )
    }

  /** Builds an [[AnnotationRef]] from an annotation tree: the annotation's type plus its constant arguments as (name,
    * text) pairs (named arguments carry their name; everything is rendered as source text).
    */
  private def annotationRef(using q: Quotes)(tree: q.reflect.Tree): Option[AnnotationRef] =
    import q.reflect.*
    import arch4s.core.TypeRef // shadow reflect.TypeRef: the model reference type
    val tpe = tree match
      case t: Term => t.tpe
      case _       => return None
    Target.ofType(tpe).filterNot(_.isCompilerInternal).map(_.ref).map { ref =>
      val args = tree match
        case Apply(_, args) =>
          args.map(argText).filterNot((_, text) => text.contains("$lessinit$greater$default$"))
        case _ => Nil
      AnnotationRef(ref, args)
    }

  private def argText(using q: Quotes)(tree: q.reflect.Tree): (Option[String], String) =
    import q.reflect.*
    tree match
      case NamedArg(name, arg) => Some(name) -> constText(arg)
      case arg                 => None -> constText(arg)

  private def constText(using q: Quotes)(tree: q.reflect.Tree): String =
    import q.reflect.*
    tree match
      case Literal(c)      => constantText(c)
      case Typed(arg, _)   => constText(arg)
      case Select(qual, _) => s"${constText(qual)}.${tree.symbol.name}"
      case _               => tree.show

  private def constantText(using q: Quotes)(c: q.reflect.Constant): String =
    import q.reflect.*
    c match
      case ClassOfConstant(tpe) => s"classOf[${Names.normalizeShown(tpe.show)}]"
      case _                    => String.valueOf(c.value)

  /** The text of an argument whose value is known at compile time (a literal, or a reference to a constant such as
    * `final val Code = "x"`), None for a computed one.
    */
  def constantArgument(using q: Quotes)(arg: q.reflect.Term): Option[String] =
    import q.reflect.*
    arg match
      case Literal(c)         => Some(constantText(c))
      case Typed(inner, _)    => constantArgument(inner)
      case Inlined(_, _, res) => constantArgument(res)
      case _                  =>
        arg.tpe.widenTermRefByName.dealias match
          case ConstantType(c) => Some(constantText(c))
          case _               => None

  /** The `@throws` annotation lives at `scala.throws` in Scala 3 (older alias: `scala.annotation.throws`). */
  private def isThrowsAnnotation(using q: Quotes)(tycon: q.reflect.TypeRepr): Boolean =
    import q.reflect.*
    import arch4s.core.TypeRef // shadow reflect.TypeRef: the model reference type
    val name = tycon.dealias.typeSymbol.fullName
    name == "scala.throws" || name == "scala.annotation.throws"

  /** Extracts exception types from `@throws[Exc]` annotations (applied type `throws[Exc]`). */
  private def throwsOf(using q: Quotes)(tp: q.reflect.TypeRepr): List[TypeRef] =
    import q.reflect.*
    import arch4s.core.TypeRef // shadow reflect.TypeRef: the model reference type
    tp.dealias match
      case AppliedType(tycon, args) if isThrowsAnnotation(tycon) =>
        args.flatMap(Target.ofType(_)).map(_.ref)
      case _ => Nil
end TypeBuilder
