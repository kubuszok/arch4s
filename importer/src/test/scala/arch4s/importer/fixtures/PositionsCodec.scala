package arch4s.importer.fixtures.pos

object ShapeCodec:
  // forces the enum (and its cases) to be unpickled while this file is inspected
  def mirror: String = summon[scala.deriving.Mirror.SumOf[Shape]].toString
