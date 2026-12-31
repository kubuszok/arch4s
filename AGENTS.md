# arch4s

An ArchUnit-style architecture testing library for Scala 3. Instead of scanning JVM
bytecode (ArchUnit's ASM approach), it reads `.tasty` files with `TastyInspector`,
which gives exact type information and works for code compiled by any Scala 3
backend (JVM, Scala.js, Scala Native all emit `.tasty`; the inspector itself runs
on the JVM in tests).

## Layout

Multi-module sbt build (mirrors TNG/ArchUnit's separation):

```
core/       arch4s-core       backend-agnostic model: ScalaTypes, ScalaType, Member, Dependency, PackagePattern,
                              opaque name types (Package, TypeName, MethodName) + NameError/ValidationErrors + NameValidation
lang/       arch4s-lang       ArchRule, EvaluationResult, Violation + the rule DSL in `object dsl`, incl. the
                              compile-time validated interpolators pkg"..."/theType"..."/typeName"..."/method"..."
                              and the theType[T] macro (Hearth-based; Hearth is cross-published, so the macros
                              live in lang and expand on JVM/JS/Native - one `import arch4s.lang.*` is enough)
importer/   arch4s-importer   TastyImporter: .tasty files (dirs/jars) -> core model, via scala3-tasty-inspector
library/    arch4s-library    ready-made rules: Slices.noPackageCycles, Architectures.layeredArchitecture
example/    arch4s-example    demo app (web/service/infra/domain/legacy packages: @publicApi/@internal,
                              private[db] type, traits, opaque Ids.UserId, extension methods, a deliberate
                              legacy violator) + munit ArchitectureTest running rules against its own .tasty -
                              every rule has a passing AND a failing assertion so tests cannot be no-ops
```

## Code guidelines

- Scala 3.9.0 only, idiomatic Scala 3. Scala already has functions, so do not port
  ArchUnit's Java wrapper types (`ChainableFunction`, `DescribedPredicate`, ...):
  `ArchRule` is a case class holding a plain `ScalaTypes => EvaluationResult`
  function (composable with `andThen`/`compose`) plus extension methods
  (`rule(types)`, `check`, `and`, `or`, `as`); `TypeSelector` holds a plain
  `ScalaType => Boolean` and combines with `Function1.and`/`or`.
- Rule DSL uses context functions and braceless syntax (no `_.` lambdas):

  ```scala
  import arch4s.lang.*     // the whole DSL incl. pkg"..."/theType"..."/typeName"..."/method"..."

  val rule = types.should:
    in(pkg"com.myapp..web"):
      not(access(types in pkg"com.myapp..infra"))
      access(types in pkg"com.myapp..service")

  rule.check(importedClasses)
  ```

  The DSL verbs (`in`, `access`, `not`) are top-level defs with a
  `using RuleScope` parameter filled by the `should` block's context function -
  that is what makes them callable bare inside the block. Braces form works too.
  `pkg"..."`/`theType"..."`/`typeName"..."`/`method"..."` are macro interpolators in
  arch4s.lang (object dsl) that validate the literal at compile time;
  `Package("...")`/`TypeName("...")`
  construct the same validated values at runtime (failures are a non-empty
  sorted set of the NameError enum). `..` in a
  package pattern is the ArchUnit wildcard (any number of segments).
  `in` is overloaded on the opaque types `Package`/`TypeName`/`TypesRoot`
  (`types in theType[Foo]`); overloads share erasure, so they carry
  `@targetName`. Single types use one name, `theType`, in two spellings:
  `theType[com.myapp.Foo]` (macro computing the model name at compile time;
  a bare abstract type param falls back to a runtime `hearth.typename.TypeName[T]`,
  which prints opaque types correctly - ClassTag would erase them) and `theType"com.myapp.Foo"`
  (compile-time validated literal). Both return a `TypeRoot`
  usable as rule root (`theType[Foo].should:`), selector (`access(theType[Foo])`,
  `types in theType[Foo]`, `in(theType"..."):` segment) and - via
  `scala.Dynamic` - member selector (`theType[Foo].bar` is a validated
  `MethodName`, for use in `method(...)` origin restrictions; matching is by
  simple name, so overloads are indistinguishable). Not Java's
  `Foo.class`. Primitives and arrays map to `scala.Int`/`scala.Array`;
  opaque types keep their own name in the theType[T] macro (ClassTag would
  erase them) and are recorded as their own deps by the importer.
  `inside(method"...")` scopes directives to dependencies in a lambda/by-name argument
  of that call (`Dependency.enclosing`).
  `check` throws; `checkEither` returns Either[NonEmptyViolations, Unit].
  Rules can be named (`rule.named("...")`) and aggregated into an
  `ArchRuleSet(name, rules...)`: `checkAll`/`checkAllEither` verify all rules
  in one pass over the model and report which (named) rules failed.
- The importer merges a companion object into the entry of its class or opaque type.
  `Dependency.fromCompanion`/`toCompanion` keep the two sides apart, and edges between
  them go to `ScalaType.companionDependencies` - never into `dependencies`, where they
  would read as self-dependencies.
- `@publicApi`/`@internal` (arch4s.core annotations, captured by the importer)
  are checked by library.PublicApi rules (noPublicApiDependsOnInternal,
  internalOnlyAccessedBy).
- Rules run test-framework style (no sbt plugin): tests import the compiled
  `.tasty` via `TastyImporter.importSystemProperty(...)` and call `rule.check(...)`.
  The build passes the class directory as a system property and forks the test JVM
  (see `Test / javaOptions` in build.sbt). `scala3-compiler` must be on the test
  runtime classpath for `TastyInspector` (the importer module declares it).
- Tests use munit. The importer must run with the same Scala 3 version that produced
  the `.tasty` files (pinned via `scalaVersion`).
- No per-file license headers (the LICENSE file covers the repo). Package `arch4s.*`
  for library modules (`com.example.*` in example/).
- The interpolators/`theType[T]` macro live in `lang` itself (Hearth 0.4.7 is
  cross-published for JVM/JS/Native, so `core`/`lang`/`library` stay pure Scala
  with no `scala.quoted` dependency at runtime; only `importer` is JVM-only).

## Build / publishing conventions (sbt-kubuszok)

- sbt 2.1.2 + sbt-kubuszok 0.2.6 (`project/plugins.sbt`). Do not re-add plugins it
  bundles (sbt-git, sbt-scalafmt, sbt-scoverage, sbt-pgp, sbt-mima, sbt-ide-settings,
  sbt-scalajs, sbt-scala-native, sbt-commandmatrix). Details: `sbt-kubuszok-setup`
  skill from the `kubuszok/agent-skills` marketplace.
- Versioning comes from git tags (sbt-git): a tag on HEAD = release, otherwise
  SNAPSHOT. Release with `sbt ci-release` (never add a custom `ci-release` alias).
- `projectType := ProjectType.ScalaLibrary` on published modules (core, lang,
  importer, library); example/root stay `NonPublished`. Root aggregates all
  modules and enables `KubuszokRootPlugin`; CI/test aliases come from
  `al.commandAliases(...)`.
- Cross-platform: `core`/`lang`/`library` build for JVM + Scala.js + Scala Native
  (`platforms` in build.sbt; they are pure Scala, no JVM-only APIs; the Hearth-based
  macros in `lang` expand on every platform). `importer` stays JVM-only (needs
  `scala3-compiler` + `java.nio`), and so does `example`, whose tests drive the
  importer. Run all axes with `sbt test`, or per axis: `ci-jvm-3`,
  `ci-js-3`, `ci-native-3`.
- Formatting: scalafmt (`.scalafmt.conf`, dialect scala3, braceless DSL preserved via
  `rewrite.scala3.removeOptionalBraces = false`). CI checks it; locally run
  `scalafmtAll` and `scalafmtSbt` before committing. `scalafmtOnCompile` is on locally.
- Verify before pushing: `sbt "show version ; show isSnapshot"`, `sbt projects`,
  `sbt ci-jvm-3`, `sbt publishLocal`, `sbt "show coreJVM3/publish/skip"` (project ids
  get axis suffixes on sbt 2).

## Agent plugins

`.claude/settings.json` enables the `sbt`, `metals`, `sbt-kubuszok` and
`scala-cli-md-spec` plugins from the `kubuszok` marketplace (kubuszok/agent-skills):
use the sbt server (never bare batch `sbt` in agents), Metals MCP for
lookups/compile errors, the sbt-kubuszok skills when touching `project/plugins.sbt`
or `build.sbt`, and the scala-cli-md-spec skill when touching `docs/` or
`scripts/test-snippets.scala`.

## Documentation (zensical + scala-cli-md-spec)

- Docs live in `docs/` (same conventions as hearth/kindlings/scala-cli-md-spec):
  `docs/zensical.toml` (site config + nav, `strict = true`, no `site_url` - Read the
  Docs supplies the canonical URL), `docs/main.py` (macros plugin, exposes
  `{{ arch4s_version() }}` - git describe with a `-SNAPSHOT` suffix added when it is a
  tag+offset so it matches sbt dynver, then `[project.extra.local] tag`, then
  `CI_LATEST_TAG`, else `latest`), and the markdown pages in `docs/docs/`.
- The site is published on Read the Docs via the repo-root `.readthedocs.yaml`
  (v2 config: `pip install zensical`, `zensical build -f docs/zensical.toml`, then copy
  `docs/site/*` to `$READTHEDOCS_OUTPUT/html/`). Do not add a CI job for the site -
  RTD builds it from that dot config. `docs/site/` is git-ignored.
- `docs/Justfile` targets: `build` (`uvx --from zensical zensical build`), `serve`
  (`zensical serve --dev-addr {{dev_addr}}`; the address defaults to
  `localhost:8000` and can be selected locally with e.g.
  `ZENSICAL_DEV_ADDR=127.0.0.1:8080 just -f docs/Justfile serve`), and
  `test-snippets`, which runs `sbt --client "publish-local-for-tests"`, extracts the
  version with a guarded `sbt -batch -error 'print version'` (never `sbt --client
  'print ...'` in `$(...)` - non-TTY stdout races and can come back empty), then runs
  `scala-cli run scripts/test-snippets.scala -- --extra "arch4s-version=<version>" "$PWD/docs/docs"`.
- `scripts/test-snippets.scala` is a scala-cli-md-spec runner: every ` ```scala `
  block in `docs/docs/*.md` that carries `//> using` directives is extracted and run
  as a standalone scala-cli snippet (blocks without `//> using` are documentation
  only). The runner interpolates `{{ arch4s_version() }}` (and any other
  `[project.extra]` keys from zensical.toml) into snippets before running them.
  Markers: `// expected output:`, `// expected error:`, `// expected compile error:`,
  `// compile-only`, `// file: x - part of y`. Keep snippets self-contained and their
  printed output deterministic.
- Use `{{ arch4s_version() }}` in `//> using dep com.kubuszok::arch4s-...:{{ arch4s_version() }}`
  lines so docs always test against the version being built.
- Publish the docs site **before** publishing the Maven artifacts (CI builds docs
  first): `just -f docs/Justfile build` must pass, and `just -f docs/Justfile
  test-snippets` must pass before committing doc changes.
- `README.md` stays short, Chimney/Hearth-style: badges, a short intro with highlights, the Read the Docs
  pointer, Scaladex/Maven links, a small module table, and a contribution pointer. Detailed documentation
  lives in `docs/` (published on RTD); contributor instructions (setup, local checks, PRs, releases) live in
  `CONTRIBUTING.md`; code guidelines live in this file.
