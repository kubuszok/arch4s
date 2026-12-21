package arch4s.importer

import arch4s.core.*

class TastyImporterTest extends munit.FunSuite:
  // build.sbt passes -Darch4s.testClasses=<Test/classDirectory> and forks the test JVM
  val imported: ScalaTypes = TastyImporter.importSystemProperty("arch4s.testClasses")

  test("imports fixture types from tasty files") {
    assert(
      imported.byFullName(TypeName("arch4s.importer.fixtures.alpha.AlphaService")).isDefined,
      "AlphaService missing"
    )
    assert(imported.byFullName(TypeName("arch4s.importer.fixtures.beta.BetaRepo")).isDefined, "BetaRepo missing")
    assert(
      imported.byFullName(TypeName("arch4s.importer.fixtures.beta.BetaHelper")).isDefined,
      "BetaHelper (object) missing"
    )
    assert(imported.byFullName(TypeName("arch4s.importer.fixtures.gamma.GammaImpl")).isDefined, "GammaImpl missing")
  }

  test("captures package names and class flags") {
    val alpha = imported.byFullName(TypeName("arch4s.importer.fixtures.alpha.AlphaService")).get
    assertEquals(alpha.packageName, "arch4s.importer.fixtures.alpha")
    assert(alpha.isCaseClass, "AlphaService should be a case class")
    val helper = imported.byFullName(TypeName("arch4s.importer.fixtures.beta.BetaHelper")).get
    assert(helper.isObject, "BetaHelper should be an object")
    val gamma = imported.byFullName(TypeName("arch4s.importer.fixtures.gamma.GammaImpl")).get
    assert(
      gamma.parents.contains(TypeRef("arch4s.importer.fixtures.gamma.GammaTrait")),
      s"GammaImpl parents: ${gamma.parents}"
    )
    assert(
      gamma.annotations.contains(TypeRef("arch4s.importer.fixtures.gamma.marker")),
      s"GammaImpl annotations: ${gamma.annotations}"
    )
  }

  test("captures call dependencies attributed to members") {
    val alpha = imported.byFullName(TypeName("arch4s.importer.fixtures.alpha.AlphaService")).get
    val targets = alpha.dependencies.map(_.target.fullName).distinct
    assert(targets.contains("arch4s.importer.fixtures.beta.BetaRepo"), s"targets: $targets")
    assert(targets.contains("arch4s.importer.fixtures.beta.BetaHelper"), s"targets: $targets")
    val calls = alpha.dependencies.filter(_.kind == DepKind.Call)
    assert(
      calls.exists(d => d.target.fullName == "arch4s.importer.fixtures.beta.BetaRepo" && d.originMember.isDefined),
      s"calls: ${calls.map(d => (d.target.fullName, d.originMember))}"
    )
  }

  test("captures inheritance and annotation dependency edges") {
    val gamma = imported.byFullName(TypeName("arch4s.importer.fixtures.gamma.GammaImpl")).get
    assert(
      gamma.dependencies.exists(d =>
        d.kind == DepKind.Inheritance && d.target.fullName == "arch4s.importer.fixtures.gamma.GammaTrait"
      ),
      s"deps: ${gamma.dependencies}"
    )
    assert(
      gamma.dependencies.exists(d =>
        d.kind == DepKind.Annotation && d.target.fullName == "arch4s.importer.fixtures.gamma.marker"
      ),
      s"deps: ${gamma.dependencies}"
    )
  }

  test("captures members with signatures and source positions") {
    val repo = imported.byFullName(TypeName("arch4s.importer.fixtures.beta.BetaRepo")).get
    val find = repo.methods.find(_.name == "find")
    assert(find.isDefined, s"methods: ${repo.methods.map(_.name)}")
    assert(find.get.parameterTypes.exists(_.endsWith("String")), s"params: ${find.get.parameterTypes}")
    assert(find.get.pos.isDefined, "member should have a source position")
    val alpha = imported.byFullName(TypeName("arch4s.importer.fixtures.alpha.AlphaService")).get
    assert(alpha.fields.exists(_.name == "repo"), s"fields: ${alpha.fields.map(_.name)}")
  }

  test("captures @throws clauses and instance-of checks") {
    val gamma = imported.byFullName(TypeName("arch4s.importer.fixtures.gamma.GammaImpl")).get
    val parse = gamma.methods.find(_.name == "parse")
    assert(parse.isDefined, s"methods: ${gamma.methods.map(_.name)}")
    assert(
      parse.get.throwsClause.contains(TypeRef("java.lang.IllegalArgumentException")),
      s"throwsClause: ${parse.get.throwsClause}"
    )
    assert(
      gamma.dependencies.exists(d => d.kind == DepKind.InstanceOf && d.target.fullName == "java.lang.String"),
      s"deps: ${gamma.dependencies}"
    )
  }

  test("opaque types are captured as their own type references (not dealiased)") {
    val repo = imported.byFullName(TypeName("arch4s.importer.fixtures.opaque.UserRepo")).get
    assert(
      repo.dependencies.exists(d =>
        d.kind == DepKind.TypeReference && d.target.fullName == "arch4s.importer.fixtures.opaque.Ids.UserId"
      ),
      s"deps: ${repo.dependencies.map(d => (d.kind, d.target.fullName))}"
    )
    // generic type argument is captured at the class level (erased), not as UserId[String]
    assert(
      repo.dependencies.exists(d => d.target.fullName == "scala.collection.immutable.List"),
      s"deps: ${repo.dependencies.map(_.target.fullName)}"
    )
  }

  test("@publicApi/@internal annotations are captured on types") {
    val api = imported.byFullName(TypeName("arch4s.importer.fixtures.pub.ApiService")).get
    assert(api.annotations.contains(TypeRef("arch4s.core.publicApi")), s"annotations: ${api.annotations}")
    assert(
      api.dependencies.exists(d => d.kind == DepKind.Annotation && d.target.fullName == "arch4s.core.publicApi"),
      s"deps: ${api.dependencies}"
    )
    val secret = imported.byFullName(TypeName("arch4s.importer.fixtures.pub.SecretHelper")).get
    assert(secret.annotations.contains(TypeRef("arch4s.core.internal")), s"annotations: ${secret.annotations}")
  }

  test("generic type references are captured") {
    val alpha = imported.byFullName(TypeName("arch4s.importer.fixtures.alpha.AlphaService")).get
    assert(
      alpha.dependencies.exists(d =>
        d.kind == DepKind.TypeReference && d.target.fullName == "arch4s.importer.fixtures.beta.BetaRepo"
      ),
      s"type refs: ${alpha.dependencies.filter(_.kind == DepKind.TypeReference).map(_.target.fullName)}"
    )
  }

  test("dependency targets are only types - never packages, <root> or <special-ops>") {
    val notTypes = Set("<root>", "<special-ops>") ++ imported.packages
    val offenders = imported.dependencies.filter(d => notTypes(d.target.fullName))
    assertEquals(offenders, Nil, s"non-type dependency targets: $offenders")
  }

  test("one case class field of a forbidden type yields only <init> and the accessor") {
    val cf = imported.byFullName(TypeName("arch4s.importer.fixtures.origins.CaseField")).get
    val forbidden = "arch4s.importer.fixtures.origins.Forbidden"
    val members = cf.dependencies.filter(_.target.fullName == forbidden).flatMap(_.originMember).distinct.sorted
    assertEquals(members, List("<init>", "forbidden"), s"origin members: $members")
  }

  test("dependencies in lambdas and local defs are attributed to the enclosing method") {
    val service = imported.byFullName(TypeName("arch4s.importer.fixtures.origins.Service")).get
    val forbidden = "arch4s.importer.fixtures.origins.Forbidden"
    val byMember = service.dependencies.filter(_.target.fullName == forbidden).flatMap(_.originMember).distinct.sorted
    assertEquals(byMember, List("direct", "viaLambda", "viaLocalDef"), s"origin members: $byMember")
  }

  test("dependencies of a nested class belong to the nested class only") {
    val worker = imported.byFullName(TypeName("arch4s.importer.fixtures.origins.Service.Worker")).get
    val service = imported.byFullName(TypeName("arch4s.importer.fixtures.origins.Service")).get
    val forbidden = "arch4s.importer.fixtures.origins.Forbidden"
    assert(
      worker.dependencies.exists(d => d.target.fullName == forbidden && d.originMember.contains("work")),
      s"worker deps: ${worker.dependencies}"
    )
    assert(
      !service.dependencies.exists(d => d.target.fullName == forbidden && d.originMember.contains("work")),
      s"service should not own Worker.work: ${service.dependencies}"
    )
  }
end TastyImporterTest
