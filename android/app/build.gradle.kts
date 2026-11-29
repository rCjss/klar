plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "de.felixsiebrasse.klar"
    compileSdk = 35
    ndkVersion = "27.2.12479018"

    defaultConfig {
        applicationId = "de.felixsiebrasse.klar"
        minSdk = 29
        targetSdk = 35
        versionCode = 5
        versionName = "0.5.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        ndk {
            // Echte Telefone (arm64) und der Emulator (x86_64)
            abiFilters += listOf("arm64-v8a", "x86_64")
        }
        externalNativeBuild {
            cmake {
                arguments += listOf("-DANDROID_STL=c++_shared", "-DCMAKE_BUILD_TYPE=Release")
            }
        }
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }

    // Release-Schlüssel liegt nur lokal (~/.android/klar-release.jks, Passwort daneben) – nie im Repository.
    // Ohne ihn (z. B. im GitHub-Workflow) wird mit dem Debug-Schlüssel signiert, nur zum Testen.
    val keystore = File(System.getProperty("user.home"), ".android/klar-release.jks")
    val keystorePassword = File(System.getProperty("user.home"), ".android/klar-release.password")
    signingConfigs {
        if (keystore.exists() && keystorePassword.exists()) {
            create("klar") {
                storeFile = keystore
                storePassword = keystorePassword.readText().trim()
                keyAlias = "klar"
                keyPassword = keystorePassword.readText().trim()
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.findByName("klar") ?: signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { compose = true }
    packaging {
        jniLibs {
            // sherpa-onnx und whisper.cpp bringen beide libc++_shared.so mit
            pickFirsts += "**/libc++_shared.so"
            useLegacyPackaging = true
        }
    }
}

dependencies {
    // sherpa-onnx (Parakeet). Wird von ../fetch-libs.sh mit Prüfsumme geladen.
    implementation(files("libs/sherpa-onnx-2.0.3.aar"))

    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")

    testImplementation("junit:junit:4.13.2")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test:rules:1.6.1")
}
