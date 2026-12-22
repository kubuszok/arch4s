package arch4s.lang

import arch4s.core.*

class DslGapsTest extends munit.FunSuite:
  private def cls(pkg: String, name: String, deps: Dependency*): ScalaType =
    val ref = TypeRef(s"$pkg.$name")
    ScalaType(ref, pkg, Set.empty, Nil, Nil, Nil, deps.map(d => d.copy(origin = ref)).toList)

  private def clsWithMembers(pkg: String, name: String, members: Member*): ScalaType =
    val ref = TypeRef(s"$pkg.$name")
    ScalaType(ref, pkg, Set.empty, Nil, Nil, members.toList.map(m => m.copy(owner = ref)), Nil)

  private def dep(target: String, member: Option[String] = None, kind: DepKind = DepKind.Call): Dependency =
    Dependency(TypeRef(""), member, TypeRef(target), kind)

  private val domain = cls("com.myapp.domain", "User")
  private val service = cls("com.myapp.service", "UserService", dep("com.myapp.domain.User"))
  private val web = cls("com.myapp.web", "WebController", dep("com.myapp.domain.User"))
  private val model = ScalaTypes(List(domain, service, web))

  test("in(typeName\"...\") segment restricts the rule to a single class") {
    val rule = types.should:
      in(TypeName("com.myapp.web.WebController")):
        not(access(types in Package("com.myapp..domain")))
    val err = intercept[Arch4sAssertionError](rule.check(model))
    assert(err.getMessage.contains("com.myapp.web.WebController"))
    // service does not access web, so a prohibition about web passes for it
    val ok = types.should:
      in(TypeName("com.myapp.service.UserService")):
        not(access(types in Package("com.myapp..web")))
    ok.check(model)
  }

  test("noTypes inverts access into a prohibition") {
    // web DOES access domain, so "no class in ..web may access ..domain" fails
    val rule = noTypes.should:
      in(Package("com.myapp..web")):
        access(types in Package("com.myapp..domain"))
    intercept[Arch4sAssertionError](rule.check(model))
    // web does not access service, so this prohibition passes
    val ok = noTypes.should:
      in(Package("com.myapp..web")):
        access(types in Package("com.myapp..service"))
    ok.check(model)
  }

  test("onlyBeAccessedBy checks reverse dependencies") {
    val rule = types.should:
      in(Package("com.myapp..domain")):
        onlyBeAccessedBy(types in Package("com.myapp..service"))
    // web also accesses domain -> violation
    val err = intercept[Arch4sAssertionError](rule.check(model))
    assert(err.getMessage.contains("com.myapp.web.WebController"), err.getMessage)
    assert(err.getMessage.contains("only be accessed by"), err.getMessage)
    // allowing both service and web passes
    val ok = types.should:
      in(Package("com.myapp..domain")):
        onlyBeAccessedBy(types in Package("com.myapp..service"), types in Package("com.myapp..web"))
    ok.check(model)
  }

  test("member-level rules: methods/fields origin filters") {
    val a = clsWithMembers(
      "com.myapp.a",
      "A",
      Member("m", MemberKind.Method, TypeRef("com.myapp.a.A"), "m(): Unit"),
      Member("f", MemberKind.Val, TypeRef("com.myapp.a.A"), "f: Int")
    )
    val withDeps =
      a.copy(dependencies = List(dep("com.myapp.b.B", Some("m")), dep("com.myapp.c.C", Some("f"), DepKind.FieldAccess)))
    val b = cls("com.myapp.b", "B")
    val c = cls("com.myapp.c", "C")
    val m = ScalaTypes(List(withDeps, b, c))
    // methods of A must not access ..b -> violation (m calls B)
    val methodsRule = types.should:
      in(Package("com.myapp..a")):
        methods:
          not(access(types in Package("com.myapp..b")))
    intercept[Arch4sAssertionError](methodsRule.check(m))
    // fields of A must not access ..c -> violation (f accesses C)
    val fieldsRule = types.should:
      in(Package("com.myapp..a")):
        fields:
          not(access(types in Package("com.myapp..c")))
    intercept[Arch4sAssertionError](fieldsRule.check(m))
    // methods of A must not access ..c -> passes (the C dep comes from the field)
    val ok = types.should:
      in(Package("com.myapp..a")):
        methods:
          not(access(types in Package("com.myapp..c")))
    ok.check(m)
  }

  test("selector predicates: that/annotatedWith/haveNameMatching/withFlag") {
    val ann = AnnotationRef(TypeRef("com.myapp.Marker"))
    val caseCls =
      ScalaType(TypeRef("com.myapp.domain.User"), "com.myapp.domain", Set(TypeFlag.Case), List(ann), Nil, Nil, Nil)
    val plain = cls("com.myapp.domain", "Plain")
    val sel = types
      .that(_.isCaseClass, "are case types")
      .annotatedWith(TypeName("com.myapp.Marker"))
      .haveNameMatching("Us.r")
    assert(sel.matchesType(caseCls))
    assert(!sel.matchesType(plain))
    assert(TypeSelector.all.withFlag(TypeFlag.Case).matchesType(caseCls))
    assert(!TypeSelector.all.withFlag(TypeFlag.Case).matchesType(plain))
    // a rule using such a selector as prohibition target works end to end
    val rule = types.should:
      in(Package("com.myapp..domain")):
        not(access(sel))
    rule.check(ScalaTypes(List(caseCls, plain)))
  }

  test("allowEmptyShould: rule matching no types fails by default, passes when allowed") {
    val rule = types.should:
      in(Package("com.nonexistent..")):
        not(access(types in Package("com.myapp..")))
    intercept[Arch4sAssertionError](rule.check(model))
    rule.allowEmptyShould.check(model)
  }

  test("priority orders violations in the report and is settable via priority()") {
    val low = priority(Priority.LOW).types.should:
      in(Package("com.myapp..service")):
        not(access(types in Package("com.myapp..domain")))
    val high = priority(Priority.HIGH).types.should:
      in(Package("com.myapp..web")):
        not(access(types in Package("com.myapp..domain")))
    val result = low.and(high).evaluate(model)
    assert(result.hasViolation)
    val report = result.report
    val highIdx = report.indexOf("com.myapp.web.WebController")
    val lowIdx = report.indexOf("com.myapp.service.UserService")
    assert(highIdx >= 0 && lowIdx >= 0 && highIdx < lowIdx, report)
  }
end DslGapsTest
