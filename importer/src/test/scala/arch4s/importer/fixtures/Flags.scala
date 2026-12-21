package arch4s.importer.fixtures.flags

trait Routes:
  def routes: List[String]

trait Plain extends Routes:
  override def routes: List[String] = List("plain")

trait Stacked extends Routes:
  abstract override def routes: List[String] = "stacked" :: super.routes
