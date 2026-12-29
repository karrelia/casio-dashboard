plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// Підпис — як у віджета (../app): -PwidgetKeystore=… -PwidgetKeystorePass=…
// -PwatchUrl=https://….vercel.app — адреса дашборда, вписана в налаштування заздалегідь (на годиннику довго набирати).
val ks = (findProperty("widgetKeystore") as String?)?.let { file(it) }

android {
    namespace = "ua.home.dashwatch"
    compileSdk = 35

    defaultConfig {
        applicationId = "ua.home.dashwatch"
        minSdk = 30 // Wear OS 3
        targetSdk = 34
        versionCode = 2
        versionName = "1.1"
        resValue("string", "default_url", (findProperty("watchUrl") as String?) ?: "")
    }

    signingConfigs {
        if (ks != null) create("own") {
            storeFile = ks
            storePassword = findProperty("widgetKeystorePass") as String
            keyAlias = (findProperty("widgetKeyAlias") as String?) ?: "widget"
            keyPassword = findProperty("widgetKeystorePass") as String
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = if (ks != null) signingConfigs.getByName("own") else signingConfigs.getByName("debug")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    // тест малює екрани в PNG (Robolectric): ./gradlew :watch:testDebugUnitTest
    testOptions { unitTests.isIncludeAndroidResources = true }
}

dependencies {
    implementation("androidx.work:work-runtime:2.9.1")
    implementation("androidx.wear.tiles:tiles:1.4.1")
    implementation("androidx.wear.protolayout:protolayout:1.2.1")
    implementation("androidx.wear.watchface:watchface-complications-data-source:1.2.1")
    implementation("androidx.concurrent:concurrent-futures:1.2.0")
    implementation("com.google.guava:guava:33.3.1-android")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.14.1")
    testImplementation("androidx.test:core:1.6.1")
    testImplementation("androidx.work:work-testing:2.9.1")
    debugImplementation("androidx.wear.tiles:tiles-renderer:1.4.1") // лише щоб намалювати плитку в тесті
}
