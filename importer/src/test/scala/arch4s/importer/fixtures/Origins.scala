package arch4s.importer.fixtures.origins

class Forbidden

final case class CaseField(id: Int, forbidden: Forbidden)

object Service:
  def direct(f: Forbidden): Int                = f.hashCode()
  def viaLambda(xs: List[Forbidden]): List[Int] = xs.map(_.hashCode())
  def viaLocalDef(f: Forbidden): Int           = { def go(): Int = f.hashCode(); go() }

  class Worker:
    def work(f: Forbidden): Int = f.hashCode()
