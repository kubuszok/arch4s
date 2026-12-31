# The model

The imported code model lives in `arch4s-core` and is backend-agnostic (cross-compiled to JVM/JS/Native). You
normally don't build it by hand — [TastyImporter](importing.md) fills it from `.tasty` files — but the types are
public and the rule engine works on any `ScalaTypes` you construct.

```
ScalaTypes                     the whole model: a list of ScalaType + package-level helpers
└── ScalaType                  one class/trait/object/opaque type: ref, package, flags, annotations, parents, members, dependencies
    ├── TypeRef                a lightweight reference by fully qualified name
    ├── AnnotationRef          an annotation with its constant arguments: ref + List[(Option[String], String)]
    ├── Member                 a method / extension / constructor / val / var with kind, flags, signature
    └── Dependency             a directed edge: origin (+ optional member) -> target (+ optional member), with a DepKind
```

```scala
//> using scala 3.9.0
//> using dep com.kubuszok::arch4s-lang:{{ arch4s_version() }}

import arch4s.core.*

val endpoint = ScalaType(
  TypeRef("com.myapp.web.Endpoint"),
  "com.myapp.web",
  Set(TypeFlag.Trait),
  Nil,
  Nil,
  Nil,
  Nil
)
val controller = ScalaType(
  TypeRef("com.myapp.web.Controller"),
  "com.myapp.web",
  Set(TypeFlag.Final),
  List(AnnotationRef(TypeRef("arch4s.core.publicApi"))),
  List(TypeRef("com.myapp.web.Endpoint")),
  List(Member("handle", MemberKind.Method, TypeRef("com.myapp.web.Controller"), "def handle(): Unit")),
  List(
    Dependency(TypeRef("com.myapp.web.Controller"), Some("handle"), TypeRef("com.myapp.service.Service"), DepKind.Call)
  )
)
val service = ScalaType(TypeRef("com.myapp.service.Service"), "com.myapp.service", Set.empty, Nil, Nil, Nil, Nil)
val schema = ScalaType(TypeRef("com.myapp.infra.db.Schema"), "com.myapp.infra.db", Set(TypeFlag.Private), Nil, Nil, Nil, Nil)
val model = ScalaTypes(List(endpoint, controller, service, schema))

println(s"packages=${model.packages}")
println(s"trait=${endpoint.isTrait} final=${controller.isFinal} private=${schema.isPrivate}")
println(s"annotated=${controller.annotations.map(_.describe)}")
println(s"dependentsOfService=${model.dependentsOf(service).map(_.name)}")
println(s"controllerMethods=${controller.methods.map(_.name)}")
println(s"depKind=${controller.dependencies.head.kind} originMember=${controller.dependencies.head.originMember}")
// expected output:
// packages=List(com.myapp.infra.db, com.myapp.service, com.myapp.web)
// trait=true final=true private=true
// annotated=List(arch4s.core.publicApi)
// dependentsOfService=List(com.myapp.web.Controller)
// controllerMethods=List(handle)
// depKind=Call originMember=Some(handle)
```

## Flags and kinds

- `TypeFlag`: `Trait, Abstract, Final, Case, Sealed, Enum, Object, Given, Private, Protected, Opaque` — with helpers
  on `ScalaType` (`isTrait`, `isFinal`, `isPrivate`, ...). `Private` also covers qualified-private
  (`private[db]`) types, which the importer detects from `privateWithin`.
- `MemberKind`: `Constructor, Method, Extension, Val, Var, TypeMember` — extension methods are first-class
  members (`MemberKind.Extension`), as are `inline def`s (`MemberFlag.Inline`), givens, parameters and return
  types (`Member.parameterTypes` / `returnType`).
- `MemberFlag` also has `Synthetic` for compiler-generated members that are still listed (e.g. the super accessor
  of an `abstract override` member, which also carries `Override` + `Abstract`).
- `DepKind`: `Inheritance, TypeReference, Call, FieldAccess, Instantiation, Annotation, InstanceOf`, each with
  a verb phrase (`describe`) used in violation messages.
- `Dependency.targetMember` names the called method / accessed field on a `Call`/`FieldAccess` edge (e.g.
  `send` in `mailer.send(...)`) — the basis for `access(method"Owner.member")` rules.
- `Dependency.arguments` lists the arguments of a call as `(name, text)` pairs: `error("not-found", 404)` gives
  `List(None -> Some("not-found"), None -> Some("404"))`. A text of `None` means that the argument is computed, not a
  constant. Names are present for named arguments; `using` arguments and omitted default arguments are left out.
- `Dependency.enclosing` lists the calls whose lambda or by-name argument contains the dependency, innermost first:
  in `transactor.inTransaction { mailer.send(to) }` the edge to `Mailer.send` has
  `List(EnclosingCall(TypeRef("app.db.Transactor"), "inTransaction"))` — the basis for `inside(method"...")` rules.
- `ScalaType.underlying` is the type an opaque type is defined as, with type arguments erased: `java.util.UUID` for
  `opaque type UserId = UUID`.
- A companion object shares the entry of its class. `Dependency.fromCompanion`/`toCompanion` tell which of the two an
  edge starts from or leads to, and edges between a type and its own companion are in
  `ScalaType.companionDependencies`, not in `dependencies`.
- `AnnotationRef(ref, arguments)` keeps an annotation's constant arguments: `@deprecated("use b", "1.2")` is
  `AnnotationRef(TypeRef("scala.deprecated"), List(None -> "use b", None -> "1.2"))`.
- Every `Dependency` and `Member` can carry a `SourcePos(file, line)` — that's what makes violation reports
  point at real code.

## Validated name types

Names in the public API are **opaque validated types**, not raw strings:

- `Package` — a package *pattern* (`com.myapp..web`, `..` = wildcard), matched by `PackagePattern`;
- `ExactPackage` — a pattern for *exact* matching, built with `exactly(pkg"com.myapp.orders")`: matches only
  `com.myapp.orders`, not `com.myapp.orders.domain` (`PackagePattern.matchesExactly`);
- `TypeName` — a full type name with optional generic arguments (`com.myapp.Foo`,
  `scala.collection.immutable.List[scala.Int]`); in the dependency model it addresses the *erased* type;
- `MethodName` — `bar` or `com.myapp.Foo.bar`.

Construct them with the compile-time validated literals from `arch4s.lang` (`pkg"..."`, `typeName"..."`,
`method"..."`, `theType"..."`) or the runtime smart constructors (`Package("...")` etc., which return
`Either[ValidationErrors, ...]` via `fromString` or throw `IllegalArgumentException`). `TypeName.fromClassTag[T]`
is the `ClassTag`-based spelling of Java's `Foo.class` — note it erases opaque types, so prefer `theType[T]` /
`typeName"..."` for those. Validation failures are structured: a non-empty sorted set of the `NameError` enum
(`Empty`, `TripleDot`, `InvalidSegment`, `WildcardNotAllowed`) — see [Errors](errors.md).
