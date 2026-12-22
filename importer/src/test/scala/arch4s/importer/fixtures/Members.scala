package arch4s.importer.fixtures.members

class Mailer:
  def send(to: String): Unit = ()
  def sendLater(to: String): Unit = ()

class Signup(mailer: Mailer):
  def run(): Unit = { mailer.send("a"); mailer.sendLater("b") }

class Api:
  @deprecated("use b", "1.2") def a: Int = 1
  @deprecated def b: Int = 2
