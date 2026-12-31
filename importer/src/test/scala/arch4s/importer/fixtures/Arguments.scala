package arch4s.importer.fixtures.arguments

final case class Error(code: String, status: Int)

object Errors:
  def error(code: String, status: Int): Error = Error(code, status)
  def opt(a: Int = 1, b: String = "b", c: String = "c"): Int = a
  def tags(first: String, rest: String*): Int = rest.size
  def curried(a: String)(b: Int)(using Ordering[Int]): Int = b
  def none(): Int = 1
  final val Code = "const-code"

object Uses:
  import Errors.*
  def literal = error("order-not-found", 404)
  def both = { error("a", 1); error("b", 2) }
  def computed(s: String) = error(s, 500)
  def constant = error(Code, -1)
  def named = error(status = 404, code = "named")
  def skipped = opt(c = "z")
  def varargs = tags("x", "y", "z")
  def splice(xs: List[String]) = tags("x", xs*)
  def multi = curried("a")(1)
  def caseApply = Error("direct", 400)
  def newed = new Error("newed", 401)
  def empty = none()
