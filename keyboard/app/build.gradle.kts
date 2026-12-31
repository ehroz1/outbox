import java.util.Properties
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.baselineprofile)
}

val utf8GradleProps = Properties().apply {
    val f = rootProject.file("gradle.properties")
    if (f.isFile) f.bufferedReader(Charsets.UTF_8).use(::load)
}
val appName = gradle.startParameter.projectProperties["APP_NAME"]
    ?: utf8GradleProps.getProperty("APP_NAME")
    ?: "Тез"
val appId = providers.gradleProperty("APP_ID").orElse("com.ehroz.keyboard").get()
val mavenMirrorUrl = providers.gradleProperty("MAVEN_MIRROR_URL").orElse("").get()

val keystorePropsFile = rootProject.file("keystore.properties")
val keystoreProps = Properties().apply {
    if (keystorePropsFile.isFile) {
        keystorePropsFile.inputStream().use(::load)
    }
}

val copyLicensesAsset by tasks.registering(Copy::class) {
    from(rootProject.file("LICENSES.md"))
    into(layout.buildDirectory.dir("generated/licenseAssets"))
}

android {
    namespace = appId
    compileSdk = 36

    defaultConfig {
        applicationId = appId
        minSdk = 26
        targetSdk = 36
        versionCode = 1
        versionName = "0.1.0-stage1"

        resValue("string", "app_name", appName)
        buildConfigField("String", "APP_NAME", "\"${appName.replace("\"", "\\\"")}\"")
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    signingConfigs {
        if (keystorePropsFile.isFile) {
            create("release") {
                storeFile = rootProject.file(keystoreProps.getProperty("storeFile"))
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
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            signingConfig = if (keystorePropsFile.isFile) {
                signingConfigs.getByName("release")
            } else {
                // Тестовая сборка: подписывается debug-ключом, если нет keystore.properties.
                signingConfigs.getByName("debug")
            }
        }
        debug {
            applicationIdSuffix = ".debug"
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    sourceSets {
        getByName("main") {
            assets.srcDir(layout.buildDirectory.dir("generated/licenseAssets"))
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    lint {
        error += "DrawAllocation"
        abortOnError = true
        checkReleaseBuilds = true
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }

    testOptions {
        unitTests {
            isIncludeAndroidResources = true
            all {
                if (mavenMirrorUrl.isNotBlank()) {
                    it.systemProperty("robolectric.dependency.repo.url", mavenMirrorUrl)
                }
            }
        }
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

baselineProfile {
    // Генерация профиля требует подключённого устройства: запускается вручную через :app:generateBaselineProfile.
    // Обычные release-сборки используют готовый app/src/main/baseline-prof.txt.
    automaticGenerationDuringBuild = false
}

tasks.named("preBuild") {
    dependsOn(copyLicensesAsset)
}

dependencies {
    implementation(project(":core"))
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.profileinstaller)
    debugImplementation(libs.androidx.compose.ui.tooling)

    baselineProfile(project(":benchmark"))

    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
}
