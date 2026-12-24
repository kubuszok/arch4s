package scratch

import arch4s.lang.*

object Ids:
  opaque type UserId = String

object Shapes:
  trait Left
  trait Right
  type Alias = java.util.ArrayList[Int]
  class Outer:
    class Inner
  object Holder:
    class Nested

class TheClassMacroTest extends munit.FunSuite:

  test("theType[T] computes the model name at compile time - no ClassTag needed") {
    assertEquals(theType[String].typeName.value, "java.lang.String")
    assertEquals(theType[Int].typeName.value, "scala.Int")
    assertEquals(theType[Array[String]].typeName.value, "scala.Array")
    assertEquals(theType[Ids.type].typeName.value, "scratch.Ids")
    assertEquals(theType[List[Int]].typeName.value, "scala.collection.immutable.List")
  }

  test("theType[T] dealiases type aliases, takes the left part of an intersection and names nested classes") {
    assertEquals(theType[Shapes.Alias].typeName.value, "java.util.ArrayList")
    assertEquals(theType[Shapes.Left & Shapes.Right].typeName.value, "scratch.Shapes.Left")
    assertEquals(theType[Shapes.Holder.Nested].typeName.value, "scratch.Shapes.Holder.Nested")
    val outer = new Shapes.Outer
    assertEquals(theType[outer.Inner].typeName.value, "scratch.Shapes.Outer.Inner")
    assertEquals(theType[Shapes.Holder.type].typeName.value, "scratch.Shapes.Holder")
  }

  test("theType[T] keeps opaque types' own name (ClassTag would erase them)") {
    assertEquals(theType[Ids.UserId].typeName.value, "scratch.Ids.UserId")
  }

  test("theType[Foo[A]] with an abstract A falls back to the runtime-aware TypeName (erased) name") {
    def generic[A: hearth.typename.TypeName]: arch4s.lang.TypeRoot = theType[List[A]]
    assertEquals(generic[String].typeName.value, "scala.collection.immutable.List")

    def genericRoot[A: hearth.typename.TypeName]: arch4s.lang.TypeRoot = theType[A]
    assertEquals(genericRoot[Int].typeName.value, "scala.Int")
  }

  test("the runtime TypeName fallback prints opaque types correctly (ClassTag would erase them)") {
    def opaque[A: hearth.typename.TypeName]: String = theType[A].typeName.value
    assertEquals(opaque[Ids.UserId], "scratch.Ids.UserId")
  }

  test("rules built in a foreach over a collection work") {
    val roots = List(theType[String], theType"java.util.ArrayList")
    val names = roots.map(_.typeName.value)
    assertEquals(names, List("java.lang.String", "java.util.ArrayList"))
  }

  test(
    "theType[A] with a bare abstract A still compiles (Hearth derives a TypeName), but needs a given for a meaningful name"
  ) {
    import scala.compiletime.testing.typeCheckErrors
    // without a `using TypeName[A]`, Hearth's auto-derived instance prints the abstract name - compiles, but
    // matches nothing; with the context bound (see the tests above) the caller's concrete name is used
    assert(typeCheckErrors("""
      import arch4s.lang.*
      def fallback[A] = theType[A]
    """).isEmpty)
  }
end TheClassMacroTest
