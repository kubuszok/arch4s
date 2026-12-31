package arch4s.importer

import arch4s.core.*

/** What dependency edges and type entries say beyond "A uses B": call arguments, enclosing calls, companions, opaque
  * types - and that compiler artifacts stay out of the model.
  */
class DependencyDetailsTest extends munit.FunSuite:
  private val fixtures = "arch4s.importer.fixtures"
  // build.sbt passes -Darch4s.testClasses=<Test/classDirectory> and forks the test JVM
  private val imported: ScalaTypes = TastyImporter.importSystemProperty("arch4s.testClasses")

  private def typeOf(name: String): ScalaType =
    imported.byFullName(TypeName(s"$fixtures.$name")).getOrElse(fail(s"$name missing"))

  // ---- constructors ----

  test("a class with a companion has only its own constructor") {
    def constructors(name: String) =
      typeOf(name).members.filter(_.kind == MemberKind.Constructor).map(_.parameterTypes.size)
    assertEquals(constructors("companions.User"), List(1)) // explicit companion
    assertEquals(constructors("artifacts.Circle"), List(1)) // compiler-made companion
    assertEquals(constructors("opaques.UserId"), Nil)
    assertEquals(constructors("artifacts.Sum"), List(0)) // a standalone object keeps its own
  }

  // ---- compiler artifacts ----

  test("compiler-internal annotations and types are not in the model") {
    val annotations = imported.types.flatMap(t => t.annotations ++ t.members.flatMap(_.annotations)).map(_.ref.fullName)
    assertEquals(annotations.filter(_.startsWith("scala.annotation.internal")), Nil)
    val targets = imported.dependencies.map(_.target.fullName)
    assertEquals(targets.filter(t => t.startsWith("scala.annotation.internal") || t.contains("<")), Nil)
    assert(annotations.contains("scala.deprecated"), "user annotations stay")
  }

  test("varargs are recorded as Seq") {
    val three = typeOf("artifacts.Sum").dependencies.filter(_.originMember.contains("three")).map(_.target.fullName)
    assert(three.contains("scala.collection.immutable.Seq"), s"targets: $three")
  }

  test("every origin member is a member of its type") {
    val orphans = for
      t <- imported.types
      origin <- t.dependencies.flatMap(_.originMember).distinct if !t.members.exists(_.name == origin)
    yield s"${t.name}.$origin"
    assertEquals(orphans, Nil)
  }

  test("an anonymous using parameter belongs to the constructor, a derived instance is kept") {
    val clock = TypeRef(s"$fixtures.artifacts.Clock")
    val stamper = typeOf("artifacts.Stamper").dependencies.filter(_.target == clock).flatMap(_.originMember)
    assertEquals(stamper.distinct, List("<init>", "stamp"))
    val payload = typeOf("artifacts.Payload").dependencies.map(_.target.fullName)
    assert(payload.contains(s"$fixtures.artifacts.Codec"), s"targets: $payload")
  }

  // ---- companions ----

  test("edges know which side of a companion pair they connect") {
    val logging = typeOf("companionedges.Sender").dependencies.filter(_.target.simpleName == "LoggingSender")
    assert(logging.nonEmpty && logging.forall(d => d.fromCompanion && !d.toCompanion), s"$logging")
    val parent = typeOf("companionedges.LoggingSender").dependencies.filter(_.target.simpleName == "Sender")
    assert(parent.nonEmpty && parent.forall(d => !d.fromCompanion && !d.toCompanion), s"$parent")
    val limit = typeOf("companionedges.Entry").dependencies.filter(_.target.simpleName == "Registry")
    assert(limit.nonEmpty && limit.forall(_.toCompanion), s"$limit")
    // an object without a class is not a companion
    val standalone = typeOf("arguments.Uses").dependencies.filter(_.target.simpleName == "Errors")
    assert(standalone.nonEmpty && standalone.forall(d => !d.fromCompanion && !d.toCompanion), s"$standalone")
  }

  test("edges between a type and its companion are kept apart from its dependencies") {
    val job = typeOf("companionedges.Job")
    assert(!job.dependencies.exists(_.target == job.ref))
    assertEquals(
      job.companionDependencies.map(d => (d.originMember, d.targetMember, d.fromCompanion, d.toCompanion)),
      List((Some("run"), Some("start"), false, true))
    )
  }

  // ---- opaque types ----

  test("opaque types are entries with their underlying type, merged with their companion") {
    val userId = typeOf("opaques.UserId")
    assert(userId.isOpaque && !userId.isObject, s"flags: ${userId.flags}")
    assertEquals(userId.underlying, Some(TypeRef("java.util.UUID")))
    assert(userId.members.exists(_.name == "apply"))
    assert(userId.parents.contains(TypeRef(s"$fixtures.opaques.IdCompanion")), s"parents: ${userId.parents}")
    assertEquals(userId.packageName, s"$fixtures.opaques")
    assert(
      userId.dependencies.exists(d => d.target.fullName == "java.util.UUID" && d.originMember.isEmpty),
      s"deps: ${userId.dependencies}"
    )
  }

  test("opaque types without companion, nested, bounded, generic, over another opaque type") {
    def underlying(name: String) = typeOf(s"opaques.$name").underlying.map(_.fullName)
    assertEquals(underlying("Email"), Some("java.lang.String"))
    assertEquals(underlying("Ids.OrderId"), Some("java.util.UUID"))
    assertEquals(underlying("Bounded"), Some("java.lang.String"))
    assertEquals(underlying("Box"), Some("scala.collection.immutable.List"))
    assertEquals(underlying("Admin"), Some(s"$fixtures.opaques.UserId"))
    // the definition belongs to the opaque type, not to the object around it
    assert(!typeOf("opaques.Ids").dependencies.exists(_.target.fullName == "java.util.UUID"))
    val hidden = typeOf("opaques.Hidden")
    assert(hidden.isPrivate)
    assertEquals(hidden.annotations.map(_.describe), List("scala.deprecated(old, 1)"))
    assertEquals(typeOf("opaques.User").underlying, None)
  }

  // ---- arguments ----

  private def argumentsIn(origin: String, member: String): List[List[(Option[String], Option[String])]] =
    typeOf("arguments.Uses").dependencies
      .filter(d => d.originMember.contains(origin) && d.targetMember.contains(member))
      .map(_.arguments)

  private def constants(texts: String*): List[(Option[String], Option[String])] =
    texts.toList.map(t => None -> Some(t))

  test("constant arguments of calls are recorded, computed ones are None") {
    assertEquals(argumentsIn("literal", "error"), List(constants("order-not-found", "404")))
    assertEquals(argumentsIn("computed", "error"), List(List(None -> None, None -> Some("500"))))
    assertEquals(argumentsIn("constant", "error"), List(constants("const-code", "-1")))
    assertEquals(argumentsIn("empty", "none"), List(Nil))
  }

  test("calls with different arguments are different edges") {
    assertEquals(argumentsIn("both", "error"), List(constants("a", "1"), constants("b", "2")))
  }

  test("named, defaulted, vararg and curried arguments; using arguments are left out") {
    assertEquals(
      argumentsIn("named", "error"),
      List(List(Some("code") -> Some("named"), Some("status") -> Some("404")))
    )
    assertEquals(argumentsIn("skipped", "opt"), List(List(Some("c") -> Some("z"))))
    assertEquals(argumentsIn("varargs", "tags"), List(constants("x", "y", "z")))
    assertEquals(argumentsIn("splice", "tags"), List(List(None -> Some("x"), None -> None)))
    assertEquals(argumentsIn("multi", "curried"), List(constants("a", "1")))
  }

  test("instantiations carry their arguments, with new and through a case class apply") {
    assertEquals(argumentsIn("newed", "<init>"), List(constants("newed", "401")))
    assertEquals(argumentsIn("caseApply", "apply"), List(constants("direct", "400")))
  }

  // ---- enclosing calls ----

  private def enclosingOf(origin: String, member: String): List[List[String]] =
    typeOf("enclosing.Signup").dependencies
      .filter(d => d.originMember.contains(origin) && d.targetMember.contains(member) && d.kind == DepKind.Call)
      .map(_.enclosing.map(_.describe.stripPrefix(s"$fixtures.enclosing.")))

  private val inTx = "Transactor.inTransaction"
  private val foreach = "scala.collection.immutable.List.foreach"

  test("dependencies in a by-name argument or a lambda know the call they are passed to") {
    assertEquals(enclosingOf("inside", "send"), List(List(inTx)))
    assertEquals(enclosingOf("lambda", "send"), List(List("Transactor.withConnection")))
    assertEquals(enclosingOf("eta", "send"), List(List(foreach)))
    assertEquals(enclosingOf("partial", "send"), List(List("scala.collection.immutable.List.collect")))
    assertEquals(enclosingOf("anonymous", "send"), List(List(inTx)))
    assertEquals(enclosingOf("topLevel", "send"), List(List("topLevelTx")))
  }

  test("dependencies next to the call, or evaluated before it, are not enclosed") {
    assertEquals(enclosingOf("after", "send"), List(Nil))
    assertEquals(enclosingOf("both", "send"), List(List(inTx), Nil))
    assertEquals(enclosingOf("strict", "address"), List(Nil))
    // statements before the lambda run once, before `foreach` is called
    assertEquals(enclosingOf("block", "address"), List(Nil))
    assertEquals(enclosingOf("block", "send"), List(List(foreach)))
  }

  test("nested calls are listed innermost first; a call does not enclose itself") {
    assertEquals(enclosingOf("nested", "send"), List(List(foreach, inTx)))
    assertEquals(enclosingOf("nestedTx", "inTransaction"), List(Nil, List(inTx)))
  }
end DependencyDetailsTest
