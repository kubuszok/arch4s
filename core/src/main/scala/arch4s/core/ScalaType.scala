package arch4s.core

/** An imported class, trait or object with its members and outgoing dependencies. */
final case class ScalaType(
    ref: TypeRef,
    packageName: String,
    flags: Set[TypeFlag],
    annotations: List[AnnotationRef],
    parents: List[TypeRef],
    members: List[Member],
    dependencies: List[Dependency],
    pos: Option[SourcePos] = None
):
  def name: String = ref.fullName
  def simpleName: String = ref.simpleName

  def isTrait: Boolean = flags(TypeFlag.Trait)
  def isAbstract: Boolean = flags(TypeFlag.Abstract)
  def isFinal: Boolean = flags(TypeFlag.Final)
  def isCaseClass: Boolean = flags(TypeFlag.Case)
  def isSealed: Boolean = flags(TypeFlag.Sealed)
  def isEnum: Boolean = flags(TypeFlag.Enum)
  def isObject: Boolean = flags(TypeFlag.Object)
  def isPrivate: Boolean = flags(TypeFlag.Private)
  def isProtected: Boolean = flags(TypeFlag.Protected)

  def methods: List[Member] = members.filter(m => m.kind == MemberKind.Method || m.kind == MemberKind.Extension)
  def fields: List[Member] = members.filter(m => m.kind == MemberKind.Val || m.kind == MemberKind.Var)
end ScalaType
