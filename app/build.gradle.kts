plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
}

android {
    namespace = "com.badrabbit.smartwallet"
    compileSdk {
        version = release(37) {
            minorApiLevel = 2
        }
    }

    defaultConfig {
        applicationId = "com.badrabbit.smartwallet"
        minSdk = 31
        targetSdk = 37
        // Номер сборки приходит из CI и растёт с каждым выпуском, чтобы телефон видел обновление.
        val buildNumber = System.getenv("BUILD_NUMBER")?.toIntOrNull() ?: 1
        // Два канала выпуска: бета (с режимом отладки в настройках) и стабильный (без него).
        // Имя пакета и подпись общие, так что одна версия ставится поверх другой без потери данных.
        val beta = System.getenv("RELEASE_CHANNEL") != "stable"
        versionCode = buildNumber
        versionName = "1.0.$buildNumber" + if (beta) "-beta" else ""
        buildConfigField("boolean", "BETA", beta.toString())
        // Нативные библиотеки (шифрование базы, распознавание текста) кладём только для 64-битных
        // ARM-телефонов: других среди современных Android-телефонов нет, а APK выходит вдвое легче.
        ndk { abiFilters += "arm64-v8a" }
    }

    // Постоянный ключ подписи приходит из окружения (секреты CI). Без него сборка
    // подписывается обычным отладочным ключом, так что локально ничего настраивать не надо.
    val keystorePath = System.getenv("SIGNING_KEYSTORE_FILE")?.takeIf { it.isNotBlank() }
    val permanent = keystorePath?.let { path ->
        signingConfigs.create("permanent") {
            storeFile = file(path)
            storePassword = System.getenv("SIGNING_STORE_PASSWORD")
            keyAlias = System.getenv("SIGNING_KEY_ALIAS")
            keyPassword = System.getenv("SIGNING_KEY_PASSWORD")
        }
    }

    buildTypes {
        debug {
            if (permanent != null) signingConfig = permanent
        }
        release {
            isMinifyEnabled = false
            if (permanent != null) signingConfig = permanent
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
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
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.biometric)
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.material3)
    implementation(libs.compose.ui.tooling.preview)
    implementation(libs.room.runtime)
    implementation(libs.room.ktx)
    ksp(libs.room.compiler)
    implementation(libs.sqlcipher)
    implementation(libs.tesseract)
    implementation(libs.pdfbox)
    implementation(libs.mlkit.genai.prompt)
    implementation(libs.coroutines.android)

    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.core)
    testImplementation(libs.coroutines.test)
    testImplementation(platform(libs.compose.bom))
    testImplementation(libs.compose.ui.test.junit4)
    debugImplementation(libs.compose.ui.test.manifest)
}

// Спека §11/§14: у приложения не должно быть доступа в сеть. Проверяем итоговый (слитый)
// манифест каждой сборки — на случай, если разрешение притащит какая-нибудь библиотека.
androidComponents {
    onVariants { variant ->
        val check = tasks.register<VerifyNoNetworkTask>("verify${variant.name.replaceFirstChar { it.uppercase() }}NoNetwork") {
            mergedManifest.set(variant.artifacts.get(com.android.build.api.artifact.SingleArtifact.MERGED_MANIFEST))
        }
        tasks.matching { it.name == "assemble${variant.name.replaceFirstChar { it.uppercase() }}" }
            .configureEach { dependsOn(check) }
    }
}

abstract class VerifyNoNetworkTask : DefaultTask() {
    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val mergedManifest: RegularFileProperty

    @TaskAction
    fun verify() {
        val text = mergedManifest.get().asFile.readText()
        val forbidden = listOf("android.permission.INTERNET", "android.permission.ACCESS_NETWORK_STATE")
            .filter { text.contains("\"$it\"") }
        if (forbidden.isNotEmpty()) {
            throw GradleException("В манифесте есть сетевые разрешения: $forbidden. По спеке их быть не должно.")
        }
    }
}
