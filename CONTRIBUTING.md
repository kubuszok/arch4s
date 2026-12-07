# Contributing to arch4s

First off, thanks for taking the time to contribute!

## How to start working with the code?

You need to have installed:

1. [`git`](https://github.com/git-guides)
2. a Java SDK (17+; sbt 2 requires it) — e.g. via [Sdkman](https://sdkman.io/)
3. `sbt` 2.1.2 (see `project/build.properties`)
4. an IDE with Scala support — [Scala Metals](https://scalameta.org/metals/) (VS Code, Vim, Emacs, ...) or
   IntelliJ IDEA with the Scala plugin. AI agents can use the `sbt`, `metals`, `sbt-kubuszok`, `hearth` and
   `scala-cli-md-spec` plugins of the [kubuszok/agent-skills](https://github.com/kubuszok/agent-skills)
   marketplace (enabled in `.claude/settings.json`)

Then:

1. [fork the repository](https://github.com/kubuszok/arch4s/fork) and clone your fork
2. run `sbt --client "test"` to check that everything compiles and passes on all platforms
   (per axis: `ci-jvm-3`, `ci-js-3`, `ci-native-3`)
3. open the folder in your IDE — it should recognize the sbt build with the modules `core`, `lang`, `importer`,
   `library` and `example`

## Checks to run before opening a PR

- formatting (CI runs `scalafmt --check`): fix with `sbt -batch "scalafmtAll ; scalafmtSbt"`
- tests on all platforms: `sbt -batch "test"`
- documentation snippets (CI runs this too): `just -f docs/Justfile test-snippets` — publishes the artifacts
  locally, then compiles and runs every `//> using` snippet in `docs/docs`
- docs site builds: `just -f docs/Justfile build`; preview locally with `just -f docs/Justfile serve`
  (address selectable via `ZENSICAL_DEV_ADDR=127.0.0.1:8080`)

## Pull requests

- branch from `master` and open a PR against `master`
- CI runs: the formatting check, the documentation snippets check, and build + tests on JVM, Scala.js and
  Scala Native
- keep the change minimal and follow the code guidelines in [AGENTS.md](AGENTS.md) (Scala 3 idioms, the DSL
  shape, validated name types, cross-platform rules, the docs conventions)

## Releases

- versions come from git tags (`0.1.0` style, no `v` prefix): a tag on HEAD is a release, anything in between is
  a `-SNAPSHOT`
- pushing a tag runs `release.yml` → `sbt ci-release` → signed publish to Maven Central (Sonatype)
- the documentation site is built by Read the Docs from the repo-root `.readthedocs.yaml` (zensical) on every
  push and tag
