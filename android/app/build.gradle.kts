plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// Número da compilação do GitHub Actions vira o versionCode (cada APK novo instala por cima do anterior).
val buildNumber = System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull() ?: 1

android {
    namespace = "com.agmedidor.app"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.agmedidor.app"
        minSdk = 24
        targetSdk = 35
        versionCode = buildNumber
        versionName = "0.1.$buildNumber"
    }

    // Chave fixa: gerada uma única vez pelo workflow e guardada em android/keystore/.
    // Mantém a mesma assinatura entre versões, para o Android aceitar a atualização.
    signingConfigs {
        create("fixa") {
            storeFile = rootProject.file("keystore/medidor.p12")
            storePassword = "medidorar"
            keyAlias = "medidor"
            keyPassword = "medidorar"
            storeType = "pkcs12"
        }
    }

    buildTypes {
        getByName("release") {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("fixa")
        }
        getByName("debug") {
            signingConfig = signingConfigs.getByName("fixa")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    lint {
        checkReleaseBuilds = false
        abortOnError = false
    }
}

dependencies {
    implementation("com.google.ar:core:1.45.0")
    implementation("androidx.core:core-ktx:1.13.1")
}
