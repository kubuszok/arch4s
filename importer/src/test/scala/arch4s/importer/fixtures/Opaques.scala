package arch4s.importer.fixtures.opaques

import java.util.UUID

trait IdCompanion

opaque type UserId = UUID
object UserId extends IdCompanion:
  def apply(value: UUID): UserId = value

opaque type Email = String
opaque type Bounded <: CharSequence = String
opaque type Box[A] = List[A]
opaque type Admin = UserId
@deprecated("old", "1") private[opaques] opaque type Hidden = Int

object Ids:
  opaque type OrderId = UUID

final case class User(id: UserId, email: Email)
