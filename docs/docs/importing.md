# Importing TASTy

`arch4s-importer` (JVM only — `TastyInspector` needs `scala3-compiler` and `java.nio` at runtime) turns compiled
`.tasty` files into the `arch4s-core` model. All Scala 3 backends emit `.tasty`, so this works for code compiled
for JVM, Scala.js or Scala Native; the inspection itself runs on the JVM, normally inside a forked test.

## Wiring the build

Hand the test JVM a classpath of directories/jars containing `.tasty` files (the simplest is your own
`Compile / classDirectory` plus the dependency jars):

```scala
Test / fork := true
Test / javaOptions += s"-Darch4s.tastyClasspath=${(Test / fullClasspath).value.map(_.data.getAbsolutePath).mkString(java.io.File.pathSeparator)}"
```

## Importing

```scala
//> using scala 3.9.0
//> using dep com.kubuszok::arch4s-lang:{{ arch4s_version() }}
//> using dep com.kubuszok::arch4s-importer:{{ arch4s_version() }}

import arch4s.importer.{ImportOptions, TastyImporter}
import arch4s.lang.*

// from the system property wired up in the build (empty model if the property is not set)
val fromProperty = TastyImporter.importSystemProperty("arch4s.tastyClasspath")
println(s"fromProperty=${fromProperty.types.size}")
// expected output:
// fromProperty=0

// every entry point takes ImportOptions (default: ImportOptions()) - here: skip jars
val noJars = TastyImporter.importSystemProperty("arch4s.tastyClasspath", ImportOptions.doNotIncludeJars)

// from an explicit classpath string, or from paths (dirs are searched recursively, jars too)
val options = ImportOptions(onlyPackages = Some(pkg"com.myapp.."))
val filtered = options.apply(fromProperty)
println(s"filtered=${filtered.types.size}")
// expected output:
// filtered=0
```

```scala
//> using scala 3.9.0
//> using dep com.kubuszok::arch4s-lang:{{ arch4s_version() }}
//> using dep com.kubuszok::arch4s-importer:{{ arch4s_version() }}
// compile-only
import arch4s.importer.{ImportOptions, TastyImporter}
import arch4s.lang.*
import java.nio.file.Path

val a = TastyImporter.importSystemProperty() // default property: arch4s.tastyClasspath
val a2 = TastyImporter.importSystemProperty("arch4s.tastyClasspath", ImportOptions.doNotIncludeJars)
val b = TastyImporter.importClasspath(System.getProperty("java.class.path"))
val b2 = TastyImporter.importJavaClassPath(ImportOptions.doNotIncludeJars) // same, from java.class.path
val c = TastyImporter.importPaths(Seq(Path.of("target/scala-3.9.0/classes")))
val d = TastyImporter.importPaths(
  Seq(Path.of("target/scala-3.9.0/classes"), Path.of("some-dependency.jar")),
  ImportOptions(onlyPackages = Some(pkg"com.myapp.."), excludePackages = List(pkg"com.myapp..internal.."))
)
```

## ImportOptions

The equivalent of ArchUnit's `ImportOption`s:

- `onlyPackages: Option[Package]` — keep only types in matching packages;
- `excludePackages: List[Package]` — drop matching packages;
- `excludePathSegments: List[String]` — skip files whose path contains a segment (e.g. test output dirs);
- `includeJars: Boolean` — whether to scan jars on the given paths;
- ready-made: `ImportOptions.doNotIncludeJars`, `ImportOptions.doNotIncludeTests`
  (excludes `..test..`/`..tests..` packages and `test-types` dirs), or build one with
  `ImportOptions.onlyPackages(pkg"...")` / `ImportOptions.excludePackages(pkg"...", ...)`.

Path filters apply while scanning; package filters apply to the resulting model (`options(model)`), so they also
cover types coming from jars.

## What gets captured

For every class/trait/object/opaque type in the tasty files: flags (incl. `private[db]` as `Private`), annotations with their
constant arguments (`AnnotationRef`, e.g. `@publicApi`/`@internal` from `arch4s-core`), parents, members (methods,
**extension methods**, constructors, vals/vars — with parameters, return types, givens, `inline` flag), and
outgoing dependency edges attributed to the enclosing member with `DepKind` (`Inheritance`, `TypeReference`, `Call`,
`FieldAccess`, `Instantiation`, `Annotation`, `InstanceOf`), the called/accessed member on call and field-access
edges (`Dependency.targetMember`) with its constant arguments (`Dependency.arguments`), the calls an edge sits inside
of (`Dependency.enclosing`), and `file:line`. Opaque types keep their own name (`com.example.Ids.UserId`): references
are not dealiased, and the type has its own entry with `TypeFlag.Opaque` and its `underlying` type. A class (or opaque
type) and its companion object are merged into one entry, without the companion's constructor, and
top-level definitions are named as written in the source (`app.domain.UserId`, not `app.domain.<file>$package.UserId`)
— the synthetic per-file package object is not part of the model. Dependency targets are always types: packages,
`<root>` and `<special-ops>` are never recorded as targets, and synthetic members (case-class `copy`/accessors,
`writeReplace`, ...) do not add duplicate edges. The compiler's own annotations (`scala.annotation.internal`) are left
out, and varargs are recorded as `scala.collection.immutable.Seq`.

The inspector must run with the same Scala 3 version that produced the tasty files (arch4s pins 3.9.0).
