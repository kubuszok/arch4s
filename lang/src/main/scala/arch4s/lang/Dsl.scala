package arch4s.lang

import arch4s.core.{ExactPackage, MemberKind, MethodName, Package, ScalaType, TypeFlag, TypeName}

import hearth.{CrossMacro, CrossMacroBundle}

import scala.annotation.targetName
import scala.language.dynamics
import scala.collection.mutable

object dsl:
  /** Entry points of the rule DSL. Usage (braceless or with braces) - one import is the whole DSL:
    * {{{
    * import arch4s.lang.*
    *
    * val rule = types.should:
    *   in(pkg"com.myapp..web"):
    *     not(access(types in pkg"com.myapp..infra"))
    *     access(types in pkg"com.myapp..service")
    * }}}
    *
    * The body of `should` is a context function (`RuleScope ?=> Unit`), so no `_.` lambdas are needed: the DSL verbs
    * below are defs whose `using RuleScope` parameter is filled by that context function, which makes them callable
    * bare inside the block.
    *
    * Names are opaque validated types (`Package`, `TypeName`): `pkg"..."`/`theType"..."`/`typeName"..."`/ `method"..."`
    * literals are checked at compile time (macros in `DslMacros`, Hearth-based, work on JVM/JS/Native);
    * `Package("...")`/`TypeName("...")` validate at runtime.
    *
    * Additional entry points: `noTypes.should:` (inverted - `access` becomes a prohibition),
    * `theType[com.x.Foo].should:` (rule about one class - a macro, no `ClassTag` needed for concrete types), and
    * `priority(Priority.HIGH).types.should:`.
    */
  val types: TypesRoot = new TypesRoot

  /** Inverted entry point: `noTypes.should: in(p): access(q)` means "no class in p may access q" (ArchUnit's
    * `noTypes()`).
    */
  val noTypes: TypesRoot = new TypesRoot(invert = true)

  /** Entry point and selector for a single class/type - the Scala replacement for Java's `Foo.class`:
    * `theType[com.x.Foo].should: ...` as a rule root, `access(theType[com.x.Foo])` as a selector. It is a macro (no
    * `ClassTag` needed): for a concrete `T` the model name is computed at compile time - primitives (`theType[Int]`),
    * arrays (`theType[Array[String]]`) and objects map to their model names (`scala.Int`, `scala.Array`, ...), and
    * opaque types keep their own name (unlike `ClassTag`, which erases them). If `T` contains abstract type parameters
    * (e.g. `theType[Foo[A]]` in a generic method), the name is resolved at runtime from a `ClassTag[T]` (add
    * `using ClassTag[T]` there). The literal spelling is `theType"com.x.Foo"`.
    */
  @CrossMacro
  def theType[T]: TypeRoot = CrossMacroBundle[DslMacros](_.theClassImpl[T])

  /** Entry point to set the rule priority: `priority(Priority.HIGH).types.should: ...`. */
  def priority(p: Priority): PriorityRoot = new PriorityRoot(p)

  final class PriorityRoot(p: Priority):
    def types: TypesRoot = new TypesRoot(priority = p)
    def noTypes: TypesRoot = new TypesRoot(invert = true, priority = p)
    inline def theType[T]: TypeRoot =
      new TypeRoot(dsl.theType[T].typeName, priority = p)
  end PriorityRoot

  class TypesRoot(
      invert: Boolean = false,
      typeName: Option[TypeName] = None,
      priority: Priority = Priority.MEDIUM
  ):
    /** `types in pkg"com.myapp..web"` - compile-time validated package pattern. Overloads share erasure, disambiguated
      * with `@targetName`.
      */
    @targetName("inPkg")
    infix def in(p: Package): TypeSelector = TypeSelector.all.in(p)

    /** `types in typeName"com.myapp.Foo"` - exact type by name. */
    @targetName("inTypeName")
    infix def in(t: TypeName): TypeSelector = TypeSelector.all.in(t)

    /** `types in theType[com.myapp.Foo]` / `types in theType"com.myapp.Foo"` - exact class from a root. */
    infix def in(r: TypesRoot): TypeSelector =
      r.selectedType.map(TypeSelector.all.in(_)).getOrElse(TypeSelector.all)

    /** `types in exactly(pkg"com.myapp.orders")` - only that one package, without its sub-packages. */
    @targetName("inExactPackage")
    infix def in(ep: ExactPackage): TypeSelector = TypeSelector.all.in(ep)

    def that(p: ScalaType => Boolean, predicateDescription: String): TypeSelector =
      TypeSelector.all.that(p, predicateDescription)

    /** `types.haveNameMatching("Repository$")` - shorthand for a selector on the root. */
    def haveNameMatching(regex: String): TypeSelector = TypeSelector.all.haveNameMatching(regex)

    /** `types.annotatedWith(typeName"...")` - shorthand for a selector on the root. */
    def annotatedWith(annotation: TypeName): TypeSelector = TypeSelector.all.annotatedWith(annotation)

    /** `types.withFlag(TypeFlag.Case)` - shorthand for a selector on the root. */
    def withFlag(flag: TypeFlag): TypeSelector = TypeSelector.all.withFlag(flag)

    /** The single class this root is restricted to, if any (`theType[T]`). */
    def selectedType: Option[TypeName] = typeName

    def should(body: RuleScope ?=> Unit): ArchRule = RuleBuilder.build(body, invert, typeName, priority)
  end TypesRoot

  /** The root returned by `theType[T]` / `theType"..."`: usable as a rule root (`theType[Foo].should: ...`), as a
    * selector (`access(theType[Foo])`, `types in theType[Foo]`), and - via `scala.Dynamic` - for member selection:
    * `theType[Foo].greet` is a validated [[MethodName]] `com.example.Foo.greet`.
    */
  final class TypeRoot(val typeName: TypeName, priority: Priority = Priority.MEDIUM)
      extends TypesRoot(typeName = Some(typeName), priority = priority)
      with scala.Dynamic:
    def selectDynamic(name: String): MethodName = MethodName(s"${typeName.value}.$name")
    def applyDynamic(name: String)(args: Any*): Nothing =
      throw IllegalArgumentException(
        s"theType[${typeName.value}].$name(...) is not supported - use theType[${typeName.value}].$name for the member reference"
      )
  end TypeRoot

  // ---- DSL verbs, callable bare inside a `should` block (their `using RuleScope` is
  // ---- filled by the block's context function) ----

  /** Segment verb with a validated pattern: `in(pkg"com.myapp..web"): ...`. Overloads share erasure, disambiguated with
    * `@targetName`.
    */
  @targetName("inPkg")
  def in(p: Package)(body: RuleScope ?=> Unit)(using s: RuleScope): Unit =
    s.inPackageSegment(p)(body)

  /** Segment verb for one exact type: `in(typeName"com.myapp.Foo"): ...`. */
  @targetName("inTypeName")
  def in(t: TypeName)(body: RuleScope ?=> Unit)(using s: RuleScope): Unit =
    s.inTypeSegment(t)(body)

  /** Segment verb for one exact class root: `in(theType[com.myapp.Foo]): ...` / `in(theType"com.myapp.Foo"): ...`. */
  def in(r: TypesRoot)(body: RuleScope ?=> Unit)(using s: RuleScope): Unit =
    r.selectedType.fold(())(t => s.inTypeSegment(t)(body))

  /** Segment verb for a selector: `in((types in pkg"app..").haveNameMatching("Repository$")): ...` - the rule's
    * subjects are chosen with any [[TypeSelector]] (ArchUnit's `classes().that()...should()`).
    */
  def in(sel: TypeSelector)(body: RuleScope ?=> Unit)(using s: RuleScope): Unit =
    s.inSelectorSegment(sel)(body)

  /** Segment verb for exactly one package, without its sub-packages: `in(exactly(pkg"app.orders")): ...`. */
  @targetName("inExactPackage")
  def in(ep: ExactPackage)(body: RuleScope ?=> Unit)(using s: RuleScope): Unit =
    s.inExactSegment(ep)(body)

  /** `exactly(pkg"app.orders")` - exact package match: only that package, not its sub-packages. */
  def exactly(p: Package): ExactPackage = ExactPackage(p.value)

  /** "May only access" that also checks targets outside the imported model (ArchUnit's
    * `onlyDependOnClassesThat().resideInAnyPackage(...)`): `in(pkg"app.domain"): onlyAccess(types in pkg"java..", types
    * in pkg"scala..")`.
    */
  def onlyAccess(targets: TypeSelector*)(using s: RuleScope): Unit =
    s.registerOnlyAccess(targets.toList)

  def access(target: TypeSelector)(using s: RuleScope): Unit =
    s.registerAccess(
      Directive(target, s.currentOriginKinds, s.currentOriginMember, enclosedBy = s.currentEnclosingCalls)
    )

  /** Access restricted to one target member: `not(access(method"app.mail.Mailer.send"))` - the dotted form targets the
    * member of that type, a simple name targets that member of any accessed type (ArchUnit's
    * `callMethod(...)`/`accessField(...)`).
    */
  def access(m: MethodName)(using s: RuleScope): Unit =
    val target = m.ownerName.fold(TypeSelector.all)(o => TypeSelector.all.in(TypeName(o)))
    s.registerAccess(
      Directive(
        target,
        s.currentOriginKinds,
        s.currentOriginMember,
        targetMember = Some(MethodName(m.simpleName)),
        enclosedBy = s.currentEnclosingCalls
      )
    )

  def not(body: => Unit)(using s: RuleScope): Unit =
    s.negate(body)

  def onlyBeAccessedBy(targets: TypeSelector*)(using s: RuleScope): Unit =
    s.registerOnlyBeAccessedBy(targets.toList)

  /** Restricts access directives inside the block to dependencies originating from methods. */
  def methods(body: RuleScope ?=> Unit)(using s: RuleScope): Unit =
    s.withOriginKinds(Set(MemberKind.Method, MemberKind.Extension))(body)

  /** Restricts access directives inside the block to dependencies originating from fields. */
  def fields(body: RuleScope ?=> Unit)(using s: RuleScope): Unit =
    s.withOriginKinds(Set(MemberKind.Val, MemberKind.Var))(body)

  /** Restricts access directives inside the block to dependencies originating from any member. */
  def members(body: RuleScope ?=> Unit)(using s: RuleScope): Unit =
    s.withOriginKinds(
      Set(MemberKind.Constructor, MemberKind.Method, MemberKind.Extension, MemberKind.Val, MemberKind.Var)
    )(body)

  /** Restricts access directives inside the block to dependencies originating from code units (methods, extensions,
    * constructors).
    */
  def codeUnits(body: RuleScope ?=> Unit)(using s: RuleScope): Unit =
    s.withOriginKinds(Set(MemberKind.Constructor, MemberKind.Method, MemberKind.Extension))(body)

  /** Restricts access directives inside the block to dependencies originating from one specific member, e.g.
    * `method(theType[WebController].handle): not(access(...))`.
    */
  def method(m: MethodName)(body: RuleScope ?=> Unit)(using s: RuleScope): Unit =
    s.withOriginMember(m)(body)

  /** Restricts access directives inside the block to dependencies that sit inside a call: in a lambda or a by-name
    * argument passed to `m`, at any depth. `inside(method"app.db.Transactor.inTransaction"): not(access(...))` applies
    * to the body of `transactor.inTransaction { ... }`, but not to the code before or after it. The dotted form names
    * the member of that type (or a top-level method of that package), a simple name matches that member of any type.
    * Nested `inside` blocks must all match.
    */
  def inside(m: MethodName)(body: RuleScope ?=> Unit)(using s: RuleScope): Unit =
    s.withEnclosingCall(m)(body)

  /** The context available inside a `should` block (provided as the context function's given). Users normally do not
    * touch this directly; they use the DSL verbs above.
    */
  trait RuleScope:
    def typesRoot: TypesRoot
    def currentOriginKinds: Set[MemberKind]
    def currentOriginMember: Option[MethodName]
    def currentEnclosingCalls: List[MethodName]
    def withOriginMember(m: MethodName)(body: RuleScope ?=> Unit): Unit
    def withEnclosingCall(m: MethodName)(body: RuleScope ?=> Unit): Unit
    def inPackageSegment(pattern: Package)(body: RuleScope ?=> Unit): Unit
    def inTypeSegment(name: TypeName)(body: RuleScope ?=> Unit): Unit
    def inSelectorSegment(sel: TypeSelector)(body: RuleScope ?=> Unit): Unit
    def inExactSegment(ep: ExactPackage)(body: RuleScope ?=> Unit): Unit
    def registerAccess(d: Directive): Unit
    def registerOnlyAccess(targets: List[TypeSelector]): Unit
    def registerOnlyBeAccessedBy(targets: List[TypeSelector]): Unit
    def negate(body: => Unit): Unit
    def withOriginKinds(kinds: Set[MemberKind])(body: RuleScope ?=> Unit): Unit
  end RuleScope

  /** A [[TypeSelector]] is also a rule root: `(types in pkg"app..").haveNameMatching("Repository$").should: ...`. */
  extension (sel: TypeSelector)
    def should(body: RuleScope ?=> Unit): ArchRule =
      RuleBuilder.build(body, invert = false, rootClassName = None, rootSelector = Some(sel))

  // ---- compile-time validated name literals (Hearth-based macros, impls in DslMacros.scala) ----
  // `package"..."`/`class"..."` are not possible - `package` and `class` are Scala keywords and cannot be
  // interpolator names - hence `pkg"..."`/`theType"..."`.

  extension (inline sc: StringContext)
    /** `pkg"com.myapp..web"` - a validated [[Package]] pattern; '..' is the wildcard. Compile error if malformed. */
    @CrossMacro
    def pkg(args: Any*): Package = CrossMacroBundle[DslMacros](_.pkgImpl(sc, args))

    /** `theType"com.myapp.Foo"` - a validated [[TypeRoot]], same as `theType[Foo]`. Compile error if malformed. */
    @CrossMacro
    def theType(args: Any*): TypeRoot = CrossMacroBundle[DslMacros](_.theClassLiteralImpl(sc, args))

    /** `typeName"com.myapp.Foo"` - a validated [[TypeName]] (generic args allowed). Compile error if malformed. */
    @CrossMacro
    def typeName(args: Any*): TypeName = CrossMacroBundle[DslMacros](_.typeNameImpl(sc, args))

    /** `method"com.myapp.Foo.bar"` - a validated [[MethodName]]. Compile error if malformed. */
    @CrossMacro
    def method(args: Any*): MethodName = CrossMacroBundle[DslMacros](_.methodImpl(sc, args))

end dsl

/** Re-export so that `import arch4s.lang.*` keeps working unchanged. */
export dsl.*

private object RuleBuilder:
  def build(
      body: RuleScope ?=> Unit,
      invert: Boolean,
      rootClassName: Option[TypeName],
      priority: Priority = Priority.MEDIUM,
      rootSelector: Option[TypeSelector] = None
  ): ArchRule =
    val builder = new Builder(invert, rootClassName, priority, rootSelector)
    body(using builder.scope)
    builder.toRule()

final private class SegmentBuilder(
    val pattern: Option[Package],
    val typeName: Option[TypeName],
    val selector: Option[TypeSelector] = None,
    val exactPattern: Option[Package] = None
):
  val permissions = mutable.ListBuffer[Directive]()
  val prohibitions = mutable.ListBuffer[Directive]()
  val onlyBeAccessedBy = mutable.ListBuffer[TypeSelector]()
  var negating = false
  var checkReverse = false
  var mayOnlyExternal = false
  def hasDirectives: Boolean = permissions.nonEmpty || prohibitions.nonEmpty || checkReverse
  def toSpec: SegmentSpec =
    SegmentSpec(
      pattern,
      typeName,
      selector,
      exactPattern,
      permissions.toList,
      prohibitions.toList,
      onlyBeAccessedBy.toList,
      checkReverse,
      mayOnly = permissions.nonEmpty,
      mayOnlyIncludesExternal = mayOnlyExternal
    )

final private class Builder(
    invert: Boolean,
    rootClassName: Option[TypeName],
    priority: Priority,
    rootSelector: Option[TypeSelector] = None
):
  private val root = SegmentBuilder(None, rootClassName, selector = rootSelector)
  private val stack = mutable.Stack[SegmentBuilder](root)
  private val originStack = mutable.Stack[Set[MemberKind]](Set.empty)
  private val memberStack = mutable.Stack[Option[MethodName]](None)
  private val enclosingStack = mutable.Stack[MethodName]()
  private val segments = mutable.ListBuffer[SegmentBuilder]()

  val scope: RuleScope = new RuleScope:
    def typesRoot: TypesRoot = dsl.types
    def currentOriginKinds: Set[MemberKind] = originStack.top
    def currentOriginMember: Option[MethodName] = memberStack.top
    def currentEnclosingCalls: List[MethodName] = enclosingStack.toList

    private def pushSegment(seg: SegmentBuilder)(body: RuleScope ?=> Unit): Unit =
      segments += seg
      stack.push(seg)
      try body(using this)
      finally { val _ = stack.pop() }

    def inPackageSegment(pattern: Package)(body: RuleScope ?=> Unit): Unit =
      pushSegment(SegmentBuilder(Some(pattern), None))(body)

    def inTypeSegment(name: TypeName)(body: RuleScope ?=> Unit): Unit =
      pushSegment(SegmentBuilder(None, Some(name)))(body)

    def inSelectorSegment(sel: TypeSelector)(body: RuleScope ?=> Unit): Unit =
      pushSegment(SegmentBuilder(None, None, selector = Some(sel)))(body)

    def inExactSegment(ep: ExactPackage)(body: RuleScope ?=> Unit): Unit =
      pushSegment(SegmentBuilder(None, None, exactPattern = Some(Package(ep.value))))(body)

    def registerAccess(d: Directive): Unit =
      val seg = stack.top
      val prohibit = seg.negating != invert
      if prohibit then seg.prohibitions += d
      else seg.permissions += d

    def registerOnlyAccess(targets: List[TypeSelector]): Unit =
      val seg = stack.top
      seg.permissions ++= targets.map(t =>
        Directive(t, currentOriginKinds, currentOriginMember, enclosedBy = currentEnclosingCalls)
      )
      seg.mayOnlyExternal = true

    def registerOnlyBeAccessedBy(targets: List[TypeSelector]): Unit =
      stack.top.onlyBeAccessedBy ++= targets
      stack.top.checkReverse = true

    def negate(body: => Unit): Unit =
      val seg = stack.top
      seg.negating = true
      try body
      finally seg.negating = false

    def withOriginKinds(kinds: Set[MemberKind])(body: RuleScope ?=> Unit): Unit =
      originStack.push(kinds)
      try body(using this)
      finally { val _ = originStack.pop() }

    def withOriginMember(m: MethodName)(body: RuleScope ?=> Unit): Unit =
      memberStack.push(Some(m))
      try body(using this)
      finally { val _ = memberStack.pop() }

    def withEnclosingCall(m: MethodName)(body: RuleScope ?=> Unit): Unit =
      enclosingStack.push(m)
      try body(using this)
      finally { val _ = enclosingStack.pop() }

  def toRule(): ArchRule =
    val all =
      (if root.hasDirectives then List(root) else Nil) ++ segments.toList
    val desc = if invert then "no types should" else "types should"
    Rules.segments(desc, all.map(_.toSpec), priority)
end Builder
