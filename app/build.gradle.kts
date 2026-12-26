plugins {
    alias(libs.plugins.android.application)
    // Con AGP 9 il supporto Kotlin è integrato: NON serve "org.jetbrains.kotlin.android".
    alias(libs.plugins.compose.compiler)
}

android {
    namespace = "org.nama2.android"
    compileSdk = 37

    defaultConfig {
        applicationId = "org.nama2.android"
        minSdk = 29          // Android 10: AAudio maturo, InputPreset VoicePerformance, USB audio affidabile
        targetSdk = 36
        versionCode = System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull() ?: 1 // cresce a ogni build CI
        versionName = "0.5.1-beta1"

        ndk {
            // arm64 = tutti i telefoni moderni; x86_64 = emulatore. Niente armeabi-v7a: troppo lento per NAM.
            abiFilters += listOf("arm64-v8a", "x86_64")
        }

        externalNativeBuild {
            cmake {
                // Oboe (prefab) richiede la STL condivisa
                arguments += listOf("-DANDROID_STL=c++_shared")
            }
        }
    }

    // Firma facoltativa con una chiave tua: stessa chiave per debug e release, così ogni nuova versione si installa
    // SOPRA la precedente (senza disinstallare, senza perdere preset e impostazioni). Nessuna chiave è nel repository:
    // i dati arrivano da variabili d'ambiente o dal tuo ~/.gradle/gradle.properties. Senza, si usa la firma di debug.
    fun signingValue(name: String): String? = System.getenv(name) ?: providers.gradleProperty(name).orNull
    val ksFile = signingValue("NAM_KEYSTORE_FILE")?.let { file(it) }?.takeIf { it.exists() }
    val ksAlias = signingValue("NAM_KEY_ALIAS")
    val fixedSigning = if (ksFile != null && ksAlias != null) signingConfigs.create("fixed") {
        storeFile = ksFile
        storePassword = signingValue("NAM_KEYSTORE_PASSWORD")
        keyAlias = ksAlias
        keyPassword = signingValue("NAM_KEY_PASSWORD")
    } else null

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            // Simboli del codice nativo nel bundle: i rapporti dei crash mostrano i nomi delle funzioni
            ndk { debugSymbolLevel = "SYMBOL_TABLE" }
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // Chiave tua se configurata; altrimenti firma di debug (build senza keystore).
            signingConfig = fixedSigning ?: signingConfigs.getByName("debug")
        }
        debug {
            // Il codice nativo viene comunque compilato con -O3 (vedi CMakeLists.txt)
            isJniDebuggable = false
            if (fixedSigning != null) signingConfig = fixedSigning
        }
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }

    buildFeatures {
        compose = true
        prefab = true    // abilita find_package(oboe) in CMake
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
        isCoreLibraryDesugaringEnabled = true // NewPipeExtractor usa API di Java 17
    }

    packaging {
        jniLibs { useLegacyPackaging = false } // .so non compressi e allineati a 16 KB
    }
}

dependencies {
    implementation(libs.oboe)
    implementation(libs.newpipe.extractor)
    coreLibraryDesugaring(libs.desugar.jdk.libs)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.camera.core)
    implementation(libs.androidx.camera.camera2)
    implementation(libs.androidx.camera.lifecycle)
    implementation(libs.androidx.camera.video)
    implementation(libs.androidx.camera.view)
    debugImplementation(libs.androidx.compose.ui.tooling)

    testImplementation(libs.junit)
}
