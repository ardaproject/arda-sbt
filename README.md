# arda-sbt

sbt 2 plugin for arda builds. It pins the toolchain versions, checks them,
supplies the shared compiler settings, and generates the scalafmt and scalafix
configuration from a bundled base plus a per-repository override.

## Versions

The plugin requires sbt 2.1.4, Scala 3.9.0 LTS and JDK 25.0.5.1 or newer. The consumer
keeps `scalaVersion` in `build.sbt` and `sbt.version` in
`project/build.properties`. `ardaCheckVersions` compares both values and
`java.lang.Runtime.version()` against the plugin constants and fails the build
with every mismatch:

```
arda version check failed:
  - sbt: expected 2.1.4, actual 2.0.10
  - Scala: expected 3.9.0, actual 3.8.3
```

The plugin is built with sbt 2.1.4 and Scala 3.9.0. sbt 2.0.x ships Scala 3.8.x
and cannot read the plugin's TASTy; those consumers are out of scope for this migration.

## Add the plugin

Maven Central hosts the plugin. Add it to `project/plugins.sbt`; no resolver or
credentials are required:

```scala
addSbtPlugin("org.ardaproject" % "arda-sbt" % "0.1.8")
```

The artifact is `org.ardaproject:arda-sbt_sbt2_3:0.1.8`.

## Bundled plugin dependencies

The plugin depends on six sbt plugins. Consumers keep `.enablePlugins(...)` and
their own settings; the plugin supplies the plugin versions.

| plugin | version |
| --- | --- |
| `org.scalameta:sbt-scalafmt` | 2.6.2 |
| `ch.epfl.scala:sbt-scalafix` | 0.14.10 |
| `org.scalameta:sbt-mdoc` | 2.10.0 |
| `com.typesafe:sbt-mima-plugin` | 1.2.1 |
| `com.github.sbt:sbt-jmh` | 0.4.9 |
| `org.scoverage:sbt-scoverage` | 2.4.5 |

## Publication

Releases are published to Maven Central by the `release.yml` workflow when a
`v*` tag is pushed. The publish job uses the protected `maven-release`
environment, so it waits for the configured reviewer approval. The workflow
imports the PGP signing key and publishes with `publishSigned` and `sonaRelease`
using the environment's `PGP_SECRET`, `PGP_PASSPHRASE`, `SONATYPE_USERNAME`, and
`SONATYPE_PASSWORD` secrets. Earlier `net.ghoula:sbt-ghoula` builds on GitHub
Packages are historical only.

## Compiler settings

The plugin adds five options at `ThisBuild / scalacOptions`:

- `-deprecation`
- `-feature`
- `-Werror`
- `-Wunused:all`
- `-no-indent`

A repository keeps its difference in `ardaScalacOptionsExtra`, which is
appended at project scope:

```scala
lazy val root = (project in file("."))
  .settings(
    ardaScalacOptionsExtra := Seq("-unchecked")
  )
```

The plugin also sets `ThisBuild / semanticdbEnabled := true`,
`ThisBuild / semanticdbVersion := scalafixSemanticdb.revision`, and
`ThisBuild / javacOptions ++= Seq("--release", "25")`.

The append values recorded for the seven repositories:

| repository | append beyond the base |
| --- | --- |
| sarati | `-unchecked -Wrecurse-with-default -language:strictEquality -Yexplicit-nulls -Wsafe-init` |
| eru | `-Wrecurse-with-default` |
| valar | `-unchecked` |
| rumil | `-unchecked -Yexplicit-nulls -language:strictEquality -Wsafe-init -Wvalue-discard -Wconf:id=E198:s -explain -new-syntax -source:future` |
| eru-http | `-encoding UTF-8 -Wvalue-discard -Wrecurse-with-default -Yexplicit-nulls -new-syntax -source:future -release:25` |
| vaire | `-Wrecurse-with-default -language:strictEquality -Yexplicit-nulls` |
| melian | `-unchecked -Yexplicit-nulls -language:strictEquality -Wsafe-init -Wvalue-discard -Wrecurse-with-default` |

`Test / scalacOptions` and `Compile / scalacOptions` assignments remain per
repository; the plugin does not define those scopes. A project-level
`scalacOptions := ...` or `javacOptions := ...` still wins over the build-level
base.

## Generated configuration

`ardaConfigs` is a build-level task at `ThisBuild / ardaConfigs`. It writes:

- `target/arda/.scalafmt.conf`
- `target/arda/.scalafix.conf` for main sources
- `target/arda/.scalafix-strict.conf` for strict main sources
- `target/arda/.scalafix-test.conf` for Test sources

`ardaScalafixStrict` defaults to false. The main scalafix file is the strict
base, then this relaxation block when the flag is false, then
`project/arda.scalafix.conf` when it exists:

```
DisableSyntax.noVars = false
DisableSyntax.noThrows = false
```

The test scalafix file always contains the relaxation block, then the same
override. An override is appended last, so it wins over the base and the
relaxation. Selected projects can set `scalafixConfig` to
`target/arda/.scalafix-strict.conf` for strict main sources; the default
`.scalafix.conf` and `.scalafix-test.conf` keep their relaxation behavior.

Set the flag to true in a repository that passes the strict rules:

```scala
ThisBuild / ardaScalafixStrict := true
```

Each file is written to a temporary file in `target/arda` and moved into
place with an atomic move. The per-project scalafmt and scalafix tasks depend
on `ThisBuild / ardaConfigs`.

The scalafmt base and both scalafix bases are followed by the repository
override files:

- `project/arda.scalafmt.conf`
- `project/arda.scalafix.conf` (used by both scalafix files)

HOCON keeps the last value for a scalar and merges objects, so a repository can
replace `maxColumn` or one `DisableSyntax` flag without copying the base.

`scalafmtAll`, `scalafmtCheckAll`, `scalafmtSbt`, `scalafmtSbtCheck` and
`scalafixAll` run `ardaConfigs` first. `clean; scalafmtCheckAll` in one
invocation regenerates the files.

A root `.scalafmt.conf` or `.scalafix.conf` fails the build. Put overrides in
the `project/arda.*` files instead. The build names the conflicting file and
the generated replacement.

## Bundled configuration

The bundled `arda/.scalafix.conf` is the strict base: the eight rules shared
by the seven repositories, every `DisableSyntax` flag set to true, and
`OrganizeImports.groups = ["*", "re:(javax?|scala)\\.", "org.ardaproject"]`.

The bundled `arda/.scalafmt.conf` is a byte-for-byte copy of the sarati
configuration as of 2026-12-03.
