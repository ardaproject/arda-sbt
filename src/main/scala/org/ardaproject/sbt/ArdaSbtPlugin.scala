package org.ardaproject.sbt

import java.io.File
import java.nio.charset.StandardCharsets
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.PosixFilePermissions

import sbt._
import sbt.Keys._
import sbt.internal.util.MessageOnlyException

import org.scalafmt.sbt.ScalafmtPlugin
import org.scalafmt.sbt.ScalafmtPlugin.autoImport._
import scalafix.sbt.ScalafixPlugin
import scalafix.sbt.ScalafixPlugin.autoImport._

object ArdaSbtPlugin extends AutoPlugin {

  object autoImport {
    val ardaScalaVersion =
      settingKey[String]("Scala version required by arda builds.")
    val ardaSbtVersion =
      settingKey[String]("sbt version required by arda builds.")
    val ardaJdkFloor =
      settingKey[String]("Lowest JDK version allowed in arda builds.")
    val ardaScalacOptionsExtra =
      settingKey[Seq[String]]("Compiler options appended after the shared arda base.")
    val ardaScalafixStrict =
      settingKey[Boolean]("Use the strict scalafix options for main sources.")
    val ardaCheckVersions =
      taskKey[Unit]("Fail when sbt, Scala or the JDK does not match the arda constants.")
    val ardaConfigs =
      taskKey[Unit]("Write the target/arda scalafmt and scalafix configuration files.")
  }

  import autoImport._

  override def trigger = allRequirements
  override def requires = ScalafmtPlugin && ScalafixPlugin

  override def buildSettings: Seq[Setting[?]] = Seq(
    ardaScalaVersion := "3.9.0",
    ardaSbtVersion := "2.1.4",
    ardaJdkFloor := "25.0.5.1",
    ardaScalacOptionsExtra := Seq.empty,
    ardaScalafixStrict := false,
    ThisBuild / scalacOptions ++= Seq(
      "-deprecation",
      "-feature",
      "-Werror",
      "-Wunused:all",
      "-no-indent"
    ),
    ThisBuild / semanticdbEnabled := true,
    ThisBuild / semanticdbVersion := scalafixSemanticdb.revision,
    ThisBuild / javacOptions ++= Seq("--release", "25"),
    ThisBuild / ardaConfigs := Def.uncached {
      val base = (ThisBuild / baseDirectory).value
      val out = base / "target" / "arda"
      val scalafixOverride = base / "project" / "arda.scalafix.conf"
      val strict = ardaScalafixStrict.value
      IO.createDirectory(out)
      writeGeneratedConfig(
        "arda/.scalafmt.conf",
        "",
        base / "project" / "arda.scalafmt.conf",
        out / ".scalafmt.conf"
      )
      writeGeneratedConfig(
        "arda/.scalafix.conf",
        if (strict) "" else relaxation,
        scalafixOverride,
        out / ".scalafix.conf"
      )
      writeGeneratedConfig(
        "arda/.scalafix.conf",
        "",
        scalafixOverride,
        out / ".scalafix-strict.conf"
      )
      writeGeneratedConfig(
        "arda/.scalafix.conf",
        relaxation,
        scalafixOverride,
        out / ".scalafix-test.conf"
      )
    }
  )

  override def projectSettings: Seq[Setting[?]] = Seq(
    scalacOptions ++= ardaScalacOptionsExtra.value,
    ardaCheckVersions := {
      val expectedSbt = ardaSbtVersion.value
      val expectedScala = ardaScalaVersion.value
      val expectedJdk = ardaJdkFloor.value
      val actualSbt = sbtVersion.value
      val actualScala = scalaVersion.value
      val actualJdk = java.lang.Runtime.version().toString

      val sbtMismatch =
        Option.when(actualSbt != expectedSbt)(s"sbt: expected $expectedSbt, actual $actualSbt")
      val scalaMismatch =
        Option.when(actualScala != expectedScala)(
          s"Scala: expected $expectedScala, actual $actualScala"
        )
      val jdkMismatch =
        Option.when(jdkBelowFloor(actualJdk, expectedJdk))(
          s"JDK: expected at least $expectedJdk, actual $actualJdk"
        )

      val mismatches = Seq(sbtMismatch, scalaMismatch, jdkMismatch).flatten
      if (mismatches.nonEmpty)
        throw new MessageOnlyException(
          ("arda version check failed:" +: mismatches.map("  - " + _)).mkString("\n")
        )
    },
    scalafmtConfig := {
      (ThisBuild / ardaConfigs).value
      (ThisBuild / baseDirectory).value / "target" / "arda" / ".scalafmt.conf"
    },
    scalafixConfig :=
      Some((ThisBuild / baseDirectory).value / "target" / "arda" / ".scalafix.conf"),
    Test / scalafixConfig :=
      Some((ThisBuild / baseDirectory).value / "target" / "arda" / ".scalafix-test.conf"),
    scalafmtAll := scalafmtAll.dependsOn(ThisBuild / ardaConfigs).value,
    scalafmtCheckAll := scalafmtCheckAll.dependsOn(ThisBuild / ardaConfigs).value,
    Compile / scalafmtSbt := (Compile / scalafmtSbt).dependsOn(ThisBuild / ardaConfigs).value,
    Compile / scalafmtSbtCheck :=
      (Compile / scalafmtSbtCheck).dependsOn(ThisBuild / ardaConfigs).value,
    Test / scalafmtSbt := (Test / scalafmtSbt).dependsOn(ThisBuild / ardaConfigs).value,
    Test / scalafmtSbtCheck :=
      (Test / scalafmtSbtCheck).dependsOn(ThisBuild / ardaConfigs).value,
    scalafixAll := scalafixAll.dependsOn(ThisBuild / ardaConfigs).evaluated
  )

  override def globalSettings: Seq[Setting[?]] = Seq(
    Global / onLoad := (Global / onLoad).value.compose { state =>
      val base = state.configuration.baseDirectory
      val conflicts = Seq(".scalafmt.conf", ".scalafix.conf")
        .map(base / _)
        .filter(_.isFile)
      if (conflicts.nonEmpty) {
        val details = conflicts.map { file =>
          val name = file.getName
          val generated = new File(base, "target/arda/" + name)
          s"${file.getAbsolutePath} conflicts with the generated ${generated.getAbsolutePath}; " +
            s"remove $name and put overrides in project/arda$name."
        }
        throw new MessageOnlyException(
          ("arda configuration guard failed:" +: details.map("  - " + _)).mkString("\n")
        )
      }
      state
    }
  )

  private def jdkBelowFloor(actual: String, floor: String): Boolean =
    java.lang.Runtime.Version.parse(actual).compareTo(java.lang.Runtime.Version.parse(floor)) < 0

  private val relaxation =
    "DisableSyntax.noVars = false\nDisableSyntax.noThrows = false"

  private def writeGeneratedConfig(
      resource: String,
      middle: String,
      overrideFile: File,
      output: File
  ): Unit = {
    val base = readResource(resource)
    val middleBytes = middle.getBytes(StandardCharsets.UTF_8)
    val overrideBytes =
      if (overrideFile.isFile) Files.readAllBytes(overrideFile.toPath) else Array.emptyByteArray
    val content = joinSegments(Seq(base, middleBytes, overrideBytes))
    val directory = output.toPath.getParent
    val temp = Files.createTempFile(directory, output.getName + ".", ".tmp")
    try {
      Files.write(temp, content)
      try
        Files.move(
          temp,
          output.toPath,
          StandardCopyOption.ATOMIC_MOVE,
          StandardCopyOption.REPLACE_EXISTING
        )
      catch {
        case _: AtomicMoveNotSupportedException =>
          Files.move(temp, output.toPath, StandardCopyOption.REPLACE_EXISTING)
      }
      try
        Files.setPosixFilePermissions(
          output.toPath,
          PosixFilePermissions.fromString("rw-r--r--")
        )
      catch {
        case _: UnsupportedOperationException => ()
      }
      ()
    } finally {
      Files.deleteIfExists(temp)
      ()
    }
  }

  private def joinSegments(segments: Seq[Array[Byte]]): Array[Byte] =
    segments
      .filter(_.nonEmpty)
      .reduceOption { (left, right) =>
        if (left.last == '\n'.toByte) left ++ right
        else left ++ Array('\n'.toByte) ++ right
      }
      .getOrElse(Array.emptyByteArray)

  private def readResource(resource: String): Array[Byte] = {
    val stream = getClass.getClassLoader.getResourceAsStream(resource)
    if (stream == null)
      sys.error(s"arda: bundled resource /$resource is missing")
    try stream.readAllBytes()
    finally stream.close()
  }
}
