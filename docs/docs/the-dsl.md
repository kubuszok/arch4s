# The DSL

One import is the whole DSL:

```scala
import arch4s.lang.*
```

It brings the rule roots (`types`, `noTypes`, `theType[T]`, `priority(...)`), the verbs used inside a `should`
block (`in`, `access`, `not`, `onlyAccess`, `onlyBeAccessedBy`, `methods`, `fields`, `members`, `codeUnits`,
`method`, `exactly`), the selectors (`types in ...`, `that`, `and`, `or`, `annotatedWith`, `haveNameMatching`,
`withFlag`) and the
compile-time validated name literals `pkg"..."`, `theType"..."`, `typeName"..."`, `method"..."`.

All name literals are **validated at compile time** (macros built on [Hearth](https://github.com/kubuszok/hearth),
which is cross-published, so they expand on JVM/JS/Native alike): a malformed name is a compile error, not a
runtime surprise. The same validation runs at runtime in `Package("...")` / `TypeName("...")` /
`MethodName("...")` and fails with a structured `ValidationErrors` (see [Errors](errors.md)).

## Rule roots and segments

```scala
val rule = types.should:
  in(pkg"com.myapp..web"):
    not(access(types in pkg"com.myapp..infra"))
    access(types in pkg"com.myapp..service")
```

- `types.should: ...` — every type matching the segments must satisfy the directives.
- `noTypes.should: ...` — inverted: `access(...)` becomes a prohibition (ArchUnit's `noTypes()`).
- Segments: `in(pkg"...")` (package pattern, `..` = wildcard), `in(exactly(pkg"..."))` (only that one package,
  without its sub-packages), `in(typeName"...")` / `in(theType"...")` / `in(theType[Foo])` (one exact type),
  `in(selector)` (any `TypeSelector`, e.g. `(types in pkg"app..").haveNameMatching("Repository$")`). Directives can
  also be given at the root, without any `in(...)`.
- Directives inside a segment:
  - `access(selector)` — allowed dependency target (makes the segment "may only access" — intra-package
    dependencies are always allowed, and so are dependencies to types outside the imported model unless
    prohibited);
  - `onlyAccess(selector, ...)` — like `access(...)` as an allow-list, but also checks targets *outside* the
    imported model (ArchUnit's `onlyDependOnClassesThat`): `in(pkg"app.domain"): onlyAccess(types in pkg"java..",
    types in pkg"scala..")` fails on a database driver or a JSON library;
  - `not(access(selector))` — forbidden dependency target (prohibitions also match external libraries);
  - `access(method"Owner.member")` / `not(access(method"..."))` — restrict the directive to one target member (a
    called method or accessed field; the importer records it as `Dependency.targetMember`). A simple
    `method"send"` matches that member of any accessed type;
  - `onlyBeAccessedBy(selector, ...)` — reverse check: every dependent of a matching type must match one of the
    selectors (one violation per accessing member).

The snippet below runs a "may only" rule (web may only access service) against a hand-built model:

```scala
//> using scala 3.9.0
//> using dep com.kubuszok::arch4s-lang:{{ arch4s_version() }}

import arch4s.core.*
import arch4s.lang.*

def cls(name: String, deps: String*): ScalaType =
  val ref = TypeRef(name)
  ScalaType(
    ref,
    ref.packageName,
    Set.empty,
    Nil,
    Nil,
    Nil,
    deps.map(d => Dependency(ref, None, TypeRef(d), DepKind.Call)).toList
  )

val model = ScalaTypes(
  List(
    cls("com.myapp.web.Controller", "com.myapp.service.Service"),
    cls("com.myapp.web.Helper", "com.myapp.web.Util"), // same package: always allowed
    cls("com.myapp.web.Util"),
    cls("com.myapp.service.Service"),
    cls("com.myapp.infra.Db")
  )
)

val webOnlyUsesService = types.should:
  in(pkg"com.myapp..web"):
    access(types in pkg"com.myapp..service")

webOnlyUsesService.check(model)
println("OK: web only accesses service")
// expected output:
// OK: web only accesses service
```

The same rule against a model where web also calls infra fails with one structured violation:

```scala
//> using scala 3.9.0
//> using dep com.kubuszok::arch4s-lang:{{ arch4s_version() }}

import arch4s.core.*
import arch4s.lang.*

def cls(name: String, deps: String*): ScalaType =
  val ref = TypeRef(name)
  ScalaType(
    ref,
    ref.packageName,
    Set.empty,
    Nil,
    Nil,
    Nil,
    deps.map(d => Dependency(ref, None, TypeRef(d), DepKind.Call)).toList
  )

val model = ScalaTypes(
  List(
    cls("com.myapp.web.Controller", "com.myapp.service.Service", "com.myapp.infra.Db"),
    cls("com.myapp.service.Service"),
    cls("com.myapp.infra.Db")
  )
)

val rule = types.should:
  in(pkg"com.myapp..web"):
    access(types in pkg"com.myapp..service")

rule.checkEither(model) match
  case Right(())      => println("no violations")
  case Left(failures) =>
    println(s"violations=${failures.violations.size}")
    println(s"mentionsInfra=${failures.violations.head.description.contains("com.myapp.infra.Db")}")
// expected output:
// violations=1
// mentionsInfra=true
```

## Selectors

`types in pkg"..."` / `types in typeName"..."` are the basic selectors; combine them with `that`, `and`, `or`,
`annotatedWith`, `haveNameMatching`, `withFlag`:

```scala
//> using scala 3.9.0
//> using dep com.kubuszok::arch4s-lang:{{ arch4s_version() }}

import arch4s.core.*
import arch4s.lang.*

val controller = ScalaType(
  TypeRef("com.myapp.web.Controller"),
  "com.myapp.web",
  Set(TypeFlag.Final),
  List(AnnotationRef(TypeRef("arch4s.core.publicApi"))),
  Nil,
  Nil,
  Nil
)
val endpoint = ScalaType(
  TypeRef("com.myapp.web.Endpoint"),
  "com.myapp.web",
  Set(TypeFlag.Trait),
  Nil,
  Nil,
  Nil,
  Nil
)
val service = ScalaType(TypeRef("com.myapp.service.Service"), "com.myapp.service", Set.empty, Nil, Nil, Nil, Nil)
val model = ScalaTypes(List(controller, endpoint, service))

def names(sel: TypeSelector): List[String] = model.types.filter(sel.matchesType).map(_.simpleName).sorted

val web = types in pkg"com.myapp..web"
println(s"pkg=${names(web)}")
println(s"annotated=${names(web.annotatedWith(typeName"arch4s.core.publicApi"))}")
println(s"trait=${names(web.withFlag(TypeFlag.Trait))}")
println(s"name=${names(TypeSelector.all.haveNameMatching(".*Controller"))}")
println(s"or=${names(web.and(web.withFlag(TypeFlag.Trait)).or(types in pkg"com.myapp..service"))}")
// expected output:
// pkg=List(Controller, Endpoint)
// annotated=List(Controller)
// trait=List(Endpoint)
// name=List(Controller)
// or=List(Endpoint, Service)
```

## Selectors as rule subjects, `exactly`, `onlyAccess`, target members

A `TypeSelector` is also a rule root — `(types in pkg"app..").haveNameMatching("Repository$").should: ...` — and
`in(selector)` takes one as a segment (ArchUnit's `classes().that()...should()`). The selector shorthands
`haveNameMatching` / `annotatedWith` / `withFlag` are also available directly on `types`. New verbs: `exactly(...)`
matches only the one package, `onlyAccess(...)` is an allow-list that also covers external targets, and
`access(method"Owner.member")` restricts a directive to one called/accessed member:

```scala
//> using scala 3.9.0
//> using dep com.kubuszok::arch4s-lang:{{ arch4s_version() }}

import arch4s.core.*
import arch4s.lang.*

def cls(name: String, deps: Dependency*): ScalaType =
  val ref = TypeRef(name)
  ScalaType(ref, ref.packageName, Set.empty, Nil, Nil, Nil, deps.toList)

val repoRef = TypeRef("com.myapp.repo.UserRepository")
val webRef = TypeRef("com.myapp.web.WebController")
val mailerRef = TypeRef("com.myapp.mail.Mailer")

val model = ScalaTypes(
  List(
    cls("com.myapp.repo.UserRepository", Dependency(repoRef, Some("load"), TypeRef("com.myapp.infra.db.Db"), DepKind.Call)),
    cls(
      "com.myapp.web.WebController",
      Dependency(webRef, Some("run"), mailerRef, DepKind.Call, None, Some("send")),
      Dependency(webRef, Some("run"), mailerRef, DepKind.Call, None, Some("sendLater")),
      Dependency(webRef, None, TypeRef("io.circe.Encoder"), DepKind.TypeReference)
    ),
    cls("com.myapp.infra.db.Db"),
    cls("com.myapp.mail.Mailer")
  )
)

// a selector as the rule's subject: only *Repository types are checked
val repos = (types in pkg"com.myapp..").haveNameMatching("Repository$")
val repoRule = repos.should:
  not(access(types in pkg"com.myapp..infra"))
println(s"selectorSubject=${repoRule.checkEither(model).swap.toOption.map(_.violations.size)}")

// exactly() matches only app.orders, not app.orders.domain
val wiring = cls("app.orders.Wiring", Dependency(TypeRef("app.orders.Wiring"), Some("run"), TypeRef("app.infra.Db"), DepKind.Call))
val order = cls("app.orders.domain.Order", Dependency(TypeRef("app.orders.domain.Order"), Some("run"), TypeRef("app.infra.Db"), DepKind.Call))
val exactModel = ScalaTypes(List(wiring, order, cls("app.infra.Db")))
val exactRule = types.should:
  in(exactly(pkg"app.orders")):
    not(access(types in pkg"app..infra"))
println(s"exactly=${exactRule.evaluate(exactModel).violations.map(_.description.contains("app.orders.Wiring"))}")

// onlyAccess also flags targets outside the imported model (here: io.circe.Encoder)
val onlyJdk = types.should:
  in(pkg"com.myapp..web"):
    onlyAccess(types in pkg"java..", types in pkg"com.myapp..")
println(s"onlyAccess=${onlyJdk.evaluate(model).violations.map(_.description.contains("io.circe.Encoder"))}")

// access(method"Owner.member") restricts the prohibition to that target member
val noSend = types.should:
  in(pkg"com.myapp..web"):
    not(access(method"com.myapp.mail.Mailer.send"))
println(s"targetMember=${noSend.evaluate(model).violations.size}")
// expected output:
// selectorSubject=Some(1)
// exactly=List(true)
// onlyAccess=List(true)
// targetMember=1
```

## Restricting the origin: methods, fields, members, one method

By default a directive covers dependencies from the whole type. Wrap it in `methods:`, `fields:`, `members:` or
`codeUnits:` to only consider dependencies originating from those members, or in `method(...)` to pin one member:

```scala
//> using scala 3.9.0
//> using dep com.kubuszok::arch4s-lang:{{ arch4s_version() }}

import arch4s.core.*
import arch4s.lang.*

def cls(name: String): ScalaType =
  ScalaType(TypeRef(name), TypeRef(name).packageName, Set.empty, Nil, Nil, Nil, Nil)

val controller = {
  val ref = TypeRef("com.myapp.web.Controller")
  ScalaType(
    ref,
    ref.packageName,
    Set.empty,
    Nil,
    Nil,
    List(
      Member("handle", MemberKind.Method, ref, "def handle(): Unit"),
      Member("config", MemberKind.Val, ref, "val config: Config")
    ),
    List(
      Dependency(ref, Some("handle"), TypeRef("com.myapp.service.Service"), DepKind.Call),
      Dependency(ref, Some("config"), TypeRef("com.myapp.infra.Db"), DepKind.FieldAccess)
    )
  )
}
val model = ScalaTypes(List(controller, cls("com.myapp.service.Service"), cls("com.myapp.infra.Db")))

val methodsOnly = types.should:
  in(pkg"com.myapp..web"):
    methods:
      not(access(types in pkg"com.myapp..infra"))

val fieldsOnly = types.should:
  in(pkg"com.myapp..web"):
    fields:
      not(access(types in pkg"com.myapp..infra"))

val onlyConfig = types.should:
  in(pkg"com.myapp..web"):
    method(theType"com.myapp.web.Controller".config):
      not(access(types in pkg"com.myapp..infra"))

println(s"methods=${methodsOnly.checkEither(model).isRight}")
println(s"fields=${fieldsOnly.checkEither(model).swap.toOption.map(_.violations.size)}")
println(s"member=${onlyConfig.checkEither(model).swap.toOption.map(_.violations.size)}")
// expected output:
// methods=true
// fields=Some(1)
// member=Some(1)
```

`theType[Foo].config` (below) is the same member reference, spelled from a real type instead of a string.

## Inside a call: `inside`

`inside(method"...")` restricts directives to dependencies that sit in a lambda or a by-name argument of that call, at
any depth. The same call before or after it is not affected:

```scala
//> using scala 3.9.0
//> using dep com.kubuszok::arch4s-lang:{{ arch4s_version() }}

import arch4s.core.*
import arch4s.lang.*

val signup = TypeRef("app.services.Signup")
val mailer = TypeRef("app.mail.Mailer")
val inTransaction = EnclosingCall(TypeRef("app.db.Transactor"), "inTransaction")

def send(origin: String, enclosing: EnclosingCall*): Dependency =
  Dependency(signup, Some(origin), mailer, DepKind.Call, targetMember = Some("send"), enclosing = enclosing.toList)

// what the importer records for:
//   def sendsInside = transactor.inTransaction { mailer.send(email) }
//   def sendsAfter  = { transactor.inTransaction(...); mailer.send(email) }
val model = ScalaTypes(
  List(
    ScalaType(
      signup, "app.services", Set.empty, Nil, Nil, Nil,
      List(send("sendsInside", inTransaction), send("sendsAfter"))
    )
  )
)

val noMailInTransaction = types.should:
  in(pkg"app.services.."):
    inside(method"app.db.Transactor.inTransaction"):
      not(access(method"app.mail.Mailer.send"))
      not(access(method"app.db.Transactor.inTransaction")) // no nested transactions either

noMailInTransaction.evaluate(model).violations.foreach(v => println(v.description))
// expected output:
// app.services.Signup.sendsInside call app.mail.Mailer.send inside 'app.db.Transactor.inTransaction', which is forbidden (types in package 'app.services..')
```

- The owner is the type that declares the method, as for `access(method"...")`; for a top-level method it is the
  package (`method"app.db.inTransaction"`). A simple name (`method"inTransaction"`) matches any owner.
- Nested `inside` blocks must all match.
- A permission works the same way: `inside(method"..."): access(x)` permits `x` only inside the call, so with it the
  segment may access nothing else unless other directives permit it.
- Only code written in the argument itself is inside. A method called from there, or a lambda first stored in a `val`,
  is not followed.

## Single-type rules: `theType`

`theType[T]` is the Scala replacement for Java's `Foo.class` — a macro, so no `ClassTag` is needed for concrete
types. It works for primitives (`theType[Int]` → `scala.Int`), arrays (`theType[Array[String]]` →
`scala.Array`), objects, and opaque types (which keep their own name, unlike `ClassTag`). If `T` contains an
abstract type parameter (e.g. inside a generic method building rules in a `foreach`), the name is resolved at
runtime through Hearth's runtime-aware `hearth.typename.TypeName[T]` — add `using hearth.typename.TypeName[T]`
to the enclosing method there. The string spellings are `theType"com.myapp.Foo"`, `typeName"..."`,
`method"..."`.

```scala
//> using scala 3.9.0
//> using dep com.kubuszok::arch4s-lang:{{ arch4s_version() }}
// compile-only
import arch4s.lang.*

class Foo:
  def greet(): Unit = ()

val root = theType[Foo]                 // rule root and selector for exactly this type
val member = theType[Foo].greet          // a validated MethodName "...Foo.greet"
val rule = theType[Foo].should:
  not(access(theType[Foo]))

val fromLiteral = theType"com.myapp.Foo" // same thing, from a compile-time validated string
val exact = typeName"com.myapp.Foo"
val m = method"com.myapp.Foo.greet"
```

The literal form runs against a model too:

```scala
//> using scala 3.9.0
//> using dep com.kubuszok::arch4s-lang:{{ arch4s_version() }}

import arch4s.core.*
import arch4s.lang.*

def cls(name: String, deps: String*): ScalaType =
  val ref = TypeRef(name)
  ScalaType(
    ref,
    ref.packageName,
    Set.empty,
    Nil,
    Nil,
    Nil,
    deps.map(d => Dependency(ref, None, TypeRef(d), DepKind.Call)).toList
  )

val model = ScalaTypes(List(cls("com.myapp.web.Controller", "com.myapp.infra.Db"), cls("com.myapp.infra.Db")))

val single = theType"com.myapp.web.Controller".should:
  not(access(types in pkg"com.myapp..infra"))

println(s"violations=${single.checkEither(model).swap.toOption.map(_.violations.size)}")
// expected output:
// violations=Some(1)
```

## Inverted rules: `noTypes`

```scala
//> using scala 3.9.0
//> using dep com.kubuszok::arch4s-lang:{{ arch4s_version() }}

import arch4s.core.*
import arch4s.lang.*

def cls(name: String, deps: String*): ScalaType =
  val ref = TypeRef(name)
  ScalaType(
    ref,
    ref.packageName,
    Set.empty,
    Nil,
    Nil,
    Nil,
    deps.map(d => Dependency(ref, None, TypeRef(d), DepKind.Call)).toList
  )

val noInfraFromWeb = noTypes.should:
  in(pkg"com.myapp..web"):
    access(types in pkg"com.myapp..infra")

val clean = ScalaTypes(List(cls("com.myapp.web.Controller", "com.myapp.service.Service"), cls("com.myapp.service.Service")))
val dirty = ScalaTypes(List(cls("com.myapp.web.Controller", "com.myapp.infra.Db"), cls("com.myapp.infra.Db")))

println(s"clean=${noInfraFromWeb.checkEither(clean).isRight}")
println(s"dirty=${noInfraFromWeb.checkEither(dirty).swap.toOption.map(_.violations.size)}")
// expected output:
// clean=true
// dirty=Some(1)
```

## Naming rules and checking them as a set

`ArchRule.named` gives a rule a short name, and `ArchRuleSet` verifies many rules against one imported model in a
single pass, reporting *which* rules were violated:

```scala
//> using scala 3.9.0
//> using dep com.kubuszok::arch4s-lang:{{ arch4s_version() }}

import arch4s.core.*
import arch4s.lang.*

def cls(name: String, deps: String*): ScalaType =
  val ref = TypeRef(name)
  ScalaType(
    ref,
    ref.packageName,
    Set.empty,
    Nil,
    Nil,
    Nil,
    deps.map(d => Dependency(ref, None, TypeRef(d), DepKind.Call)).toList
  )

val model = ScalaTypes(
  List(
    cls("com.myapp.web.Controller", "com.myapp.service.Service"),
    cls("com.myapp.service.Service"),
    cls("com.myapp.legacy.Report", "com.myapp.infra.Db"),
    cls("com.myapp.infra.Db")
  )
)

val webNoInfra = (types.should:
  in(pkg"com.myapp..web"):
    not(access(types in pkg"com.myapp..infra"))).named("web-no-infra")

val legacyNoInfra = (noTypes.should:
  in(pkg"com.myapp..legacy"):
    access(types in pkg"com.myapp..infra")).named("legacy-no-infra")

val suite = ArchRuleSet("app rules", webNoInfra, legacyNoInfra)
suite.checkAllEither(model) match
  case Right(())      => println("all rules hold")
  case Left(failures) => println(s"failed=${failures.ruleNames}")
// expected output:
// failed=List(legacy-no-infra)
```

`priority(Priority.HIGH).types.should: ...` sets a rule priority (higher priority violations are listed first in
reports), and `.allowEmptyShould` permits a rule that matched no types (ArchUnit's `AllowEmptyShould`).
`.as("...")` re-describes a rule — including its failure report header — and `rule.and(other)` / `rule.or(other)`
keep the combined rules' settings (higher priority wins, `allowEmpty` only if both sides allow it, a shared name).

## Compile-time validated names

The literals are macros: a malformed name does not compile. `..` is the package wildcard; `...` is a typo and is
rejected:

```scala
//> using scala 3.9.0
//> using dep com.kubuszok::arch4s-lang:{{ arch4s_version() }}

import arch4s.lang.*

val bad = pkg"com.myapp...web"
// expected compile error:
// invalid pkg"..." literal
```

`package"..."` and `class"..."` are not possible — `package` and `class` are Scala keywords and cannot be
interpolator names — hence the spellings `pkg"..."` and `theType"..."`. Runtime constructors
(`Package("...")`, `TypeName("...")`, `MethodName("...")`) validate the same names and fail with a structured,
non-empty sorted set of `NameError`s — see [Errors](errors.md).
