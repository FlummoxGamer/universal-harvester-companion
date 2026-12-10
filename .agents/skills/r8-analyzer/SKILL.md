---
name: r8-analyzer
description: Analyzes Android build files and R8 keep rules to identify redundancies,
  broad package-wide rules, and rules that subsume library consumer keep rules. Use
  this skill when developers want to optimize their Android app's size, remove redundant
  or overly broad keep rules, or troubleshoot ProGuard configurations. Don't use for
  general Gradle build errors, Compose UI performance, or runtime CPU profiling.
license: Complete terms in LICENSE.txt
metadata:
  author: Google LLC
  last-updated: '2026-12-04'
  keywords:
  - R8
  - proguard
  - keep rules
  - app size
  - optimization
  - shrinking
  - minification
  - obfuscation
---

## Step 1. Setup and configuration check

- Inspect `build.gradle`, `build.gradle.kts`, and `gradle.properties`.
- Use [references/CONFIGURATION.md](#ref-references-configuration-md) to identify missing optimizations.
- **AGP** : If the version is lower than 9.3, suggest migration to 9.3 for the simplified [`optimization {}` DSL](#ref-references-android-topic-performance-app-optimization-enable-app-optimization-md) and the Configuration Analyzer task.
- **Full mode** : Verify `android.enableR8.fullMode=false` is removed from the `gradle.properties` file.

## Step 2. Analysis path selection

- Inspect `build.gradle`, `build.gradle.kts`, `settings.gradle`, `settings.gradle.kts`, `gradle.properties`, and `libs.versions.toml` to get the AGP and R8 versions. An R8 version pinned in `settings.gradle(.kts)` replaces the R8 bundled with AGP.
- Find the app module (usually `app`) and a build variant with R8 enabled (usually `release`). The following commands use them as `<module>` and `<Variant>`, for example `:app:minifyReleaseWithR8`.
- The helper scripts are in this skill's `scripts/` directory. In the following
  commands, `<skill_dir>` is this skill's directory. Run every command from the
  project root.

- **If AGP \>= 9.3.0** : Proceed to **Path A (Standalone Task)**.

- **If AGP \< 9.3.0** : Proceed to **Path B (Quantitative)**.

### Path A: Standalone Gradle task (AGP \>= 9.3.0)

- **Step 1: Check requirements** : Python and the `protobuf` package 6.33.4 or later are mandatory (used by [`scripts/keep_radius_pb2.py`](scripts/keep_radius_pb2.py)). Install it with `pip install "protobuf>=6.33.4"`; versions lower than 6.33.4 fail on import with a `VersionError` or `ImportError`.
- **Step 2: Run standalone task on R8-enabled build** : For the module and variant you found during path selection, run `./gradlew :<module>:analyze<Variant>R8Config` (for example, `./gradlew :app:analyzeReleaseR8Config`). It generates the report in `<module>/build/reports/r8/` (for example, `app/build/reports/r8/r8-config-analyzer-release.pb`). You must wait for this command to finish before proceeding.
- **Step 3: Convert to JSON** : You must explicitly run the conversion script [`scripts/convert_pb_to_json.py`](scripts/convert_pb_to_json.py) as `python3 <skill_dir>/scripts/convert_pb_to_json.py` with arguments `<module>/build/reports/r8` and `tmp/keepradius/keepruleradius.json`. Wait for this command to finish.
- **Step 4: Analyze** : You must explicitly run the analysis script [`scripts/analyze.py`](scripts/analyze.py) by executing `python3 <skill_dir>/scripts/analyze.py tmp/keepradius/keepruleradius.json`. This outputs `tmp/keepradius/analysis_result.txt`. Wait for this command to finish.

### Path B: Invoke R8 release build (AGP \< 9.3.0)

- **Step 1: Check requirements** : Python and the `protobuf` package 6.33.4 or later are mandatory: `pip install "protobuf>=6.33.4"`.
- **Step 2: Generate and analyze** : You must run the shell commands described in [references/FULL_BUILD_CONFIG_ANALYZER.md](#ref-references-full-build-config-analyzer-md) to temporarily update the R8 version in `settings.gradle(.kts)` to 9.4.34 or later (so R8 generates the report), generate the proto report in `tmp/r8analysis/`, convert it to `tmp/r8analysis/keepruleradius.json`, analyze the result, and revert the temporary `settings.gradle(.kts)` change.
- **Step 3: Analyze** : Verify that the analysis outputs `tmp/r8analysis/analysis_result.txt` for scores and rule impact metrics.

## Step 3. Report generation

- **Format** : Follow [references/REPORT_FORMAT.md](#ref-references-report-format-md) strictly.
- **Redundant rules** : Check keep rules against [references/INSPECT-RULES.md](#ref-references-inspect-rules-md). If a keep rule matches a pattern in [references/INSPECT-RULES.md](#ref-references-inspect-rules-md), include the guidance and remediation from that reference alongside the impact metrics.
- **Input** : Extract metrics (Scores, Impacts, Example Classes, rule origins) directly from the generated file `tmp/keepradius/analysis_result.txt` if using Path A, or `tmp/r8analysis/analysis_result.txt` if using Path B.
- **Output** : Short progress updates are fine while Gradle runs; the final message is the report only. Output only the raw Markdown report in the chat. Do not output conversational filler (for example, "Here is your report..."). Do not provide recommendations, next steps, or any other text outside of the sections defined in [references/REPORT_FORMAT.md](#ref-references-report-format-md). Do not mention the path used for analysis of the configuration.

## Constraints

- **Strict output limit**: The final output must strictly be the Markdown report and nothing else.
- **No code changes** : Research and suggest only; do not modify project files. Create files only under `tmp/` (analysis output, the settings backup, and any scratch scripts), and never write the report to a file. The one exception is the temporary R8 `classpath` in `settings.gradle(.kts)` that Path B needs when the project doesn't already pin R8 9.4.34 or later: ask the user first when running interactively, and revert it after the analysis (see [references/FULL_BUILD_CONFIG_ANALYZER.md](#ref-references-full-build-config-analyzer-md)). If that change is needed but the user says no, or asks you not to edit build files, report rule-level and build file findings without scores and say why.
- **No placeholder scores** : Never print `N/A%` as a score.
- **No redundancy**: Do not explain R8 benefits or reference skill internal files in the report.
- **Focus**: Omit sections (for example, Subsumed Rules, Configuration) if no issues or items are found.

---

## Consolidated Reference Docs

> Consolidated from local skill reference files to keep repository file count compact. Read the sections above first; consult specific sections below only when needed.

<a id="ref-references-configuration-md"></a>
### Reference: `references/CONFIGURATION.md`

To achieve maximum utilization of R8, the codebase must be configured correctly
depending on the build script language (Kotlin DSL versus Groovy DSL).

## 1. App modules (`com.android.application`)

The app's `build.gradle` or `build.gradle.kts` file must enable minification
and resource shrinking within the `release` build type or the app's custom build
type for release and performance testing. It must use the optimized default file
(`proguard-android-optimize.txt`).

On **AGP 9.3 and higher** , the `optimization { enable = true }` DSL block turns
on code shrinking (R8), resource shrinking, and `proguard-android-optimize.txt`
in a single setting. When `optimization { enable = true }` is present in the
release build type, all three checks are satisfied---do **not** report
minification, resource shrinking, or `proguard-android-optimize.txt` as
missing, and do **not** recommend switching back to `isMinifyEnabled` or
`isShrinkResources`.

**Kotlin DSL --- AGP 9.3 and higher (`build.gradle.kts`)**:

```kotlin
buildTypes {
   release {
       optimization {
           enable = true
       }
       proguardFiles("proguard-rules.pro")
   }
}
```

**Kotlin DSL --- Legacy or Pre-AGP 9.3 (`build.gradle.kts`)**:

```kotlin
buildTypes {
   release {
       isMinifyEnabled = true
       isShrinkResources = true
       proguardFiles(
           getDefaultProguardFile("proguard-android-optimize.txt"),
           "proguard-rules.pro"
       )
   }
}
```

**Groovy DSL (`build.gradle`)**:

```groovy
buildTypes {
   release {
       minifyEnabled = true
       shrinkResources = true
       proguardFiles getDefaultProguardFile('proguard-android-optimize.txt'), 'proguard-rules.pro'
   }
}
```

## 2. `gradle.properties` flags

**Full mode**: R8 full mode enables all optimizations.

- **AGP 8.0 and higher** : Enabled by default. Verify that `android.enableR8.fullMode=false` is **not** present in `gradle.properties`.
- **Pre-AGP 8.0** : Verify that `android.enableR8.fullMode=true` is set in `gradle.properties`.

**Optimized resource shrinking** : If AGP is 8.12 or 8.13, verify that
`android.r8.optimizedResourceShrinking=true` is set in `gradle.properties`.
From AGP 9.0 it's on by default.

```properties
android.r8.optimizedResourceShrinking=true
```

<a id="ref-references-full-build-config-analyzer-md"></a>
### Reference: `references/FULL_BUILD_CONFIG_ANALYZER.md`

Short progress updates are fine while Gradle runs; the final message is the
report only. Run every command from the project root; `<skill_dir>` is this
skill's directory.

## 1. Setup

For AGP versions earlier than 9.3.0 (AGP \< 9.3.0), update the local copy of R8
to the latest version to enable Configuration Analyzer report generation. If
`tmp/r8analysis/settings.gradle.kts.orig` (or `settings.gradle.orig`) is left
over from an earlier run, restore it first (Step 8). If `settings.gradle` or
`settings.gradle.kts` already adds `com.android.tools:r8` 9.4.34 or later to the
classpath, skip the rest of this step.

This temporary change is the only file edit the skill makes. When running
interactively, ask for user confirmation before modifying `settings.gradle` or
`settings.gradle.kts` (skip confirmation when running non-interactively). If
the user declines, or asks you not to edit build or source files, don't edit
the file and skip Steps 2 to 8: report rule-level and build file findings
without scores, and say in one line that measuring them needs this temporary R8
change. Never print `N/A%` as a score.

Back up the file before you edit it (use `settings.gradle` for Groovy):

```bash
mkdir -p tmp/r8analysis
cp settings.gradle.kts tmp/r8analysis/settings.gradle.kts.orig
```

Add R8 tools to a classpath dependency inside the project's `settings.gradle`
or `settings.gradle.kts` file.

```kotlin
pluginManagement {
    buildscript {
        repositories {
            google()
            mavenCentral()
        }
        dependencies {
            // Update to a more recent R8 version.
            classpath("com.android.tools:r8:9.4.34")
        }
    }
}
```

## 2. Generate proto

The report and files must be generated at `{project_root}/tmp/r8analysis`. If
the folder isn't present, create it. For example:

```bash
mkdir -p "$PWD/tmp/r8analysis"
```

## 3. Remove existing files

To make sure that this invocation doesn't source data from previous runs, remove
the intermediate files `keepruleradius.json` and `analysis_result.txt` and the
proto files in the `{project_root}/tmp/r8analysis` folder. Run the following
Bash commands:

```bash
rm -f tmp/r8analysis/keepruleradius.json tmp/r8analysis/analysis_result.txt
find tmp/r8analysis -name '*.pb' -delete
```

## 4. Generate the Configuration Analyzer report

Run R8 for the module and variant found in Step 2 of the skill with the system
property `-Dcom.android.tools.r8.dumpkeepradiustodirectory=$PWD/tmp/r8analysis`
to generate the Configuration Analyzer report. The property isn't a Gradle task
input, so `--rerun` and `--no-build-cache` are needed to make R8 run even when
the release build is up to date or cached (for example,
`:app:minifyReleaseWithR8` for module `app` and variant `release`):

```bash
./gradlew :<module>:minify<Variant>WithR8 --rerun --no-build-cache \
  -Dcom.android.tools.r8.dumpkeepradiustodirectory=$PWD/tmp/r8analysis
```

## 5. Convert to JSON

To convert the generated protobuf files in `{project_root}/tmp/r8analysis` into
JSON, run the following script. The JSON must be generated in
`{project_root}/tmp/r8analysis`. The script imports `keep_radius_pb2.py`, which
sits next to it in `<skill_dir>/scripts/`.

```bash
python3 <skill_dir>/scripts/convert_pb_to_json.py \
  tmp/r8analysis \
  tmp/r8analysis/keepruleradius.json
```

## 6. Analyze

Run the following analysis script on the generated JSON to get the impact of the
keep rules and sort it.

```bash
python3 <skill_dir>/scripts/analyze.py tmp/r8analysis/keepruleradius.json
```

Outputs `analysis_result.txt` containing scores and rule impacts.

## 7. Report high-impact rules

The `analyze.py` script from Step 6 already calculates the highest impact rules,
subsumed rules, and identical rules, records where each rule comes from, and
writes them to `tmp/r8analysis/analysis_result.txt`. You must use that data
directly.

## 8. Revert the settings change

If you changed `settings.gradle` or `settings.gradle.kts` in Step 1, restore it
after Step 6, or as soon as any step fails (use `settings.gradle` for Groovy):

```bash
mv tmp/r8analysis/settings.gradle.kts.orig settings.gradle.kts
```

<a id="ref-references-inspect-rules-md"></a>
### Reference: `references/INSPECT-RULES.md`

This document outlines common "bad" or redundant keep rules for standard Android
development and popular libraries. Current Android toolchains and libraries
include their own consumer keep rules embedded in their AAR or JAR files, making
many manual configurations unnecessary or even harmful to code optimization.

## Case: Global keep rules

**Common mistakes**:

    -dontshrink
    -dontobfuscate
    -dontoptimize
    -keep class !com.example.** { *; }

**The fix** : Global disable flags (`-dontshrink`, `-dontobfuscate`,
`-dontoptimize`) and negated keep rules using the `!` inversion operator (for
example, `-keep class !com.example.ui.** { *; }`, which matches every class in
the app and libraries *except* the specified package) disable R8 optimizations
across the entire codebase. They must be removed from the codebase (or replaced
with narrow keep rules for specific classes).

## Case: Android components

Keep rules for Android components like Activity, Fragment, ViewModel, Views,
Services, or Broadcast receivers are usually redundant. AAPT2 only generates
keep rules for components declared in the `AndroidManifest.xml` and classes
referenced from XML resources (layouts, menus, navigation graphs). ViewModels,
and Fragments or Views created only in code, aren't covered by AAPT2, but they
usually don't need manual rules either: the AndroidX libraries ship the rules
they need for reflection.

**Common mistakes**:

    -keep public class * extends android.app.Activity
    -keep public class * extends android.app.Service
    -keep public class * extends android.view.View
    -keepclassmembers class * extends android.app.Fragment { public void *(android.view.View); }

**The fix**: Delete these manual rules. AAPT2 covers manifest components and
classes referenced from XML; other classes need a rule only if something
reflects on them.

## Case: Official Android and Kotlin libraries

Keep rules targeting official library packages like AndroidX, Kotlin, and
Kotlinx are redundant as they are bundled within the libraries themselves.
Manual rules are often broader than what is strictly needed.

**Common mistakes**:

    -keep class androidx.** { *; }
    -keep class kotlinx.** { *; }
    -keep class kotlin.** { *; }

**The fix**: Delete these manual rules. Rely on the consumer keep rules packaged
within these dependencies.

## Case: Gson

### Overly broad data model rules

The most common mistake is keeping entire packages of data models (POJOs or
DTOs). Package-wide model rules are usually unnecessary on Gson 2.11 and higher
when the serialized fields use `@SerializedName`, because Gson's bundled keep
rules (from 2.11) keep those fields. On Gson versions lower than 2.11, upgrade
first, then remove them. If a class has no no-args constructor, keep a narrow
rule for it.

    -keep class com.example.app.models.** { *; }
    -keep class com.example.app.package.models.* { *; }

### Redundant interface and adapter rules

These rules added for `TypeAdapter` are unnecessary, are already covered by the
library, and prevent R8 from effectively shrinking and optimizing custom
adapters. R8 determines if the adapter implementations are used. Keeping them
globally prevents the removal of unused adapter implementations.

    -keep class * extends com.google.gson.TypeAdapter
    -keep class * implements com.google.gson.TypeAdapterFactory
    -keep class * implements com.google.gson.JsonSerializer
    -keep class * implements com.google.gson.JsonDeserializer

### Unnecessary TypeToken rules

There is no need to handle generic type erasure; Gson's own rules handle the
necessary `TypeToken` preservation.

    -keep class com.google.gson.reflect.TypeToken { *; }
    -keep class * extends com.google.gson.reflect.TypeToken
    -keep,allowobfuscation,allowshrinking class com.google.gson.reflect.TypeToken

### Internal and example packages

Keeping internal library logic prevents the compiler from stripping away dead
code within the library.

    -keep class com.google.gson.internal.** { *; }
    -keep class com.google.gson.internal.reflect.** { *; }
    -keep class com.google.gson.internal.UnsafeAllocator { *; }
    -keep class com.google.gson.stream.** { *; }

- **Keeps unused code**: Prevents R8 from removing models that are never actually used in the code.
- **Prevents method stripping** : Keeps all getters, setters, `toString`, `equals`, and `hashCode` methods, even if they are never called.
- **Blocks obfuscation** : Prevents the class names from being obfuscated, which is unnecessary for Gson if you use `@SerializedName`.

**The fix**:

1. Use `@SerializedName` on fields in your data classes that are used for serialization and deserialization.
2. Gson (**2.11.0 and higher** ) bundles its own rules ([View Gson's embedded
   ProGuard rules](https://github.com/google/gson/blob/main/gson/src/main/resources/META-INF/proguard/gson.pro)). The bundled keep rules retain the `@SerializedName` annotated fields. If you are on a version lower than 2.11, upgrade to Gson 2.11 first, because it has the necessary keep rules, and then delete the keep rules that target the classes used for Gson serialization and deserialization. If a class has no no-args constructor, keep a narrow rule for it.

## Case: Retrofit

Retrofit has shipped with its own consumer keep rules from 2.10.0 and higher
(2.9.0 already covers the `@GET`/`@POST` interface rule), so any keep rules for
the library or classes depending on Retrofit are detrimental to the
optimization process.

### Blanket library preservation

This is the most harmful Retrofit rule as it disables any shrinking for the
entire library.

    -keep class retrofit2.** { *; }
    -keep class retrofit2.api.** { *; }
    -keep class com.package.example.retrofit.api.** { *; }

### Manual annotation keeps

Retrofit's consumer rules automatically keep the interfaces annotated with
`@GET`, `@POST`, `@DELETE`, `@PUT`, `@HEAD`, `@OPTIONS`, and `@PATCH`, making
these manual rules obsolete.

    -keepclasseswithmembers class * { @retrofit2.http.* <methods>; }

### Redundant network response and adapter rules

Network responses and third-party adapter wrappers (like RxJava) are often
overly preserved by developers out of caution.

    -keep,allowobfuscation,allowshrinking class retrofit2.Response
    -keep,allowobfuscation,allowshrinking class kotlin.coroutines.Continuation
    -keep class retrofit2.adapter.rxjava2.Result { *; }

**The fix** : Verify you are using Retrofit 2.10.0 and higher. Retrofit from
2.9.0 bundles rules that detect its own HTTP annotations (`@GET`, `@POST`)
([View Retrofit's embedded ProGuard rules](https://github.com/square/retrofit/blob/master/retrofit/src/main/resources/META-INF/proguard/retrofit2.pro)), and from 2.10.0 it also keeps
`retrofit2.Response` and `kotlin.coroutines.Continuation`. It automatically
keeps the method signatures it needs to work.

## Case: Kotlin coroutines

Kotlin Coroutines comes heavily optimized out of the box with embedded R8 rules
(`kotlinx-coroutines-core` and `kotlinx-coroutines-android` include their own
rules).

### Blanket coroutine library rules

Keeping everything under `kotlinx.coroutines` is extremely detrimental to app
size, as coroutines contain a vast amount of internal APIs that aren't used.

    -keepclassmembers class kotlinx.coroutines.** { *; }

### Redundant internal continuations

These low-level coroutine elements are preserved safely by the library's own
consumer rules. Manually adding these prevents R8 from performing internal
optimizations (such as removing unused continuations or inlining).

    -keepclassmembers class kotlin.coroutines.SafeContinuation { *; }

### Dispatcher and exception handler rules

Sometimes developers notice crashes related to missing classes on older Android
versions and add these rules, but if you are using an up-to-date version of
Kotlin Coroutines, these are handled automatically or are not an issue.
`kotlinx-coroutines-core` keeps `MainDispatcherFactory` and
`CoroutineExceptionHandler`, and `kotlinx-coroutines-android` keeps
`AndroidExceptionPreHandler` and `AndroidDispatcherFactory`.

    -keepnames class kotlinx.coroutines.internal.MainDispatcherFactory {}
    -keepnames class kotlinx.coroutines.CoroutineExceptionHandler {}
    -keepnames class kotlinx.coroutines.android.AndroidExceptionPreHandler {}
    -keepnames class kotlinx.coroutines.android.AndroidDispatcherFactory {}

**The fix** : Remove any broad `kotlinx` keep rules. Kotlin Coroutines (**1.7.0
and higher** ) bundles the necessary keep rules ([View Coroutines' embedded
ProGuard rules](https://github.com/Kotlin/kotlinx.coroutines/blob/master/kotlinx-coroutines-core/jvm/resources/META-INF/proguard/coroutines.pro)).

## Case: Parcelable and enums

**Common mistakes** : Legacy projects often contain manual `Parcelable` or `enum`
keep rules:

    -keep class * implements android.os.Parcelable { public static final android.os.Parcelable$Creator *; }
    -keepclassmembers enum * { *; }

**The fix**:

1. The default ProGuard file `proguard-android-optimize.txt` already includes the necessary keep rules for all `Parcelable` `CREATOR` fields and `enum` methods (`values` and `valueOf`).
2. **Delete all manual Parcelable and enum rules**: Delete these manual keep rules without proposing any replacement rules.
3. *(Optional for Parcelable)* : Use the `kotlin-parcelize` plugin and `@Parcelize` annotation to avoid manual `writeToParcel` boilerplate.
4. **Ideal rule** : **None.** Delete all manual `Parcelable` and `enum` keeps.

## Case: Room database

**Common mistakes** : Keeping DAO interfaces or the generated `_Impl` classes
manually.

    -keep class * extends androidx.room.RoomDatabase
    -keep class *_*Impl { *; }

**The fix**: Room generates its own ProGuard rules for the code it creates.
Manual rules are redundant and prevent R8 from optimizing the database access
layers.

- **Ideal rule** : **None.** Delete all manual Room or DAO keeps.

## Summary

If you have updated your libraries to the versions mentioned, your
`proguard-rules.pro` must not contain any keep rules for the libraries
mentioned here.

<a id="ref-references-report-format-md"></a>
### Reference: `references/REPORT_FORMAT.md`

## 1. Configuration

*(Optional section for the report, omit if no relevant findings are present.)*

- **AGP version**: \[Current\] -\> Upgrade to 9.3.
- **Full mode** : Not enabled. Remove `android.enableR8.fullMode=false` from `gradle.properties`.
- **Optimized resource shrinking** : If AGP is 8.12 or 8.13, add `android.r8.optimizedResourceShrinking=true` to `gradle.properties`. From AGP 9.0 it's on by default.
- **Default ProGuard file** : Use `getDefaultProguardFile("proguard-android-optimize.txt")` instead of `proguard-android.txt`.

## 2. Global disable rules

*(Optional section for the report, omit if no relevant findings are present.)*

- \[Rule\]: Disables R8 globally. **Action** : Remove. If the rule has `in_app_files: false` in `globals` in `analysis_result.txt`, use the library action from Section 4 instead.

If there is `-dontobfuscate`, `-dontoptimize`, `-dontshrink`, or a negated keep
rule using the `!` inversion operator (for example,
`-keep class !com.example.** { *; }`, which matches every class except that
package across the app and libraries) in the codebase, mention in this section
or Section 4 and recommend removing the rule or replacing it with narrow rules
for specific classes.

## 3. Optimization summary

- **Optimization score**: \[X\]% code is available for R8 optimizations (for example, inlining, merging). \[100-X\]% of codebase can't be optimized by R8.
- **Shrinking score**: \[X\]% of code will be optimized by R8 by removing unused classes, fields, and methods. \[100-X\]% of codebase contains redundant classes, fields, and methods that can't be removed by R8.
- **Obfuscation score**: \[X\]% of the codebase is available for R8 to obfuscate.

Increasing these scores increases the codebase available to R8 for
optimizations.

If the scores couldn't be measured (for example, the user declined the
temporary `settings.gradle(.kts)` change), replace this section with one line
that says so and why. Never print `N/A%` as a score.

## 4. Keep rules evaluation

### \[Rule text\]

- **Source** : \[`file:line` for a rule in the app's own files; otherwise the `from` value in `analysis_result.txt` (library or AGP defaults)\]
- **Keeps**: \[X\] items or \[X\] % of the codebase from optimization. Classes: \[X\], Fields: \[X\], Methods: \[X\] are prevented from optimization due to this keep rule.
- **Kept items summary**: \[Provide a brief summary or description of the items being kept, for example, "Models and DTOs in the network layer" instead of just listing raw class names\]
- **Guidance** : *(Include if the rule matches a pattern in
  `references/INSPECT-RULES.md`)* \[Explanation and remediation from `references/INSPECT-RULES.md`\]
- **Action** : For a rule in the app's own files (`in_app_files: true` in `analysis_result.txt`): **Remove** (Library or default config bundles rules, or negated `!` rule) OR **Refine** (Too broad, replace with narrow rules for specific classes: \[Surgical Rule\]). For any other rule (`in_app_files:
  false`; `from` names the library, AGP defaults, or build-generated rules): **From \[library\] / AGP defaults.** Not editable in this project; to reduce this rule's impact, report it to the library owner with these numbers.

## 5. Subsumed keep rules

*(Optional section for the report, omit if no relevant findings are present.)*

### \[Redundant rules\]

- **Subsumed by**: \[Broader Rule\]
- **Action** : **Remove** if Section 4 keeps \[Broader Rule\] as is. If Section 4 recommends removing or refining \[Broader Rule\], write instead: **Covered
  only while \[Broader Rule\] stays**.

List only subsumed rules in the app's own files (`in_app_files: true`); leave
out library and AGP default rules. Suggest removing a subsumed rule only if the
rule that subsumes it stays as is.

Rules in `identical_rules` keep exactly the same items as the rules in their
`identical_to`. Label them **Identical to** \[rule\], not **Subsumed by**. If
one of the identical rules comes from a library or AGP defaults, it stays, so
recommend removing the app's copy; if all of them are in the app's own files,
keep one and remove the others.

<a id="ref-references-android-topic-performance-app-optimization-enable-app-optimization-md"></a>
### Reference: `references/android/topic/performance/app-optimization/enable-app-optimization.md`

## Android skills

[View on GitHub](https://github.com/android/skills/tree/main/performance/r8-analyzer)

### R8 Analyzer

Use the R8 Analyzer [Android skill](https://developer.android.com/tools/agents/android-skills) to analyze build files and identify redundant, broad, or subsumed [keep rules](https://developer.android.com/topic/performance/app-optimization/keep-rules-overview). To install the skill from the [Android CLI](https://developer.android.com/tools/agents/android-cli), run:

    android skills add r8-analyzer

<br />

For the best user experience, you should optimize your app to make it as small
and fast as possible. Our app optimizer, called R8, streamlines your app by
removing unused code and resources, rewriting code to optimize runtime
performance, and more. To your users, this means:

- Faster startup time
- Reduced memory usage
- Improved rendering and runtime performance
- Fewer [ANRs](https://developer.android.com/topic/performance/anrs/keep-your-app-responsive)

> [!IMPORTANT]
> **Important:** You should always enable optimization for your app's release build; however, you probably don't want to enable it for tests or libraries. For more information about using R8 with tests, see [Test the optimization](https://developer.android.com/topic/performance/app-optimization/test-the-optimization) and [Fix
> optimization problems](https://developer.android.com/topic/performance/app-optimization/troubleshoot-the-optimization). For more information about enabling R8 from libraries, see [Optimization for library authors](https://developer.android.com/topic/performance/app-optimization/library-optimization).

## R8 optimization overview

R8 uses a multi-phase process to optimize your app for size and speed. Key
operations include the following:

- **Code shrinking (also known as tree shaking)** : R8 identifies and removes
  unreachable code from your application and its library dependencies. By
  analyzing the entry points of your app (such as `Activities` or `Services`
  defined in the manifest), R8 builds a graph of referenced code and removes
  anything that remains unreferenced.

- **Logical optimizations**: R8 rewrites your code to improve execution
  efficiency and reduce overhead. Key techniques include:

  - **Method inlining**: R8 replaces a method call site with the actual body
    of the called method. This eliminates the overhead of a function call
    and lets R8 conduct further optimizations.

  - **Class merging**: R8 combines sets of classes and interfaces into a
    single class. This reduces the number of classes in the app, lowering
    memory pressure and improving startup speed.

- **Obfuscation (also known as minification)** : To reduce the size of the DEX
  file, R8 shortens the names of classes, fields, and methods (for example,
  `com.example.MyActivity` could become `a.b.a`).

Since 8.12.0 version of Android Gradle Plugin (AGP), R8 also optimizes resources
as part of its optimization phases. For more information, see [Optimized
resource shrinking](https://developer.android.com/topic/performance/app-optimization/enable-app-optimization#optimize-resource-shrinking).

## Enable optimization

To enable app optimization for your app use the appropriate DSL based on your
project's AGP version. We recommend enabling app optimization only in the final
version of your app that you test before publishing---usually your release
build---because the optimizations increase the build time of your project and can
make debugging harder due to the way it modifies code.

### For AGP versions 9.3 and higher

To enable app optimization for AGP 9.3 and higher:

- Set `enable = true` in the `optimization` block in your release build's app-level build script.
- Add your [keep rules](https://developer.android.com/topic/performance/app-optimization/add-keep-rules) to a file with the suffix `.keep` in the `src/<variant>/keepRules` source set. For example, `src/main/keepRules/custom-rules.keep`.

> [!NOTE]
> **Note:** The updated DSL enables both code and resource optimization. It also includes a set of default keep rules for the Android platform, equivalent to "proguard-android-optimize.txt". To omit the default rules, see [Omit default
> rules](https://developer.android.com/topic/performance/app-optimization/keep-rules-overview#omit-default).

### Kotlin

```kotlin
android {
    buildTypes {
        release {
            optimization {
                enable = true // Enables code and resource optimizations.
            }
        }
    }
}
```

### Groovy

```groovy
android {
    buildTypes {
        release {
            optimization {
                enable = true // Enables code and resource optimizations.
            }
        }
    }
}
```

### Legacy DSL for AGP versions lower than 9.3

To enable app optimization, set `isMinifyEnabled = true` (for code optimization)
and `isShrinkResources = true` (for resource optimization) in your [release
build's](https://developer.android.com/studio/publish/preparing#turn-off-debugging) app-level build script. We recommend that you always enable both
settings.

### Legacy DSL (Kotlin)

```kotlin
android {
    buildTypes {
        release {

            // Enables code optimizations.
            isMinifyEnabled = true

            // Enables resource shrinking.
            isShrinkResources = true

            proguardFiles(
                // Default file with automatically generated optimization rules.
                getDefaultProguardFile("proguard-android-optimize.txt"),

                ...
            )
            ...
        }
    }
    ...
}
```

### Legacy DSL (Groovy)

```groovy
android {
    buildTypes {
        release {

            // Enables code optimizations.
            minifyEnabled = true

            // Enables resource shrinking.
            shrinkResources = true

            // Default file with automatically generated optimization rules.
            proguardFiles getDefaultProguardFile('proguard-android-optimize.txt')

            ...
        }
    }
}
```

## Improve R8 optimization

The performance benefits of R8 are directly correlated to how much of your
codebase R8 is able to optimize. To get the maximum benefits out of R8, follow
best practices:

- Enable R8 in [full mode](https://developer.android.com/topic/performance/app-optimization/full-mode)
- Enable [obfuscation, optimization, and shrinking](https://developer.android.com/topic/performance/app-optimization/adopt-optimizations-incrementally)
- Enable resource shrinking and [optimized resource shrinking](https://developer.android.com/topic/performance/app-optimization/enable-app-optimization#optimize-resource-shrinking)
- [Refine keep rules](https://developer.android.com/topic/performance/app-optimization/keep-rules-best-practices) to allow maximum optimization of classes, fields and methods.

To help you refine keep rules, use the [R8 Configuration Analyzer](https://developer.android.com/topic/performance/app-optimization/r8-configuration-analyzer).

The R8 Configuration Analyzer lets you do the following:

- Track and improve the overall R8 configuration quality by monitoring the metrics provided by the R8 Configuration Analyzer report.
- Find the broadest keep rules - those which prevent the most optimization
- and understand what optimization they prevent to refine them.

The R8 Configuration Analyzer is available in AGP version 9.3.0-alpha05 or from
R8 version 9.3.7-dev. For more information, see [Analyze R8 configuration](https://developer.android.com/topic/performance/app-optimization/r8-configuration-analyzer).

## Optimize resource shrinking for even smaller apps

The 8.12.0 version of AGP introduces optimized resource shrinking, which aims to
integrate resource and code optimization to create even smaller and faster apps.
Before optimized resource shrinking, Android Asset Packaging Tool (AAPT2)
generated keep rules that effectively treating resource shrinking separately
from code, often retaining inaccessible code or resources that referenced each
other.

With optimized resource shrinking, resources are considered like a part of
program code, forming the reference graph. When a collection of code or
resources is not referenced, it is not protected by a keep rule, and can be
removed.

### Enable optimized resource shrinking

To enable the new optimized resource shrinking pipeline for AGP 8.12 or 8.13,
add the following to your project's `gradle.properties` file:

```bash
android.r8.optimizedResourceShrinking=true
```

If you are using AGP 9.0.0 or a newer version, you don't need to set
`android.r8.optimizedResourceShrinking=true`. Optimized resource shrinking is
automatically applied when `isShrinkResources = true` is enabled in your build
configuration.

## Verify and configure R8 optimization settings

To enable R8 to use its [full optimization capabilities](https://developer.android.com/topic/performance/app-optimization/full-mode), remove the
following line from your project's `gradle.properties` file, if it exists:

```bash
android.enableR8.fullMode=false
```

Note that enabling app optimization makes stack traces difficult to understand,
especially if R8 renames class or method names. To get stack traces that
correctly correspond to your source code, see [Recover the original stack
trace](https://developer.android.com/topic/performance/app-optimization/troubleshoot-the-optimization#unclear-or).

If R8 is enabled, you should also [create Startup Profiles](https://developer.android.com/topic/performance/startupprofiles/dex-layout-optimizations) for even better
startup performance.

If you enable app optimization and it causes errors, here are some strategies to
fix them:

- [Add keep rules](https://developer.android.com/topic/performance/app-optimization/add-keep-rules) to keep some code untouched.
- [Adopt optimizations incrementally](https://developer.android.com/topic/performance/app-optimization/adopt-optimizations-incrementally).
- Update your code to [use libraries that are better suited for
  optimization](https://developer.android.com/topic/performance/app-optimization/choose-libraries-wisely).

> [!CAUTION]
> **Caution:** Tools that replace or modify R8's output can negatively impact runtime performance. R8 is careful about including and testing many optimizations at the code level, in [DEX layout](https://developer.android.com/topic/performance/startupprofiles/dex-layout-optimizations), and in correctly producing Baseline Profiles - other tools producing or modifying DEX files can break these optimizations, or otherwise regress performance.

If you are interested in optimizing your build speed, see [Configure how R8
runs](https://developer.android.com/build/r8-execution-profiles) for information on how to configure R8 based on your environment.

## AGP and R8 version behavior changes

The following table outlines the key features introduced in various versions of
the Android Gradle Plugin (AGP) and the R8 compiler.

| AGP version | Features introduced |
|---|---|
| 9.3 | **Simplified DSL:** New \`optimization {}\` block enables requires less configuration- optimized resource shrinking is always enabled, default Android keep rules are opt-out. <br /> **\`keepRules\` source set:** If you use the new DSL, you must place your keep rules in the `src/<variant>/keepRules` source set, in files with the suffix `.keep`. The source sets are also compatible with the legacy DSL. <br /> **KMP (Kotlin MultiPlatform) consumer rules:** KMP no longer requires setting `publish = true`, and supports the `src/<variant>/keepRules` source set with the `.keep` extension. <br /> Note that the legacy DSL is still supported. |
| 9.1 | **Classes repackaged by default:** R8 repackages classes (moving them to the unnamed package, at the top level) to compact DEX further, eliminating the need to specify `-repackageclasses` option. For information about how this works and how to opt out, see [global options](https://developer.android.com/topic/performance/app-optimization/global-options#global-options). |
| 9.0 | **Optimized resource shrinking:** Enabled by default (controlled using `android.r8.optimizedResourceShrinking`). [Optimized resource shrinking](https://developer.android.com/topic/performance/app-optimization/enable-app-optimization#optimize-resource-shrinking) helps integrate resource shrinking with the code optimization pipeline, leading to smaller, faster apps. By optimizing both code and resource references simultaneously, it identifies and removes resources referenced exclusively from unused code. This is a significant improvement over the previous separate optimization processes. This is especially useful for apps that share substantial resources and code across different form factor verticals, with measured improvements of over 50% in app size. The resulting size reduction leads to smaller downloads, faster installations, and a better user experience with faster startup, improved rendering, and fewer ANRs. **Library rule filtering:** Support for global options (for example, `-dontobfuscate`) in library consumer rules has been dropped, and apps will filter them out. For more information, see [Add global options](https://developer.android.com/topic/performance/app-optimization/global-options). **Kotlin null checks:** Optimized by default (controlled using `-processkotlinnullchecks`). This version also introduced significant improvements in build speed. For more information, see [Global options for additional optimization](https://developer.android.com/topic/performance/app-optimization/global-options#global-options). **Optimize specific packages:** You can use `packageScope` to optimize specific packages. This is in experimental support. For more information, see [Optimize specified packages with `packageScope`](https://developer.android.com/topic/performance/app-optimization/optimize-specified-packages). **Optimized by default:** Support for `getDefaultProguardFile("proguard-android.txt")` has been dropped, because it includes `-dontoptimize`, which should be avoided. Instead, use `"proguard-android-optimize.txt"`. If you need to globally disable optimization in your app, [add the flag manually to a proguard file](https://developer.android.com/topic/performance/app-optimization/global-options#global-options-2). |
| 8.12 | **Optimized resource shrinking:** Initial support added (controlled using `android.r8.optimizedResourceShrinking`). [Optimized resource shrinking](https://developer.android.com/topic/performance/app-optimization/enable-app-optimization#optimize-resource-shrinking) helps integrate resource shrinking with the code optimization pipeline. You must manually enable it in this version of AGP. **Logcat retracing:** Support for automatic retracing in the Android Studio [Logcat window](https://developer.android.com/studio/debug/logcat). |
| 8.6 | **Improved retracing:** Includes filename and line number retracing by default for all `minSdk` levels (previously required `minSdk` 26+ in version 8.2). Updating R8 helps ensure that stack traces from obfuscated builds are readily and clearly readable. This version improves how line numbers and source files are mapped, making it easier for tools like the Android Studio Logcat to automatically retrace crashes to the original source code. |
| 8.0 | **Full mode by default:** [R8 full mode](https://developer.android.com/topic/performance/app-optimization/full-mode) provides significantly more powerful optimization. It is enabled by default. You can opt out using `android.enableR8.fullMode=false`. |
| 7.0 | **Full mode available:** Introduced as an opt-in feature using `android.enableR8.fullMode=true`. Full mode applies more powerful optimizations by making stricter assumptions about how your code uses reflection and other dynamic features. While it reduces app size and improves performance, it might require additional keep rules to prevent necessary code from being stripped. |

## Use R8 with other build systems

While AGP is the recommended and officially supported build system for Android
apps, you might use an alternative build system like [Bazel](https://bazel.build/). If
you're using Bazel, you can integrate R8 into your build pipeline to shrink,
obfuscate, and optimize your app.

For information about optimizing an Android app using Bazel, see Bazel's
[`rules_android` documentation](https://github.com/bazelbuild/rules_android/tree/main/docs/r8-optimization.md). Note that Bazel isn't
[officially supported](https://developer.android.com/build#other-build-systems) for Android app development.
