package arch4s.library

import arch4s.core.ScalaTypes
import arch4s.lang.{ArchRule, EvaluationResult, Violation}

/** A store of known (frozen) violations, the equivalent of ArchUnit's `ViolationStore`. */
trait ViolationStore:
  def load(): Set[String]
  def save(keys: Set[String]): Unit

/** Freezing rules, the equivalent of ArchUnit's `FreezingArchRule`: violations already present in the store are
  * tolerated; only new violations fail the check. Like ArchUnit's `FreezingArchRule`, stored violations that no longer
  * occur are dropped from the store, so a fixed violation that comes back fails again.
  */
object Freeze:

  /** Wraps `rule` so that violations whose key is already in `store` do not fail the check. Keeps the rule's name,
    * priority and allowEmpty settings. During evaluation, stored keys that no longer occur are removed from the
    * store (ArchUnit's `FreezingArchRule` does the same), so a reintroduced violation is reported as new.
    */
  def freeze(rule: ArchRule, store: ViolationStore): ArchRule =
    freeze(rule, store, pruneStale = true)

  /** As [[freeze]], but `pruneStale = false` only tolerates stored violations without writing to the store (useful in
    * CI, where the check must not mutate the store).
    */
  def freeze(rule: ArchRule, store: ViolationStore, pruneStale: Boolean): ArchRule =
    ArchRule(
      s"(frozen) ${rule.description}",
      types =>
        val result = rule.evaluate(types)
        val frozen = store.load()
        if pruneStale then
          val current = result.violations.map(_.key).toSet
          val stale = frozen -- current
          if stale.nonEmpty then store.save(frozen -- stale)
        result.copy(violations = result.violations.filterNot(v => frozen(v.key)))
      ,
      priority = rule.priority,
      allowEmpty = rule.allowEmpty,
      name = rule.name
    )

  /** The stored keys that the rule no longer produces on `types` - candidates for removal from the store. */
  def staleViolations(rule: ArchRule, types: ScalaTypes, store: ViolationStore): Set[String] =
    store.load() -- rule.evaluate(types).violations.map(_.key).toSet

  /** Re-generates the store: evaluates `rule` and writes all current violation keys to `store`. */
  def writeStore(rule: ArchRule, types: ScalaTypes, store: ViolationStore): Unit =
    store.save(rule.evaluate(types).violations.map(_.key).toSet)
end Freeze
