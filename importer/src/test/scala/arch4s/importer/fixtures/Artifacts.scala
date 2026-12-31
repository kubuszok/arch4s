package arch4s.importer.fixtures.artifacts

sealed trait Shape
final case class Circle(r: Double) extends Shape

object Sum:
  def of(xs: Int*): Int = xs.sum
  def three: Int = of(1, 2)

enum Color:
  case Red, Green

trait Clock:
  def now: Long
final class Stamper(using Clock):
  def stamp: Long = summon[Clock].now

class Sorter[A: Ordering]:
  def sort(as: List[A]): List[A] = as.sorted

object Settings:
  final case class Config(n: Int)

trait Codec[A]
object Codec:
  def derived[A]: Codec[A] = new Codec[A] {}
final case class Payload(n: Int) derives Codec
