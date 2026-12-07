# arch4s

Architecture testing for Scala 3, inspired by [ArchUnit](https://github.com/TNG/ArchUnit) — but instead of
scanning JVM bytecode with ASM, arch4s reads **TASTy files** with a
[`TastyInspector`](https://docs.scala-lang.org/scala3/reference/metaprogramming/tasty-inspect.html).

That one change buys two things:

- **Cross-platform.** TASTy is emitted by every Scala 3 backend — JVM, Scala.js and Scala Native — so the same
  inspection works on code compiled for any of them. The `core`, `lang` and `library` modules are themselves
  cross-compiled to all three platforms; only the importer (which needs the compiler at runtime) is JVM-only, and
  it runs inside your forked test JVM.
- **Better type awareness.** TASTy contains the full *typed* tree: exact generic types, annotations, sealed
  hierarchies, extension methods, givens, source positions — not erased bytecode. Dependencies are extracted as
  typed edges (inheritance, type references, calls, field accesses, instantiations, annotations) attributed to the
  enclosing member, with `file:line` for readable violation reports. Opaque types keep their own name instead of
  being erased to their underlying class.

Rules are plain values: an `ArchRule` is a description plus a `ScalaTypes => EvaluationResult` function, so rules
compose with ordinary function combinators. There is no runner and no annotation magic — you call
`rule.check(importedTypes)` in any test framework (or use `checkEither` for a non-throwing `Either`).

## A first rule, end to end

The snippet below builds a tiny model by hand (in real code the model comes from the importer — see
[Importing TASTy](importing.md)) and checks a layering rule against it:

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
    cls("com.myapp.service.Service", "com.myapp.infra.Db"),
    cls("com.myapp.infra.Db")
  )
)

val webDoesNotTouchInfra = types.should:
  in(pkg"com.myapp..web"):
    not(access(types in pkg"com.myapp..infra"))

webDoesNotTouchInfra.check(model) // throws Arch4sAssertionError on violation
println("OK: web does not access infra")
// expected output:
// OK: web does not access infra
```

And the same rule against a violating model, using the non-throwing `checkEither`:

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

val bad = ScalaTypes(
  List(
    cls("com.myapp.web.Controller", "com.myapp.infra.Db"),
    cls("com.myapp.infra.Db")
  )
)

val rule = types.should:
  in(pkg"com.myapp..web"):
    not(access(types in pkg"com.myapp..infra"))

rule.checkEither(bad) match
  case Right(())            => println("no violations")
  case Left(nonEmpty)       => println(s"violations=${nonEmpty.violations.size}")
// expected output:
// violations=1
```

## Where to go next

- [Installation](installation.md) — dependencies and test wiring
- [The DSL](the-dsl.md) — segments, selectors, origin restrictions, naming and aggregating rules
- [The model](the-model.md) — `ScalaTypes`, `ScalaType`, members, dependencies, validated name types
- [Importing TASTy](importing.md) — `TastyImporter` and `ImportOptions`
- [Library rules](library-rules.md) — layered/onion/hexagonal architectures, cycles, PlantUML, metrics, freezing
- [Errors](errors.md) — `check` vs `checkEither`, structured violations, compile-time validated names
- [Example app](example.md) — a runnable example with opaque types, `@publicApi`/`@internal`, extension methods
