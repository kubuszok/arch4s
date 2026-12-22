package arch4s.library

import arch4s.core.*
import arch4s.lang.{Arch4sAssertionError, ArchRule}

class RulesGapsTest extends munit.FunSuite:
  private def cls(pkg: String, name: String, deps: String*): ScalaType =
    val ref = TypeRef(s"$pkg.$name")
    ScalaType(
      ref,
      pkg,
      Set.empty,
      Nil,
      Nil,
      Nil,
      deps.map(t => Dependency(ref, None, TypeRef(t), DepKind.Call)).toList
    )

  private def annotatedCls(pkg: String, name: String, ann: String, deps: String*): ScalaType =
    val ref = TypeRef(s"$pkg.$name")
    ScalaType(
      ref,
      pkg,
      Set.empty,
      List(AnnotationRef(TypeRef(ann))),
      Nil,
      Nil,
      deps.map(t => Dependency(ref, None, TypeRef(t), DepKind.Call)).toList
    )

  // ---- Slices.noTypeCycles ----

  test("noTypeCycles passes on an acyclic class graph") {
    val model = ScalaTypes(
      List(cls("com.app.a", "A", "com.app.b.B"), cls("com.app.b", "B", "com.app.c.C"), cls("com.app.c", "C"))
    )
    Slices.noTypeCycles().check(model)
    Slices.noTypeCycles(Some(Package("com.app.."))).check(model)
  }

  test("noTypeCycles reports a concrete class cycle") {
    val model = ScalaTypes(List(cls("com.app.a", "A", "com.app.b.B"), cls("com.app.b", "B", "com.app.a.A")))
    val err = intercept[Arch4sAssertionError](Slices.noTypeCycles().check(model))
    assert(err.getMessage.contains("class dependency cycle"), err.getMessage)
    assert(err.getMessage.contains("com.app.a.A") && err.getMessage.contains("com.app.b.B"), err.getMessage)
  }

  // ---- Architectures: onion / hexagonal ----

  private def onionModel(rogue: Boolean): ScalaTypes =
    val base = List(
      cls("com.app.domain", "User"),
      cls("com.app.application", "UserService", "com.app.domain.User"),
      cls("com.app.adapters", "WebAdapter", "com.app.application.UserService", "com.app.domain.User")
    )
    val extra = if rogue then List(cls("com.app.rogue", "Rogue", "com.app.domain.User")) else Nil
    ScalaTypes(base ++ extra)

  test("onionArchitecture passes for a conforming model") {
    Architectures
      .onionArchitecture(Package("com.app..domain"), Package("com.app..application"), Package("com.app..adapters"))
      .check(onionModel(rogue = false))
  }

  test("onionArchitecture fails when an outside package accesses the domain") {
    val rule = Architectures.onionArchitecture(
      Package("com.app..domain"),
      Package("com.app..application"),
      Package("com.app..adapters")
    )
    val err = intercept[Arch4sAssertionError](rule.check(onionModel(rogue = true)))
    assert(err.getMessage.contains("com.app.rogue.Rogue"), err.getMessage)
    assert(err.getMessage.contains("only be accessed by"), err.getMessage)
  }

  test("hexagonalArchitecture fails when someone depends on the adapters") {
    val rule = Architectures.hexagonalArchitecture(
      Package("com.app..domain"),
      Package("com.app..ports"),
      Package("com.app..adapters")
    )
    val good = ScalaTypes(
      List(
        cls("com.app.domain", "User", "com.app.ports.UserPort"),
        cls("com.app.ports", "UserPort"),
        cls("com.app.adapters", "JdbcAdapter", "com.app.domain.User", "com.app.ports.UserPort"),
        cls("com.app.web", "Web", "com.app.domain.User")
      )
    )
    rule.check(good)
    val bad = ScalaTypes(good.types.map {
      case c if c.simpleName == "Web" =>
        c.copy(dependencies = List(Dependency(c.ref, None, TypeRef("com.app.adapters.JdbcAdapter"), DepKind.Call)))
      case c => c
    })
    val err = intercept[Arch4sAssertionError](rule.check(bad))
    assert(err.getMessage.contains("com.app.web.Web"), err.getMessage)
    assert(err.getMessage.contains("com.app.adapters.JdbcAdapter"), err.getMessage)
  }

  // ---- Freeze ----

  test("freeze tolerates stored violations and fails on new ones") {
    val store = new ViolationStore:
      var data: Set[String] = Set.empty
      def load(): Set[String] = data
      def save(keys: Set[String]): Unit = data = keys
    val rule = arch4s.lang.types.should:
      arch4s.lang.in(Package("com.app..a")):
        arch4s.lang.not(arch4s.lang.access(arch4s.lang.types in Package("com.app..")))
    val model1 = ScalaTypes(List(cls("com.app.a", "A", "com.app.b.B"), cls("com.app.b", "B")))
    // store the current violation, then the frozen rule passes
    Freeze.writeStore(rule, model1, store)
    assert(store.load().nonEmpty)
    Freeze.freeze(rule, store).check(model1)
    // a new violation (A -> C) is not frozen and fails
    val model2 = ScalaTypes(
      List(cls("com.app.a", "A", "com.app.b.B", "com.app.c.C"), cls("com.app.b", "B"), cls("com.app.c", "C"))
    )
    val err = intercept[Arch4sAssertionError](Freeze.freeze(rule, store).check(model2))
    assert(err.getMessage.contains("com.app.c.C"), err.getMessage)
    assert(!err.getMessage.contains("com.app.b.B"), err.getMessage)
  }

  test("freeze keeps the rule's name, priority and allowEmpty") {
    val store = new ViolationStore:
      var data: Set[String] = Set.empty
      def load(): Set[String] = data
      def save(keys: Set[String]): Unit = data = keys
    val rule = arch4s.lang.types
      .should:
        arch4s.lang.in(Package("com.app..a")):
          arch4s.lang.not(arch4s.lang.access(arch4s.lang.types in Package("com.app..")))
      .named("a-rule")
      .asPriority(arch4s.lang.Priority.HIGH)
      .allowEmptyShould
    val frozen = Freeze.freeze(rule, store)
    assertEquals(frozen.name, Some("a-rule"))
    assertEquals(frozen.priority, arch4s.lang.Priority.HIGH)
    assert(frozen.allowEmpty)
    assert(frozen.checkEither(ScalaTypes(Nil)).isRight)
  }

  test("frozen violations are keyed by the dependency edge, not the rule's wording") {
    val store = new ViolationStore:
      var data: Set[String] = Set.empty
      def load(): Set[String] = data
      def save(keys: Set[String]): Unit = data = keys
    val model = ScalaTypes(List(cls("com.app.web", "Controller", "com.app.infra.Db"), cls("com.app.infra", "Db")))
    def noInfra(p: Package) = arch4s.lang.types.should:
      arch4s.lang.in(p):
        arch4s.lang.not(arch4s.lang.access(arch4s.lang.types in Package("com.app..infra")))
    // freeze under one wording, check with an equivalent rule worded differently
    Freeze.writeStore(noInfra(Package("com.app..web")), model, store)
    val reworded = noInfra(Package("com.app..web")).as("web must not touch infra")
    assertEquals(Freeze.freeze(reworded, store).evaluate(model).violations.size, 0)
    // an equivalent pattern covers the same edges: no new violations either
    val equivalent = noInfra(Package("com.app..web.."))
    assertEquals(Freeze.freeze(equivalent, store).evaluate(model).violations.size, 0)
    // a genuinely new forbidden edge is not in the store and surfaces
    val withNew = ScalaTypes(
      List(
        cls("com.app.web", "Controller", "com.app.infra.Db", "com.app.infra.Db2"),
        cls("com.app.infra", "Db"),
        cls("com.app.infra", "Db2")
      )
    )
    val remaining = Freeze.freeze(noInfra(Package("com.app..web")), store).evaluate(withNew).violations
    assertEquals(remaining.map(_.target.map(_.fullName)), List(Some("com.app.infra.Db2")))
  }

  test("freeze drops fixed violations so a reintroduced one fails again") {
    val store = new ViolationStore:
      var data: Set[String] = Set.empty
      def load(): Set[String] = data
      def save(keys: Set[String]): Unit = data = keys
    val rule = arch4s.lang.types.should:
      arch4s.lang.in(Package("com.app.web")):
        arch4s.lang.not(arch4s.lang.access(arch4s.lang.types in Package("com.app.infra")))
    val broken = ScalaTypes(List(cls("com.app.web", "Controller", "com.app.infra.Db"), cls("com.app.infra", "Db")))
    val fixed = ScalaTypes(List(cls("com.app.web", "Controller"), cls("com.app.infra", "Db")))
    Freeze.writeStore(rule, broken, store)
    val frozen = Freeze.freeze(rule, store)
    assert(frozen.checkEither(broken).isRight, "frozen violation tolerated")
    assert(frozen.checkEither(fixed).isRight, "fixed model passes")
    assertEquals(store.load(), Set.empty, "store pruned after the violation was fixed")
    assertEquals(Freeze.staleViolations(rule, broken, store), Set.empty)
    assert(frozen.checkEither(broken).isLeft, "reintroduced violation fails again")
  }

  test("freeze with pruneStale = false leaves the store untouched") {
    val store = new ViolationStore:
      var data: Set[String] = Set.empty
      def load(): Set[String] = data
      def save(keys: Set[String]): Unit = data = keys
    val rule = arch4s.lang.types.should:
      arch4s.lang.in(Package("com.app.web")):
        arch4s.lang.not(arch4s.lang.access(arch4s.lang.types in Package("com.app.infra")))
    val broken = ScalaTypes(List(cls("com.app.web", "Controller", "com.app.infra.Db"), cls("com.app.infra", "Db")))
    val fixed = ScalaTypes(List(cls("com.app.web", "Controller"), cls("com.app.infra", "Db")))
    Freeze.writeStore(rule, broken, store)
    val stored = store.load()
    val frozen = Freeze.freeze(rule, store, pruneStale = false)
    assert(frozen.checkEither(fixed).isRight)
    assertEquals(store.load(), stored, "store unchanged")
    assertEquals(Freeze.staleViolations(rule, fixed, store), stored)
  }

  // ---- PlantUml ----

  test("PlantUml.parseEdges parses A --> B lines and skips comments") {
    val edges = PlantUml.parseEdges("""
      '@startuml
      com.app.web --> com.app.service
      ' a comment
      com.app.service --> com.app.infra
      @enduml
      """)
    assertEquals(
      edges,
      List((Package("com.app.web"), Package("com.app.service")), (Package("com.app.service"), Package("com.app.infra")))
    )
  }

  test("PlantUml.checkDependencies fails on dependencies the diagram does not allow") {
    val diagram = """
      com.app.web --> com.app.service
      com.app.service --> com.app.infra
      """
    val rule = PlantUml.checkDependencies(diagram)
    val good = ScalaTypes(
      List(
        cls("com.app.web", "Web", "com.app.service.Svc"),
        cls("com.app.service", "Svc", "com.app.infra.Repo"),
        cls("com.app.infra", "Repo")
      )
    )
    rule.check(good)
    val bad = ScalaTypes(good.types.map {
      case c if c.simpleName == "Web" =>
        c.copy(dependencies = c.dependencies :+ Dependency(c.ref, None, TypeRef("com.app.infra.Repo"), DepKind.Call))
      case c => c
    })
    val err = intercept[Arch4sAssertionError](rule.check(bad))
    assert(err.getMessage.contains("com.app.web"), err.getMessage)
    assert(err.getMessage.contains("com.app.infra"), err.getMessage)
  }

  // ---- Metrics ----

  test("Metrics.lakos counts types, edges, SCCs and cyclic edges") {
    val model = ScalaTypes(
      List(
        cls("com.app.a", "A", "com.app.b.B"),
        cls("com.app.b", "B", "com.app.c.C"),
        cls("com.app.c", "C", "com.app.a.A"),
        cls("com.app.d", "D")
      )
    )
    val m = Metrics.lakos(model)
    assertEquals(m.types, 4)
    assertEquals(m.dependencies, 3)
    assertEquals(m.stronglyConnectedComponents, 2) // {A,B,C} + {D}
    assertEquals(m.cyclicDependencies, 3)
  }

  // ---- Modules ----

  test("Modules.modulesByAnnotation groups types by the annotated package") {
    val model = ScalaTypes(
      List(
        annotatedCls("com.app.m1", "M1", "com.app.ModuleMarker"),
        cls("com.app.m1.sub", "A", "com.app.m2.B"),
        annotatedCls("com.app.m2", "M2", "com.app.ModuleMarker"),
        cls("com.app.m2", "B"),
        cls("com.app.other", "X")
      )
    )
    val modules = Modules.modulesByAnnotation(model, TypeName("com.app.ModuleMarker"))
    assert(modules.contains("com.app.m1"))
    assert(modules.contains("com.app.m2"))
    assert(modules("com.app.m1").map(_.simpleName).contains("A"))
    assert(modules("<unmoduled>").map(_.simpleName).contains("X"))
  }

  test("Modules.noCyclicModuleDependencies reports module cycles") {
    val acyclic = ScalaTypes(
      List(
        annotatedCls("com.app.m1", "M1", "com.app.ModuleMarker", "com.app.m2.B"),
        annotatedCls("com.app.m2", "M2", "com.app.ModuleMarker"),
        cls("com.app.m2", "B")
      )
    )
    Modules.noCyclicModuleDependencies(TypeName("com.app.ModuleMarker")).check(acyclic)
    val cyclic = ScalaTypes(
      List(
        annotatedCls("com.app.m1", "M1", "com.app.ModuleMarker", "com.app.m2.B"),
        annotatedCls("com.app.m2", "M2", "com.app.ModuleMarker", "com.app.m1.M1"),
        cls("com.app.m2", "B", "com.app.m1.M1")
      )
    )
    val err = intercept[Arch4sAssertionError](
      Modules.noCyclicModuleDependencies(TypeName("com.app.ModuleMarker")).check(cyclic)
    )
    assert(err.getMessage.contains("module dependency cycle"), err.getMessage)
    assert(err.getMessage.contains("com.app.m1") && err.getMessage.contains("com.app.m2"), err.getMessage)
  }

  // ---- GeneralCodingRules ----

  test("GeneralCodingRules.noJavaUtilLogging fails on java.util.logging usage") {
    val clean = ScalaTypes(List(cls("com.app.a", "A", "com.app.b.B"), cls("com.app.b", "B")))
    GeneralCodingRules.noJavaUtilLogging.check(clean)
    val dirty = ScalaTypes(List(cls("com.app.a", "A", "java.util.logging.Logger"), cls("com.app.b", "B")))
    val err = intercept[Arch4sAssertionError](GeneralCodingRules.noJavaUtilLogging.check(dirty))
    assert(err.getMessage.contains("java.util.logging.Logger"), err.getMessage)
  }

  test("GeneralCodingRules.noGenericExceptions fails on java.lang.Exception references") {
    val dirty = ScalaTypes(List(cls("com.app.a", "A", "java.lang.Exception")))
    val err = intercept[Arch4sAssertionError](GeneralCodingRules.noGenericExceptions.check(dirty))
    assert(err.getMessage.contains("java.lang.Exception"), err.getMessage)
    GeneralCodingRules.noGenericExceptions.check(
      ScalaTypes(List(cls("com.app.a", "A", "com.app.b.B"), cls("com.app.b", "B")))
    )
    GeneralCodingRules.noJodaTime.check(ScalaTypes(List(cls("com.app.a", "A"))))
  }
end RulesGapsTest
