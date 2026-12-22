package arch4s.importer

import arch4s.core.*

import scala.collection.mutable
import scala.quoted.Quotes

/** Walks a class body tree and records outgoing dependencies, attributing them to the enclosing member (DefDef/ValDef)
  * when there is one.
  */
private object BodyWalker:
  def walk(using
      q: Quotes
  )(
      cd: q.reflect.ClassDef,
      origin: TypeRef,
      deps: mutable.ListBuffer[Dependency],
      sourceFile: Option[String] = None
  ): Unit =
    import q.reflect.*
    import arch4s.core.TypeRef // shadow reflect.TypeRef: the model reference type
    given Option[String] = sourceFile

    val traverser = new TreeTraverser:
      private var currentMember: Option[String] = None

      override def traverseTree(tree: Tree)(owner: Symbol): Unit =
        tree match
          // a named nested class has its own entry in the model - do not attribute its body to
          // this class; anonymous classes stay attributed to the enclosing member (they share
          // one model name per owner)
          case nested: ClassDef if nested.symbol != cd.symbol && !nested.symbol.isAnonymousClass =>
          case dd: DefDef                                                                        =>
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
            withMember(vd.symbol.name)(traverseTreeChildren(tree)(owner))
          case vd: ValDef =>
            traverseTreeChildren(tree)(owner)
          case tt: TypeTree =>
            collectType(tt.tpe, DepKind.TypeReference, posOf(tree))
          case ta: TypeApply =>
            ta.fun match
              case sel: Select if sel.name == "isInstanceOf" || sel.name == "asInstanceOf" =>
                ta.args.foreach(a => classRefOfType(a.tpe).foreach(t => add(t, DepKind.InstanceOf, posOf(tree))))
              case _ =>
            traverseTreeChildren(tree)(owner)
          case sel: Select =>
            recordTerm(sel.symbol, tree)
            traverseTreeChildren(tree)(owner)
          case id: Ident =>
            recordTerm(id.symbol, tree)
            traverseTreeChildren(tree)(owner)
          case n: New =>
            classRefOfType(n.tpt.tpe).foreach(t => add(t, DepKind.Instantiation, posOf(tree)))
            traverseTreeChildren(tree)(owner)
          case _ =>
            traverseTreeChildren(tree)(owner)

      private def withMember(name: String)(body: => Unit): Unit =
        val prev = currentMember
        currentMember = Some(name)
        try body
        finally currentMember = prev

      private def recordTerm(s: Symbol, tree: Tree): Unit =
        if s.exists && !s.flags.is(Flags.Synthetic) then
          // skip methods inherited from Any/Object (isInstanceOf, equals, ...): universal noise
          termTarget(s).filter(t => t.fullName != "java.lang.Object" && t.fullName != "scala.Any").foreach { t =>
            val kind =
              if s.isClassConstructor then DepKind.Instantiation
              else if s.flags.is(Flags.Method) then DepKind.Call
              else DepKind.FieldAccess
            add(t, kind, posOf(tree), Some(s.name))
          }

      /** The type a term symbol belongs to: the symbol itself for module classes (references to an object), otherwise
        * its owner - unless the owner is a package, `<root>`, `<special-ops>` or the synthetic per-file `$package`
        * object, which are not types.
        */
      private def termTarget(s: Symbol): Option[TypeRef] =
        if s.isClassDef then Some(TypeRef(Names.normalizeModuleClass(s.fullName)))
        else
          val o = s.maybeOwner
          if o.exists && o.isClassDef && !isPackageLike(o) then Some(TypeRef(Names.normalizeModuleClass(o.fullName)))
          else None

      private def isPackageLike(o: Symbol): Boolean =
        o.flags.is(Flags.Package) || (o.flags.is(Flags.Synthetic) && o.name.contains("$package"))

      private def collectType(tp: TypeRepr, kind: DepKind, pos: Option[SourcePos]): Unit =
        // opaque types first: dealias ignores the opaque scope and would erase the alias
        val ts0 = tp.typeSymbol
        if ts0.exists && ts0.flags.is(Flags.Opaque) then
          add(TypeRef(Names.normalizeOpaqueName(ts0.fullName)), kind, pos)
        val t = tp.dealias
        classRefOfType(t).foreach(tt => add(tt, kind, pos))
        t match
          case AppliedType(tycon, args) =>
            collectType(tycon, DepKind.TypeReference, pos)
            args.foreach(a => collectType(a, DepKind.TypeReference, pos))
          case AnnotatedType(under, annot) =>
            collectType(under, kind, pos)
            classRefOfType(annot.tpe).foreach(a => add(a, DepKind.Annotation, pos))
          case ByNameType(under) =>
            collectType(under, kind, pos)
          case TypeBounds(lo, hi) =>
            collectType(lo, kind, pos)
            collectType(hi, kind, pos)
          case AndType(l, r) =>
            collectType(l, kind, pos)
            collectType(r, kind, pos)
          case OrType(l, r) =>
            collectType(l, kind, pos)
            collectType(r, kind, pos)
          case TermRef(_, _) =>
            val ts = t.termSymbol
            if ts.exists then termTarget(ts).foreach(t => add(t, DepKind.TypeReference, pos))
          case _ =>

      private def add(
          target: TypeRef,
          kind: DepKind,
          pos: Option[SourcePos],
          targetMember: Option[String] = None
      ): Unit =
        if target != origin then deps += Dependency(origin, currentMember, target, kind, pos, targetMember)

      private def posOf(tree: Tree)(using sourceFile: Option[String]): Option[SourcePos] =
        scala.util.Try {
          val p = tree.pos
          SourcePos(sourceFile.getOrElse(p.sourceFile.path), p.startLine + 1)
        }.toOption

      private def classRefOfType(tp: TypeRepr): Option[TypeRef] =
        val ts0 = tp.typeSymbol
        if ts0.exists && ts0.flags.is(Flags.Opaque) then return Some(TypeRef(Names.normalize(ts0.fullName)))
        val t = tp.dealias
        t.classSymbol.filter(_.exists) match
          case Some(s) => Some(TypeRef(Names.normalizeModuleClass(s.fullName)))
          case None    =>
            val ts = t.typeSymbol
            if ts.exists && ts.isClassDef then Some(TypeRef(Names.normalizeModuleClass(ts.fullName))) else None

    traverser.traverseTree(cd)(cd.symbol)
end BodyWalker
