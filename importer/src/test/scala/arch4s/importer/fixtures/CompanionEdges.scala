package arch4s.importer.fixtures.companionedges

trait Sender:
  def send(text: String): Unit
object Sender:
  def logging: Sender = new LoggingSender

final class LoggingSender extends Sender:
  def send(text: String): Unit = ()

// a real cycle, through the companion: Registry$ -> Entry -> Registry$
class Registry
object Registry:
  val limit: Int = 1
  def first: Entry = new Entry
class Entry:
  def max: Int = Registry.limit

// a real cycle that needs the class -> companion edge: Job -> Job$ -> Runner -> Job
class Job:
  def run(): Unit = Job.start()
object Job:
  def start(): Unit = new Runner().go()
class Runner:
  def go(): Unit = println(new Job)

// only a class and its companion using each other
class Money(val n: Int):
  def zero: Boolean = n == Money.none.n
object Money:
  val none: Money = new Money(0)
