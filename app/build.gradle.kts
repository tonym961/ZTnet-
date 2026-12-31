import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
}

// La firma di rilascio sta in un file fuori dal repository. Se manca, la release
// esce NON firmata: mai firmata con la chiave di debug.
val signingFile = rootProject.file("keystore.properties")
val signing = Properties().apply {
    if (signingFile.exists()) signingFile.inputStream().use { load(it) }
}

// Una sola versione da cambiare; il codice numerico ne deriva (0.1.0 = 100).
// -Pversione=X.Y.Z la sostituisce per provare gli aggiornamenti.
val appVersion = (findProperty("versione") as String?) ?: "0.5.0"
// Repository pubblico da cui l'app si aggiorna: release con etichetta vX.Y.Z e APK allegato.
val updateRepo = "tonym961/ZTnet-"

android {
    namespace = "dev.ztnet.mobile"
    compileSdk = 35

    defaultConfig {
        applicationId = "dev.ztnet.mobile"
        minSdk = 28
        targetSdk = 35
        versionCode = appVersion.split(".").map(String::toInt).let { (a, b, c) -> a * 10000 + b * 100 + c }
        versionName = appVersion
    }

    signingConfigs {
        if (signingFile.exists()) {
            create("release") {
                storeFile = file(signing.getProperty("storeFile"))
                storePassword = signing.getProperty("storePassword")
                keyAlias = signing.getProperty("keyAlias")
                keyPassword = signing.getProperty("keyPassword")
                enableV2Signing = true
                enableV3Signing = true
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            isDebuggable = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("release")
            vcsInfo.include = false
            buildConfigField("boolean", "ALLOW_HTTP", "false")
            buildConfigField("String", "CENTRAL_API", "\"https://api.zerotier.com/api/v1\"")
            buildConfigField("boolean", "SECURE_SCREEN", "true")
            buildConfigField("String", "UPDATE_FEED", "\"https://api.github.com/repos/$updateRepo/releases/latest\"")
        }
        // Solo per le prove in emulatore: altro nome, altro id, accetta http verso
        // il server simulato e permette le schermate. Non si distribuisce.
        debug {
            applicationIdSuffix = ".prova"
            buildConfigField("boolean", "ALLOW_HTTP", "true")
            buildConfigField("String", "CENTRAL_API", "\"http://10.0.2.2:1313/central/api/v1\"")
            buildConfigField("boolean", "SECURE_SCREEN", "false")
            buildConfigField("String", "UPDATE_FEED", "\"http://10.0.2.2:1313/github/releases/latest\"")
            // gradlew assembleDebug -Pridotta : prova con lo stesso codice ridotto da R8
            // della release, per vedere che non tolga niente che serve.
            if (project.hasProperty("ridotta")) {
                isDebuggable = false
                isMinifyEnabled = true
                isShrinkResources = true
                proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            }
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
        freeCompilerArgs += "-opt-in=androidx.compose.material3.ExperimentalMaterial3Api"
    }

    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }

    packaging {
        resources.excludes += setOf("/META-INF/{AL2.0,LGPL2.1}", "DebugProbesKt.bin", "kotlin-tooling-metadata.json")
    }

    lint {
        abortOnError = true
        // Le librerie sono ferme apposta alle versioni provate.
        disable += setOf("GradleDependency", "AndroidGradlePluginVersion", "NewerVersionAvailable", "OldTargetApi")
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.12.01")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")

    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("androidx.fragment:fragment-ktx:1.8.5")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-process:2.8.7")
    implementation("androidx.navigation:navigation-compose:2.8.5")
    implementation("androidx.biometric:biometric:1.1.0")

    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.3")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")

    testImplementation("junit:junit:4.13.2")
    testImplementation("com.squareup.okhttp3:mockwebserver:4.12.0")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.9.0")
}
