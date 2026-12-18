plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}
android {
    namespace = "it.riccardo.listen"
    compileSdk = 35
    defaultConfig {
        applicationId = "it.riccardo.listen"
        minSdk = 26
        targetSdk = 35
        versionCode = 10
        versionName = "2.6"
        ndk { abiFilters += "arm64-v8a" }
    }
    // La chiave di firma non è nel repository: file e password arrivano da fuori (computer o GitHub Actions)
    val key = rootProject.file("listen.jks")
    val keyPassword = System.getenv("LISTEN_KEY_PASSWORD")
    signingConfigs {
        if (key.exists() && keyPassword != null) create("release") {
            storeFile = key; storePassword = keyPassword; keyAlias = "listen"; this.keyPassword = keyPassword
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
        }
    }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { compose = true }
    packaging {
        resources {
            excludes += setOf("org/apache/commons/codec/**")
        }
    }
    testOptions { unitTests.isIncludeAndroidResources = true }
}
dependencies {
    val bom = platform("androidx.compose:compose-bom:2025.04.00")
    implementation(bom)
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.media3:media3-exoplayer:1.5.1")
    implementation("androidx.media3:media3-session:1.5.1")
    implementation(files("libs/sherpa-onnx-lite.aar"))
    implementation("org.apache.commons:commons-compress:1.27.1")
    testImplementation(bom)
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.14.1")
    testImplementation("androidx.compose.ui:ui-test-junit4")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
    testImplementation("io.github.takahirom.roborazzi:roborazzi:1.43.1")
    testImplementation("io.github.takahirom.roborazzi:roborazzi-compose:1.43.1")
}
tasks.withType<Test>().configureEach {
    systemProperty("roborazzi.test.record", "true")
    System.getenv("ROBO_DIR")?.let { systemProperty("robolectric.offline", "true"); systemProperty("robolectric.dependency.dir", it) }
}
