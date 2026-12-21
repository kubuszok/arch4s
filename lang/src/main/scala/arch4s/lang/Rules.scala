package arch4s.lang

import arch4s.core.{Dependency, MemberKind, ScalaType, ScalaTypes}

/** Programmatic rule construction: builds an [[ArchRule]] from a list of [[SegmentSpec]]s. The fluent DSL in
  * `arch4s.lang.Dsl` is sugar over this.
  */
object Rules:

  def segments(description: String, specs: List[SegmentSpec], priority: Priority = Priority.MEDIUM): ArchRule =
    val fullDescription =
      if specs.isEmpty then description
      else
        val segLines = specs.flatMap { s =>
          val head = s"  ${s.description}:"
          val lines =
            s.prohibitions.map(p => s"    not access ${p.description}") ++
              s.permissions.map(p => s"    access ${p.description}") ++
              s.onlyBeAccessedBy.map(p => s"    only be accessed by ${p.description}")
          if lines.isEmpty then List(head) else head +: lines
        }
        (description +: segLines).mkString("\n")
    ArchRule(fullDescription, model => evaluate(specs, model, fullDescription, priority), priority = priority)

  private def evaluate(
      specs: List[SegmentSpec],
      model: ScalaTypes,
      description: String,
      priority: Priority
  ): EvaluationResult =
    val considered = specs.map(s => model.types.count(s.matches)).sum
    val violations = specs.flatMap { seg =>
      model.types.filter(seg.matches).flatMap { cls =>
        // forward dependencies
        val fwd = cls.dependencies.flatMap { dep =>
          val origin = dep.originMember.fold(cls.name)(m => s"${cls.name}.$m")
          val targetView = model
            .byFullNameString(dep.target.fullName)
            .orElse(Some(ScalaType(dep.target, dep.target.packageName, Set.empty, Nil, Nil, Nil, Nil)))
          def matchesDirective(d: Directive): Boolean =
            targetView.exists(t => d.target.matchesType(t)) && originMatches(cls, dep, d)
          if seg.prohibitions.exists(matchesDirective) then
            List(
              (
                s"$origin|${dep.target.fullName}|forbidden",
                Violation(
                  s"$origin ${dep.kind.describe} ${dep.target.fullName}, which is forbidden (${seg.description})",
                  dep.pos,
                  priority
                )
              )
            )
          else if seg.mayOnly
            && (seg.mayOnlyIncludesExternal || model.byFullNameString(dep.target.fullName).isDefined)
            && !seg.matchesPackage(dep.target.packageName)
            && !seg.permissions.exists(matchesDirective)
          then
            List(
              (
                s"$origin|${dep.target.fullName}|mayOnly",
                Violation(
                  s"$origin ${dep.kind.describe} ${dep.target.fullName}, but ${seg.description} may only access ${seg.permissions.map(_.description).mkString(", ")}",
                  dep.pos,
                  priority
                )
              )
            )
          else Nil
        }
        // reverse dependencies: who accesses this class
        val rev = model.dependentsOf(cls).flatMap { dependent =>
          if seg.checkReverse && !seg.onlyBeAccessedBy.exists(_.matchesType(dependent)) then
            val dep = dependent.dependencies.find(_.target == cls.ref)
            List(
              (
                s"${dependent.name}|${cls.name}|accessedBy",
                Violation(
                  s"${dependent.name} ${dep.map(_.kind.describe).getOrElse("accesses")} ${cls.name}, but ${seg.description} should only be accessed by ${seg.onlyBeAccessedBy.map(_.description).mkString(", ")}",
                  dep.flatMap(_.pos),
                  priority
                )
              )
            )
          else Nil
        }
        fwd ++ rev
      }
    }
    EvaluationResult(description, violations.distinctBy(_._1).map(_._2), considered)

  private def originMatches(cls: ScalaType, dep: Dependency, d: Directive): Boolean =
    val kindOk =
      d.originKinds.isEmpty || dep.originMember.exists(m =>
        cls.members.find(_.name == m).exists(mm => d.originKinds(mm.kind))
      )
    val memberOk = d.memberName.forall(m => dep.originMember.exists(_ == m.simpleName))
    kindOk && memberOk
end Rules
