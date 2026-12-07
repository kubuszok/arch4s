# Installation

arch4s is published for **Scala 3.9.0** on **JVM, Scala.js and Scala Native** under `com.kubuszok`.

## Modules

| Module             | Artifact          | Platforms     | What it is                                                            |
|--------------------|-------------------|---------------|-----------------------------------------------------------------------|
| `arch4s-core`     | `arch4s-core`     | JVM/JS/Native | backend-agnostic model: `ScalaTypes`, `ScalaType`, `Dependency`, validated name types |
| `arch4s-lang`      | `arch4s-lang`     | JVM/JS/Native | rule engine + the DSL (`import arch4s.lang.*` is the whole DSL, incl. compile-time validated `pkg"..."` literals and the `theType[T]` macro) |
| `arch4s-library`   | `arch4s-library`  | JVM/JS/Native | ready-made rules: layered/onion/hexagonal architectures, cycles, PlantUML diagrams, metrics, `@publicApi`/`@internal`, freezing |
| `arch4s-importer`  | `arch4s-importer` | **JVM only**  | `TastyImporter`: reads `.tasty` files (dirs/jars) into the model via `TastyInspector`; needs `scala3-compiler` at runtime, so keep it a test dependency and run tests forked |

## sbt

```scala
libraryDependencies ++= Seq(
  "com.kubuszok" %% "arch4s-lang" % "{{ arch4s_version() }}",
  "com.kubuszok" %% "arch4s-library" % "{{ arch4s_version() }}",
  "com.kubuszok" %% "arch4s-importer" % "{{ arch4s_version() }}" % Test // JVM only
)

// hand the compiled .tasty files to the forked test JVM
Test / fork := true
Test / javaOptions += s"-Darch4s.tastyClasspath=${(Test / fullClasspath).value.map(_.data.getAbsolutePath).mkString(java.io.File.pathSeparator)}"
```

then import with `TastyImporter.importSystemProperty("arch4s.tastyClasspath")` (see
[Importing TASTy](importing.md)). The example project in this repository wires exactly this for its own
`Compile / classDirectory`.

## Scala CLI

```scala
//> using scala 3.9.0
//> using dep com.kubuszok::arch4s-core:{{ arch4s_version() }}
//> using dep com.kubuszok::arch4s-lang:{{ arch4s_version() }}
//> using dep com.kubuszok::arch4s-library:{{ arch4s_version() }}
//> using dep com.kubuszok::arch4s-importer:{{ arch4s_version() }}

import arch4s.core.*
import arch4s.importer.TastyImporter
import arch4s.lang.*
import arch4s.library.*

println(s"model=${ScalaTypes(Nil).isEmpty} dsl=${types != null} rules=${Slices != null} importer=${TastyImporter != null}")
// expected output:
// model=true dsl=true rules=true importer=true
```

## Notes

- The importer must run with the **same Scala 3 version** that produced the `.tasty` files (arch4s pins 3.9.0).
- `arch4s-importer` is JVM-only because `TastyInspector` needs the compiler and `java.nio`; everything else is
  cross-platform, so architecture tests can also run on Scala.js/Native test setups as long as the model is
  provided (or imported on the JVM side).
- Every ` ```scala ` snippet in this documentation that carries `//> using` directives is compiled and run
  against the published artifacts by `just -f docs/Justfile test-snippets` (via
  [scala-cli-md-spec](https://github.com/kubuszok/scala-cli-md-spec)), so the examples you read are the examples
  that work.
