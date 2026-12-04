import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
    alias(libs.plugins.androidx.room)
}

val localProperties = Properties().apply {
    val localFile = rootProject.file("local.properties")
    if (localFile.isFile) localFile.inputStream().use { load(it) }
}

fun localValue(key: String): String = localProperties.getProperty(key, System.getenv(key).orEmpty())
    .replace("\\", "\\\\").replace("\"", "\\\"")

android {
    namespace = "com.xinghai.starlog"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        applicationId = "com.xinghai.superlog"
        minSdk = 34
        targetSdk = 37
        versionCode = 7
        versionName = "1.6"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        buildConfigField("String", "IFLYTEK_APP_ID", "\"${localValue("DEEPSEEK_IFLYTEK_APP_ID")}\"")
        buildConfigField("String", "IFLYTEK_API_KEY", "\"${localValue("DEEPSEEK_IFLYTEK_API_KEY")}\"")
        buildConfigField("String", "IFLYTEK_API_SECRET", "\"${localValue("DEEPSEEK_IFLYTEK_API_SECRET")}\"")
    }

    val releaseKeystore = rootProject.file(".signing/superlog-release.jks")
    val releasePasswordFile = rootProject.file(".signing/password.txt")
    val releasePassword = releasePasswordFile.takeIf { it.isFile }?.readText()?.trim()
        ?: System.getenv("SUPERLOG_RELEASE_KEY_PASSWORD")
    val hasReleaseSigning = releaseKeystore.isFile && !releasePassword.isNullOrBlank()
    signingConfigs {
        if (hasReleaseSigning) {
            create("releaseLocal") {
                storeFile = releaseKeystore
                storePassword = releasePassword
                keyAlias = "superlog-release"
                keyPassword = releasePassword
            }
        }
    }

    buildTypes {
        release {
            if (hasReleaseSigning) signingConfig = signingConfigs.getByName("releaseLocal")
            optimization {
                enable = true
            }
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
}

room {
    schemaDirectory("$projectDir/schemas")
}

dependencies {
    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.compose.material.icons.extended)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.compose.material3)
    implementation(libs.markdown.renderer)
    implementation(libs.okhttp)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    testImplementation(libs.junit)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.androidx.junit)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
    debugImplementation(libs.androidx.compose.ui.tooling)
}
