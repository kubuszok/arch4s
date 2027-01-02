import commandmatrix.extra._
import kubuszok.sbt._
import kubuszok.sbt.KubuszokPlugin.autoImport._

// Versions (plain vals in build.sbt work on sbt 2, whose build dialect is Scala 3):
val scala3 = "3.9.0"
val munitVersion = "1.3.6"
val hearthVersion = "0.4.7-149-g4bf0ddf2-SNAPSHOT"

val scalas = List(scala3)
// core/lang/library are pure Scala and build on all platforms. The tasty inspector needs
// scala3-compiler and java.nio, so importer (and example, whose tests drive it) stay JVM-only.
val platforms = List(VirtualAxis.jvm, VirtualAxis.js, VirtualAxis.native)
val jvmOnly = List(VirtualAxis.jvm)

val commonSettings = Seq(
  scalacOptions ++= Seq("-encoding", "UTF-8", "-deprecation", "-feature", "-Wvalue-discard"),
  // sbt 2: %% is platform-aware (encodes Scala version + JS/Native suffix)
  libraryDependencies += "org.scalameta" %% "munit" % munitVersion % Test,
  testFrameworks += new TestFramework("munit.Framework")
)

// What Maven Central requires and sbt-kubuszok does NOT set.
// Version, publishTo, versionScheme, ci-release, git versioning come from the plugin.
val publishSettings = Seq(
  organization := "com.kubuszok",
  homepage := Some(uri("https://github.com/kubuszok/arch4s")),
  organizationHomepage := Some(uri("https://kubuszok.com")),
  licenses := Seq("Apache-2.0" -> uri("https://www.apache.org/licenses/LICENSE-2.0")),
  scmInfo := Some(
    ScmInfo(
      uri("https://github.com/kubuszok/arch4s/"),
      "scm:git:git@github.com:kubuszok/arch4s.git"
    )
  ),
  startYear := Some(2026),
  developers := List(
    Developer("MateuszKubuszok", "Mateusz Kubuszok", "", uri("https://kubuszok.com"))
  ),
  pomExtra := (
    <issueManagement>
      <system>GitHub issues</system>
      <url>https://github.com/kubuszok/arch4s/issues</url>
    </issueManagement>
  ),
  projectType := ProjectType.ScalaLibrary
)

val noPublishSettings = Seq(projectType := ProjectType.NonPublished)

// JVM-only sources (e.g. java.nio-based code) live in src/main/scala-jvm
val jvmOnlySources = MatrixAction
  .ForPlatform(VirtualAxis.jvm)
  .Configure(
    _.settings(
      Compile / unmanagedSourceDirectories += (Compile / sourceDirectory).value / "scala-jvm",
      Test / unmanagedSourceDirectories += (Test / sourceDirectory).value / "scala-jvm"
    )
  )

lazy val core = (projectMatrix in file("core"))
  .someVariations(scalas, platforms)()
  .settings(commonSettings)
  .settings(publishSettings)
  .settings(
    name := "arch4s-core",
    moduleName := "arch4s-core",
    description := "Backend-agnostic architecture model for Scala 3 (classes, members, dependencies)"
  )

// The DSL (arch4s.lang) includes the compile-time validated interpolators (pkg"..." etc.) and the
// theClass[T] macro. Hearth 0.4.7 is cross-published (JVM/JS/Native), so the macros live in lang itself
// and expand on every platform - one `import arch4s.lang.*` is the whole DSL.
lazy val lang = (projectMatrix in file("lang"))
  .someVariations(scalas, platforms)(jvmOnlySources)
  .settings(commonSettings)
  .settings(publishSettings)
  .settings(
    name := "arch4s-lang",
    moduleName := "arch4s-lang",
    description := "Architecture rule engine and DSL for arch4s, incl. compile-time validated name interpolators (Hearth-based)",
    libraryDependencies += "com.kubuszok" %% "hearth" % hearthVersion,
    // Expr.quote/Expr.splice in the macros are rewritten by Hearth's cross-quotes compiler plugin.
    libraryDependencies += compilerPlugin("com.kubuszok" %% "hearth-cross-quotes" % hearthVersion)
  )
  .dependsOn(core)

lazy val importer = (projectMatrix in file("importer"))
  .someVariations(scalas, jvmOnly)()
  .settings(commonSettings)
  .settings(publishSettings)
  .settings(
    name := "arch4s-importer",
    moduleName := "arch4s-importer",
    description := "Imports Scala 3 .tasty files into the arch4s model via TastyInspector",
    libraryDependencies ++= Seq(
      "org.scala-lang" %% "scala3-tasty-inspector" % scala3,
      // TastyInspector needs the compiler at runtime (equivalent of `scala -with-compiler`)
      "org.scala-lang" %% "scala3-compiler" % scala3
    ),
    Test / fork := true,
    Test / javaOptions += s"-Darch4s.testClasses=${(Test / classDirectory).value}"
  )
  .dependsOn(core, lang % "test->compile", library % "test->compile")

lazy val library = (projectMatrix in file("library"))
  .someVariations(scalas, platforms)(jvmOnlySources)
  .settings(commonSettings)
  .settings(publishSettings)
  .settings(
    name := "arch4s-library",
    moduleName := "arch4s-library",
    description := "Ready-made architecture rules for arch4s (slices/cycles, layered architecture)"
  )
  .dependsOn(core, lang)

lazy val example = (projectMatrix in file("example"))
  .someVariations(scalas, jvmOnly)()
  .settings(commonSettings)
  .settings(noPublishSettings)
  .settings(
    name := "arch4s-example",
    Test / fork := true,
    Test / javaOptions += s"-Darch4s.appClasses=${(Compile / classDirectory).value}"
  )
  .dependsOn(core, lang, library, importer % "test->compile")

// ci-jvm-3, test-jvm-3, publish-local-for-tests, ... (consumed by CI); ci-release already exists (plugin)
lazy val al = new Aliases(published = Seq(core, lang, importer, library), testOnly = Seq(example))

lazy val root = project
  .in(file("."))
  .enablePlugins(KubuszokRootPlugin)
  .settings(publishSettings)
  .settings(noPublishSettings)
  .settings(al.commandAliases(publishLocalForTestsFilter = Some((_, platform) => platform == "JVM")))
  .settings(
    name := "arch4s-root"
  )
  .aggregate(core.projectRefs *)
  .aggregate(lang.projectRefs *)
  .aggregate(importer.projectRefs *)
  .aggregate(library.projectRefs *)
  .aggregate(example.projectRefs *)
