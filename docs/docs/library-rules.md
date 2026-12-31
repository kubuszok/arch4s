# Library rules

`arch4s-library` ships ready-made rules — the equivalents of ArchUnit's `Architectures`, `SlicesRuleDefinition`,
`GeneralCodingRules`, PlantUML support, metrics and freezing. All snippets below run against small hand-built
models; in your project the model comes from [TastyImporter](importing.md).

## Architectures

```scala
//> using scala 3.9.0
//> using dep com.kubuszok::arch4s-lang:{{ arch4s_version() }}
//> using dep com.kubuszok::arch4s-library:{{ arch4s_version() }}

import arch4s.core.*
import arch4s.lang.*
import arch4s.library.Architectures
import arch4s.library.Architectures.Layer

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

val good = ScalaTypes(
  List(
    cls("com.myapp.web.Controller", "com.myapp.service.Service"),
    cls("com.myapp.service.Service", "com.myapp.infra.Db"),
    cls("com.myapp.infra.Db")
  )
)
val bad = ScalaTypes(
  List(
    cls("com.myapp.web.Controller", "com.myapp.service.Service"),
    cls("com.myapp.service.Service", "com.myapp.web.Controller"), // upward dependency
    cls("com.myapp.infra.Db")
  )
)

val layered = Architectures.layeredArchitecture(
  Layer("web", pkg"com.myapp..web"),
  Layer("service", pkg"com.myapp..service"),
  Layer("infra", pkg"com.myapp..infra")
)

layered.check(good)
println("layered-good=OK")
println(s"layered-bad=${layered.checkEither(bad).swap.toOption.map(_.violations.size)}")
// expected output:
// layered-good=OK
// layered-bad=Some(1)
```

Each layer may only depend on the layers below it (and on its own package); types outside all layers are not
checked. Also available: `Architectures.onionArchitecture(domain, application, adapters)` and
`Architectures.hexagonalArchitecture(domain, ports, adapters)` — same `Package` arguments, with
`onlyBeAccessedBy` reverse checks.

## Slices and cycles

```scala
//> using scala 3.9.0
//> using dep com.kubuszok::arch4s-lang:{{ arch4s_version() }}
//> using dep com.kubuszok::arch4s-library:{{ arch4s_version() }}

import arch4s.core.*
import arch4s.lang.*
import arch4s.library.Slices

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

val acyclic = ScalaTypes(
  List(
    cls("com.myapp.web.Controller", "com.myapp.service.Service"),
    cls("com.myapp.service.Service", "com.myapp.infra.Db"),
    cls("com.myapp.infra.Db")
  )
)
val cyclic = ScalaTypes(
  List(
    cls("com.myapp.web.Controller", "com.myapp.service.Service"),
    cls("com.myapp.service.Service", "com.myapp.web.Controller"),
    cls("com.myapp.infra.Db")
  )
)

println(s"acyclic=${Slices.noPackageCycles().checkEither(acyclic).isRight}")
println(s"pkgCycles=${Slices.noPackageCycles().checkEither(cyclic).swap.toOption.map(_.violations.size)}")
println(s"typeCycles=${Slices.noTypeCycles().checkEither(cyclic).swap.toOption.map(_.violations.size)}")
// expected output:
// acyclic=true
// pkgCycles=Some(1)
// typeCycles=Some(1)
```

`Slices.noPackageCycles(pattern)` reports one concrete cycle per cyclic group (e.g. `a -> b -> a`);
`Slices.noTypeCycles(packagePattern)` does the same at type level. A type and its companion object count separately
there: a trait whose companion builds one of its implementations is not a cycle, while a real cycle through a companion
is reported with `(companion)` after its name.

With one package per feature, a cycle between two features often runs through *different sub-packages* and is
invisible to the per-package rule. `Slices.noCycles("app.(*)..")` groups sub-packages into feature slices
(ArchUnit's `slices().matching("app.(*)..")`) — `app.orders.services` and `app.orders.domain` both belong to the
slice `app.orders` — and reports cycles between slices. `Slices.noCyclesBy(description)(pkg => Option[String])`
covers any other grouping:

```scala
//> using scala 3.9.0
//> using dep com.kubuszok::arch4s-lang:{{ arch4s_version() }}
//> using dep com.kubuszok::arch4s-library:{{ arch4s_version() }}

import arch4s.core.*
import arch4s.lang.*
import arch4s.library.Slices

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

// orders and users use each other through different sub-packages: no per-package cycle, one slice cycle
val model = ScalaTypes(
  List(
    cls("app.orders.services.Checkout", "app.users.domain.User"),
    cls("app.users.domain.User"),
    cls("app.users.services.Profile", "app.orders.domain.Order"),
    cls("app.orders.domain.Order")
  )
)

println(s"perPackage=${Slices.noPackageCycles(pkg"app..").checkEither(model).isRight}")
println(s"slices=${Slices.noCycles("app.(*)..").checkEither(model).swap.toOption.map(_.violations.size)}")
// expected output:
// perPackage=true
// slices=Some(1)
```

## PlantUML-style diagrams

```scala
//> using scala 3.9.0
//> using dep com.kubuszok::arch4s-lang:{{ arch4s_version() }}
//> using dep com.kubuszok::arch4s-library:{{ arch4s_version() }}

import arch4s.core.*
import arch4s.lang.*
import arch4s.library.PlantUml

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

val good = ScalaTypes(
  List(
    cls("com.myapp.web.Controller", "com.myapp.service.Service"),
    cls("com.myapp.service.Service", "com.myapp.infra.Db"),
    cls("com.myapp.infra.Db")
  )
)
val bad = ScalaTypes(
  List(
    cls("com.myapp.web.Controller", "com.myapp.service.Service"),
    cls("com.myapp.service.Service", "com.myapp.web.Controller"),
    cls("com.myapp.infra.Db")
  )
)

val diagram = """
  com.myapp..web --> com.myapp..service
  com.myapp..service --> com.myapp..infra
  """
val puml = PlantUml.checkDependencies(diagram)

puml.check(good)
println("puml-good=OK")
println(s"puml-bad=${puml.checkEither(bad).swap.toOption.map(_.violations.size)}")
// expected output:
// puml-good=OK
// puml-bad=Some(1)
```

Every package-to-package dependency inside the model must be allowed by an `A --> B` line (`..` wildcards
allowed). Only dependencies between packages present in the model are checked.

## Public API / internal

Annotate types or members with `@publicApi` / `@internal` (from `arch4s-core`; the importer captures them):

```scala
//> using scala 3.9.0
//> using dep com.kubuszok::arch4s-lang:{{ arch4s_version() }}
//> using dep com.kubuszok::arch4s-library:{{ arch4s_version() }}

import arch4s.core.*
import arch4s.lang.*
import arch4s.library.PublicApi

def cls(name: String, deps: String*): ScalaType =
  val ref = TypeRef(name)
  ScalaType(ref, ref.packageName, Set.empty, Nil, Nil, Nil, deps.map(d => Dependency(ref, None, TypeRef(d), DepKind.Call)).toList)

def annotated(name: String, ann: String, deps: String*): ScalaType =
  val ref = TypeRef(name)
  ScalaType(ref, ref.packageName, Set.empty, List(AnnotationRef(TypeRef(ann))), Nil, Nil, deps.map(d => Dependency(ref, None, TypeRef(d), DepKind.Call)).toList)

val model = ScalaTypes(
  List(
    annotated("com.myapp.web.Controller", "arch4s.core.publicApi", "com.myapp.infra.Secret"),
    annotated("com.myapp.infra.Secret", "arch4s.core.internal", "com.myapp.infra.Db"),
    cls("com.myapp.infra.Db")
  )
)

println(s"leak=${PublicApi.noPublicApiDependsOnInternal.checkEither(model).swap.toOption.map(_.violations.size)}")
println(s"access=${PublicApi.internalOnlyAccessedBy(pkg"com.myapp..infra").checkEither(model).swap.toOption.map(_.violations.size)}")
// expected output:
// leak=Some(1)
// access=Some(1)
```

- `PublicApi.noPublicApiDependsOnInternal` — `@publicApi` types/members must not depend on `@internal` types;
- `PublicApi.internalOnlyAccessedBy(pkgs...)` — `@internal` types may only be accessed from the given packages.

## Metrics and modules

```scala
//> using scala 3.9.0
//> using dep com.kubuszok::arch4s-lang:{{ arch4s_version() }}
//> using dep com.kubuszok::arch4s-library:{{ arch4s_version() }}

import arch4s.core.*
import arch4s.lang.*
import arch4s.library.{Metrics, Modules}

def cls(name: String, deps: String*): ScalaType =
  val ref = TypeRef(name)
  ScalaType(ref, ref.packageName, Set.empty, Nil, Nil, Nil, deps.map(d => Dependency(ref, None, TypeRef(d), DepKind.Call)).toList)

val chain = ScalaTypes(
  List(
    cls("com.myapp.web.Controller", "com.myapp.service.Service"),
    cls("com.myapp.service.Service", "com.myapp.infra.Db"),
    cls("com.myapp.infra.Db")
  )
)
println(s"lakos=${Metrics.lakos(chain)}")

def mod(name: String, dep: String, marker: Boolean): ScalaType =
  val ref = TypeRef(name)
  ScalaType(
    ref,
    ref.packageName,
    Set.empty,
    (if marker then List(AnnotationRef(TypeRef("com.myapp.Module"))) else Nil),
    Nil,
    Nil,
    List(Dependency(ref, None, TypeRef(dep), DepKind.Call))
  )

val cyclicModules = ScalaTypes(
  List(
    mod("com.myapp.a.A", "com.myapp.b.B", marker = true),
    mod("com.myapp.b.B", "com.myapp.a.A", marker = true)
  )
)
println(s"modules=${Modules.noCyclicModuleDependencies(typeName"com.myapp.Module").checkEither(cyclicModules).swap.toOption.map(_.violations.size)}")
// expected output:
// lakos=LakosMetrics(3,2,3,0)
// modules=Some(1)
```

- `Metrics.lakos(model)` — Lakos-style metrics over the type-level graph: `LakosMetrics(types, dependencies,
  stronglyConnectedComponents, cyclicDependencies)`;
- `Modules.noCyclicModuleDependencies(annotation)` — modules are the package subtrees of annotation-carrying
  types (e.g. a `@Module` marker); class dependencies roll up to module dependencies and must not form cycles.
  `Modules.modulesByAnnotation(model, annotation)` gives the raw module assignment.

## General coding rules and freezing

```scala
//> using scala 3.9.0
//> using dep com.kubuszok::arch4s-lang:{{ arch4s_version() }}
//> using dep com.kubuszok::arch4s-library:{{ arch4s_version() }}

import arch4s.core.*
import arch4s.lang.*
import arch4s.library.{Freeze, GeneralCodingRules, ViolationStore}

def cls(name: String, deps: String*): ScalaType =
  val ref = TypeRef(name)
  ScalaType(ref, ref.packageName, Set.empty, Nil, Nil, Nil, deps.map(d => Dependency(ref, None, TypeRef(d), DepKind.Call)).toList)

val logging = ScalaTypes(List(cls("com.myapp.Foo", "java.util.logging.Logger")))
println(s"jutil=${GeneralCodingRules.noJavaUtilLogging.checkEither(logging).swap.toOption.map(_.violations.size)}")

class MemStore(var keys: Set[String]) extends ViolationStore:
  def load(): Set[String] = keys
  def save(k: Set[String]): Unit = keys = k

val rule = types.should:
  in(pkg"com.myapp..legacy"):
    not(access(types in pkg"com.myapp..infra"))

val bad = ScalaTypes(List(cls("com.myapp.legacy.Report", "com.myapp.infra.Db"), cls("com.myapp.infra.Db")))
val store = MemStore(Set.empty)

println(s"first=${Freeze.freeze(rule, store).checkEither(bad).swap.toOption.map(_.violations.size)}")
Freeze.writeStore(rule, bad, store) // record current violations as known
Freeze.freeze(rule, store).check(bad) // now they are tolerated
println("frozen=OK")
// expected output:
// jutil=Some(1)
// first=Some(1)
// frozen=OK
```

`GeneralCodingRules` currently ships `noJavaUtilLogging`, `noJodaTime` and `noGenericExceptions` — each a plain
`types.should: not(access(...))` rule you can copy as a template for house rules.

`Freeze.freeze(rule, store)` wraps a rule so that violations already in the store don't fail;
`Freeze.writeStore(rule, types, store)` (re)generates the store. `ViolationStore` is a two-method trait
(`load`/`save` of violation keys); `TextFileViolationStore(path)` (JVM, uses `java.nio.file`) is the built-in
text-file implementation, ArchUnit's `TextFileBasedViolationStore` equivalent.

Like ArchUnit's `FreezingArchRule`, `freeze` **drops stored violations that no longer occur**, so a fixed violation
that comes back fails again. Violations are keyed by the dependency edge (`origin|member|target|kind`), not by the
rule's wording, so rewording a rule does not resurrect frozen violations. In CI, where the check must not mutate
the store, use `Freeze.freeze(rule, store, pruneStale = false)`, and `Freeze.staleViolations(rule, types, store)`
to list stored keys the rule no longer produces:

```scala
//> using scala 3.9.0
//> using dep com.kubuszok::arch4s-lang:{{ arch4s_version() }}
//> using dep com.kubuszok::arch4s-library:{{ arch4s_version() }}

import arch4s.core.*
import arch4s.lang.*
import arch4s.library.{Freeze, ViolationStore}

def cls(name: String, deps: String*): ScalaType =
  val ref = TypeRef(name)
  ScalaType(ref, ref.packageName, Set.empty, Nil, Nil, Nil, deps.map(d => Dependency(ref, None, TypeRef(d), DepKind.Call)).toList)

class MemStore(var keys: Set[String]) extends ViolationStore:
  def load(): Set[String] = keys
  def save(k: Set[String]): Unit = keys = k

val rule = types.should:
  in(pkg"com.myapp..web"):
    not(access(types in pkg"com.myapp..infra"))

val broken = ScalaTypes(List(cls("com.myapp.web.Controller", "com.myapp.infra.Db"), cls("com.myapp.infra.Db")))
val fixed = ScalaTypes(List(cls("com.myapp.web.Controller"), cls("com.myapp.infra.Db")))
val store = MemStore(Set.empty)

Freeze.writeStore(rule, broken, store)
val frozen = Freeze.freeze(rule, store)
println(s"tolerated=${frozen.checkEither(broken).isRight}")
frozen.check(fixed) // the violation is gone: the store is pruned
println(s"pruned=${store.load().isEmpty}")
println(s"returns=${frozen.checkEither(broken).isLeft}") // reintroduced: fails again
// expected output:
// tolerated=true
// pruned=true
// returns=true
```
