package arch4s.importer

import arch4s.core.*

import scala.collection.mutable
import scala.quoted.Quotes

/** Walks the definition of a class or an opaque type and records outgoing dependencies, attributing them to the
  * enclosing member (DefDef/ValDef) when there is one, and to the calls whose lambda or by-name argument they sit in.
  */
private object BodyWalker:
  /** @param deps
    *   receives the edges to other types
    * @param companionDeps
    *   receives the edges to the companion of the walked type
    */
  def walk(using
      q: Quotes
  )(
      cd: q.reflect.Definition,
      origin: TypeRef,
      deps: mutable.ListBuffer[Dependency],
      companionDeps: mutable.ListBuffer[Dependency],
      sourceFile: Option[String]
  ): Unit =
    import q.reflect.*
    import arch4s.core.TypeRef // shadow reflect.TypeRef: the model reference type
    given Option[String] = sourceFile
    val fromModule = cd.symbol.flags.is(Flags.Module)

    val traverser = new TreeTraverser:
      private var currentMember: Option[String] = None
      private var enclosing: List[EnclosingCall] = Nil

      override def traverseTree(tree: Tree)(owner: Symbol): Unit =
        tree match
          // a named nested class has its own entry in the model - do not attribute its body to
          // this class; anonymous classes stay attributed to the enclosing member (they share
          // one model name per owner)
          case nested: ClassDef if nested.symbol != cd.symbol && !nested.symbol.isAnonymousClass =>
          // so does an opaque type
          case td: TypeDef if td.symbol != cd.symbol && td.symbol.flags.is(Flags.Opaque) =>
          case dd: DefDef                                                                =>
            // only members owned by the walked class start a new member; lambdas, local defs and
            // methods of nested classes belong to the enclosing member. Synthetic members
            // (case-class copy/accessors, writeReplace, ...) are skipped entirely: their edges
            // only repeat what the real members already record.
            if dd.symbol.maybeOwner == cd.symbol then
              if dd.symbol.flags.is(Flags.Synthetic) then ()
              else withMember(dd.symbol.name)(traverseTreeChildren(tree)(owner))
            else traverseTreeChildren(tree)(owner)
          // a class-level field starts a new member; a method *parameter* (ValDef owned by a DefDef)
          // must not - its type references belong to the enclosing method
          case vd: ValDef if vd.symbol.maybeOwner == cd.symbol =>
            val flags = vd.symbol.flags
            // the module val of a nested object (the object has its own entry) and the `$values` array of an enum
            // are not members of the source
            if flags.is(Flags.Module) || vd.symbol.name == "$values" then ()
            // the field of an anonymous constructor parameter (`using Clock`, `A: Ordering`)
            else if flags.is(Flags.Synthetic) && flags.is(Flags.ParamAccessor) then
              withMember("<init>")(traverseTreeChildren(tree)(owner))
            else withMember(vd.symbol.name)(traverseTreeChildren(tree)(owner))
          case vd: ValDef =>
            traverseTreeChildren(tree)(owner)
          case tt: TypeTree =>
            typeTargets(tt.tpe, DepKind.TypeReference).foreach((t, kind) => add(t, kind, posOf(tree)))
          case ap: Apply =>
            traverseCall(ap)(owner)
          case ta: TypeApply =>
            ta.fun match
              case sel: Select if sel.name == "isInstanceOf" || sel.name == "asInstanceOf" =>
                ta.args.foreach(a => Target.ofType(a.tpe).foreach(t => add(t, DepKind.InstanceOf, posOf(tree))))
              case _ =>
            traverseTreeChildren(tree)(owner)
          case sel: Select =>
            recordTerm(sel.symbol, tree)
            traverseTreeChildren(tree)(owner)
          case id: Ident =>
            recordTerm(id.symbol, tree)
            traverseTreeChildren(tree)(owner)
          case n: New =>
            Target.ofType(n.tpt.tpe).foreach(t => add(t, DepKind.Instantiation, posOf(tree)))
            traverseTreeChildren(tree)(owner)
          case _ =>
            traverseTreeChildren(tree)(owner)

      private def withMember(name: String)(body: => Unit): Unit =
        val prev = currentMember
        currentMember = Some(name)
        try body
        finally currentMember = prev

      /** Traverses `callee[T](a)(b)` as one call: the callee gets all the arguments, and what its lambda and by-name
        * arguments contain is enclosed by it.
        */
      private def traverseCall(ap: Apply)(owner: Symbol): Unit =
        def unfold(t: Term, argLists: List[Apply], typeArgs: List[TypeTree]): (Term, List[Apply], List[TypeTree]) =
          t match
            case a @ Apply(fun, _)     => unfold(fun, a :: argLists, typeArgs)
            case TypeApply(fun, targs) => unfold(fun, argLists, targs ++ typeArgs)
            case _                     => (t, argLists, typeArgs)
        val (callee, argLists, typeArgs) = unfold(ap, Nil, Nil)
        val lists = argLists.map(a => (a.args, methodType(a)))
        val arguments = lists.filterNot((_, tp) => tp.exists(_.isImplicit)).flatMap(argumentsOf(_, _))
        callee match
          case _: Select | _: Ident =>
            recordTerm(callee.symbol, callee, arguments)
            traverseTreeChildren(callee)(owner)
          case _ => traverseTree(callee)(owner)
        typeArgs.foreach(traverseTree(_)(owner))
        val call = enclosingCall(callee.symbol)
        lists.foreach { (args, tp) =>
          val byName = tp.fold(Nil)(_.paramTypes.map { case ByNameType(_) => true; case _ => false })
          args.zip(byName.iterator ++ Iterator.continually(false)).foreach { (arg, isByName) =>
            if isByName then withEnclosing(call)(traverseTree(arg)(owner))
            else traverseArgument(arg, call)(owner)
          }
        }

      private def methodType(ap: Apply): Option[MethodType] =
        ap.fun.tpe.widen match
          case mt: MethodType => Some(mt)
          case _              => None

      /** Traverses a by-value argument: it is evaluated before the call, except for the body of a lambda. */
      private def traverseArgument(arg: Tree, call: Option[EnclosingCall])(owner: Symbol): Unit =
        arg match
          case NamedArg(_, value)                 => traverseArgument(value, call)(owner)
          case Block(List(_: DefDef), _: Closure) => withEnclosing(call)(traverseTree(arg)(owner))
          case Block(stats, result)               =>
            stats.foreach(traverseTree(_)(owner))
            traverseArgument(result, call)(owner)
          case Typed(value, tpt) =>
            traverseArgument(value, call)(owner)
            traverseTree(tpt)(owner)
          case Repeated(elems, tpt) =>
            elems.foreach(traverseArgument(_, call)(owner))
            traverseTree(tpt)(owner)
          case If(cond, thenp, elsep) =>
            traverseTree(cond)(owner)
            traverseArgument(thenp, call)(owner)
            traverseArgument(elsep, call)(owner)
          case _ => traverseTree(arg)(owner)

      private def argumentsOf(args: List[Term], tp: Option[MethodType]): List[(Option[String], Option[String])] =
        val names = tp.fold(Nil)(_.paramNames)
        // once an argument is left out, the position no longer identifies the ones after it - name them
        var positional = true
        args.zipWithIndex.flatMap { (arg, i) =>
          arg match
            case a if a.symbol.exists && a.symbol.name.contains("$default$") =>
              positional = false
              Nil
            case NamedArg(name, value)        => List(Some(name) -> TypeBuilder.constantArgument(value))
            case Typed(Repeated(elems, _), _) => elems.map(e => None -> TypeBuilder.constantArgument(e))
            case Repeated(elems, _)           => elems.map(e => None -> TypeBuilder.constantArgument(e))
            case a                            =>
              List((if positional then None else names.lift(i)) -> TypeBuilder.constantArgument(a))
        }

      /** The call as seen by what it encloses. Unlike a dependency target, a top-level method counts too: its owner is
        * the package.
        */
      private def enclosingCall(s: Symbol): Option[EnclosingCall] =
        Option.when(s.exists)(s.maybeOwner).filter(o => o.exists && (o.isClassDef || o.flags.is(Flags.Package))).map {
          o => EnclosingCall(Target.ofSymbol(o).ref, s.name)
        }

      private def withEnclosing(call: Option[EnclosingCall])(body: => Unit): Unit =
        val prev = enclosing
        enclosing = call.toList ++ enclosing
        try body
        finally enclosing = prev

      /** `Foo(...)` for a case class: a synthetic method, but the usual way to instantiate one. */
      private def isCaseClassApply(s: Symbol): Boolean =
        s.name == "apply" && s.maybeOwner.exists && s.maybeOwner.companionClass.flags.is(Flags.Case)

      private def recordTerm(s: Symbol, tree: Tree, arguments: List[(Option[String], Option[String])] = Nil): Unit =
        if s.exists && (!s.flags.is(Flags.Synthetic) || isCaseClassApply(s)) then
          // skip methods inherited from Any/Object (isInstanceOf, equals, ...): universal noise
          termTarget(s).filter(t => t.ref.fullName != "java.lang.Object" && t.ref.fullName != "scala.Any").foreach {
            t =>
              val kind =
                if s.isClassConstructor then DepKind.Instantiation
                else if s.flags.is(Flags.Method) then DepKind.Call
                else DepKind.FieldAccess
              add(t, kind, posOf(tree), Some(s.name), arguments)
          }

      private def add(
          target: Target,
          kind: DepKind,
          pos: Option[SourcePos],
          targetMember: Option[String] = None,
          arguments: List[(Option[String], Option[String])] = Nil
      ): Unit =
        def edge = Dependency(
          origin,
          currentMember,
          target.ref,
          kind,
          pos,
          targetMember,
          enclosing,
          arguments,
          toCompanion = target.module
        )
        if target.ref != origin then deps += edge
        else if target.module != fromModule then companionDeps += edge

      private def posOf(tree: Tree)(using sourceFile: Option[String]): Option[SourcePos] =
        scala.util.Try {
          val p = tree.pos
          SourcePos(sourceFile.getOrElse(p.sourceFile.path), p.startLine + 1)
        }.toOption

    traverser.traverseTree(cd)(cd.symbol)
  end walk

  /** Edges from `origin` to every type mentioned in `tp`. */
  def typeEdges(using
      q: Quotes
  )(tp: q.reflect.TypeRepr, origin: TypeRef, pos: Option[SourcePos]): List[Dependency] =
    typeTargets(tp, DepKind.TypeReference).collect {
      case (t, kind) if t.ref != origin => Dependency(origin, None, t.ref, kind, pos, toCompanion = t.module)
    }

  /** The type a term symbol belongs to: the symbol itself for module classes (references to an object), otherwise its
    * owner - unless the owner is a package, `<root>`, `<special-ops>` or the synthetic per-file `$package` object,
    * which are not types.
    */
  private def termTarget(using q: Quotes)(s: q.reflect.Symbol): Option[Target] =
    if s.isClassDef then Some(Target.ofSymbol(s))
    else Some(s.maybeOwner).filter(o => o.exists && o.isClassDef && !isPackageLike(o)).map(Target.ofSymbol(_))

  private def isPackageLike(using q: Quotes)(o: q.reflect.Symbol): Boolean =
    import q.reflect.*
    o.flags.is(Flags.Package) || (o.flags.is(Flags.Synthetic) && o.name.contains("$package"))

  /** Every type mentioned in `tp`, with the kind of the edge to it. */
  private def typeTargets(using q: Quotes)(tp: q.reflect.TypeRepr, kind: DepKind): List[(Target, DepKind)] =
    import q.reflect.*
    // for an opaque type this is the type itself: dealias ignores the opaque scope and would erase the alias
    val self = Target.ofType(tp).map(_ -> kind).toList
    val t = tp.dealias
    self ++ (t match
      case AppliedType(tycon, args) =>
        typeTargets(tycon, DepKind.TypeReference) ++ args.flatMap(typeTargets(_, DepKind.TypeReference))
      case AnnotatedType(under, annot) =>
        typeTargets(under, kind) ++
          Target.ofType(annot.tpe).filterNot(_.isCompilerInternal).map(_ -> DepKind.Annotation)
      case ByNameType(under)  => typeTargets(under, kind)
      case TypeBounds(lo, hi) => typeTargets(lo, kind) ++ typeTargets(hi, kind)
      case AndType(l, r)      => typeTargets(l, kind) ++ typeTargets(r, kind)
      case OrType(l, r)       => typeTargets(l, kind) ++ typeTargets(r, kind)
      case TermRef(_, _)      =>
        Some(t.termSymbol).filter(_.exists).flatMap(termTarget(_)).map(_ -> DepKind.TypeReference).toList
      case _ => Nil)
  end typeTargets
end BodyWalker
