plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// Підпис релізу: ключ передається при збірці (-PwidgetKeystore=… -PwidgetKeystorePass=…) і в репозиторій не потрапляє.
// Без нього реліз підписується налагоджувальним ключем — теж встановлюється, але оновлення лише після видалення старого.
val ks = (findProperty("widgetKeystore") as String?)?.let { file(it) }

android {
    namespace = "ua.home.dashwidget"
    compileSdk = 35

    defaultConfig {
        applicationId = "ua.home.dashwidget"
        minSdk = 26
        targetSdk = 35
        versionCode = 2
        versionName = "1.1"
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
    // тест малює віджет у PNG (Robolectric): ./gradlew testDebugUnitTest
    testOptions { unitTests.isIncludeAndroidResources = true }
}

dependencies {
    implementation("androidx.work:work-runtime:2.9.1")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.14.1")
    testImplementation("androidx.test:core:1.6.1")
    testImplementation("androidx.work:work-testing:2.9.1")
}
