/**
 * Numéro de build injecté par la CI (`NICO_NUMERO_BUILD` = `github.run_number`) : il sert de
 * versionCode, que la mise à jour intégrée compare pour savoir s'il existe plus récent.
 * Hors CI, plancher à 1.
 */
val numeroBuild: Int = System.getenv("NICO_NUMERO_BUILD")?.toIntOrNull() ?: 1

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
}

android {
    namespace = "com.nico.assistant"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.nico.talos"
        // Android 9 : le premier qui sache passer d'une clé de signature à une autre (outils/cle).
        minSdk = 28
        targetSdk = 35
        versionCode = numeroBuild
        versionName = "2.$numeroBuild"

        // ONNX Runtime embarque une bibliothèque native par architecture : seul l'ARM 64 bits
        // (tous les téléphones récents) est gardé, l'APK reste léger.
        ndk {
            // « -Pabi=x86_64 » : pour l'essai sur téléphone simulé, jamais dans l'APK publié.
            abiFilters += (project.findProperty("abi") as String?) ?: "arm64-v8a"
        }
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    // Clé publique (elle est dans le dépôt) : bonne pour les essais. L'APK publié est re-signé
    // par la CI avec la clé secrète (outils/cle/signer.sh).
    signingConfigs {
        getByName("debug") {
            storeFile = rootProject.file("debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }

    buildTypes {
        debug {
            signingConfig = signingConfigs.getByName("debug")
        }
        // Ce que reçoivent les gens : pas débogable, donc plus rapide et mieux protégé.
        release {
            signingConfig = signingConfigs.getByName("debug")
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
        // LiteRT-LM (IA locale) est compilé en Kotlin 2.2 : on lit ses métadonnées sans exiger
        // de monter tout le projet (Compose, Room, KSP) d'un coup.
        freeCompilerArgs += "-Xskip-metadata-version-check"
    }
    // Bibliothèques natives compressées dans l'APK (ONNX Runtime pèse 36 Mo décompressé) :
    // la mise à jour à télécharger reste raisonnable.
    packaging {
        jniLibs {
            useLegacyPackaging = true
        }
        // Pareil pour le code : sinon, 27 Mo de plus à télécharger.
        dex {
            useLegacyPackaging = true
        }
    }

    buildFeatures {
        compose = true
    }

    // Les sons d'essai servent sur ordinateur et sur le téléphone simulé.
    sourceSets.getByName("androidTest").assets.srcDir("src/test/resources")

    testOptions {
        unitTests {
            // Robolectric a besoin des ressources et du manifest fusionnés pour
            // faire tourner Room sur la JVM, sans appareil ni émulateur.
            isIncludeAndroidResources = true
            // Captures d'écran à la demande : ./gradlew testDebugUnitTest -Pcaptures
            all { test ->
                // Miroir Google de Maven Central pour les fichiers Android de Robolectric : plus
                // fiable depuis les runners GitHub que Maven Central lui-même.
                test.systemProperty("robolectric.dependency.repo.url", "https://maven-central.storage-download.googleapis.com/maven2")
                project.findProperty("oreille")?.let { test.systemProperty("oreille", it) }
                if (project.hasProperty("captures")) {
                    test.systemProperty("captures", "1")
                    test.systemProperty("robolectric.graphicsMode", "NATIVE")
                }
            }
        }
    }
}

// Schéma Room exporté à chaque build : indispensable pour écrire les migrations plus tard.
ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.activity.compose)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.ui)
    implementation(libs.androidx.ui.graphics)
    implementation(libs.androidx.ui.tooling.preview)
    implementation(libs.androidx.material3)
    implementation(libs.androidx.material.icons.extended)
    debugImplementation(libs.androidx.ui.tooling)

    // Socle de données (lot 1)
    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.coroutines.android)

    // Accès système sans root (lot 6)
    implementation(libs.shizuku.api)
    implementation(libs.shizuku.provider)

    // Mot d'activation (Talos) : modèles openWakeWord exécutés par ONNX Runtime
    implementation(libs.onnxruntime.android)

    // Cerveau local de Talos : Gemma 4 exécuté sur le téléphone (LiteRT-LM)
    implementation(libs.litertlm.android)

    // Gemini : réponses en flux et écoute en direct
    implementation(libs.okhttp)

    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.ext.junit)
    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.core.ktx)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.okhttp.mockwebserver)
    // « -Poreille=/dossier » : les vrais modèles d'écoute, sur ordinateur (outils/oreille/LISEZMOI.md).
    if (project.hasProperty("oreille")) testImplementation(libs.onnxruntime.ordinateur)
    // Captures d'écran des écrans sur la JVM (Robolectric, rendu natif) : voir CapturesEcrans.
    testImplementation(platform(libs.androidx.compose.bom))
    testImplementation(libs.androidx.compose.ui.test.junit4)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
}
