plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
    id("com.google.devtools.ksp")
}

fun cfg(name: String): String? = providers.gradleProperty(name).orElse(providers.environmentVariable(name)).orNull

android {
    namespace = "app.okur"
    compileSdk = 36
    defaultConfig {
        applicationId = "app.papyrio.reader"
        minSdk = 26
        targetSdk = 36
        versionCode = 31
        versionName = "1.14.0"
        buildConfigField("String", "GOOGLE_CLIENT_SECRET", "\"${cfg("OKUR_GOOGLE_CLIENT_SECRET") ?: ""}\"")
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    // One stable key so that every later build installs over the previous one and keeps the library.
    // The signing key and its passwords are never in the repository: okur.keystore sits next to this project (ignored by git)
    // or comes from CI secrets (OKUR_KEYSTORE_FILE, OKUR_KEYSTORE_PASSWORD, OKUR_KEY_ALIAS, OKUR_KEY_PASSWORD). Without them the build is signed with the debug key.
    val keystore = (cfg("OKUR_KEYSTORE_FILE")?.let { file(it) } ?: rootProject.file("okur.keystore")).takeIf { it.exists() && cfg("OKUR_KEYSTORE_PASSWORD") != null }
    signingConfigs {
        if (keystore != null) create("okur") {
            storeFile = keystore
            storePassword = cfg("OKUR_KEYSTORE_PASSWORD")
            keyAlias = cfg("OKUR_KEY_ALIAS") ?: "okur"
            keyPassword = cfg("OKUR_KEY_PASSWORD") ?: cfg("OKUR_KEYSTORE_PASSWORD")
        }
    }
    buildTypes {
        debug { signingConfigs.findByName("okur")?.let { signingConfig = it } }
        release {
            signingConfig = signingConfigs.findByName("okur") ?: signingConfigs.getByName("debug")
            isMinifyEnabled = false
        }
    }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    buildFeatures { compose = true; buildConfig = true }
    packaging { resources.excludes += setOf("META-INF/{AL2.0,LGPL2.1}", "META-INF/versions/**") }
    lint { abortOnError = false; checkReleaseBuilds = false }
}

kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }
ksp { arg("room.schemaLocation", "$projectDir/schemas") }

dependencies {
    implementation(project(":engine"))
    val compose = platform("androidx.compose:compose-bom:2025.12.00")
    implementation(compose)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.activity:activity-compose:1.12.1")
    implementation("androidx.core:core-ktx:1.17.0")
    implementation("androidx.documentfile:documentfile:1.1.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.10.0")
    implementation("androidx.room:room-runtime:2.8.4")
    implementation("androidx.room:room-ktx:2.8.4")
    ksp("androidx.room:room-compiler:2.8.4")
    implementation("androidx.datastore:datastore-preferences:1.2.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")
    implementation("com.tom-roush:pdfbox-android:2.0.27.0")

    androidTestImplementation(compose)
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
    androidTestImplementation("androidx.test.ext:junit:1.3.0")
    androidTestImplementation("androidx.test:runner:1.7.0")
    androidTestImplementation("androidx.test.uiautomator:uiautomator:2.3.0")
}
