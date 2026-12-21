package arch4s.core

/** ArchUnit-style package matching: `..` matches any number of package segments (including zero).
  *
  * A pattern matches a package if it matches the package itself or any of its parent packages, so `com.myapp..web`
  * matches `com.myapp.web` and `com.myapp.web.rest`.
  */
object PackagePattern:
  def matches(pattern: Package, packageName: String): Boolean = matchesString(pattern.value, packageName)

  /** Exact match: the pattern must match the whole package name (a pattern without `..` matches only that one package,
    * not its sub-packages) - the way ArchUnit treats `com.myapp.orders` vs `com.myapp.orders..`.
    */
  def matchesExactly(pattern: Package, packageName: String): Boolean =
    matchesExactlyString(pattern.value, packageName)

  private[core] def matchesExactlyString(pattern: String, packageName: String): Boolean =
    if pattern == ".." || pattern == "*" then true
    else matchSegments(tokens(pattern), packageName.split('.').toList)

  /** Low-level string-based matcher (used internally where the pattern is model data, not a literal). */
  private[core] def matchesString(pattern: String, packageName: String): Boolean =
    if pattern == ".." || pattern == "*" then true
    else
      val pat = tokens(pattern)
      prefixes(packageName).exists(p => matchSegments(pat, p.split('.').toList))

  /** Splits on '.', mapping the empty token produced by `..` to the wildcard. Keeps trailing empty tokens (`split('.',
    * -1)`) so a trailing `..` survives.
    */
  private def tokens(pattern: String): List[String] =
    pattern.split("\\.", -1).toList.map(t => if t.isEmpty then ".." else t)

  private def prefixes(pkg: String): List[String] =
    if pkg.isEmpty then Nil
    else
      val parts = pkg.split('.').toList
      (1 to parts.length).toList.map(i => parts.take(i).mkString("."))

  private def matchSegments(pat: List[String], pkg: List[String]): Boolean =
    (pat, pkg) match
      case (Nil, Nil)        => true
      case (".." :: rest, _) =>
        matchSegments(rest, pkg) || (pkg.nonEmpty && matchSegments(pat, pkg.tail))
      case (p :: prest, q :: qrest) if p == q => matchSegments(prest, qrest)
      case _                                  => false
end PackagePattern
