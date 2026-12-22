package arch4s.importer

import arch4s.core.*
import scala.jdk.CollectionConverters.*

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
      gamma.annotations.exists(_.ref == TypeRef("arch4s.importer.fixtures.gamma.marker")),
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
    assert(api.annotations.exists(_.ref == TypeRef("arch4s.core.publicApi")), s"annotations: ${api.annotations}")
    assert(
      api.dependencies.exists(d => d.kind == DepKind.Annotation && d.target.fullName == "arch4s.core.publicApi"),
      s"deps: ${api.dependencies}"
    )
    val secret = imported.byFullName(TypeName("arch4s.importer.fixtures.pub.SecretHelper")).get
    assert(secret.annotations.exists(_.ref == TypeRef("arch4s.core.internal")), s"annotations: ${secret.annotations}")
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

  test("companion object members are merged into the class entry") {
    val user = imported.byFullName(TypeName("arch4s.importer.fixtures.companions.User")).get
    val memberNames = user.members.map(_.name)
    assert(memberNames.contains("parse"), s"members: $memberNames")
    assert(memberNames.exists(_.startsWith("given_Encoder")), s"members: $memberNames")
    val encoder = "arch4s.importer.fixtures.companions.Encoder"
    assert(
      user.dependencies.exists(d =>
        d.target.fullName == encoder && d.originMember.exists(_.startsWith("given_Encoder"))
      ),
      s"deps: ${user.dependencies.map(d => (d.originMember, d.target.fullName))}"
    )
  }

  test("singleton enum cases are found in the model") {
    val status = imported.byFullName(TypeName("arch4s.importer.fixtures.companions.Status")).get
    val memberNames = status.members.map(_.name)
    assert(memberNames.contains("Open") && memberNames.contains("Closed"), s"members: $memberNames")
  }

  test("anonymous and same-named local classes are merged without losing parents") {
    val jobs = imported.byFullName(TypeName("arch4s.importer.fixtures.companions.Jobs._.anon")).get
    val parents = jobs.parents.map(_.fullName)
    assert(parents.contains("java.lang.Runnable"), s"parents: $parents")
    assert(parents.contains("java.io.Serializable"), s"parents: $parents")
    val locals = imported.byFullName(TypeName("arch4s.importer.fixtures.companions.Locals._.Local")).get
    assert(locals.ref.fullName == "arch4s.importer.fixtures.companions.Locals._.Local")
  }

  test("the synthetic per-file package object is not a type in the model") {
    val pkgObj = imported.types.filter(t => t.ref.fullName.contains("$package") || t.ref.fullName.endsWith(".package"))
    assertEquals(pkgObj, Nil, s"package objects in model: ${pkgObj.map(_.ref.fullName)}")
    // the companion of a top-level opaque type is re-homed to the package, as written in the source
    val userId = imported.byFullName(TypeName("arch4s.importer.fixtures.toplevel.UserId"))
    assert(
      userId.isDefined,
      s"UserId missing; model: ${imported.types.map(_.ref.fullName).filter(_.contains("toplevel"))}"
    )
  }

  test("member signatures and dependency targets spell top-level types the same way") {
    val user = imported.byFullName(TypeName("arch4s.importer.fixtures.toplevel.User")).get
    val id = user.members.find(_.name == "id").get
    val expected = "arch4s.importer.fixtures.toplevel.UserId"
    assertEquals(id.returnType, Some(expected))
    assert(
      user.dependencies.exists(d => d.target.fullName == expected),
      s"deps: ${user.dependencies.map(_.target.fullName)}"
    )
  }

  test("abstract override members carry the Override and Abstract flags; the super accessor is Synthetic") {
    val stacked = imported.byFullName(TypeName("arch4s.importer.fixtures.flags.Stacked")).get
    val routes = stacked.methods.find(_.name == "routes").get
    assert(routes.flags(MemberFlag.Override), s"routes flags: ${routes.flags}")
    assert(routes.flags(MemberFlag.Abstract), s"routes flags: ${routes.flags}")
    val superAccessor = stacked.methods.find(_.name.contains("$super$")).get
    assert(superAccessor.flags(MemberFlag.Synthetic), s"super accessor flags: ${superAccessor.flags}")
    val plain = imported.byFullName(TypeName("arch4s.importer.fixtures.flags.Plain")).get
    val plainRoutes = plain.methods.find(_.name == "routes").get
    assert(plainRoutes.flags(MemberFlag.Override) && !plainRoutes.flags(MemberFlag.Abstract))
  }

  test("positions name the declaring file regardless of the import order") {
    val classes = java.nio.file.Path.of(System.getProperty("arch4s.testClasses"))
    val tastyFiles = {
      val stream = java.nio.file.Files.walk(classes)
      try stream.iterator().asScala.filter(_.toString.endsWith(".tasty")).toList
      finally stream.close()
    }
    val shape = tastyFiles.filter(_.toString.endsWith("pos/Shape.tasty"))
    val codec = tastyFiles.filter(_.toString.endsWith("pos/ShapeCodec.tasty"))
    assert(
      shape.size == 1 && codec.size == 1,
      s"fixtures not found: ${tastyFiles.map(_.toString).filter(_.contains("pos"))}"
    )
    def namedPos(model: ScalaTypes): Option[String] =
      for
        t <- model.byFullName(TypeName("arch4s.importer.fixtures.pos.Shape.Named"))
        m <- t.members.find(_.name == "<init>")
        p <- m.pos
      yield p.file
    val shapeFirst = namedPos(TastyImporter.importPaths(shape ++ codec, ImportOptions(includeJars = false)))
    val codecFirst = namedPos(TastyImporter.importPaths(codec ++ shape, ImportOptions(includeJars = false)))
    assert(shapeFirst.exists(_.endsWith("Positions.scala")), s"shape first: $shapeFirst")
    assert(codecFirst.exists(_.endsWith("Positions.scala")), s"codec first: $codecFirst")
  }

  test("dependency edges record the target member") {
    val signup = imported.byFullName(TypeName("arch4s.importer.fixtures.members.Signup")).get
    val mailer = "arch4s.importer.fixtures.members.Mailer"
    val members = signup.dependencies
      .filter(d => d.target.fullName == mailer && d.originMember.contains("run"))
      .flatMap(_.targetMember)
      .distinct
      .sorted
    assertEquals(members, List("send", "sendLater"), s"target members: $members")
  }

  test("annotation arguments are recorded with the annotation") {
    val api = imported.byFullName(TypeName("arch4s.importer.fixtures.members.Api")).get
    val a = api.methods.find(_.name == "a").get
    val b = api.methods.find(_.name == "b").get
    val depA = a.annotations.find(_.ref.fullName == "scala.deprecated")
    assert(depA.isDefined, s"a annotations: ${a.annotations}")
    assertEquals(depA.get.arguments, List(None -> "use b", None -> "1.2"))
    val depB = b.annotations.find(_.ref.fullName == "scala.deprecated")
    assert(depB.isDefined && depB.get.arguments.isEmpty, s"b annotations: ${b.annotations}")
  }

  test("importSystemProperty and importJavaClassPath accept ImportOptions") {
    // both entry points take options; with onlyPackages the model is filtered the same way
    System.setProperty("arch4s.testClasses", System.getProperty("arch4s.testClasses"))
    val filtered = TastyImporter.importSystemProperty(
      "arch4s.testClasses",
      ImportOptions.onlyPackages(Package("arch4s.importer.fixtures.alpha"))
    )
    assert(filtered.types.nonEmpty)
    assert(filtered.types.forall(_.packageName == "arch4s.importer.fixtures.alpha"))
    // accepts options and applies them to the java.class.path scan
    val viaJavaClassPath = TastyImporter.importJavaClassPath(
      ImportOptions(includeJars = false, onlyPackages = Some(Package("arch4s.importer.fixtures..")))
    )
    assert(viaJavaClassPath.types.forall(_.packageName.startsWith("arch4s.importer.fixtures.")))
    val empty = TastyImporter.importSystemProperty("arch4s.nonexistent.property")
    assert(empty.isEmpty)
  }
end TastyImporterTest
