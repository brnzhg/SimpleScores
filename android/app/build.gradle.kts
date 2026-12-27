plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.compose.compiler)
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "io.github.brnzhg.simplescores"
    compileSdk { version = release(37) { minorApiLevel = 2 } }

    defaultConfig {
        applicationId = "io.github.brnzhg.simplescores"
        minSdk = 29
        targetSdk = 37
        versionCode = 1
        versionName = "0.1"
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
    implementation(libs.ink.rendering)
    implementation(libs.ink.strokes)
    implementation(libs.motion.prediction)
    implementation(libs.serialization.json)
    implementation(libs.coroutines.android)
    implementation(libs.play.auth)
    implementation(libs.work.runtime)
    implementation(libs.okhttp)

    testImplementation(libs.junit)
}
