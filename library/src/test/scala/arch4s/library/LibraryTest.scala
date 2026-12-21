package arch4s.library

import arch4s.core.*
import arch4s.lang.Arch4sAssertionError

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
