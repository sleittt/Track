import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

/**
 * Секреты (логин/пароль АСМ ЭРА) — из secrets.properties в корне проекта.
 * Файл в .gitignore. Нет файла или ключа — пустая строка, приложение покажет «API не настроено».
 */
val secrets = Properties().apply {
    val f = rootProject.file("secrets.properties")
    if (f.exists()) f.reader(Charsets.UTF_8).use { load(it) }
}
fun secret(key: String): String =
    "\"" + (secrets.getProperty(key) ?: "").replace("\\", "\\\\").replace("\"", "\\\"") + "\""

// --- Версия APK из git ---
// versionCode = число коммитов в текущей ветке (растёт монотонно после каждого коммита).
// versionName = git describe: при наличии тегов — "v2.0" → "2.0", иначе фолбэк "<число коммитов>.0".
fun git(cmd: String): String? = try {
    ProcessBuilder("git", "-C", rootDir.absolutePath, *cmd.split(" ").toTypedArray())
        .redirectErrorStream(true)
        .start()
        .inputStream.bufferedReader().use { it.readText().trim() }
        .takeIf { it.isNotEmpty() }
} catch (e: Exception) {
    null
}

val gitCommitCount: Int = git("rev-list --count HEAD")?.toIntOrNull() ?: 1
val gitVersionName: String = run {
    val desc = git("describe --tags --always")          // напр. "v2.0" / "v2.0-1-gabc" / "7c73cbf"
    val fromTag = desc?.removePrefix("v")?.takeIf { Regex("^\\d+(\\.\\d+)+").matches(it) }
    fromTag ?: "$gitCommitCount.0"
}

android {
    namespace = "com.example.track"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        applicationId = "com.example.track"
        minSdk = 33
        targetSdk = 37
        versionCode = gitCommitCount
        versionName = gitVersionName

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        buildConfigField("String", "ERA_LOGIN", secret("era.login"))
        buildConfigField("String", "ERA_PASSWORD", secret("era.password"))
    }

    buildTypes {
        release {
            optimization {
                enable = false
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

dependencies {
    implementation(libs.androidx.ui.graphics)
    implementation(libs.osmdroid.android)
    implementation(libs.androidx.preference.ktx)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.ktx)
    implementation(libs.kotlinx.coroutines.android)
    testImplementation(libs.junit)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.androidx.junit)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
    debugImplementation(libs.androidx.compose.ui.tooling)
}