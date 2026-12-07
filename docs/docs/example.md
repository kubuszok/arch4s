# Example app

The [`example/`](https://github.com/kubuszok/arch4s/tree/master/example) module in this repository is a complete,
runnable demo: a small app plus an munit suite that imports the app's own `.tasty` files and checks rules
against them.

```
example/src/main/scala/com/example/app/
├── web/      WebController (@publicApi), WebEndpoint trait, DefaultEndpoint
├── service/  UserService, UserServiceOps (extension methods)
├── domain/   Repository trait, UserCreated, Ids (opaque type UserId)
├── infra/db/ UserRepository (@internal), Schema (private[db])
└── legacy/   LegacyReport  — a deliberate violator, so tests have teeth
```

The build wires the importer (JVM-only, forked test):

```scala
Test / fork := true
Test / javaOptions += s"-Darch4s.appClasses=${(Compile / classDirectory).value}"
```

and the suite is a plain test — no runner, no annotations:

```scala
import arch4s.core.*
import arch4s.importer.{ImportOptions, TastyImporter}
import arch4s.lang.*
import arch4s.library.*

class ArchitectureTest extends munit.FunSuite:
  val imported: ScalaTypes = TastyImporter.importSystemProperty("arch4s.appClasses")

  test("web does not access infra") {
    val rule = types.should:
      in(pkg"com.example.app..web"):
        not(access(types in pkg"com.example.app..infra"))
    rule.check(imported)
  }

  test("no package cycles") {
    Slices.noPackageCycles().check(imported)
  }

  test("layered architecture") {
    Architectures
      .layeredArchitecture(
        Architectures.Layer("web", pkg"com.example.app..web"),
        Architectures.Layer("service", pkg"com.example.app..service"),
        Architectures.Layer("infra", pkg"com.example.app..infra")
      )
      .check(imported)
  }

  test("public API does not depend on internal") {
    PublicApi.noPublicApiDependsOnInternal.check(imported)
  }
```

Every rule in `ArchitectureTest` has both a passing and a failing assertion (e.g. the web rule passes, the same
rule against `..legacy` fails), so the tests cannot silently become no-ops. Run it with:

```bash
sbt -batch "example/Test/test"
```

The example deliberately exercises the tricky parts of the model: opaque types (`Ids.UserId` is imported under
its own name, not dealiased to `String`), `private[db]` types, traits, extension methods, `@publicApi`/`@internal`
annotations and source positions in violation messages.
