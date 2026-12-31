package arch4s.core

import scala.collection.immutable.SortedSet
import scala.reflect.ClassTag

/** A structured validation error for a name literal. Compare by structure, not by message strings. */
enum NameError:
  case Empty
  case TripleDot
  case InvalidSegment(segment: String)
  case WildcardNotAllowed

  def describe: String = this match
    case Empty                   => "must not be empty"
    case TripleDot               => "'...' is not valid - use '..' for a wildcard"
    case InvalidSegment(segment) => s"invalid segment '$segment': expected a valid identifier"
    case WildcardNotAllowed      => "'..' wildcard is not allowed here"

object NameError:
  given Ordering[NameError] =
    Ordering.by(e =>
      (
        e.ordinal,
        e match
          case InvalidSegment(s) => s
          case _                 => ""
      )
    )

/** A non-empty, sorted set of [[NameError]]s - the failure side of name validation. */
final case class ValidationErrors(errors: SortedSet[NameError]):
  require(errors.nonEmpty, "ValidationErrors must be non-empty")

  def messages: List[String] = errors.toList.map(_.describe)

object ValidationErrors:
  def fromSet(errors: Set[NameError]): Option[ValidationErrors] =
    if errors.isEmpty then None else Some(ValidationErrors(SortedSet.from(errors)))

/** Validation rules for name literals, shared by the runtime smart constructors below and by the compile-time
  * interpolators in `arch4s.lang` (`pkg"..."`, `theType"..."`, `typeName"..."`, `method"..."`), so both reject exactly
  * the same malformed names with the same structured errors.
  */
object NameValidation:

  def isValidIdentifier(s: String): Boolean =
    s.nonEmpty &&
      Character.isJavaIdentifierStart(s.charAt(0)) &&
      s.substring(1).forall(Character.isJavaIdentifierPart)

  /** A package pattern: dot-separated identifiers where `..` is a wildcard matching any number of package segments
    * (ArchUnit syntax, see [[PackagePattern]]).
    */
  def validatePackagePattern(raw: String): Either[ValidationErrors, String] =
    if raw.isEmpty then Left(ValidationErrors(SortedSet(NameError.Empty)))
    else
      val errors = scala.collection.mutable.Set.empty[NameError]
      if raw.contains("...") then errors += NameError.TripleDot
      raw.split("\\.", -1).toList.foreach { t =>
        if t.nonEmpty && !isValidIdentifier(t) then errors += NameError.InvalidSegment(t)
      }
      ValidationErrors.fromSet(errors.toSet).toLeft(raw)

  /** A type name: dot-separated identifiers with optional generic arguments, e.g. `com.example.Foo` or
    * `scala.collection.immutable.List[scala.Int]`. No wildcards.
    */
  def validateTypeName(raw: String): Either[ValidationErrors, String] =
    if raw.isEmpty then Left(ValidationErrors(SortedSet(NameError.Empty)))
    else
      val errors = scala.collection.mutable.Set.empty[NameError]
      def check(s: String, allowWildcard: Boolean): Unit =
        if s.isEmpty then errors += NameError.Empty
        else if s.contains("...") then errors += NameError.TripleDot
        else
          val (base, args) = splitArgs(s)
          base.split("\\.", -1).toList.foreach { t =>
            if t.isEmpty then
              if !allowWildcard then errors += NameError.WildcardNotAllowed
            else if !isValidIdentifier(t) then errors += NameError.InvalidSegment(t)
          }
          args.foreach(check(_, allowWildcard))
      check(raw, allowWildcard = false)
      ValidationErrors.fromSet(errors.toSet).toLeft(raw)

  /** Splits `base[arg1,arg2]` into (base, List(arg1, arg2)); nested brackets handled by depth counting. */
  private def splitArgs(s: String): (String, List[String]) =
    val open = s.indexOf('[')
    if open < 0 then (s, Nil)
    else
      val close = s.lastIndexOf(']')
      if close < open then (s, Nil) // malformed; base check reports the bad segment
      else
        val inner = s.substring(open + 1, close)
        val args = scala.collection.mutable.ListBuffer.empty[String]
        var depth = 0
        var cur = new StringBuilder
        inner.foreach { c =>
          if c == '[' then { depth += 1; cur += c }
          else if c == ']' then { depth -= 1; cur += c }
          else if c == ',' && depth == 0 then { args += cur.toString.trim; cur.clear() }
          else cur += c
        }
        if cur.nonEmpty then args += cur.toString.trim
        (s.substring(0, open), args.toList)

  /** A method name: a simple name or a dotted `Owner.method` name. */
  def validateMethodName(raw: String): Either[ValidationErrors, String] = validateTypeName(raw)
end NameValidation

/** A validated package pattern (e.g. `com.example..web`). Prefer the `pkg"..."` interpolator from `arch4s.lang`, which
  * validates at compile time; `Package.apply` validates at runtime.
  */
opaque type Package = String

object Package:
  extension (p: Package) def value: String = p

  def fromString(raw: String): Either[ValidationErrors, Package] =
    NameValidation.validatePackagePattern(raw).map(_ => raw)

  def apply(raw: String): Package =
    fromString(raw).fold(
      errs => throw IllegalArgumentException(s"invalid package pattern '$raw': ${errs.messages.mkString("; ")}"),
      identity
    )

  /** Internal: used by the `pkg"..."` macro after compile-time validation. Prefer the interpolator. */
  def fromValidated(raw: String): Package = raw
end Package

/** A validated package pattern used for *exact* matching: `exactly(pkg"app.orders")` matches only the package
  * `app.orders`, not its sub-packages (contrast with [[Package]], where `app.orders` also matches `app.orders.domain`).
  */
opaque type ExactPackage = String

object ExactPackage:
  extension (p: ExactPackage) def value: String = p

  def fromString(raw: String): Either[ValidationErrors, ExactPackage] =
    NameValidation.validatePackagePattern(raw).map(_ => raw)

  def apply(raw: String): ExactPackage =
    fromString(raw).fold(
      errs => throw IllegalArgumentException(s"invalid package pattern '$raw': ${errs.messages.mkString("; ")}"),
      identity
    )

  /** Internal: used by `exactly` in the DSL. */
  def fromValidated(raw: String): ExactPackage = raw
end ExactPackage

/** A validated type name (fully qualified or simple, with optional generic arguments), e.g. `com.example.Foo` or
  * `scala.collection.immutable.List[scala.Int]`. In the dependency model a [[TypeName]] addresses the *erased* class
  * (`List[Int]` -> `scala.collection.immutable.List`).
  *
  * Prefer `typeName"..."` (compile-time) or `TypeName.fromClassTag[Foo]`; `TypeName.apply` validates at runtime.
  */
opaque type TypeName = String

object TypeName:
  extension (t: TypeName)
    def value: String = t

    /** Compares against a raw full name coming from the model (e.g. `TypeRef.fullName`). */
    def matchesFullName(fullName: String): Boolean = t.value == fullName

  def fromString(raw: String): Either[ValidationErrors, TypeName] =
    NameValidation.validateTypeName(raw).map(_ => raw)

  def apply(raw: String): TypeName =
    fromString(raw).fold(
      errs => throw IllegalArgumentException(s"invalid type name '$raw': ${errs.messages.mkString("; ")}"),
      identity
    )

  /** Internal: used by the `typeName"..."` macro after compile-time validation. */
  def fromValidated(raw: String): TypeName = raw

  /** From a runtime-printed type name (e.g. Hearth's `hearth.typename.TypeName[A].plainPrint`, used by the `theType[A]`
    * macro fallback for abstract type parameters): generic arguments are stripped (the model addresses erased types:
    * `List[Int]` -> `scala.collection.immutable.List`) and a trailing `.type` is removed (`Foo.type` ->
    * `com.example.Foo`), then the result is validated like any runtime name.
    */
  def fromRuntimePrint(raw: String): TypeName =
    val noArgs = raw.takeWhile(_ != '[')
    val normalized = if noArgs.endsWith(".type") then noArgs.dropRight(".type".length) else noArgs
    apply(normalized)

  private val primitives: Map[String, String] = Map(
    "void" -> "scala.Unit",
    "boolean" -> "scala.Boolean",
    "byte" -> "scala.Byte",
    "short" -> "scala.Short",
    "char" -> "scala.Char",
    "int" -> "scala.Int",
    "long" -> "scala.Long",
    "float" -> "scala.Float",
    "double" -> "scala.Double"
  )

  /** From a `ClassTag` - the Scala replacement for Java's `Foo.class`: `TypeName.fromClassTag[Foo]`. Translates the JVM
    * binary name to the name used in the dependency model: primitives become `scala.*`, arrays become `scala.Array`, a
    * trailing `$` (module class) is stripped and remaining `$` (nested types) become `.`.
    *
    * Note: `ClassTag` erases opaque types to their underlying runtime class, so for an `opaque type UserId = String`
    * use `typeName"com.example.UserId"` / `TypeName("...")` instead.
    */
  def fromClassTag[T](using ct: ClassTag[T]): TypeName =
    val rc = ct.runtimeClass
    // Class.isArray is platform-safe (Scala Native names array types differently than the JVM "[..." form)
    val modelName =
      if rc.isArray then "scala.Array"
      else primitives.getOrElse(rc.getName, rc.getName)
    val noModuleSuffix = if modelName.endsWith("$") then modelName.dropRight(1) else modelName
    fromValidated(noModuleSuffix.replace('$', '.'))
end TypeName

/** A validated method name (`bar` or `com.example.Foo.bar`). Prefer `method"..."`. */
opaque type MethodName = String

object MethodName:
  extension (m: MethodName)
    def value: String = m

    /** The last segment, e.g. `greet` for `com.example.Foo.greet` (matches `Dependency.originMember`). */
    def simpleName: String = m.split("\\.").last

    /** Everything before the last segment, e.g. `com.example.Foo` for `com.example.Foo.greet`; empty for `greet`. */
    def ownerName: Option[String] =
      val idx = m.lastIndexOf('.')
      if idx < 0 then None else Some(m.substring(0, idx))

  def fromString(raw: String): Either[ValidationErrors, MethodName] =
    NameValidation.validateMethodName(raw).map(_ => raw)

  def apply(raw: String): MethodName =
    fromString(raw).fold(
      errs => throw IllegalArgumentException(s"invalid method name '$raw': ${errs.messages.mkString("; ")}"),
      identity
    )

  /** Internal: used by the `method"..."` macro after compile-time validation. */
  def fromValidated(raw: String): MethodName = raw
end MethodName
