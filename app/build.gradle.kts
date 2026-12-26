import java.io.FileInputStream
import java.net.URI
import java.security.MessageDigest
import java.util.Properties
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
}

// Release signing credentials are loaded from keystore.properties (gitignored).
// When the file is absent (e.g. a fresh clone), the release build stays unsigned
// instead of failing.
val keystorePropertiesFile = rootProject.file("keystore.properties")
val keystoreProperties = Properties().apply {
    if (keystorePropertiesFile.exists()) {
        FileInputStream(keystorePropertiesFile).use { load(it) }
    }
}

android {
    namespace = "com.azizjon.notes"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.azizjon.notes"
        minSdk = 26
        targetSdk = 35
        versionCode = 29
        versionName = "2.18"
        vectorDrawables { useSupportLibrary = true }
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        // Empty: the assistant uses the real AI gateway (GatewayClient.BASE_URL).
        buildConfigField("String", "GATEWAY_URL", "\"\"")
    }

    signingConfigs {
        create("release") {
            if (keystorePropertiesFile.exists()) {
                storeFile = rootProject.file(keystoreProperties.getProperty("storeFile"))
                storePassword = keystoreProperties.getProperty("storePassword")
                keyAlias = keystoreProperties.getProperty("keyAlias")
                keyPassword = keystoreProperties.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        debug {
            // Installs beside the released app, so a phone keeps its real notes while a build is tested.
            applicationIdSuffix = ".debug"
            ndk { abiFilters += listOf("arm64-v8a", "x86_64") }
            // For an emulator only: the assistant talks to the fake gateway on the PC
            // (tools/fake-gateway): gradlew assembleDebug -Pgateway.url=http://10.0.2.2:8772
            project.findProperty("gateway.url")?.let { buildConfigField("String", "GATEWAY_URL", "\"$it\"") }
        }
        release {
            // The speech engine's native code is about 30 MB per CPU type; phones are arm64.
            ndk { abiFilters += "arm64-v8a" }
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
            if (keystorePropertiesFile.exists()) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
    }

    testOptions {
        unitTests.all { test ->
            // A longer clash run: gradlew testDebugUnitTest -Pclash.seeds=500 -Pclash.rounds=300
            // The reminder port against plan.py on a real list: -Preminders.parity=<parity.py's folder>
            // Where every link in a real repo's notes leads, and whether every word of them shows:
            // --tests *ReadView* -Plinks.census=<repo>
            // The assistant against the real AI gateway, on a throwaway copy of a repo, through bwenv:
            // bwenv .\gradlew.bat testDebugUnitTest --tests *AssistantLiveTest -Passistant.live=<repo>
            for (name in listOf("clash.seeds", "clash.rounds", "clash.from", "reminders.parity", "links.census", "assistant.live", "assistant.messages", "assistant.model", "assistant.effort")) {
                project.findProperty(name)?.let { test.systemProperty(name, it) }
            }
            if (project.findProperty("assistant.live") != null) {
                System.getenv("GATEWAY_TOKEN")?.let { test.environment("GATEWAY_TOKEN", it) }
            }
            test.testLogging { showStandardStreams = true }
            // The clash harness takes minutes, though it runs its seeds side by side; the other test
            // classes get Java programs of their own beside it.
            test.maxParallelForks = 4
            // JGit asks for its folder's canonical path at every object lookup, and since Java 12 each
            // answer comes from the disk anew: a third of the clash harness's time on Windows. This
            // has Java remember the answers. (Java 21 dropped the setting and ignores it.)
            test.systemProperty("sun.io.useCanonCaches", "true")
            // The tests' temporary folders get a folder of their own, and each run first deletes what has
            // lain there for a week: a failed clash run, the live assistant test's copy, a run that was
            // stopped halfway. Windows clears old temporary files by itself, but not read-only ones, and
            // git makes every file it stores read-only. The folder is not in build/, so that no test's
            // repo lies inside this one.
            val temp = File(System.getProperty("java.io.tmpdir"), "butler-tests")
            test.systemProperty("java.io.tmpdir", temp.path)
            test.doFirst {
                temp.mkdirs()
                val weekAgo = System.currentTimeMillis() - TimeUnit.DAYS.toMillis(7)
                temp.listFiles().orEmpty().filter { it.lastModified() < weekAgo }.forEach { old ->
                    runCatching { delete(old) }.onFailure { logger.warn("Could not delete $old: ${it.message}") }
                }
            }
        }
    }

    lint {
        abortOnError = false
        checkReleaseBuilds = false
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    sourceSets {
        // The clash harness runs both on the PC (unit tests) and on a device (instrumented tests).
        getByName("test").java.srcDir("src/sharedTest/java")
        getByName("androidTest").java.srcDir("src/sharedTest/java")
    }
    packaging {
        jniLibs {
            // sherpa-onnx's JNI library needs only libonnxruntime.so; its C and C++ API libraries go unused.
            excludes += listOf("**/libsherpa-onnx-c-api.so", "**/libsherpa-onnx-cxx-api.so")
        }
    }
}

// The sherpa-onnx speech engine ships as an AAR on its GitHub release, not on Maven Central. It is
// downloaded once into app/libs (gitignored) and checked against the SHA-256 the release lists.
val sherpaOnnxVersion: String = libs.versions.sherpaOnnx.get()
val sherpaOnnxSha256 = "4c766e2e74c9d33d595338c21fe3b305c73ba45d47e96a235675c33142a2ec50"
val sherpaOnnxAar: File = file("libs/sherpa-onnx-$sherpaOnnxVersion.aar")
val fetchSherpaOnnx by tasks.registering {
    val target = sherpaOnnxAar
    val expected = sherpaOnnxSha256
    val url = "https://github.com/k2-fsa/sherpa-onnx/releases/download/v$sherpaOnnxVersion/" +
        "sherpa-onnx-$sherpaOnnxVersion.aar"
    outputs.file(target)
    doLast {
        fun sha256(f: File): String = MessageDigest.getInstance("SHA-256").let { md ->
            f.inputStream().use { input ->
                val buffer = ByteArray(1 shl 16)
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    md.update(buffer, 0, n)
                }
            }
            md.digest().joinToString("") { "%02x".format(it) }
        }
        if (target.exists() && sha256(target) == expected) return@doLast
        target.parentFile.mkdirs()
        val part = File(target.path + ".part")
        URI(url).toURL().openStream().use { input -> part.outputStream().use { input.copyTo(it) } }
        val got = sha256(part)
        if (got != expected) {
            part.delete()
            throw GradleException("sherpa-onnx AAR checksum mismatch: got $got, expected $expected")
        }
        if (target.exists()) target.delete()
        check(part.renameTo(target)) { "Could not move $part to $target" }
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

val copyDebugApkToRoot by tasks.registering {
    dependsOn("packageDebug")
    val debugApk = layout.buildDirectory.file("outputs/apk/debug/app-debug.apk")
    val rootApk = rootProject.layout.projectDirectory.file("Butler-debug.apk")
    inputs.file(debugApk)
    outputs.file(rootApk)

    doLast {
        debugApk.get().asFile.copyTo(rootApk.asFile, overwrite = true)
    }
}

afterEvaluate {
    tasks.named("assembleDebug") {
        dependsOn(copyDebugApkToRoot)
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.activity.compose)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.ui)
    implementation(libs.androidx.ui.graphics)
    implementation(libs.androidx.ui.tooling.preview)
    implementation(libs.androidx.material3)
    implementation(libs.androidx.material.icons.core)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.richeditor.compose)
    constraints { implementation(libs.jetbrains.markdown) }

    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)

    implementation(libs.androidx.exifinterface)
    implementation(libs.jgit)
    implementation(libs.androidx.work.runtime.ktx)
    implementation(libs.androidx.security.crypto)
    implementation(files(sherpaOnnxAar).builtBy(fetchSherpaOnnx))

    debugImplementation(libs.androidx.ui.tooling)
    // The empty screen that device tests of a single piece of the app draw on.
    debugImplementation(libs.androidx.ui.test.manifest)

    testImplementation(libs.junit)
    testImplementation(libs.org.json)

    androidTestImplementation(libs.junit)
    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.core)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.ui.test.junit4)
}
