import java.util.Properties
plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}
val signProps = Properties().apply {
    val f = file(System.getenv("YTPOSTIMAGE_SIGNING_PROPS") ?: "/workspace/keys/ytpostimage-signing.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}
android {
    namespace = "com.github.toober77.ytpostimage"
    compileSdk = 35
    defaultConfig {
        applicationId = "com.github.toober77.ytpostimage"
        minSdk = 28
        targetSdk = 35
        versionCode = 16
        versionName = "1.10.0"
    }
    signingConfigs {
        create("release") {
            val sf = signProps.getProperty("storeFile") ?: System.getenv("YTPOSTIMAGE_STORE_FILE")
            if (sf != null) {
                storeFile = file(sf)
                storePassword = signProps.getProperty("storePassword") ?: System.getenv("YTPOSTIMAGE_STORE_PASSWORD")
                keyAlias = signProps.getProperty("keyAlias") ?: System.getenv("YTPOSTIMAGE_KEY_ALIAS")
                keyPassword = signProps.getProperty("keyPassword") ?: System.getenv("YTPOSTIMAGE_KEY_PASSWORD")
            }
        }
    }
    // 發行管道分流：github＝GitHub Releases（含 App 內檢查更新）；play＝Google Play（不含自我更新）
    // 兩者套件名相同，不加 applicationIdSuffix
    flavorDimensions += "distribution"
    productFlavors {
        create("github") { dimension = "distribution" }
        create("play") { dimension = "distribution" }
    }
    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
            val rc = signingConfigs.getByName("release")
            if (rc.storeFile != null) signingConfig = rc
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    testOptions {
        unitTests.isIncludeAndroidResources = true
        unitTests.all { it.testLogging { events("passed", "failed", "skipped"); showStandardStreams = true } }
    }
}
dependencies {
    implementation("androidx.core:core:1.15.0")
    // 影片連續精準裁切（v1.10.0）
    implementation("androidx.media3:media3-transformer:1.5.1")
    implementation("androidx.media3:media3-common:1.5.1")
    implementation("androidx.media3:media3-effect:1.5.1")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.14.1")
}
