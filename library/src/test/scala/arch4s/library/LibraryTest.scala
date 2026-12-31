package arch4s.library

import arch4s.core.*
import arch4s.lang.Arch4sAssertionError
import arch4s.lang.pkg

class LibraryTest extends munit.FunSuite:
  private def cls(pkg: String, name: String, deps: (String, DepKind)*): ScalaType =
    val ref = TypeRef(s"$pkg.$name")
    ScalaType(ref, pkg, Set.empty, Nil, Nil, Nil, deps.map((t, k) => Dependency(ref, None, TypeRef(t), k)).toList)

  test("noPackageCycles passes on an acyclic package graph") {
    val model = ScalaTypes(
      List(
        cls("com.app.web", "Web", ("com.app.service.Svc", DepKind.Call)),
        cls("com.app.service", "Svc", ("com.app.infra.Repo", DepKind.Call)),
        cls("com.app.infra", "Repo")
      )
    )
    Slices.noPackageCycles().check(model)
  }

  test("noPackageCycles reports a concrete cycle") {
    val model = ScalaTypes(
      List(
        cls("com.app.a", "A", ("com.app.b.B", DepKind.Call)),
        cls("com.app.b", "B", ("com.app.c.C", DepKind.Call)),
        cls("com.app.c", "C", ("com.app.a.A", DepKind.TypeReference))
      )
    )
    val err = intercept[Arch4sAssertionError](Slices.noPackageCycles().check(model))
    assert(
      err.getMessage.contains("com.app.a") && err.getMessage.contains("com.app.b") && err.getMessage.contains(
        "com.app.c"
      )
    )
    assert(err.getMessage.contains("->"))
  }

  test("noPackageCycles detects a self-dependency between two types of one package") {
    val model = ScalaTypes(
      List(cls("com.app.a", "A", ("com.app.b.B", DepKind.Call)), cls("com.app.b", "B", ("com.app.a.A", DepKind.Call)))
    )
    val result = Slices.noPackageCycles().evaluate(model)
    assert(result.hasViolation)
  }

  test("noPackageCycles sees cycles through targets outside the model (e.g. top-level opaque types)") {
    // UserId/OrderId have no ScalaType of their own; their package must come from the name
    val model = ScalaTypes(
      List(
        cls("shop.users", "User", ("shop.orders.OrderId", DepKind.TypeReference)),
        cls("shop.orders", "Order", ("shop.users.UserId", DepKind.TypeReference))
      )
    )
    val result = Slices.noPackageCycles(pkg"shop..").evaluate(model)
    assert(result.hasViolation, s"expected a cycle, got: ${result.violations}")
    assert(result.violations.head.description.contains("shop.users"))
    assert(result.violations.head.description.contains("shop.orders"))
  }

  test("noPackageCycles resolves the package of a nested target through the model") {
    val model = ScalaTypes(
      List(
        cls("com.app", "Outer", ("com.app2.Outer2.Inner", DepKind.Call)),
        cls("com.app2", "Outer2"),
        cls("com.app2", "Outer2.Inner", ("com.app.Outer", DepKind.Call))
      )
    )
    val result = Slices.noPackageCycles().evaluate(model)
    assert(result.hasViolation, s"expected com.app <-> com.app2 cycle, got: ${result.violations}")
  }

  test("noTypeCycles ignores edges between a type and its nested types") {
    val model = ScalaTypes(
      List(
        cls("com.app", "Outer", ("com.app.Outer.Inner", DepKind.Call)),
        cls("com.app", "Outer.Inner", ("com.app.Outer", DepKind.Call))
      )
    )
    val result = Slices.noTypeCycles().evaluate(model)
    assert(!result.hasViolation, s"false cycle: ${result.violations}")
  }

  private def edge(from: String, to: String, fromCompanion: Boolean = false, toCompanion: Boolean = false) =
    Dependency(
      TypeRef(from),
      None,
      TypeRef(to),
      DepKind.Call,
      fromCompanion = fromCompanion,
      toCompanion = toCompanion
    )

  test("noTypeCycles does not take a companion's factory method for a cycle") {
    val sender = cls("app", "Sender").copy(
      dependencies = List(edge("app.Sender", "app.LoggingSender", fromCompanion = true)),
      companionDependencies = List(edge("app.Sender", "app.Sender", fromCompanion = true))
    )
    val logging = cls("app", "LoggingSender", ("app.Sender", DepKind.Inheritance))
    assertEquals(Slices.noTypeCycles().evaluate(ScalaTypes(List(sender, logging))).violations, Nil)
  }

  test("noTypeCycles reports a cycle through a companion") {
    val registry =
      cls("app", "Registry").copy(dependencies = List(edge("app.Registry", "app.Entry", fromCompanion = true)))
    val entry = cls("app", "Entry").copy(dependencies = List(edge("app.Entry", "app.Registry", toCompanion = true)))
    val violations = Slices.noTypeCycles().evaluate(ScalaTypes(List(registry, entry))).violations
    assertEquals(violations.size, 1)
    assert(violations.head.description.contains("app.Registry (companion)"), violations.head.description)
  }

  test("noTypeCycles ignores a type and its companion using each other, but sees a cycle that needs both") {
    val links = List(edge("app.Job", "app.Job", toCompanion = true), edge("app.Job", "app.Job", fromCompanion = true))
    val alone = cls("app", "Job").copy(companionDependencies = links)
    assertEquals(Slices.noTypeCycles().evaluate(ScalaTypes(List(alone))).violations, Nil)
    val job = alone.copy(dependencies = List(edge("app.Job", "app.Runner", fromCompanion = true)))
    val runner = cls("app", "Runner", ("app.Job", DepKind.Instantiation))
    val violations = Slices.noTypeCycles().evaluate(ScalaTypes(List(job, runner))).violations
    assertEquals(violations.size, 1)
    val nodes = violations.head.description.stripPrefix("class dependency cycle: ").split(" -> ").toList
    assertEquals(nodes.toSet, Set("app.Job", "app.Job (companion)", "app.Runner"))
    assertEquals(nodes.head, nodes.last)
  }

  test("cycles across groups are found even when the first cycle in the component stays within one group") {
    // every start node: the pair a <-> a' is a cycle of its own, the one through b is not found first
    val graph = Map("a" -> Set("a'", "b"), "a'" -> Set("a"), "b" -> Set("a"))
    assertEquals(CycleFinder.findCycles(graph, _.stripSuffix("'")).map(_.toSet), List(Set("a", "b")))
    assertEquals(CycleFinder.findCycles(Map("a" -> Set("a'"), "a'" -> Set("a")), _.stripSuffix("'")), Nil)
  }

  test("noTypeCycles still reports real cycles") {
    val model = ScalaTypes(
      List(cls("com.app", "A", ("com.app.B", DepKind.Call)), cls("com.app", "B", ("com.app.A", DepKind.Call)))
    )
    assert(Slices.noTypeCycles().evaluate(model).hasViolation)
  }

  test("layeredArchitecture passes when layers only depend downwards") {
    import Architectures.*
    val model = ScalaTypes(
      List(
        cls("com.app.web", "Web", ("com.app.service.Svc", DepKind.Call)),
        cls("com.app.service", "Svc", ("com.app.infra.Repo", DepKind.Call)),
        cls("com.app.infra", "Repo")
      )
    )
    layeredArchitecture(
      Layer("web", Package("com.app..web")),
      Layer("service", Package("com.app..service")),
      Layer("infra", Package("com.app..infra"))
    ).check(model)
  }

  test("layeredArchitecture fails when a lower layer depends on a higher one") {
    import Architectures.*
    val model =
      ScalaTypes(List(cls("com.app.web", "Web"), cls("com.app.infra", "Repo", ("com.app.web.Web", DepKind.Call))))
    val rule = layeredArchitecture(Layer("web", Package("com.app..web")), Layer("infra", Package("com.app..infra")))
    val err = intercept[Arch4sAssertionError](rule.check(model))
    assert(err.getMessage.contains("com.app.infra.Repo"))
    assert(err.getMessage.contains("may only access"))
  }

  test("noCycles(\"app.(*)..\") groups sub-packages into feature slices and reports cross-feature cycles") {
    // orders and users use each other through different sub-packages
    val model = ScalaTypes(
      List(
        cls("app.orders.services", "Checkout", ("app.users.domain.User", DepKind.Call)),
        cls("app.users.domain", "User"),
        cls("app.users.services", "Profile", ("app.orders.domain.Order", DepKind.Call)),
        cls("app.orders.domain", "Order")
      )
    )
    val result = Slices.noCycles("app.(*)..").evaluate(model)
    assert(result.hasViolation, s"expected a slice cycle, got: ${result.violations}")
    assert(result.violations.head.description.contains("app.orders"))
    assert(result.violations.head.description.contains("app.users"))
    // the plain per-package rule does not see it
    assert(!Slices.noPackageCycles(Package("app..")).evaluate(model).hasViolation)
  }

  test("noCyclesBy groups by a custom function") {
    val model = ScalaTypes(
      List(
        cls("app.orders.services", "Checkout", ("app.users.domain.User", DepKind.Call)),
        cls("app.users.domain", "User", ("app.orders.services.Checkout", DepKind.Call))
      )
    )
    val byFeature = Slices.noCyclesBy("features")(pkg => Some(pkg.split('.').drop(1).headOption.getOrElse(pkg)))
    assert(byFeature.evaluate(model).hasViolation)
    val allOne = Slices.noCyclesBy("all")(_ => Some("all"))
    assert(!allOne.evaluate(model).hasViolation, "one slice cannot cycle with itself")
  }

  test("sliceOfPackage maps packages to slices with the capture substituted") {
    assertEquals(Slices.sliceOfPackage("app.(*)..", "app.orders.services"), Some("app.orders"))
    assertEquals(Slices.sliceOfPackage("app.(*)..", "app.orders"), Some("app.orders"))
    assertEquals(Slices.sliceOfPackage("app.(*)..", "other.orders"), None)
    assertEquals(Slices.sliceOfPackage("com.myapp.(*)..", "com.myapp.web.rest"), Some("com.myapp.web"))
  }
end LibraryTest
