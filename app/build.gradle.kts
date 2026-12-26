import java.util.Properties
import java.util.Locale

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.google.gms.google.services)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
}

// Secrets live in local.properties (git-ignored), never in source control.
val localProperties = Properties().apply {
    val file = rootProject.file("local.properties")
    if (file.exists()) file.inputStream().use { load(it) }
}
val newsProvider: String = (
    localProperties.getProperty("NEWS_PROVIDER")
        ?: System.getenv("NEWS_PROVIDER")
        ?: "gdelt"
).lowercase(Locale.ROOT)
require(newsProvider == "gdelt" || newsProvider == "newsapi") {
    "NEWS_PROVIDER must be either gdelt or newsapi."
}
val newsApiKey: String = if (newsProvider == "newsapi") {
    localProperties.getProperty("NEWS_API_KEY") ?: System.getenv("NEWS_API_KEY") ?: ""
} else {
    ""
}
val newsProxyBaseUrl: String = localProperties.getProperty("NEWS_PROXY_BASE_URL")
    ?: System.getenv("NEWS_PROXY_BASE_URL")
    ?: ""
val mapsApiKey: String = localProperties.getProperty("MAPS_API_KEY")
    ?: System.getenv("MAPS_API_KEY")
    ?: ""

fun String.toBuildConfigLiteral(): String =
    "\"" + replace("\\", "\\\\").replace("\"", "\\\"") + "\""

// Local release signing (git-ignored keystore, for release testing only).
val keystorePropsFile = rootProject.file("keystore.properties")
val keystoreProps = Properties().apply {
    if (keystorePropsFile.exists()) keystorePropsFile.inputStream().use { load(it) }
}
val configuredStoreFilePath: String? = keystoreProps.getProperty("storeFile")?.takeIf { it.isNotBlank() }

android {
    namespace = "com.aus.gemini01"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        applicationId = "com.aus.gemini01"
        minSdk = 31
        targetSdk = 37
        versionCode = 3
        versionName = "1.0.2-dev"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        buildConfigField("String", "NEWS_API_KEY", newsApiKey.toBuildConfigLiteral())
        buildConfigField("String", "NEWS_PROVIDER", newsProvider.toBuildConfigLiteral())
        buildConfigField("String", "NEWS_PROXY_BASE_URL", newsProxyBaseUrl.toBuildConfigLiteral())
        buildConfigField("boolean", "MAPS_API_KEY_CONFIGURED", mapsApiKey.isNotBlank().toString())
        manifestPlaceholders["GOOGLE_MAPS_API_KEY"] = mapsApiKey
    }

    signingConfigs {
        create("release") {
            if (configuredStoreFilePath != null) {
                storeFile = rootProject.file(configuredStoreFilePath)
                storePassword = keystoreProps.getProperty("storePassword")
                keyAlias = keystoreProps.getProperty("keyAlias")
                keyPassword = keystoreProps.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            // Distributed builds use the keyless provider unless the optional proxy is configured.
            // Never embed the local NewsAPI development credential or Maps key in a release APK.
            buildConfigField("String", "NEWS_API_KEY", "\"\"")
            buildConfigField("String", "NEWS_PROVIDER", "\"gdelt\"")
            buildConfigField("boolean", "MAPS_API_KEY_CONFIGURED", "false")
            manifestPlaceholders["GOOGLE_MAPS_API_KEY"] = ""
            // Only attach release signing when a valid local keystore path is configured.
            if (configuredStoreFilePath != null) {
                signingConfig = signingConfigs.getByName("release")
            }
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "src/main/proguard/proguard-rules.pro"
            )
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }

    testOptions {
        unitTests.isIncludeAndroidResources = true
    }
}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

dependencies {
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.extended)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.firebase.ai)
    implementation(libs.firebase.appcheck.playintegrity)
    implementation(libs.firebase.installations)
    implementation(libs.play.services.tasks)
    debugImplementation(libs.firebase.appcheck.debug)
    implementation(libs.retrofit)
    implementation(libs.retrofit.serialization)
    implementation(libs.coil.compose)
    implementation(libs.coil.network.okhttp)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.room.runtime)
    implementation(libs.room.ktx)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.androidx.work.runtime.ktx)
    implementation(libs.androidx.core.splashscreen)
    implementation(libs.maps.compose)
    implementation(libs.play.services.maps)
    implementation(libs.androidx.adaptive)
    implementation(libs.androidx.adaptive.layout)
    implementation(libs.androidx.adaptive.navigation)
    implementation(libs.androidx.browser)
    ksp(libs.room.compiler)
    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    testImplementation(libs.room.testing)
    testImplementation(libs.androidx.junit)
    testImplementation(platform(libs.androidx.compose.bom))
    testImplementation(libs.androidx.compose.ui.test.junit4)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.room.testing)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
    debugImplementation(libs.androidx.compose.ui.tooling)
}
