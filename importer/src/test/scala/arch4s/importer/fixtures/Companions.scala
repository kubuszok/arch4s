package arch4s.importer.fixtures.companions

class Encoder[A]

final case class User(name: String)
object User:
  given Encoder[User] = new Encoder[User]
  def parse(s: String): User = User(s)

enum Status:
  case Open, Closed

class Jobs:
  val first: Runnable          = new Runnable { def run(): Unit = () }
  val second: java.io.Serializable = new java.io.Serializable {}

class Locals:
  def a: Any = { class Local; new Local }
  def b: Any = { class Local; new Local }
