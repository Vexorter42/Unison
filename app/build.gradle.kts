import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import java.util.Properties

// Signing configuration stays outside the repository and can be shared by separate worktrees.
val signingPropertiesFile = System.getenv("UNISON_SIGNING_CONFIG")?.let(::file)
    ?: rootProject.file("keystore.properties")
val keystoreProps = Properties().apply {
    signingPropertiesFile.takeIf { it.exists() }?.inputStream()?.use { load(it) }
}
val vkTestClientSecret = Properties().apply {
    rootProject.file("local.properties").takeIf { it.exists() }?.inputStream()?.use { load(it) }
}.getProperty("vk.testClientSecret", "").also { require(it.matches(Regex("[A-Za-z0-9]*"))) }

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
    id("com.google.devtools.ksp")
}

android {
    namespace = "com.musichub"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.musichub"
        minSdk = 26
        targetSdk = 36
        versionCode = 28
        versionName = "0.5.7"
        // Откуда приложение берёт OTA-обновления (GitHub Releases)
        buildConfigField("String", "UPDATE_REPO", "\"Vexorter42/Unison\"")
        buildConfigField("String", "VK_TEST_CLIENT_SECRET", "\"$vkTestClientSecret\"")
    }

    signingConfigs {
        create("release") {
            if (keystoreProps.isNotEmpty()) {
                storeFile = file(keystoreProps.getProperty("storeFile"))
                storePassword = keystoreProps.getProperty("storePassword")
                keyAlias = keystoreProps.getProperty("keyAlias")
                keyPassword = keystoreProps.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".vknative"
            buildConfigField("String", "VK_TEST_CLIENT_SECRET", "\"$vkTestClientSecret\"")
        }
        release {
            isMinifyEnabled = false
            // Все релизы подписаны одним ключом — иначе OTA-обновление не встанет поверх старой версии
            signingConfig = if (keystoreProps.isNotEmpty()) signingConfigs.getByName("release") else null
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
        // NewPipe Extractor использует java.time / java.nio
        isCoreLibraryDesugaringEnabled = true
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    packaging {
        resources {
            excludes += setOf("/META-INF/{AL2.0,LGPL2.1}", "/META-INF/*.md", "/META-INF/versions/9/OSGI-INF/MANIFEST.MF")
        }
    }
}

tasks.matching { it.name == "packageRelease" }.configureEach {
    doFirst {
        check(keystoreProps.isNotEmpty()) { "Для релиза требуется конфигурация ключа подписи" }
        check(vkTestClientSecret.isNotBlank()) { "Для релиза не настроен параметр клиента ВК" }
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2026.03.01")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.compose.ui:ui-tooling-preview")
    debugImplementation("androidx.compose.ui:ui-tooling")

    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.9.1")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.9.1")
    implementation("androidx.navigation:navigation-compose:2.9.0")
    implementation("androidx.datastore:datastore-preferences:1.1.7")
    implementation("androidx.webkit:webkit:1.12.1")
    implementation("androidx.palette:palette-ktx:1.0.0")

    val media3 = "1.10.1"
    implementation("androidx.media3:media3-exoplayer:$media3")
    implementation("androidx.media3:media3-session:$media3")
    implementation("androidx.media3:media3-datasource-okhttp:$media3")
    implementation("androidx.media3:media3-exoplayer-hls:$media3")

    val room = "2.8.4"
    implementation("androidx.room:room-runtime:$room")
    implementation("androidx.room:room-ktx:$room")
    ksp("androidx.room:room-compiler:$room")

    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("com.squareup.okhttp3:okhttp-dnsoverhttps:4.12.0")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.9.0")
    implementation("io.coil-kt.coil3:coil-compose:3.2.0")
    implementation("io.coil-kt.coil3:coil-network-okhttp:3.2.0")

    implementation("com.github.TeamNewPipe:NewPipeExtractor:v0.26.4")

    // Liquid Glass: преломление, блики и размытие фона (https://github.com/Kyant0/AndroidLiquidGlass)
    implementation("io.github.kyant0:backdrop:1.0.6")
    implementation("io.github.kyant0:shapes:1.2.0")
    coreLibraryDesugaring("com.android.tools:desugar_jdk_libs_nio:2.1.5")

    testImplementation("junit:junit:4.13.2")
}
