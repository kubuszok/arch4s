package arch4s.importer

import arch4s.lang.*
import arch4s.library.Slices

/** Rules evaluated on code imported from `.tasty`, where the outcome depends on details only the importer can supply.
  */
class RulesOnImportedCodeTest extends munit.FunSuite:
  // build.sbt passes -Darch4s.testClasses=<Test/classDirectory> and forks the test JVM
  private val imported = TastyImporter.importSystemProperty("arch4s.testClasses")

  test("inside(method) finds the sends in a transaction and leaves the ones after it alone") {
    val noMailInTransaction = types.should:
      in(pkg"arch4s.importer.fixtures.enclosing"):
        inside(method"arch4s.importer.fixtures.enclosing.Transactor.inTransaction"):
          not(access(method"arch4s.importer.fixtures.enclosing.Mailer.send"))
    val origins = noMailInTransaction.evaluate(imported).violations.flatMap(_.originMember)
    assertEquals(origins.sorted, List("anonymous", "both", "inside", "nested"))
  }

  test("inside(method) with the same method forbids nested transactions; top-level methods work too") {
    val noNestedTransaction = types.should:
      in(pkg"arch4s.importer.fixtures.enclosing"):
        inside(method"arch4s.importer.fixtures.enclosing.Transactor.inTransaction"):
          not(access(method"arch4s.importer.fixtures.enclosing.Transactor.inTransaction"))
    assertEquals(noNestedTransaction.evaluate(imported).violations.flatMap(_.originMember), List("nestedTx"))
    val noMailInTopLevel = types.should:
      in(pkg"arch4s.importer.fixtures.enclosing"):
        inside(method"arch4s.importer.fixtures.enclosing.topLevelTx"):
          not(access(method"arch4s.importer.fixtures.enclosing.Mailer.send"))
    assertEquals(noMailInTopLevel.evaluate(imported).violations.flatMap(_.originMember), List("topLevel"))
  }

  test("noTypeCycles reports the two real cycles through companions, not the factory method") {
    val prefix = "arch4s.importer.fixtures.companionedges."
    val cycles = Slices
      .noTypeCycles(Some(pkg"arch4s.importer.fixtures.companionedges"))
      .evaluate(imported)
      .violations
      .map(_.description.stripPrefix("class dependency cycle: ").split(" -> ").map(_.stripPrefix(prefix)).toSet)
    assertEquals(
      cycles.toSet,
      Set(Set("Registry (companion)", "Entry"), Set("Job", "Job (companion)", "Runner"))
    )
  }
end RulesOnImportedCodeTest
