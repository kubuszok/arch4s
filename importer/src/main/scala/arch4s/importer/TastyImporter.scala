package arch4s.importer

import arch4s.core.{ScalaTypes, TypeFlag}

import java.io.File
import java.nio.file.{Files, Path}
import scala.jdk.CollectionConverters.*
import scala.quoted.Quotes
import scala.tasty.inspector.{Inspector, Tasty, TastyInspector}

/** Imports Scala 3 code into the arch4s model by reading `.tasty` files with a
  * [[scala.tasty.inspector.TastyInspector]]. Works on any Scala 3 backend (JVM, Scala.js, Scala Native) because all of
  * them emit `.tasty` files.
  *
  * The inspector must run with the same Scala 3 version that produced the tasty files, and needs `scala3-compiler` on
  * the runtime classpath (this module declares it as a dependency for that reason).
  *
  * Typical usage from a forked test JVM:
  * {{{
  * val types = TastyImporter.importSystemProperty("arch4s.tastyClasspath")
  * }}}
  */
object TastyImporter:
  val defaultClasspathProperty = "arch4s.tastyClasspath"

  def empty: ScalaTypes = ScalaTypes(Nil)

  /** Imports all `.tasty` files found under the given paths. Each path may be a directory (searched recursively), a
    * single `.tasty` file, or a jar/zip containing `.tasty` files.
    */
  def importPaths(paths: Seq[Path], options: ImportOptions = ImportOptions()): ScalaTypes =
    val collector = new Collector
    val (archives, rest) = paths.partition(p => Files.isRegularFile(p) && isArchive(p))
    val tastyFiles = rest.flatMap:
      case p if Files.isDirectory(p)                                    => walkTasty(p).filter(options.includesPath)
      case p if Files.isRegularFile(p) && p.toString.endsWith(".tasty") =>
        if options.includesPath(p.toString) then List(p.toString) else Nil
      case _ => Nil
    if tastyFiles.nonEmpty then TastyInspector.inspectTastyFiles(tastyFiles.toList)(collector)
    val jars = if options.includeJars then archives else Nil
    jars.foreach(a => TastyInspector.inspectTastyFilesInJar(a.toString)(collector))
    options(ScalaTypes(collector.result()))

  /** Imports from a `pathSeparator`-joined classpath string of directories/jars. */
  def importClasspath(classpath: String, options: ImportOptions = ImportOptions()): ScalaTypes =
    importPaths(classpath.split(File.pathSeparator).filter(_.nonEmpty).map(s => Path.of(s)).toSeq, options)

  /** Imports from the classpath stored in the given system property (wired up by the build, e.g.
    * `Test / javaOptions += s"-Darch4s.tastyClasspath=$${(Test / fullClasspath).value...}"`).
    */
  def importSystemProperty(
      name: String = defaultClasspathProperty,
      options: ImportOptions = ImportOptions()
  ): ScalaTypes =
    Option(System.getProperty(name)).filter(_.nonEmpty) match
      case Some(cp) => importClasspath(cp, options)
      case None     => options(empty)

  /** Imports from `java.class.path` (works when tests are forked with a plain classpath). */
  def importJavaClassPath(options: ImportOptions = ImportOptions()): ScalaTypes =
    importClasspath(System.getProperty("java.class.path", ""), options)

  private def isArchive(p: Path): Boolean =
    val n = p.toString.toLowerCase
    n.endsWith(".jar") || n.endsWith(".zip")

  private def walkTasty(dir: Path): List[String] =
    val stream = Files.walk(dir)
    try stream.iterator().asScala.filter(_.toString.endsWith(".tasty")).map(_.toString).toList
    finally stream.close()
end TastyImporter

private class Collector extends Inspector:
  private val types = scala.collection.mutable.LinkedHashMap[String, arch4s.core.ScalaType]()

  /** Names of the entries made of a type and its companion object. */
  private val withCompanion = scala.collection.mutable.Set[String]()

  def result(): List[arch4s.core.ScalaType] =
    // until everything is imported `toCompanion` says that the target is an object; only now it is known
    // which objects are companions
    types.values.toList.map { t =>
      if !t.dependencies.exists(d => d.toCompanion && !withCompanion(d.target.fullName)) then t
      else
        t.copy(dependencies =
          TypeBuilder.distinctEdges(
            t.dependencies.map(d => d.copy(toCompanion = d.toCompanion && withCompanion(d.target.fullName)))
          )
        )
    }

  private def register(t: arch4s.core.ScalaType): Unit =
    // a class and its companion object share the normalized name `X`, and all
    // anonymous/local classes of one owner share `Owner._.anon`/`Owner._.Local` -
    // merge them into one entry keeping every member, parent and dependency
    types(t.ref.fullName) = types.get(t.ref.fullName).fold(t)(merge(_, t))

  def inspect(using q: Quotes)(tastys: List[Tasty[q.type]]): Unit =
    import q.reflect.*
    import arch4s.core.TypeRef // shadow reflect.TypeRef: the model reference type
    for tasty <- tastys do
      // positions are attributed to the file being inspected, even when symbols were
      // unpickled from another tasty while this one was loaded
      val sourceFile = scala.util.Try(tasty.ast.pos.sourceFile.path).toOption
      val finder = new TreeTraverser:
        override def traverseTree(tree: Tree)(owner: Symbol): Unit =
          tree match
            case cd: ClassDef =>
              // the compiler's synthetic per-file package object `<file>$package` is not a type
              // of the source - skip it (its nested classes are re-homed by Names.normalize)
              if !isSyntheticPackageObject(cd.symbol) then register(TypeBuilder.build(cd, sourceFile))
            case td: TypeDef if td.symbol.flags.is(Flags.Opaque) =>
              register(TypeBuilder.buildOpaque(td, sourceFile))
            case _ =>
          traverseTreeChildren(tree)(owner)
      finder.traverseTree(tasty.ast)(Symbol.noSymbol)

  private def isSyntheticPackageObject(using q: Quotes)(sym: q.reflect.Symbol): Boolean =
    import q.reflect.*
    sym.flags.is(Flags.Synthetic) && sym.name.contains("$package")

  private def merge(a: arch4s.core.ScalaType, b: arch4s.core.ScalaType): arch4s.core.ScalaType =
    if a.isObject && !b.isObject then mergeCompanion(b, a)
    else if b.isObject && !a.isObject then mergeCompanion(a, b)
    else combine(a, b, a.flags ++ b.flags)

  /** A class (or opaque type) with a companion is not itself an object: it keeps its own flags, and the companion's
    * constructor is not a way to construct it.
    */
  private def mergeCompanion(cls: arch4s.core.ScalaType, companion: arch4s.core.ScalaType): arch4s.core.ScalaType =
    withCompanion += cls.ref.fullName
    combine(
      cls,
      companion.copy(
        members = companion.members.filterNot(_.kind == arch4s.core.MemberKind.Constructor),
        dependencies =
          companion.dependencies.filterNot(_.originMember.contains("<init>")).map(_.copy(fromCompanion = true)),
        companionDependencies = companion.companionDependencies.map(_.copy(fromCompanion = true))
      ),
      cls.flags
    )

  private def combine(
      a: arch4s.core.ScalaType,
      b: arch4s.core.ScalaType,
      flags: Set[arch4s.core.TypeFlag]
  ): arch4s.core.ScalaType =
    arch4s.core.ScalaType(
      ref = a.ref,
      packageName = a.packageName,
      flags = flags,
      annotations = (a.annotations ++ b.annotations).distinct,
      parents = (a.parents ++ b.parents).distinct,
      members = (a.members ++ b.members).distinctBy(m => (m.name, m.signature)),
      dependencies = TypeBuilder.distinctEdges(a.dependencies ++ b.dependencies),
      pos = a.pos.orElse(b.pos),
      underlying = a.underlying.orElse(b.underlying),
      companionDependencies = TypeBuilder.distinctEdges(a.companionDependencies ++ b.companionDependencies)
    )
end Collector
