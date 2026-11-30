plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "com.javis.tokenmonitor.remote"
    compileSdk {
        version = release(36) {
            minorApiLevel = 1
        }
    }

    defaultConfig {
        applicationId = "com.javis.tokenmonitor.remote"
        minSdk = 26
        targetSdk = 36
        versionCode = 4
        versionName = "0.4.0"
        manifestPlaceholders["xiaomiAppId"] = (findProperty("XIAOMI_APP_ID") as String?).orEmpty()
    }

    buildTypes {
        debug {
            manifestPlaceholders["xiaomiDebug"] = "true"
        }
        release {
            isMinifyEnabled = false
            manifestPlaceholders["xiaomiDebug"] = "false"
            // Left unsigned (app-release-unsigned.apk): android/scripts/build-release.sh
            // signs it with the release key using apksigner, so no keystore password ever
            // reaches Gradle, and no debug-signed APK ends up at the release path.
            signingConfig = null
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

// Picking English in the in-app language setting makes the app's locale list [en,
// <system languages>]. Android tries every listed locale before the unqualified
// res/values, so without a values-en folder a Chinese or Japanese phone would match
// values-zh-rCN or values-ja first and never show English. Generate values-en from
// res/values at build time instead of keeping a second copy of every string.
abstract class EnglishStrings : DefaultTask() {
    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val source: RegularFileProperty

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @TaskAction
    fun generate() {
        val target = outputDir.get().dir("values-en").asFile
        target.mkdirs()
        // Untranslatable strings (language names) stay only in res/values. This line filter
        // assumes each translatable="false" entry sits on one line, as they do today.
        val lines = source.get().asFile.readLines().filterNot { "translatable=\"false\"" in it }
        target.resolve("strings.xml").writeText(lines.joinToString("\n", postfix = "\n"))
    }
}

androidComponents {
    onVariants { variant ->
        // One task per variant: AGP gives each variant's generated folder its own path.
        val task = tasks.register<EnglishStrings>("englishStrings${variant.name.replaceFirstChar(Char::uppercase)}") {
            source.set(layout.projectDirectory.file("src/main/res/values/strings.xml"))
        }
        variant.sources.res?.addGeneratedSourceDirectory(task, EnglishStrings::outputDir)
    }
}

dependencies {
    implementation(project(":core"))
    implementation(platform(libs.compose.bom))
    implementation(libs.activity.compose)
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.graphics)
    implementation(libs.compose.material3)
    implementation(libs.compose.ui.tooling.preview)
    implementation(libs.lifecycle.runtime.compose)
    implementation(libs.lifecycle.viewmodel.compose)
    implementation(libs.core.ktx)
    implementation(libs.okhttp)
    implementation(libs.security.crypto)
    implementation(libs.datastore)
    implementation(libs.work)
    implementation(libs.glance.appwidget)
    implementation(libs.glance.material3)
    implementation(libs.coroutines.android)
    debugImplementation(libs.compose.ui.tooling)
}
