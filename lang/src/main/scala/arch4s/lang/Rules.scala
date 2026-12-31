package arch4s.lang

import arch4s.core.{Dependency, EnclosingCall, MemberKind, MethodName, ScalaType, ScalaTypes}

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
          val target = dep.targetMember.fold(dep.target.fullName)(m => s"${dep.target.fullName}.$m")
          val targetView = model
            .byFullNameString(dep.target.fullName)
            .orElse(Some(ScalaType(dep.target, dep.target.packageName, Set.empty, Nil, Nil, Nil, Nil)))
          def matchesDirective(d: Directive): Boolean =
            targetView.exists(t => d.target.matchesType(t)) &&
              d.targetMember.forall(m => dep.targetMember.exists(_ == m.simpleName)) &&
              originMatches(cls, dep, d) &&
              d.enclosedBy.forall(m => dep.enclosing.exists(isCallTo(m, _)))
          val edge = (Some(cls.ref), dep.originMember, Some(dep.target), Some(dep.kind))
          val prohibition = seg.prohibitions.find(matchesDirective)
          if prohibition.isDefined then
            val where = prohibition.fold("")(_.enclosingDescription)
            List(
              Violation(
                s"$origin ${dep.kind.describe} $target$where, which is forbidden (${seg.description})",
                dep.pos,
                priority,
                origin = edge._1,
                originMember = edge._2,
                target = edge._3,
                kind = edge._4
              )
            )
          else if seg.mayOnly
            && (seg.mayOnlyIncludesExternal || model.byFullNameString(dep.target.fullName).isDefined)
            && !seg.matchesPackage(dep.target.packageName)
            && !seg.permissions.exists(matchesDirective)
          then
            List(
              Violation(
                s"$origin ${dep.kind.describe} $target, but ${seg.description} may only access ${seg.permissions.map(_.description).mkString(", ")}",
                dep.pos,
                priority,
                origin = edge._1,
                originMember = edge._2,
                target = edge._3,
                kind = edge._4
              )
            )
          else Nil
        }
        // reverse dependencies: who accesses this class - one violation per dependency edge,
        // so every offending member is named
        val rev = model.dependentsOf(cls).flatMap { dependent =>
          if seg.checkReverse && !seg.onlyBeAccessedBy.exists(_.matchesType(dependent)) then
            dependent.dependencies.filter(_.target == cls.ref).map { dep =>
              val origin = dep.originMember.fold(dependent.name)(m => s"${dependent.name}.$m")
              Violation(
                s"$origin ${dep.kind.describe} ${cls.name}, but ${seg.description} should only be accessed by ${seg.onlyBeAccessedBy.map(_.description).mkString(", ")}",
                dep.pos,
                priority,
                origin = Some(dependent.ref),
                originMember = dep.originMember,
                target = Some(cls.ref),
                kind = Some(dep.kind)
              )
            }
          else Nil
        }
        fwd ++ rev
      }
    }
    EvaluationResult(description, violations.distinctBy(_.key), considered)

  private def isCallTo(m: MethodName, call: EnclosingCall): Boolean =
    call.member == m.simpleName && m.ownerName.forall(_ == call.owner.fullName)

  private def originMatches(cls: ScalaType, dep: Dependency, d: Directive): Boolean =
    val kindOk =
      d.originKinds.isEmpty || dep.originMember.exists(m =>
        cls.members.find(_.name == m).exists(mm => d.originKinds(mm.kind))
      )
    val memberOk = d.memberName.forall(m => dep.originMember.exists(_ == m.simpleName))
    kindOk && memberOk
end Rules
