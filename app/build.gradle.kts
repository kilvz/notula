import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

val keystoreProps = Properties().apply {
    val f = rootProject.file("keystore.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}

val ghOwner = (project.findProperty("ghOwner") as String?) ?: "kilvz"
val ghRepo = (project.findProperty("ghRepo") as String?) ?: "notula"

android {
    namespace = "id.notula.app"
    compileSdk = 37
    compileSdkMinor = 2
    ndkVersion = "27.3.13750724"

    signingConfigs {
        if (keystoreProps.getProperty("storeFile") != null) {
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
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        targetSdk = 37
        versionCode = 59
        versionName = "1.58"

        buildConfigField("String", "GITHUB_OWNER", "\"$ghOwner\"")
        buildConfigField("String", "GITHUB_REPO", "\"$ghRepo\"")

        externalNativeBuild {
            cmake {
                arguments += listOf(
                    "-DANDROID_SUPPORT_FLEXIBLE_PAGE_SIZES=ON",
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
            // Build arm64-only untuk rilis agar ukuran APK di bawah 50 MB.
            val override = (project.findProperty("abi") as String?)
                ?.split(",")?.map { it.trim() }?.filter { it.isNotEmpty() }
            abiFilters += (override ?: listOf("arm64-v8a", "armeabi-v7a", "x86_64"))
        }
    }

    flavorDimensions += "distribution"
    productFlavors {
        create("github") {
            dimension = "distribution"
            buildConfigField("boolean", "PLAY_BUILD", "false")
        }
        create("play") {
            dimension = "distribution"
            buildConfigField("boolean", "PLAY_BUILD", "true")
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
            isMinifyEnabled = false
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
        checkReleaseBuilds = true
        abortOnError = true
    }

    androidResources {
        localeFilters += listOf("in", "en")
    }

    packaging {
        resources.excludes += "/META-INF/{AL2.0,LGPL2.1}"
        // libsherpa-onnx + libonnxruntime ikut dikompres agar APK tetap < 50 MB
        jniLibs.useLegacyPackaging = true
    }
}

dependencies {
    constraints {
        // CVE-2026-102554 / additional hash-flooding hardening (pulled by LiteRT).
        implementation("com.google.guava:guava:33.8.0-android") {
            because("GHSA-xxph-c9ww-hj94 / CVE-2026-102554 fixed in 33.7.2+; 33.8.0 includes further hardening")
        }
        // CVE-2025-48924: fixed release (pulled transitively by Commons Compress).
        implementation("org.apache.commons:commons-lang3:3.18.0") {
            because("GHSA-j288-q9x7-2f5v / CVE-2025-48924 fixed in 3.18.0")
        }
    }

    val composeBom = platform("androidx.compose:compose-bom:2026.12.00")
    implementation(composeBom)

    implementation("androidx.core:core-ktx:1.20.0")
    implementation("androidx.activity:activity-compose:1.13.1")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.11.1")
    implementation("androidx.lifecycle:lifecycle-service:2.11.1")

    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")

    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")
    implementation("com.squareup.okhttp3:okhttp:5.5.1")
    // Ekstrak arsip .tar.bz2 model VoxLock (fase 2 kurangi derau)
    implementation("org.apache.commons:commons-compress:1.28.0")

    // Terjemahan on-device (gratis, offline setelah model diunduh)
    implementation("com.google.mlkit:translate:17.0.3")
    implementation("com.google.mlkit:language-id:17.0.6")

    // Deteksi bunyi on-device (YAMNet)
    implementation("com.google.ai.edge.litert:litert:2.5.0") // successor of TensorFlow Lite, same org.tensorflow.lite API, 16 KB aligned

    debugImplementation("androidx.compose.ui:ui-tooling")
    testImplementation("junit:junit:4.13.2")
    androidTestImplementation("androidx.test:runner:1.7.0")
    androidTestImplementation("androidx.test.ext:junit:1.3.0")
}
