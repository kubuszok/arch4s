//> using scala 3.9.0
//> using jvm 22
//> using dep com.kubuszok::scala-cli-md-spec:0.3.0
//> using dep org.tomlj:tomlj:2.2.0

import com.kubuszok.scalaclimdspec.*
import java.io.File
import java.nio.file.Paths
import scala.collection.immutable.ListMap
import scala.jdk.CollectionConverters.*

// arch4s-specific snippet runner: interpolates {{ arch4s_version() }} (and any other
// [project.extra] macros from docs/zensical.toml) into snippets before running them.

case class ZensicalExtra(extra: Map[String, String])
object ZensicalExtra {

  /** Reads `[project.extra]` from zensical.toml and flattens it into dotted keys, so that `{{ some.key }}`-style macros
    * used in markdown can be interpolated into snippets.
    */
  def parse(cfgFile: File): Either[String, ZensicalExtra] = {
    import org.tomlj.Toml
    def decode(any: Any): Map[String, String] = any match {
      case table: org.tomlj.TomlTable =>
        table
          .keySet()
          .asScala
          .toList
          .flatMap { k =>
            decode(table.get(k)).map { case (k2, v) => if k2.isEmpty then k -> v else s"$k.$k2" -> v }
          }
          .toMap
      case array: org.tomlj.TomlArray =>
        array
          .toList()
          .asScala
          .toList
          .zipWithIndex
          .flatMap { case (i, idx) =>
            decode(i).map { case (k2, v) => if k2.isEmpty then s"[$idx]" -> v else s"[$idx].$k2" -> v }
          }
          .toMap
      case other => Map("" -> other.toString)
    }
    for {
      parsed <- scala.util.Try(Toml.parse(Paths.get(cfgFile.getAbsolutePath()))).toEither.left.map(_.toString)
      extra <- scala.util.Try(decode(parsed.getTable("project").getTable("extra"))).toEither.left.map(_.toString)
    } yield ZensicalExtra(extra)
  }
}

class Arch4sRunner(runner: Runner)(arch4sVersion: String, zensicalExtra: Map[String, String]) extends Runner {

  private val replacePatterns = (zensicalExtra + (raw"arch4s_version\(\)" -> arch4sVersion)).map { case (k, v) =>
    (raw"\{\{\s*" + k + raw"\s*\}\}") -> v
  }

  val interpolateTemplates: Snippet.Content => Snippet.Content = {
    case Snippet.Content.Single(content) =>
      Snippet.Content.Single(replacePatterns.foldLeft(content) { case (s, (k, v)) => s.replaceAll(k, v) })
    case Snippet.Content.Multiple(files) =>
      Snippet.Content.Multiple(
        ListMap.from(files.mapValues(interpolateTemplates(_).asInstanceOf[Snippet.Content.Single]))
      )
  }

  // Snippets resolve Hearth through arch4s; while arch4s depends on a Hearth snapshot, Maven Central does not have it.
  private val snapshotRepo = "https://central.sonatype.com/repository/maven-snapshots"

  val addSnapshotRepo: Snippet.Content => Snippet.Content = {
    case Snippet.Content.Single(content) =>
      Snippet.Content.Single(
        if content.contains("//> using repository") then content
        else content.replaceFirst("(//> using scala [^\n]*\n)", s"$$1//> using repository $snapshotRepo\n")
      )
    case Snippet.Content.Multiple(files) =>
      Snippet.Content.Multiple(
        if files.values.exists(_.content.contains("//> using repository")) then files
        else {
          val (fileName, Snippet.Content.Single(content0)) = files.head
          val content1: Snippet.Content.Single = Snippet.Content.Single(
            content0.replaceFirst("(//> using scala [^\n]*\n)", s"$$1//> using repository $snapshotRepo\n")
          )
          ListMap(fileName -> content1) ++ files.tail
        }
      )
  }

  export runner.{docsDir, filter, tmpDir}

  extension (snippet: Snippet) def howToRun: Runner.Strategy = runner.howToRun(snippet)

  extension (snippet: Snippet)
    def adjusted: Snippet =
      // interpolate templates before Default adjustments
      runner.adjusted(snippet.copy(content = addSnapshotRepo(interpolateTemplates(snippet.content))))

  extension (snippets: List[Snippet]) def adjusted: List[Snippet] = runner.adjusted(snippets)
}

/** Usage (from the project root, see docs/Justfile `test-snippets`):
  * {{{
  * sbt -batch "publish-local-for-tests"
  * scala-cli run scripts/test-snippets.scala -- --extra "arch4s-version=<version>" "$PWD/docs/docs"
  * }}}
  */
@main def testArch4sSnippets(args: String*): Unit = testSnippets(args.toArray) { cfg =>
  Arch4sRunner(Runner.Default(cfg))(
    arch4sVersion = cfg.extra("arch4s-version").trim,
    zensicalExtra = ZensicalExtra
      .parse(File(s"${cfg.docsDir}/../zensical.toml").getAbsoluteFile())
      .fold(s => throw Exception(s), identity)
      .extra
  )
}
