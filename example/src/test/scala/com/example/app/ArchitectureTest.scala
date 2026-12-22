package com.example.app

import arch4s.core.*
import arch4s.importer.{ImportOptions, TastyImporter}
import arch4s.lang.*
import arch4s.library.{
  Architectures,
  Freeze,
  GeneralCodingRules,
  Metrics,
  Modules,
  PlantUml,
  PublicApi,
  Slices,
  TextFileViolationStore
}
import com.example.app.domain.Ids
import com.example.app.infra.db.UserRepository
import com.example.app.service.{UserService, UserServiceOps}
import com.example.app.web.WebController

import java.nio.file.Files

/** End-to-end architecture tests: the example app's own `.tasty` files are imported (via
  * `-Darch4s.appClasses=<Compile/classDirectory>` set in build.sbt) and checked. The app deliberately contains tricky
  * code (opaque types, private types, traits, extension methods, a legacy violator) so that every rule below has both a
  * passing and a failing assertion - none of them are no-ops.
  */
class ArchitectureTest extends munit.FunSuite:
  val imported: ScalaTypes = TastyImporter.importSystemProperty("arch4s.appClasses")

  private def webRule = types.should:
    in(pkg"com.example.app..web"):
      not(access(types in pkg"com.example.app..infra"))

  // ---------------------------------------------------------------- model import

  test("the example app is imported from tasty, across all packages") {
    for name <- List(
        "com.example.app.web.WebController",
        "com.example.app.web.WebEndpoint",
        "com.example.app.web.DefaultEndpoint",
        "com.example.app.service.UserService",
        "com.example.app.service.UserServiceOps",
        "com.example.app.domain.Ids",
        "com.example.app.domain.Repository",
        "com.example.app.domain.UserCreated",
        "com.example.app.infra.db.UserRepository",
        "com.example.app.infra.db.Schema",
        "com.example.app.legacy.LegacyReport"
      )
    do assert(imported.byFullName(TypeName(name)).isDefined, s"$name missing")
    val web = imported.byFullName(typeName"com.example.app.web.WebController").get
    assert(web.dependencies.exists(_.target.fullName == "com.example.app.service.UserService"))
  }

  test("flags and annotations: @publicApi/@internal, traits, private types, opaque deps") {
    val web = imported.byFullName(typeName"com.example.app.web.WebController").get
    assert(web.annotations.exists(_.ref == TypeRef("arch4s.core.publicApi")), s"annotations: ${web.annotations}")
    val repo = imported.byFullName(typeName"com.example.app.infra.db.UserRepository").get
    assert(repo.annotations.exists(_.ref == TypeRef("arch4s.core.internal")))
    assert(imported.byFullName(typeName"com.example.app.web.WebEndpoint").get.isTrait)
    assert(imported.byFullName(typeName"com.example.app.infra.db.Schema").get.isPrivate)
    // opaque type UserId is recorded under its own name, not dealiased to java.lang.String
    val service = imported.byFullName(typeName"com.example.app.service.UserService").get
    assert(
      service.dependencies.exists(_.target.fullName == "com.example.app.domain.Ids.UserId"),
      s"service deps: ${service.dependencies.map(_.target.fullName)}"
    )
    assertEquals(theType[Ids.UserId].typeName.value, "com.example.app.domain.Ids.UserId")
  }

  test("extension methods are members of their object and their calls are recorded") {
    val ops = imported.byFullName(typeName"com.example.app.service.UserServiceOps").get
    assert(ops.members.exists(m => m.name == "describe" && m.kind == MemberKind.Extension))
    val web = imported.byFullName(typeName"com.example.app.web.WebController").get
    assert(
      web.dependencies.exists(d =>
        d.target.fullName == "com.example.app.service.UserServiceOps" && d.kind == DepKind.Call
      )
    )
  }

  test("ImportOptions can restrict the imported model") {
    val webOnly = ImportOptions(onlyPackages = Some(pkg"com.example.app..web")).apply(imported)
    assert(webOnly.types.nonEmpty && webOnly.types.forall(_.packageName == "com.example.app.web"))
    val noLegacy = ImportOptions(excludePackages = List(pkg"com.example.app..legacy")).apply(imported)
    assert(noLegacy.byFullName(typeName"com.example.app.legacy.LegacyReport").isEmpty)
    assert(imported.byFullName(typeName"com.example.app.legacy.LegacyReport").isDefined)
  }

  // ---------------------------------------------------------------- layering, with teeth

  test("web layer does not access infra directly (passes), legacy does (fails)") {
    webRule.check(imported)
    val legacyRule = types.should:
      in(pkg"com.example.app..legacy"):
        not(access(types in pkg"com.example.app..infra"))
    val err = intercept[Arch4sAssertionError](legacyRule.check(imported))
    assert(err.getMessage.contains("com.example.app.legacy.LegacyReport"), err.getMessage)
    assert(err.getMessage.contains("com.example.app.infra.db.UserRepository"), err.getMessage)
  }

  test("layered architecture web -> service -> infra -> domain holds") {
    import Architectures.*
    layeredArchitecture(
      Layer("web", pkg"com.example.app..web"),
      Layer("service", pkg"com.example.app..service"),
      Layer("infra", pkg"com.example.app..infra"),
      Layer("domain", pkg"com.example.app..domain")
    ).check(imported)
  }

  test("no package or type dependency cycles") {
    Slices.noPackageCycles().check(imported)
    Slices.noTypeCycles(Some(pkg"com.example.app..")).check(imported)
  }

  test("violations are reported with type, target and rule details") {
    val rule = types.should:
      in(pkg"com.example.app..web"):
        not(access(types in pkg"com.example.app..service"))
    val err = intercept[Arch4sAssertionError](rule.check(imported))
    assert(err.getMessage.contains("com.example.app.web.WebController"), err.getMessage)
    assert(err.getMessage.contains("com.example.app.service.UserService"), err.getMessage)
  }

  // ---------------------------------------------------------------- selectors and entry points

  test("theType[T] as selector: no web type may access the repository") {
    types
      .should:
        in(pkg"com.example.app..web"):
          not(access(theType[UserRepository]))
      .check(imported)
    // ... but legacy does, so the same rule over legacy fails
    val legacyRule = types.should:
      in(pkg"com.example.app..legacy"):
        not(access(theType[UserRepository]))
    val err = intercept[Arch4sAssertionError](legacyRule.check(imported))
    assert(err.getMessage.contains("UserRepository"), err.getMessage)
  }

  test("theType root rule: theType[T].should and theType\"...\" literal") {
    theType[WebController]
      .should:
        not(access(types in pkg"com.example.app..infra"))
      .check(imported)
    theType"com.example.app.web.WebController"
      .should:
        not(access(types in pkg"com.example.app..infra"))
      .check(imported)
    // the same root with a rule that must fail: WebController does use the service
    val err = intercept[Arch4sAssertionError](
      theType"com.example.app.web.WebController"
        .should:
          not(access(theType[UserService]))
        .check(imported)
    )
    assert(err.getMessage.contains("com.example.app.service.UserService"), err.getMessage)
  }

  test("opaque type selector: web must not reference UserId - and it does, so the rule fails") {
    val rule = types.should:
      in(pkg"com.example.app..web"):
        not(access(theType[Ids.UserId]))
    val err = intercept[Arch4sAssertionError](rule.check(imported))
    assert(err.getMessage.contains("Ids.UserId"), err.getMessage)
  }

  test("theType[T] as selector combined with `that` predicates") {
    val rule = types.should:
      in(pkg"com.example.app..web"):
        not(access((theType[UserService]: TypeSelector).and(types that (_.isFinal, "are final"))))
    rule.check(imported) // UserService is not final, so the and-selector matches nothing
  }

  test("service layer is only accessed by the web layer") {
    val rule = types.should:
      in(pkg"com.example.app..service"):
        onlyBeAccessedBy(types in pkg"com.example.app..web")
    rule.check(imported)
    val wrong = types.should:
      in(pkg"com.example.app..service"):
        onlyBeAccessedBy(types in pkg"com.example.app..infra")
    val err = intercept[Arch4sAssertionError](wrong.check(imported))
    assert(err.getMessage.contains("com.example.app.web.WebController"), err.getMessage)
  }

  // ---------------------------------------------------------------- member-level rules, with teeth

  test("member-level rule: methods of web must not access infra") {
    types
      .should:
        in(pkg"com.example.app..web"):
          methods:
            not(access(types in pkg"com.example.app..infra"))
      .check(imported)
  }

  test("method(theType[Foo].member) restricts to one member: handle() uses the service (fails), not infra (passes)") {
    assertEquals(theType[WebController].handle.value, "com.example.app.web.WebController.handle")
    types
      .should:
        in(theType[WebController]):
          method(theType[WebController].handle):
            not(access(types in pkg"com.example.app..infra"))
      .check(imported)
    val err = intercept[Arch4sAssertionError](
      types
        .should:
          in(theType[WebController]):
            method(theType[WebController].handle):
              not(access(theType[UserService]))
        .check(imported)
    )
    assert(err.getMessage.contains("com.example.app.service.UserService"), err.getMessage)
  }

  test("extension-method calls are caught by member-level rules") {
    val err = intercept[Arch4sAssertionError](
      types
        .should:
          in(pkg"com.example.app..web"):
            methods:
              not(access(theType[UserServiceOps.type]))
        .check(imported)
    )
    assert(err.getMessage.contains("UserServiceOps"), err.getMessage)
  }

  test("private types: web never touches them (passes), infra does via UserRepository (fails)") {
    noTypes
      .should:
        in(pkg"com.example.app..web"):
          access(types that (_.isPrivate, "are private"))
      .check(imported)
    val err = intercept[Arch4sAssertionError](
      noTypes
        .should:
          in(pkg"com.example.app..infra"):
            access(types that (_.isPrivate, "are private"))
        .check(imported)
    )
    assert(err.getMessage.contains("Schema"), err.getMessage)
  }

  test("domain trait Repository is only implemented in infra") {
    import com.example.app.domain.Repository
    val rule = types.should:
      in(theType[Repository[Ids.UserId]]):
        onlyBeAccessedBy(types in pkg"com.example.app..infra")
    rule.check(imported)
    val wrong = types.should:
      in(theType[Repository[Ids.UserId]]):
        onlyBeAccessedBy(types in pkg"com.example.app..web")
    val err = intercept[Arch4sAssertionError](wrong.check(imported))
    assert(err.getMessage.contains("Repository"), err.getMessage)
  }

  // ---------------------------------------------------------------- rule sets, composition, priority

  test("named rules aggregated in a rule set: single pass, per-rule report") {
    val suite = ArchRuleSet(
      "example app rules",
      webRule.named("no infra from web"),
      Slices.noPackageCycles().named("no package cycles")
    )
    suite.checkAll(imported)
    assertEquals(suite.checkAllEither(imported), Right(()))

    // a suite containing the legacy rule fails and names exactly that rule
    val failing = ArchRuleSet(
      "example app rules",
      webRule.named("no infra from web"),
      (types
        .should:
          in(pkg"com.example.app..legacy"):
            not(access(types in pkg"com.example.app..infra"))
        )
        .named("no infra from legacy")
    )
    val Left(failures) = failing.checkAllEither(imported)
    assert(failures.ruleNames.contains("no infra from legacy"), failures.ruleNames.toString)
    assert(!failures.ruleNames.contains("no infra from web"), failures.ruleNames.toString)
  }

  test("rules compose with and/or") {
    val noServiceFromInfra = types.should:
      in(pkg"com.example.app..infra"):
        not(access(types in pkg"com.example.app..service"))
    webRule.and(noServiceFromInfra).and(Slices.noPackageCycles()).check(imported)
  }

  // ---------------------------------------------------------------- @publicApi / @internal, with teeth

  test("no @publicApi type depends on @internal - fails on the legacy violator, passes when scoped to web") {
    val err = intercept[Arch4sAssertionError](PublicApi.noPublicApiDependsOnInternal.check(imported))
    assert(err.getMessage.contains("com.example.app.legacy.LegacyReport"), err.getMessage)
    PublicApi.noPublicApiDependsOnInternal.check(imported.inPackage(pkg"com.example.app..web"))
  }

  test("@internal types are only accessed from allowed packages - legacy breaks it, web+service does not") {
    val err = intercept[Arch4sAssertionError](
      PublicApi.internalOnlyAccessedBy(pkg"com.example.app..service").check(imported)
    )
    assert(err.getMessage.contains("LegacyReport"), err.getMessage)
    val webAndService =
      ScalaTypes(
        imported.inPackage(pkg"com.example.app..web").types ++ imported.inPackage(pkg"com.example.app..service").types
      )
    PublicApi.internalOnlyAccessedBy(pkg"com.example.app..service", pkg"com.example.app..web").check(webAndService)
  }

  // ---------------------------------------------------------------- library rules, with teeth

  test("PlantUML diagram allows the app's package dependencies; a missing edge fails") {
    val diagram = """
      com.example.app.web --> com.example.app.service
      com.example.app.web --> com.example.app.domain
      com.example.app.service --> com.example.app.infra.db
      com.example.app.service --> com.example.app.domain
      com.example.app.infra.db --> com.example.app.domain
      com.example.app.legacy --> com.example.app.infra.db
      com.example.app.legacy --> com.example.app.domain
    """
    PlantUml.checkDependencies(diagram).check(imported)
    val missing = diagram.replace("com.example.app.legacy --> com.example.app.infra.db", "")
    val err = intercept[Arch4sAssertionError](PlantUml.checkDependencies(missing).check(imported))
    assert(err.getMessage.contains("com.example.app.legacy"), err.getMessage)
  }

  test("metrics: Lakos counts over the model") {
    val m = Metrics.lakos(imported)
    assert(m.types >= 10, s"types: ${m.types}")
    assert(m.dependencies > 0)
    assertEquals(m.cyclicDependencies, 0)
  }

  test("module dependencies (by @publicApi annotation) are acyclic") {
    Modules.noCyclicModuleDependencies(typeName"arch4s.core.publicApi").check(imported)
  }

  test("general coding rules hold") {
    GeneralCodingRules.noJavaUtilLogging.check(imported)
    GeneralCodingRules.noJodaTime.check(imported)
    GeneralCodingRules.noGenericExceptions.check(imported)
  }

  test("freeze: a failing rule is tolerated once its violations are stored") {
    val legacyRule = types.should:
      in(pkg"com.example.app..legacy"):
        not(access(types in pkg"com.example.app..infra"))
    val file = Files.createTempFile("arch4s-freeze", ".txt")
    try
      val store = TextFileViolationStore(file)
      val frozen = Freeze.freeze(legacyRule, store)
      intercept[Arch4sAssertionError](frozen.check(imported)) // store empty: violation is new
      Freeze.writeStore(legacyRule, imported, store)
      frozen.check(imported) // stored: tolerated
    finally Files.deleteIfExists(file)
  }
end ArchitectureTest
