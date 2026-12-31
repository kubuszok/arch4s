package arch4s.lang

import arch4s.core.*

/** A hand-built model so DSL semantics can be tested without the tasty importer. */
object TestModel:
  def cls(pkg: String, name: String, deps: Dependency*): ScalaType =
    val ref = TypeRef(s"$pkg.$name")
    ScalaType(ref, pkg, Set.empty, Nil, Nil, Nil, deps.toList)

  def dep(origin: ScalaType, target: String, kind: DepKind = DepKind.Call): Dependency =
    Dependency(origin.ref, Some("run"), TypeRef(target), kind)

  val web: ScalaType = cls("com.myapp.web", "WebController")
  val service: ScalaType = cls("com.myapp.service", "UserService")
  val infra: ScalaType = cls("com.myapp.infra.db", "UserRepository")

  def model: ScalaTypes =
    val webWithDeps = web.copy(dependencies = List(dep(web, "com.myapp.service.UserService")))
    val serviceWithDeps = service.copy(dependencies = List(dep(service, "com.myapp.infra.db.UserRepository")))
    val infraWithDeps = infra.copy(dependencies = List(dep(infra, "com.myapp.service.UserService")))
    ScalaTypes(List(webWithDeps, serviceWithDeps, infraWithDeps))
end TestModel

class DslTest extends munit.FunSuite:
  import TestModel.*

  test("prohibition rule passes when nothing forbidden is accessed (braceless)") {
    val rule = types.should:
      in(Package("com.myapp..web")):
        not(access(types in Package("com.myapp..infra")))
    rule.check(model)
  }

  test("prohibition rule fails when a forbidden dependency exists (braceless)") {
    val badModel = ScalaTypes(List(web.copy(dependencies = List(dep(web, "com.myapp.infra.db.UserRepository")))))
    val rule = types.should:
      in(Package("com.myapp..web")):
        not(access(types in Package("com.myapp..infra")))
    val err = intercept[Arch4sAssertionError](rule.check(badModel))
    assert(err.getMessage.contains("com.myapp.web.WebController"))
    assert(err.getMessage.contains("com.myapp.infra.db.UserRepository"))
    assert(err.getMessage.contains("forbidden"))
  }

  test("may-only rule: allowed access passes, other access fails") {
    val rule = types.should:
      in(Package("com.myapp..web")):
        access(types in Package("com.myapp..service"))
    // web -> service is allowed
    rule.check(model)
    // web -> infra is not in the permission list
    val badModel =
      ScalaTypes(List(web.copy(dependencies = List(dep(web, "com.myapp.infra.db.UserRepository"))), infra))
    val err = intercept[Arch4sAssertionError](rule.check(badModel))
    assert(err.getMessage.contains("may only access"))
  }

  test("intra-package dependencies are always allowed in may-only segments") {
    val other = cls("com.myapp.web", "WebHelper")
    val webWithIntra = web.copy(dependencies = List(dep(web, "com.myapp.web.WebHelper")))
    val rule = types.should:
      in(Package("com.myapp..web")):
        access(types in Package("com.myapp..service"))
    rule.check(ScalaTypes(List(webWithIntra, other, service, infra)))
  }

  test("braces syntax with semicolons works like braceless") {
    val rule = types.should {
      in(Package("com.myapp..web")) {
        not(access(types in Package("com.myapp..infra"))); access(types in Package("com.myapp..service"))
      }
    }
    rule.check(model)
    val badModel = ScalaTypes(List(web.copy(dependencies = List(dep(web, "com.myapp.infra.db.UserRepository")))))
    intercept[Arch4sAssertionError](rule.check(badModel))
  }

  test("top-level prohibition without a segment applies to all types") {
    val rule = types.should:
      not(access(types in Package("com.myapp..infra")))
    // service -> infra exists in the model, so this must fail
    val err = intercept[Arch4sAssertionError](rule.check(model))
    assert(err.getMessage.contains("com.myapp.service.UserService"))
  }

  test("multiple segments are all evaluated") {
    val rule = types.should:
      in(Package("com.myapp..web")):
        not(access(types in Package("com.myapp..infra")))
      in(Package("com.myapp..infra")):
        not(access(types in Package("com.myapp..service")))
    // infra -> service violates the second segment
    val err = intercept[Arch4sAssertionError](rule.check(model))
    assert(err.getMessage.contains("com.myapp.infra.db.UserRepository"))
  }

  test("dependencies to types outside the imported model are ignored") {
    val withExternal =
      web.copy(dependencies = List(dep(web, "java.util.ArrayList"), dep(web, "scala.collection.immutable.List")))
    val rule = types.should:
      in(Package("com.myapp..web")):
        access(types in Package("com.myapp..service"))
    rule.check(ScalaTypes(List(withExternal, service, infra)))
  }

  test("rule description lists segments and directives") {
    val rule = types.should:
      in(Package("com.myapp..web")):
        not(access(types in Package("com.myapp..infra")))
        access(types in Package("com.myapp..service"))
    assert(rule.description.contains("types in package 'com.myapp..web'"))
    assert(rule.description.contains("not access types in package 'com.myapp..infra'"))
    assert(rule.description.contains("access types in package 'com.myapp..service'"))
  }

  test("and/or composition") {
    val r1 = types.should:
      in(Package("com.myapp..web")):
        not(access(types in Package("com.myapp..infra")))
    val r2 = types.should:
      in(Package("com.myapp..infra")):
        not(access(types in Package("com.myapp..web")))
    r1.and(r2).check(model)
    assert(r1.evaluate(model).hasViolation == false)
    val bad = ScalaTypes(List(web.copy(dependencies = List(dep(web, "com.myapp.infra.db.UserRepository")))))
    assert(r1.and(r2).evaluate(bad).hasViolation)
  }

  test("as re-describes the rule and its failure report") {
    val rule = types.should:
      in(Package("com.myapp..web")):
        not(access(types in Package("com.myapp..infra")))
    val bad = ScalaTypes(List(web.copy(dependencies = List(dep(web, "com.myapp.infra.db.UserRepository"))), infra))
    val report = rule.as("web must go through services").evaluate(bad).report
    assertEquals(report.linesIterator.next(), "Architecture rule violated: web must go through services", report)
  }

  test("and/or keep priority, allowEmpty and name of the combined rules") {
    val rule = types.should:
      in(Package("com.myapp..web")):
        not(access(types in Package("com.myapp..infra")))
    val strict = rule.named("web-infra").asPriority(Priority.HIGH).allowEmptyShould
    for combined <- List(strict.and(strict), strict.or(strict)) do
      assertEquals(combined.name, Some("web-infra"))
      assertEquals(combined.priority, Priority.HIGH)
      assert(combined.allowEmpty)
      assert(combined.checkEither(ScalaTypes(Nil)).isRight, "combined rule should pass on an empty model")
  }

  test("violations carry origin, member, target and kind, and key on them") {
    val rule = types.should:
      in(Package("com.myapp..web")):
        not(access(types in Package("com.myapp..infra")))
    val bad = ScalaTypes(List(web.copy(dependencies = List(dep(web, "com.myapp.infra.db.UserRepository"))), infra))
    val v = rule.evaluate(bad).violations.head
    assertEquals(v.origin, Some(web.ref))
    assertEquals(v.originMember, Some("run"))
    assertEquals(v.target, Some(infra.ref))
    assertEquals(v.kind, Some(DepKind.Call))
    assertEquals(v.key, s"${web.ref.fullName}|run|${infra.ref.fullName}|Call")
  }

  test("onlyBeAccessedBy reports one violation per accessing member") {
    val dbRef = TypeRef("com.myapp.infra.db.Db")
    val controllerRef = TypeRef("com.myapp.web.Controller")
    val controller = cls(
      "com.myapp.web",
      "Controller",
      Dependency(controllerRef, Some("list"), dbRef, DepKind.Call),
      Dependency(controllerRef, Some("save"), dbRef, DepKind.Call)
    )
    val model = ScalaTypes(List(controller, cls("com.myapp.infra.db", "Db")))
    val rule = types.should:
      in(Package("com.myapp..infra")):
        onlyBeAccessedBy(types in Package("com.myapp..service"))
    val violations = rule.evaluate(model).violations
    assertEquals(violations.size, 2, s"violations: ${violations.map(_.description)}")
    assert(violations.exists(v => v.originMember.contains("list") && v.target == Some(dbRef)))
    assert(violations.exists(v => v.originMember.contains("save") && v.target == Some(dbRef)))
  }

  test("a selector can be the subject of a rule (in(selector) and selector.should)") {
    val repoRef = TypeRef("com.myapp.repo.UserRepository")
    val webRef = TypeRef("com.myapp.web.WebController")
    val repo = cls(
      "com.myapp.repo",
      "UserRepository",
      Dependency(repoRef, Some("run"), TypeRef("com.myapp.infra.db.Db"), DepKind.Call)
    )
    val controller = cls(
      "com.myapp.web",
      "WebController",
      Dependency(webRef, Some("run"), TypeRef("com.myapp.infra.db.Db"), DepKind.Call)
    )
    val db = cls("com.myapp.infra.db", "Db")
    val model = ScalaTypes(List(repo, controller, db))
    val subject = (types in Package("com.myapp..")).haveNameMatching("Repository$")
    val rule1 = types.should:
      in(subject):
        not(access(types in Package("com.myapp..infra")))
    val rule2 = subject.should:
      not(access(types in Package("com.myapp..infra")))
    for rule <- List(rule1, rule2) do
      val violations = rule.evaluate(model).violations
      assertEquals(violations.size, 1, s"violations: ${violations.map(_.description)}")
      assert(violations.head.description.contains("UserRepository"))
  }

  test("selector shorthands are available on the types root") {
    val caseClass = cls("com.myapp.domain", "User").copy(flags = Set(TypeFlag.Case))
    val plain = cls("com.myapp.domain", "Helper")
    val model = ScalaTypes(List(caseClass, plain))
    val rule = types
      .withFlag(TypeFlag.Case)
      .should:
        not(access(types in Package("com.myapp..infra")))
    assertEquals(rule.evaluate(model).considered, 1)
  }

  test("onlyAccess also checks targets outside the imported model") {
    val userRef = TypeRef("com.myapp.domain.User")
    val user = cls(
      "com.myapp.domain",
      "User",
      Dependency(userRef, None, TypeRef("java.lang.String"), DepKind.TypeReference),
      Dependency(userRef, None, TypeRef("io.circe.Encoder"), DepKind.TypeReference)
    )
    val model = ScalaTypes(List(user))
    val onlyJdk = types.should:
      in(Package("com.myapp.domain")):
        onlyAccess(types in Package("java.."))
    val violations = onlyJdk.evaluate(model).violations
    assertEquals(violations.size, 1, s"violations: ${violations.map(_.description)}")
    assert(violations.head.description.contains("io.circe.Encoder"))
    val onlyJdkAndCirce = types.should:
      in(Package("com.myapp.domain")):
        onlyAccess(types in Package("java.."), types in Package("io.circe.."))
    assert(!onlyJdkAndCirce.evaluate(model).hasViolation)
  }

  test("exactly matches only the one package, not its sub-packages") {
    assert(PackagePattern.matchesExactly(Package("app.orders"), "app.orders"))
    assert(!PackagePattern.matchesExactly(Package("app.orders"), "app.orders.domain"))
    val wiringRef = TypeRef("app.orders.Wiring")
    val orderRef = TypeRef("app.orders.domain.Order")
    val wiring = cls("app.orders", "Wiring", Dependency(wiringRef, Some("run"), TypeRef("app.infra.Db"), DepKind.Call))
    val domain =
      cls("app.orders.domain", "Order", Dependency(orderRef, Some("run"), TypeRef("app.infra.Db"), DepKind.Call))
    val db = cls("app.infra", "Db")
    val model = ScalaTypes(List(wiring, domain, db))
    val rule = types.should:
      in(exactly(pkg"app.orders")):
        not(access(types in pkg"app..infra"))
    val violations = rule.evaluate(model).violations
    assertEquals(violations.size, 1, s"violations: ${violations.map(_.description)}")
    assert(violations.head.description.contains("app.orders.Wiring"))
    assert(!violations.head.description.contains("Order"))
  }

  test("access(method\"Owner.member\") restricts the prohibition to that target member") {
    val mailerRef = TypeRef("com.myapp.mail.Mailer")
    val signupRef = TypeRef("com.myapp.service.Signup")
    def call(member: String) = Dependency(signupRef, Some("run"), mailerRef, DepKind.Call, None, Some(member))
    val signup = cls("com.myapp.service", "Signup", call("send"), call("sendLater"))
    val mailer = cls("com.myapp.mail", "Mailer")
    val model = ScalaTypes(List(signup, mailer))
    val noSend = types.should:
      in(Package("com.myapp..service")):
        not(access(method"com.myapp.mail.Mailer.send"))
    val violations = noSend.evaluate(model).violations
    assertEquals(violations.size, 1, s"violations: ${violations.map(_.description)}")
    assert(violations.head.description.contains("Mailer.send,"), violations.head.description)
    assert(!violations.head.description.contains("sendLater"))
    // a simple method name matches that member of any accessed type
    val noSendAnywhere = types.should:
      in(Package("com.myapp..service")):
        not(access(method"send"))
    assertEquals(noSendAnywhere.evaluate(model).violations.size, 1)
  }

  private val transactor = TypeRef("app.db.Transactor")
  private val inTx = EnclosingCall(transactor, "inTransaction")
  private val mailerType = TypeRef("app.mail.Mailer")

  private def signupModel(edges: (String, List[EnclosingCall])*): ScalaTypes =
    val ref = TypeRef("app.services.Signup")
    ScalaTypes(
      List(
        cls(
          "app.services",
          "Signup",
          edges.map((member, enclosing) =>
            Dependency(ref, Some(member), mailerType, DepKind.Call, None, Some("send"), enclosing)
          )*
        ),
        cls("app.mail", "Mailer"),
        cls("app.db", "Transactor")
      )
    )

  test("inside(method) restricts directives to dependencies inside that call, at any depth") {
    val foreach = EnclosingCall(TypeRef("scala.collection.immutable.List"), "foreach")
    val model =
      signupModel("in" -> List(inTx), "nested" -> List(foreach, inTx), "after" -> Nil, "loop" -> List(foreach))
    val rule = types.should:
      in(pkg"app.services.."):
        inside(method"app.db.Transactor.inTransaction"):
          not(access(method"app.mail.Mailer.send"))
    val violations = rule.evaluate(model).violations
    assertEquals(violations.flatMap(_.originMember), List("in", "nested"))
    assert(
      violations.head.description.contains("inside 'app.db.Transactor.inTransaction'"),
      violations.head.description
    )
    assert(rule.description.contains("inside 'app.db.Transactor.inTransaction'"), rule.description)
  }

  test("inside matches simple names on any owner, dotted names on that owner only; nested blocks must all match") {
    val model = signupModel("in" -> List(inTx), "after" -> Nil)
    def violationsOf(rule: ArchRule) = rule.evaluate(model).violations.flatMap(_.originMember)
    val simple = types.should:
      in(pkg"app.services.."):
        inside(method"inTransaction"):
          not(access(types in pkg"app.mail.."))
    assertEquals(violationsOf(simple), List("in"))
    val otherOwner = types.should:
      in(pkg"app.services.."):
        inside(method"app.db.Other.inTransaction"):
          not(access(types in pkg"app.mail.."))
    assertEquals(violationsOf(otherOwner), Nil)
    val both = types.should:
      in(pkg"app.services.."):
        inside(method"inTransaction"):
          inside(method"foreach"):
            not(access(types in pkg"app.mail.."))
    assertEquals(violationsOf(both), Nil)
  }

  test("access permitted only inside a call is a violation elsewhere") {
    val model = signupModel("in" -> List(inTx), "after" -> Nil)
    val rule = types.should:
      in(pkg"app.services.."):
        inside(method"app.db.Transactor.inTransaction"):
          access(types in pkg"app.mail..")
    assertEquals(rule.evaluate(model).violations.flatMap(_.originMember), List("after"))
    val only = types.should:
      in(pkg"app.services.."):
        inside(method"app.db.Transactor.inTransaction"):
          onlyAccess(types in pkg"app.mail..")
    assertEquals(only.evaluate(model).violations.flatMap(_.originMember), List("after"))
  }
end DslTest
