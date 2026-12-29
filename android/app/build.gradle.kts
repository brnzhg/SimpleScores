import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.compose.compiler)
    alias(libs.plugins.kotlin.serialization)
}

/** The upload key lives outside the repo. Without it, release builds are left unsigned. */
val signing = Properties().apply {
    val path = providers.gradleProperty("simplescores.signing").orNull
        ?: "${System.getProperty("user.home")}/.local/share/simplescores-signing/signing.properties"
    providers.fileContents(layout.projectDirectory.file(path)).asText.orNull?.let { load(it.reader()) }
}

android {
    namespace = "io.github.brnzhg.simplescores"
    compileSdk { version = release(37) { minorApiLevel = 2 } }

    defaultConfig {
        applicationId = "io.github.brnzhg.simplescores"
        minSdk = 29
        targetSdk = 37
        versionCode = 2
        versionName = "1.0.1"
    }
    signingConfigs {
        if (!signing.isEmpty) create("upload") {
            storeFile = file(signing.getProperty("storeFile"))
            storePassword = signing.getProperty("password")
            keyAlias = signing.getProperty("alias")
            keyPassword = signing.getProperty("password")
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
            signingConfig = signingConfigs.findByName("upload")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures {
        compose = true
    }
}

dependencies {
    implementation(platform(libs.compose.bom))
    implementation(libs.core.ktx)
    implementation(libs.activity.compose)
    implementation(libs.lifecycle.runtime.compose)
    implementation(libs.lifecycle.viewmodel.compose)
    implementation(libs.compose.ui)
    implementation(libs.compose.material3)
    implementation(libs.icons.core)
    implementation(libs.ink.authoring)
    implementation(libs.ink.brush)
    implementation(libs.ink.geometry)
    implementation(libs.ink.strokes)
    implementation(libs.motion.prediction)
    implementation(libs.serialization.json)
    implementation(libs.coroutines.android)
    implementation(libs.play.auth)
    implementation(libs.work.runtime)
    implementation(libs.okhttp)

    testImplementation(libs.junit)
}
