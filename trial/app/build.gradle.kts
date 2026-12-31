plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

val trialVersion = providers.gradleProperty("trialVersion").getOrElse("1")

android {
    namespace = "com.civicmaps.duress.trial"
    compileSdk { version = release(37) { minorApiLevel = 2 } }
    defaultConfig {
        applicationId = "com.civicmaps.duress.trial"
        minSdk = 36
        targetSdk = 37
        versionCode = trialVersion.toInt()
        versionName = trialVersion
    }
    buildFeatures { compose = true }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2026.12.00"))
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.13.1")
    testImplementation("junit:junit:4.13.2")
}
