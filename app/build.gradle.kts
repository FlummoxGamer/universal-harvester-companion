plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.devtools.ksp")
}

android {
    namespace = "app.harvester.companion"
    compileSdk = 36

    defaultConfig {
    applicationId = "app.harvester.companion"
    minSdk = 26
    targetSdk = 36
    // RELEASE CHECKLIST & BUILD GUARDRAILS (MANDATORY ON EVERY BATCH):
    // 1. Version Bump & Commit Title:
    //    - Increment versionCode (+1) and bump versionName on every single batch.
    //    - Keep commit titles short and version-prefixed directly stating batch changes
    //      (e.g., "v2.4.169 Fix toolbar sync and userscripts").
    // 2. Dual User-Facing Release Notes (/RELEASE_NOTES.md + /STABLE_RELEASE_NOTES.md):
    //    - Rewrite /RELEASE_NOTES.md for the new dev batch on every batch.
    //    - Update /STABLE_RELEASE_NOTES.md cumulatively in place: merge, refine, or remove
    //      overlapping topics so only current final user-facing behavior remains.
    //    - After a PR from dev merges to main, reset /STABLE_RELEASE_NOTES.md on the next
    //      batch and update its `since_stable_code` marker to the released stable versionCode.
    //    - Write in simple, casual everyday English so any non-technical user immediately
    //      understands what changed (short, clear sentences — zero dev jargon like CSSOM,
    //      APZ, FOUC, WCAG, SHA-256, PackageInstaller, WeakSet, Shadow DOM, WebRender, etc.).
    //    - Include ONLY direct user-facing changes (features, UX, fixes, privacy, speed).
    //    - NEVER include internal engineering details (file splits, refactors, CI tweaks)
    //      and NEVER mention third-party browser or product brand names in notes, UI, or comments.
    // 3. Build Environment Guardrail (DO NOT VIOLATE):
    //    - NEVER run APK packaging (:app:assemble* / :app:bundle*) locally inside the editor sandbox;
    //      leave APK packaging exclusively to GitHub Actions (.github/workflows/build.yml).
    //    - Out-of-tree Kotlin compile checks (:app:compileDevDebugKotlin) may run ONLY when caches
    //      and build outputs are redirected strictly to /tmp/uh-* with zero files written to the repo.
    //    - NEVER create or leave behind local build artifacts (debug.keystore, debug.keystore.base64,
    //      .gradle/, .kotlin/, build/, .env, package.json, or local keystore fallbacks in Gradle scripts).
    // 4. Compact Modular Architecture & File-Budget Guardrail (MANDATORY — see SKILLS.md):
    //    - NEVER create god files (> 550 lines) AND NEVER spam tiny single-class files per feature.
    //    - Default budget per new feature: 1–3 cohesive Kotlin files (Screen, State/Controller,
    //      optional Components), targeting 200–500 lines each with `// --- Section: ... ---` headers
    //      for token-efficient navigation.
    //    - Add ALL new UI, notification, and PiP icons to theme/UhIcons.kt (`UhIconId` +
    //      `uhIconPainter(...)` / `UhSystemIconHelper`) instead of XML drawables; keep XML files
    //      strictly limited to Android OS requirements (Manifest, Launcher, Splash, FileProvider, Themes).
    // 5. Mandatory Automatic Skills & Pre-Finish QA Gate (DO NOT SKIP — see SKILLS.md):
    //    - ALWAYS read /SKILLS.md first and open the matching domain SKILL.md files before editing.
    //    - ALWAYS reserve a final "Run QA, review, and release skill gate" step so compaction never skips it.
    //    - AUTOMATICALLY run bug-hunting-audit, android-testing-qa, kotlin-control-flow,
    //      android-review-checklist, release-regression-guard, and verification-before-completion
    //      plus fresh JS/XML + out-of-tree /tmp/uh-* Kotlin compile verification on EVERY batch
    //      without waiting for the user to ask.
    versionCode = 267
    versionName = "2.4.197"

    buildConfigField("String", "AMO_BASE_URL", "\"https://addons.mozilla.org\"")
    buildConfigField("String", "AMO_COLLECTION_NAME", "\"Extensions-for-Android\"")
    buildConfigField("String", "AMO_COLLECTION_USER", "\"mozilla\"")
    buildConfigField("String", "AMO_SERVER_URL", "\"https://services.addons.mozilla.org\"")
}

    val isGitHubCi = providers.environmentVariable("GITHUB_ACTIONS").orNull == "true"

    flavorDimensions += "version"
    productFlavors {
        create("stable") {
            dimension = "version"
            applicationIdSuffix = ""
            versionNameSuffix = ""
            resValue("string", "app_name", "UH")
            buildConfigField("boolean", "ENABLE_DEV_DIAGNOSTICS", "false")
        }
        create("dev") {
            dimension = "version"
            applicationIdSuffix = ".dev"
            versionNameSuffix = "-dev"
            resValue("string", "app_name", "UH Dev")
            resValue("bool", "leak_canary_watcher_auto_install", "false")
            resValue("bool", "leak_canary_allow_in_non_debuggable_build", "true")
            resValue("bool", "leak_canary_add_launcher_icon", "false")
            buildConfigField("boolean", "ENABLE_DEV_DIAGNOSTICS", "true")
        }
    }

    buildFeatures {
        viewBinding = false
        buildConfig = true
        compose = true
        resValues = true
    }

    androidResources {
        noCompress += "ja"
        localeFilters += listOf("en")
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    if (isGitHubCi) {
        splits {
            abi {
                isEnable = true
                reset()
                include("arm64-v8a", "armeabi-v7a")
                isUniversalApk = false
            }
        }
    }

    packaging {
        jniLibs {
            pickFirsts += "**/libxul.so"
            useLegacyPackaging = false
        }
        resources {
            excludes += setOf(
                "META-INF/*.kotlin_module",
                "META-INF/DEPENDENCIES",
                "META-INF/LICENSE*",
                "META-INF/NOTICE*",
                "META-INF/*.version"
            )
        }
    }

    signingConfigs {
        create("releaseSigning") {
            val ksPath = providers.environmentVariable("UH_KEYSTORE_PATH").orNull ?: "../uh-signing.jks"
            val ks = file(ksPath)
            val pass = providers.environmentVariable("NEW_KEYSTORE_PASSWORD").orNull
            val alias = providers.environmentVariable("NEW_KEY_ALIAS").orNull
            if (ks.exists() && ks.length() > 0 && !pass.isNullOrBlank() && !alias.isNullOrBlank()) {
                storeFile = ks
                storePassword = pass
                keyAlias = alias
                keyPassword = pass
            }
        }
    }

    buildTypes {
        val releaseSigning = signingConfigs.findByName("releaseSigning")
        debug {
            if (releaseSigning?.storeFile != null) {
                signingConfig = releaseSigning
            }
        }
        release {
            if (releaseSigning?.storeFile != null) {
                signingConfig = releaseSigning
            }
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
        // Non-debuggable D8 build for fast dev CI with full release ART speed
        create("fastRelease") {
            initWith(getByName("release"))
            isDebuggable = false
            isMinifyEnabled = false
            isShrinkResources = false
            matchingFallbacks += listOf("release")
        }
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
    arg("room.generateKotlin", "true")
}

dependencies {
    "devImplementation"("com.squareup.leakcanary:leakcanary-android:2.14")
    
    implementation("com.iqiyi.xcrash:xcrash-android-lib:3.1.0")
    
    implementation("androidx.core:core-splashscreen:1.0.1")
    implementation("androidx.profileinstaller:profileinstaller:1.4.1")
    implementation("org.mozilla.components:browser-engine-gecko:154.0.1")
    implementation("org.mozilla.components:browser-state:154.0.1")
    implementation("org.mozilla.components:browser-storage-sync:154.0.1")
    implementation("org.mozilla.components:service-nimbus:154.0.1")
    implementation("org.mozilla.components:concept-sync:154.0.1")
    implementation("org.mozilla.components:concept-storage:154.0.1")
    implementation("org.mozilla.components:feature-session:154.0.1")
    implementation("org.mozilla.components:concept-engine:154.0.1")
    implementation("org.mozilla.components:feature-downloads:154.0.1")
    implementation("org.mozilla.components:feature-prompts:154.0.1")
    implementation("org.mozilla.components:feature-tabs:154.0.1")
    implementation("org.mozilla.components:support-base:154.0.1")
    implementation("org.mozilla.components:support-ktx:154.0.1")
    implementation("org.mozilla.components:lib-publicsuffixlist:154.0.1")
    implementation("org.mozilla.components:support-utils:154.0.1")
    implementation("org.mozilla.components:support-locale:154.0.1")
    implementation("org.mozilla.components:support-images:154.0.1")
    implementation("org.mozilla.components:support-webextensions:154.0.1")
    implementation("org.mozilla.components:support-remotesettings:154.0.1") {
        exclude(group = "org.mozilla.telemetry", module = "glean-native")
    }
    implementation("org.mozilla.components:concept-toolbar:154.0.1")
    implementation("org.mozilla.components:feature-search:154.0.1")
    implementation("org.mozilla.components:feature-contextmenu:154.0.1")
    implementation("org.mozilla.components:feature-app-links:154.0.1")
    implementation("org.mozilla.components:feature-sitepermissions:154.0.1")
    implementation("org.mozilla.components:feature-privatemode:154.0.1")
    implementation("org.mozilla.components:feature-addons:154.0.1")
    implementation("org.mozilla.components:feature-media:154.0.1")
    implementation("org.mozilla.components:browser-thumbnails:154.0.1")
    implementation("org.mozilla.components:browser-icons:154.0.1")
    implementation("org.mozilla.components:browser-session-storage:154.0.1")
    implementation("org.mozilla.components:compose-base:154.0.1")
    implementation("org.mozilla.components:ui-widgets:154.0.1")

    implementation("androidx.activity:activity-compose:1.9.2")
    implementation(platform("androidx.compose:compose-bom:2026.09.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    debugImplementation("androidx.compose.ui:ui-tooling")

    implementation("androidx.biometric:biometric:1.1.0")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("androidx.fragment:fragment-ktx:1.8.2")
    implementation("androidx.room:room-runtime:2.8.5")
    implementation("androidx.room:room-ktx:2.8.5")
    implementation("androidx.room:room-paging:2.8.5")
    ksp("androidx.room:room-compiler:2.8.5")
    implementation("androidx.paging:paging-runtime-ktx:3.2.1")
    implementation("androidx.fragment:fragment-compose:1.8.2")
    implementation("com.google.android.material:material:1.12.0")
    implementation("androidx.constraintlayout:constraintlayout:2.2.0")
    implementation("androidx.activity:activity-ktx:1.9.2")
    implementation("androidx.recyclerview:recyclerview:1.3.2")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
    implementation("androidx.swiperefreshlayout:swiperefreshlayout:1.1.0")
    implementation("androidx.work:work-runtime-ktx:2.9.1")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("androidx.palette:palette-ktx:1.0.0")
    implementation("com.google.mlkit:text-recognition:16.0.1")
    implementation("com.google.mlkit:language-id:17.0.6")
    implementation("io.coil-kt:coil:2.6.0")
    implementation("io.coil-kt:coil-compose:2.6.0")
    implementation("io.coil-kt:coil-gif:2.6.0")
    implementation("androidx.media:media:1.7.0")
    implementation("androidx.media3:media3-exoplayer:1.2.1")
    implementation("io.coil-kt:coil-video:2.6.0")
    implementation("dev.ffmpegkit-maintained:ffmpeg-kit-min:8.1.9")
    implementation("androidx.camera:camera-core:1.4.2")
    implementation("androidx.camera:camera-camera2:1.4.2")
    implementation("androidx.camera:camera-lifecycle:1.4.2")
    implementation("androidx.camera:camera-view:1.4.2")
    implementation("com.google.zxing:core:3.5.3")
}

// Serialize KSP variant tasks so parallel builds cannot race on shared Room schema JSON files.
val kspVariantOrder = listOf(
    "kspStableDebugKotlin",
    "kspDevDebugKotlin",
    "kspStableFastReleaseKotlin",
    "kspDevFastReleaseKotlin",
    "kspStableReleaseKotlin",
    "kspDevReleaseKotlin",
)

tasks.configureEach {
    if (name.startsWith("check") && name.endsWith("AarMetadata")) {
        enabled = false
    }
    val orderIdx = kspVariantOrder.indexOf(name)
    if (orderIdx > 0) {
        val predecessors = kspVariantOrder.subList(0, orderIdx).toSet()
        mustRunAfter(tasks.matching { it.name in predecessors })
    }
}
configurations.configureEach {
    exclude(group = "org.mozilla.telemetry", module = "glean-native")
}
