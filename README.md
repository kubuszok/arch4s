# arch4s

[![CI build](https://github.com/kubuszok/arch4s/actions/workflows/ci.yml/badge.svg?branch=master)](https://github.com/kubuszok/arch4s/actions)
[![License](https://img.shields.io/:license-Apache%202-green.svg)](http://www.apache.org/licenses/LICENSE-2.0.txt)
[![Documentation Status](https://readthedocs.org/projects/arch4s/badge/?version=latest)](https://readthedocs.org/projects/arch4s/builds/)
[![Join the discussions](https://img.shields.io/github/discussions/kubuszok/arch4s)](https://github.com/kubuszok/arch4s/discussions)

Architecture testing for Scala 3, inspired by [ArchUnit](https://github.com/TNG/ArchUnit) — but instead of
scanning JVM bytecode with ASM, arch4s reads **TASTy files** with a
[`TastyInspector`](https://docs.scala-lang.org/scala3/reference/metaprogramming/tasty-inspect.html).

- **cross-platform** — the model, the rule DSL and the library rules are published for JVM, Scala.js and
  Scala Native (Scala 3.9.0); only the TASTy importer is JVM-only and runs inside your forked tests
- **type-aware** — TASTy carries the full typed tree: generics, annotations, extension methods, givens, source
  positions; dependencies are typed edges attributed to the enclosing member, and opaque types keep their own
  name instead of being erased
- **compile-time validated DSL** — `pkg"..."` / `theType"..."` / `typeName"..."` / `method"..."` literals are
  checked at compile time; `theType[Foo]` replaces Java's `Foo.class` (a macro, no `ClassTag` needed); one
  `import arch4s.lang.*` is the whole DSL
- **plain rules, no runner** — an `ArchRule` is a function `ScalaTypes => EvaluationResult`; call
  `rule.check(imported)` in any test framework, or `checkEither` for a structured `Either`; name rules and
  verify them in one pass as an `ArchRuleSet`
- **library rules included** — layered/onion/hexagonal architectures, package and type cycle detection,
  PlantUML diagrams, Lakos metrics, modules-by-annotation, coding rules, `@publicApi`/`@internal` checks, freezing

arch4s documentation is available at <https://arch4s.readthedocs.io>. Read the Docs keeps it versioned in case
you need to access documentation for older versions.

For up-to-date artifact versions ready to copy-paste into your build, we recommend
[Scaladex](https://index.scala-lang.org/kubuszok/arch4s) or
[Maven Repository](https://mvnrepository.com/artifact/com.kubuszok).

## Modules

| Module | Artifact | Platforms |
|---|---|---|
| `arch4s-core` | `"com.kubuszok" %% "arch4s-core"` | JVM, Scala.js, Scala Native |
| `arch4s-lang` | `"com.kubuszok" %% "arch4s-lang"` | JVM, Scala.js, Scala Native |
| `arch4s-library` | `"com.kubuszok" %% "arch4s-library"` | JVM, Scala.js, Scala Native |
| `arch4s-importer` | `"com.kubuszok" %% "arch4s-importer" % Test` | JVM only |

## Example

[`example/`](example) is a runnable demo app with architecture tests over its own `.tasty` files
(opaque types, `@publicApi`/`@internal`, `private[db]`, extension methods, a deliberate violator):

```bash
sbt -batch "example/Test/test"
```

## Contribution

If you want to help, first, thank you! Please see [`CONTRIBUTING.md`](CONTRIBUTING.md) to get started, and
[`AGENTS.md`](AGENTS.md) for the code guidelines.

## License

Apache-2.0, see [LICENSE](LICENSE).
