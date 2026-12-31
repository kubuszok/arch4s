package arch4s.core

/** A position in a source file. */
final case class SourcePos(file: String, line: Int):
  def describe: String = s"$file:$line"
end SourcePos

enum TypeFlag:
  case Trait, Abstract, Final, Case, Sealed, Enum, Object, Given, Private, Protected, Opaque

enum MemberKind:
  case Constructor, Method, Extension, Val, Var, TypeMember

enum MemberFlag:
  case Final, Private, Protected, Mutable, Lazy, Override, Abstract, Given, Extension, Inline, Synthetic

enum DepKind:
  case Inheritance, TypeReference, Call, FieldAccess, Instantiation, Annotation, InstanceOf

  /** Verb phrase used in violation messages, e.g. "call", "inherit from". */
  def describe: String = this match
    case Inheritance   => "inherit from"
    case TypeReference => "reference"
    case Call          => "call"
    case FieldAccess   => "access field of"
    case Instantiation => "instantiate"
    case Annotation    => "use annotation"
    case InstanceOf    => "test instance of"
end DepKind

/** An annotation on a type or member, with its constant arguments (name and literal text), e.g.
  * `@deprecated("use b", "1.2")` -> `AnnotationRef(TypeRef("scala.deprecated"), List(None -> "use b", None -> "1.2"))`.
  * Non-constant arguments are kept as their source text.
  */
final case class AnnotationRef(ref: TypeRef, arguments: List[(Option[String], String)] = Nil):
  def describe: String =
    if arguments.isEmpty then ref.fullName
    else s"${ref.fullName}(${arguments.map((n, v) => n.fold(v)(n => s"$n = $v")).mkString(", ")})"

final case class Member(
    name: String,
    kind: MemberKind,
    owner: TypeRef,
    signature: String,
    returnType: Option[String] = None,
    parameterTypes: List[String] = Nil,
    flags: Set[MemberFlag] = Set.empty,
    annotations: List[AnnotationRef] = Nil,
    throwsClause: List[TypeRef] = Nil,
    pos: Option[SourcePos] = None
)

/** A call that a dependency sits inside of: the dependency is in a lambda or a by-name argument passed to `member` of
  * `owner`, e.g. `EnclosingCall(TypeRef("app.db.Transactor"), "inTransaction")` for everything in the body of
  * `transactor.inTransaction { ... }`. For a top-level method the owner is its package.
  */
final case class EnclosingCall(owner: TypeRef, member: String):
  def describe: String = s"${owner.fullName}.$member"
end EnclosingCall

/** A directed dependency edge from a class (or one of its members) to a target class.
  *
  * @param targetMember
  *   the called method or accessed field when the edge is a call/field access (simple name, e.g. `send`); empty for
  *   type references and inheritance
  * @param enclosing
  *   the calls whose lambda or by-name argument contains this dependency, innermost first
  * @param arguments
  *   arguments of the call as (name, literal text) pairs, positionally: `None` text means that the argument is
  *   computed, not a constant. The name is only present when the position does not identify the parameter. `using`
  *   arguments and omitted default arguments are not listed.
  * @param fromCompanion
  *   the edge comes from the companion object of `origin`, not from the class itself (both share one [[ScalaType]])
  * @param toCompanion
  *   the edge leads to the companion object of `target`, not to the class itself; only known when `target` was imported
  */
final case class Dependency(
    origin: TypeRef,
    originMember: Option[String],
    target: TypeRef,
    kind: DepKind,
    pos: Option[SourcePos] = None,
    targetMember: Option[String] = None,
    enclosing: List[EnclosingCall] = Nil,
    arguments: List[(Option[String], Option[String])] = Nil,
    fromCompanion: Boolean = false,
    toCompanion: Boolean = false
)
