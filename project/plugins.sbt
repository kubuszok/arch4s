// sbt-kubuszok bundles: sbt-git, sbt-scalafmt, sbt-scoverage, sbt-commandmatrix, sbt-pgp,
// sbt-mima-plugin, sbt-ide-settings, sbt-scalajs, sbt-scala-native (projectMatrix is built into sbt 2).
// Do not add those plugins again here - see the sbt-kubuszok-setup skill (kubuszok/agent-skills).
addSbtPlugin("com.kubuszok" % "sbt-kubuszok" % "0.2.7")
// Hearth is built with Scala Native 0.5.14, newer than the one sbt-kubuszok 0.2.7 bundles (0.5.13).
addSbtPlugin("org.scala-native" % "sbt-scala-native" % "0.5.14")
