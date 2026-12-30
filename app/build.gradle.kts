import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

// Photos of the products belong to Anker and CUKTECH, so this repository has none, and the app draws the products. If photos.dir in
// local.properties names a folder with "photos/bank.webp" and the others, the app brings them along, keeps them, and offers both.
val photos = rootProject.file("local.properties").takeIf { it.exists() }
    ?.let { file -> Properties().apply { file.reader().use(::load) }.getProperty("photos.dir") }?.let(rootProject::file)

android {
    namespace = "app.chargehub"
    compileSdk {
        version = release(37) {
            minorApiLevel = 2
        }
    }
    buildToolsVersion = "36.0.0"

    defaultConfig {
        applicationId = "app.chargehub"
        // ponytail: API 33 keeps one code path for the GATT calls. Lower it and add the
        // deprecated overloads if an older phone has to run the app.
        minSdk = 33
        targetSdk = 36
        versionCode = 12
        versionName = "1.1.0"
        // The first section of the changelog, without its title. The release on GitHub has the same text.
        val news = rootProject.file("CHANGELOG.md").readText().split("\n## ")[1].substringAfter('\n').trim()
        buildConfigField("String", "NEWS", groovy.json.JsonOutput.toJson(news))
    }
    if (photos != null) sourceSets.named("main") { assets.directories.add(photos.path) }
    buildTypes {
        release {
            // Compose runs much smoother without the debug mode. The debug key of the computer signs the APK, so everybody can build and
            // install it. A published APK gets the release key afterward, and Android accepts an update only with the same key.
            signingConfig = signingConfigs.getByName("debug")
            isMinifyEnabled = true
            isShrinkResources = true
            // Without the commit in it, the APK depends only on the source.
            vcsInfo.include = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2026.12.00"))
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.activity:activity-compose:1.13.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")
    // The vendored Xiaomi sign-in needs OkHttp.
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    testImplementation("junit:junit:4.13.2")
    // Android ships org.json, but the JVM of the unit tests does not.
    testImplementation("org.json:json:20250517")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.10.2")
}
