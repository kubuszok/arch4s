package arch4s.importer.fixtures.enclosing

final class Transactor:
  def inTransaction[A](body: => A): A = body
  def withConnection[A](retries: Int)(f: Int => A)(using Ordering[Int]): A = f(retries)

final class Mailer:
  def send(to: String): Unit = ()
  def address: String = ""

def topLevelTx[A](body: => A): A = body

final class Signup(tx: Transactor, mailer: Mailer):
  def inside(): Unit = tx.inTransaction {
    mailer.send("a")
  }
  def after(): Unit = {
    tx.inTransaction(())
    mailer.send("a")
  }
  def both(): Unit = {
    tx.inTransaction(mailer.send("a"))
    mailer.send("a")
  }
  def lambda(): Unit = tx.withConnection(1)(_ => mailer.send("a"))
  def eta(): Unit = List("a").foreach(mailer.send)
  def block(): Unit = List("a").foreach { val to = mailer.address; _ => mailer.send(to) }
  def nested(): Unit = tx.inTransaction(List("a").foreach(a => mailer.send(a)))
  def strict(): Unit = println(mailer.address)
  def nestedTx(): Unit = tx.inTransaction(tx.inTransaction(()))
  def topLevel(): Unit = topLevelTx(mailer.send("a"))
  def partial(): Unit = { val _ = List("a").collect { case a => mailer.send(a) } }
  def anonymous(): Unit = tx.inTransaction(new Runnable { def run(): Unit = mailer.send("a") }.run())
