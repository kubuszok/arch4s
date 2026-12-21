package arch4s.importer.fixtures.toplevel

opaque type UserId = Int
object UserId:
  def apply(i: Int): UserId = i

final class User(val id: UserId)
