import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

val keystoreProps = Properties().apply {
    val f = rootProject.file("keystore.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}

val playBuild = (project.findProperty("play") as String?)?.toBoolean() ?: false
val ghOwner = (project.findProperty("ghOwner") as String?) ?: "kilvz"
val ghRepo = (project.findProperty("ghRepo") as String?) ?: "notula"
val ciSign = (project.findProperty("ciSign") as String?)?.toBoolean() ?: false

val playKeystoreProps = Properties().apply {
    val f = rootProject.file("keystore-play.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}
val releaseTaskRequested = gradle.startParameter.taskNames.any { task ->
    // Hanya task packaging/signing RELEASE yang butuh signing config;
    // testReleaseUnitTest/lintRelease/assembleDebug -Pplay=true harus bisa
    // jalan tanpa keystore Play (dipakai CI & developer).
    val name = task.substringAfterLast(':').lowercase()
    name.contains("release") && (
        name.startsWith("assemble") || name.startsWith("bundle") ||
            name.startsWith("package") || name.startsWith("sign")
        )
}

fun buildConfigString(value: String): String =
    "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"") + "\""

android {
    namespace = "id.notula.app"
    compileSdk = 36
    ndkVersion = "27.3.13750724"

    signingConfigs {
        if (playBuild) {
            if (releaseTaskRequested) {
                val missing = listOf("storeFile", "storePassword", "keyAlias", "keyPassword")
                    .filter { playKeystoreProps.getProperty(it).isNullOrBlank() }
                if (missing.isNotEmpty()) {
                    throw GradleException(
                        "play=true release build membutuhkan keystore-play.properties " +
                            "(properti kosong/hilang: ${missing.joinToString()})"
                    )
                }
            }
            create("release") {
                storeFile = rootProject.file(
                    playKeystoreProps.getProperty("storeFile") ?: "play-upload.jks"
                )
                storePassword = playKeystoreProps.getProperty("storePassword") ?: ""
                keyAlias = playKeystoreProps.getProperty("keyAlias") ?: ""
                keyPassword = playKeystoreProps.getProperty("keyPassword") ?: ""
            }
        } else if (ciSign) {
            // Password tidak lagi di-hardcode: sediakan lewat env
            // CI_KEYSTORE_PASSWORD (atau properti -PciKeystorePassword=...).
            val ciPass = (project.findProperty("ciKeystorePassword") as String?)
                ?: System.getenv("CI_KEYSTORE_PASSWORD")
                ?: ""
            if (ciPass.isEmpty()) {
                throw GradleException(
                    "ciSign=true membutuhkan env CI_KEYSTORE_PASSWORD atau -PciKeystorePassword"
                )
            }
            create("release") {
                storeFile = rootProject.file("ci-keystore.jks")
                storePassword = ciPass
                keyAlias = "notula"
                keyPassword = ciPass
            }
        } else if (keystoreProps.getProperty("storeFile") != null) {
            create("release") {
                storeFile = rootProject.file(keystoreProps.getProperty("storeFile"))
                storePassword = keystoreProps.getProperty("storePassword")
                keyAlias = keystoreProps.getProperty("keyAlias")
                keyPassword = keystoreProps.getProperty("keyPassword")
            }
        }
    }

    defaultConfig {
        applicationId = "id.notula.app"
        minSdk = 26
        targetSdk = if (playBuild) 36 else 34
        versionCode = 61
        versionName = "1.60"

        buildConfigField("boolean", "PLAY", playBuild.toString())
        buildConfigField("String", "GITHUB_OWNER", buildConfigString(ghOwner))
        buildConfigField("String", "GITHUB_REPO", buildConfigString(ghRepo))
        // "in" adalah kode legacy Android untuk Indonesia; sertakan "id" juga
        // agar folder values-id/ tidak tersaring oleh resourceConfigurations.
        resourceConfigurations += listOf("in", "id", "en")

        externalNativeBuild {
            cmake {
                arguments += listOf(
                    "-DWHISPER_BUILD_EXAMPLES=OFF",
                    "-DWHISPER_BUILD_TESTS=OFF",
                    "-DWHISPER_BUILD_SERVER=OFF",
                    "-DGGML_OPENMP=OFF",
                    "-DGGML_LLAMAFILE=OFF",
                    "-DCMAKE_BUILD_TYPE=Release"
                )
                cppFlags += listOf("-O3", "-fexceptions", "-frtti")
            }
        }
        ndk {
            // Filter ABI: -Pabi=arm64-v8a dipakai CI/rilis agar APK kecil;
            // default build lokal menyertakan ABI utama untuk pengujian.
            val override = (project.findProperty("abi") as String?)
                ?.split(",")?.map { it.trim() }?.filter { it.isNotEmpty() }
            abiFilters += (override ?: if (playBuild) {
                listOf("arm64-v8a", "x86_64")
            } else {
                listOf("arm64-v8a", "armeabi-v7a", "x86_64")
            })
        }
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            signingConfig = signingConfigs.findByName("release")
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlin {
        compilerOptions {
            jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
        }
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    lint {
        // Lint rilis selalu dijalankan dan error lint menggagalkan build
        // (termasuk APK GitHub CI) agar tidak lolos diam-diam.
        checkReleaseBuilds = true
        abortOnError = true
    }

    packaging {
        resources.excludes += "/META-INF/{AL2.0,LGPL2.1}"
        // libsherpa-onnx + libonnxruntime ikut dikompres agar APK tetap < 50 MB
        jniLibs.useLegacyPackaging = !playBuild
    }

    sourceSets {
        // Varian non-Play boleh memakai folder model publik /sdcard/Notula/models
        // (butuh MANAGE_EXTERNAL_STORAGE); varian Play tidak pernah mendeklarasikannya.
        val manifestOverlay =
            if (playBuild) "src/play/AndroidManifest.xml"
            else "src/nonplay/AndroidManifest.xml"
        getByName("debug").manifest.srcFile(manifestOverlay)
        getByName("release").manifest.srcFile(manifestOverlay)
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.09.00")
    implementation(composeBom)

    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-service:2.8.7")

    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")

    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    // Ekstrak arsip .tar.bz2 model VoxLock (fase 2 kurangi derau)
    implementation("org.apache.commons:commons-compress:1.27.1")
    implementation("androidx.documentfile:documentfile:1.0.1")

    // Terjemahan on-device (gratis, offline setelah model diunduh)
    implementation("com.google.mlkit:translate:17.0.3")
    implementation("com.google.mlkit:language-id:17.0.6")

    // Deteksi bunyi on-device (YAMNet)
    // LiteRT (penerus TensorFlow Lite): API Java yang sama
    // (org.tensorflow.lite.Interpreter), library native 16 KB aligned.
    implementation("com.google.ai.edge.litert:litert:2.4.2")
    constraints {
        // CVE-2026-102554 pada guava transitive (fixed 33.7.2-android).
        implementation("com.google.guava:guava:33.8.0-android")
    }

    debugImplementation("androidx.compose.ui:ui-tooling")
    testImplementation("junit:junit:4.13.2")
}
