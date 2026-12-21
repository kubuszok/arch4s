package arch4s.core

/** A position in a source file. */
final case class SourcePos(file: String, line: Int):
  def describe: String = s"$file:$line"
end SourcePos

enum TypeFlag:
  case Trait, Abstract, Final, Case, Sealed, Enum, Object, Given, Private, Protected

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

final case class Member(
    name: String,
    kind: MemberKind,
    owner: TypeRef,
    signature: String,
    returnType: Option[String] = None,
    parameterTypes: List[String] = Nil,
    flags: Set[MemberFlag] = Set.empty,
    annotations: List[TypeRef] = Nil,
    throwsClause: List[TypeRef] = Nil,
    pos: Option[SourcePos] = None
)

/** A directed dependency edge from a class (or one of its members) to a target class. */
final case class Dependency(
    origin: TypeRef,
    originMember: Option[String],
    target: TypeRef,
    kind: DepKind,
    pos: Option[SourcePos] = None
)
