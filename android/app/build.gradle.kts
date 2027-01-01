plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
}

/** Where each copy signs on. Set with -PdrillServer= or -PliveServer= once a server exists. */
fun server(name: String) = providers.gradleProperty(name).getOrElse("https://not-set.invalid")

android {
    namespace = "com.civicmaps.duress"
    compileSdk { version = release(37) { minorApiLevel = 2 } }
    defaultConfig {
        applicationId = "com.civicmaps.duress"
        minSdk = 36
        targetSdk = 37
        versionCode = 3
        versionName = "0.3.0"
    }
    // Made by test-key.sh. Without it, as in a fork, the test copy is signed with this computer's debug key.
    val testKey = System.getenv("TEST_KEY_FILE")?.let { path ->
        signingConfigs.create("test") {
            storeFile = file(path)
            storeType = "pkcs12"
            storePassword = "duress-test"
            keyAlias = "test"
            keyPassword = "duress-test"
        }
    }
    flavorDimensions += "copy"
    productFlavors {
        create("drill") {
            dimension = "copy"
            applicationIdSuffix = ".test"
            signingConfig = testKey ?: signingConfigs.getByName("debug")
            // Google lets only this copy use the key, so the live copy will need its own. Without one there is no map.
            manifestPlaceholders["mapsKey"] = System.getenv("MAPS_ANDROID_KEY").orEmpty()
            buildConfigField("boolean", "TEST_COPY", "true")
            buildConfigField("String", "SERVER", "\"${server("drillServer")}\"")
        }
        create("live") {
            dimension = "copy"
            manifestPlaceholders["mapsKey"] = ""
            buildConfigField("boolean", "TEST_COPY", "false")
            buildConfigField("String", "SERVER", "\"${server("liveServer")}\"")
        }
    }
    // The map library is built for 17.
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    testOptions.unitTests {
        isIncludeAndroidResources = true
        all {
            it.systemProperty("robolectric.dependency.repo.url", "https://maven-central.storage-download.googleapis.com/maven2")
            it.systemProperty("robolectric.graphicsMode", "NATIVE")
            it.systemProperty("roborazzi.test.record", "true")
            // Set by end-to-end.sh.
            for (name in listOf("server", "look")) it.systemProperty("duress.$name", providers.gradleProperty(name).getOrElse(""))
            it.maxParallelForks = 2
            it.maxHeapSize = "2g"
        }
    }
    lint {
        warningsAsErrors = true
        disable += listOf("GradleDependency", "NewerVersionAvailable", "AndroidGradlePluginVersion")
        // For apps built on AppCompat. Here it only comes along with Google's map.
        disable += "UseCompatLoadingForDrawables"
    }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2026.12.00"))
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.13.1")
    implementation("com.google.maps.android:maps-compose:10.1.0")
    // Google's map asks for one too old for the permission questions.
    constraints { implementation("androidx.fragment:fragment:1.9.2") }
    implementation("com.squareup.okhttp3:okhttp:5.5.1")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.13.0")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
    testImplementation(platform("androidx.compose:compose-bom:2026.12.00"))
    testImplementation("androidx.compose.ui:ui-test-junit4")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.18.1")
    testImplementation("io.github.takahirom.roborazzi:roborazzi:1.85.0")
    testImplementation("io.github.takahirom.roborazzi:roborazzi-compose:1.85.0")
    testImplementation("com.squareup.okhttp3:mockwebserver3:5.5.1")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.11.0")
}
