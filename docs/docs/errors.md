# Errors

arch4s keeps two error channels apart:

- **Configuration errors** — something you wrote in the spec is wrong (a malformed name literal). These are
  *compile errors* for the `pkg"..."`/`theType"..."`/`typeName"..."`/`method"..."` literals, and a structured
  `ValidationErrors` (non-empty sorted set of the `NameError` enum) from the runtime constructors
  `Package.fromString` / `TypeName.fromString` / `MethodName.fromString`. Look errors up by structure
  (`NameError.TripleDot`, ...), not by regexing message strings.
- **Architecture errors** — the code violates a rule. These are `Violation`s produced by evaluating an
  `ArchRule`; `check` throws `Arch4sAssertionError` with a formatted report, `checkEither` returns
  `Left(NonEmptyViolations(...))`, and `ArchRuleSet` aggregates them into `RuleFailures` with `ruleNames`.

## Throwing vs non-throwing checks

```scala
//> using scala 3.9.0
//> using dep com.kubuszok::arch4s-lang:{{ arch4s_version() }}

import arch4s.core.*
import arch4s.lang.*

def cls(name: String, deps: String*): ScalaType =
  val ref = TypeRef(name)
  ScalaType(ref, ref.packageName, Set.empty, Nil, Nil, Nil, deps.map(d => Dependency(ref, None, TypeRef(d), DepKind.Call)).toList)

val model = ScalaTypes(List(cls("com.myapp.web.Controller", "com.myapp.infra.Db"), cls("com.myapp.infra.Db")))

val rule = types.should:
  in(pkg"com.myapp..web"):
    not(access(types in pkg"com.myapp..infra"))

try
  rule.check(model)
  println("check=no-error")
catch
  case e: Arch4sAssertionError => println(s"check=thrown(${e.getMessage.contains("Architecture rule violated")})")

rule.checkEither(model) match
  case Right(()) => println("either=no-violations")
  case Left(NonEmptyViolations(violations)) =>
    println(s"either=count:${violations.size} priority:${violations.head.priority} pos:${violations.head.pos.isDefined}")
// expected output:
// check=thrown(true)
// either=count:1 priority:MEDIUM pos:false
```

A `Violation` carries a description, an optional `SourcePos` (present when the model was imported from tasty),
a `Priority`, and — for rules built with the DSL — the dependency edge that caused it: `origin`, `originMember`,
`target`, `kind`. `Violation.key` uses those when present (position-independent `origin|member|target|kind`), so
tooling (accepted-exceptions lists, `Freeze`) can key on structure instead of matching message text; otherwise it
falls back to the description. `EvaluationResult` additionally reports `considered` — how many types the rule
applied to. A
rule that matched **zero** types fails `check` (ArchUnit's empty-should protection), unless you opt out with
`.allowEmptyShould`:

```scala
//> using scala 3.9.0
//> using dep com.kubuszok::arch4s-lang:{{ arch4s_version() }}

import arch4s.core.*
import arch4s.lang.*

val rule = types.should:
  in(pkg"com.myapp..web"):
    not(access(types in pkg"com.myapp..infra"))

val empty = ScalaTypes(Nil)
println(s"empty=${rule.checkEither(empty).swap.toOption.map(_.violations.size)}")
println(s"allowed=${rule.allowEmptyShould.checkEither(empty).isRight}")
// expected output:
// empty=Some(1)
// allowed=true
```

## Structured name-validation errors

```scala
//> using scala 3.9.0
//> using dep com.kubuszok::arch4s-lang:{{ arch4s_version() }}

import arch4s.core.*

Package.fromString("com...web") match
  case Left(errs) => println(s"pkgErrors=${errs.errors.toList}")
  case Right(p)   => println(p.value)

TypeName.fromString("com..Foo") match
  case Left(errs) => println(s"typeErrors=${errs.errors.toList}")
  case Right(t)   => println(t.value)

MethodName.fromString("not an identifier!") match
  case Left(errs) => println(s"methodErrors=${errs.errors.toList}")
  case Right(m)   => println(m.value)
// expected output:
// pkgErrors=List(TripleDot)
// typeErrors=List(WildcardNotAllowed)
// methodErrors=List(InvalidSegment(not an identifier!))
```

`NameError` cases: `Empty`, `TripleDot` (`...` instead of `..`), `InvalidSegment(segment)`,
`WildcardNotAllowed` (`..` where no wildcard is allowed, e.g. in a type name). `ValidationErrors.errors` is a
`SortedSet[NameError]`, so it is non-empty by construction and sorted by the enum's `Ordering`.

## Rule sets

`ArchRuleSet.checkAllEither` returns `Either[RuleFailures, Unit]`; `RuleFailures.ruleNames` tells you *which*
named rules failed (see [The DSL](the-dsl.md#naming-rules-and-checking-them-as-a-set) for a runnable example),
and `checkAll` throws one `Arch4sAssertionError` listing each violated rule by name.

Rules also compose as plain values: `ruleA.and(ruleB)`, `ruleA.or(ruleB)`, `rule.as("new description")`,
`rule(arch4s.core.ScalaTypes(...))` to just evaluate, and `andThen`/`compose` work because `ArchRule.evaluate` is
a plain `ScalaTypes => EvaluationResult` function.
