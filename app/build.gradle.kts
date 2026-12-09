plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
}

/**
 * 固定签名配置 —— 保证每次构建的 APK 签名一致，可以覆盖安装升级。
 *
 * 优先级：
 * 1. 环境变量（CI 从 GitHub Secrets 注入）
 * 2. keystore/literpan-release.p12（本地已有文件时直接使用）
 * 3. 都没有则退回 debug 签名（仅用于临时调试，**不能覆盖已安装的正式包**）
 *
 * 关键：签名一旦固定就不能换，否则已装用户必须卸载重装。
 * 证书 SHA-256 指纹应记录在 docs/SIGNING.md 里，每次发布核对。
 */
val keystoreFile: File? = run {
    val envPath = System.getenv("SIGNING_KEYSTORE_PATH")
    when {
        !envPath.isNullOrBlank() && File(envPath).exists() -> File(envPath)
        File(rootProject.projectDir, "keystore/literpan-release.p12").exists() ->
            File(rootProject.projectDir, "keystore/literpan-release.p12")
        else -> null
    }
}

val keystorePassword: String? =
    System.getenv("SIGNING_STORE_PASSWORD")?.takeIf { it.isNotBlank() }
        ?: File(rootProject.projectDir, "keystore/password.txt")
            .takeIf { it.exists() }
            ?.readText()?.trim()?.takeIf { it.isNotBlank() }

val keystoreAlias: String = System.getenv("SIGNING_KEY_ALIAS")?.takeIf { it.isNotBlank() }
    ?: "literpan"

val canSign: Boolean = keystoreFile != null && keystorePassword != null

android {
    namespace = "top.literpan.app"
    compileSdk = 35

    defaultConfig {
        applicationId = "top.literpan.app"
        minSdk = 26
        targetSdk = 35
        // 每次发版递增，Android 靠它判断新旧
        versionCode = 42
        versionName = "1.4.9"
    }

    signingConfigs {
        if (canSign) {
            create("release") {
                storeFile = keystoreFile
                storePassword = keystorePassword
                keyAlias = keystoreAlias
                keyPassword = keystorePassword
                // 签名方案全开，兼容各种 Android 版本
                enableV1Signing = true
                enableV2Signing = true
                enableV3Signing = true
                enableV4Signing = true
            }
        }
    }

    buildTypes {
        release {
            // release 包经 R8 优化 + Compose 编译优化，运行显著比 debug 流畅
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            if (canSign) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
        debug {
            // debug 不做优化，性能和体积都明显劣于 release，仅供开发调试
            isMinifyEnabled = false
            if (canSign) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        compose = true
        // CrashLogger 需要读取版本号
        buildConfig = true
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.activity.compose)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.extended)
    debugImplementation(libs.androidx.compose.ui.tooling)

    implementation(libs.androidx.navigation.compose)

    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)

    implementation(libs.androidx.datastore.preferences)
    implementation(libs.androidx.security.crypto)

    implementation(libs.okhttp)
    implementation(libs.okhttp.logging)
    implementation(libs.moshi)
    implementation(libs.moshi.kotlin)

    implementation(libs.media3.exoplayer)
    implementation(libs.media3.exoplayer.hls)
    implementation(libs.media3.ui)
    implementation(libs.media3.common)

    implementation(libs.coil.compose)
    implementation(libs.kotlinx.coroutines.android)

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.9.0")
    // JVM 单测里 XmlPullParserFactory 需要具体实现，Android 运行时自带
    testImplementation(libs.kxml2)
    // JVM 单测里 org.json 是 stub，需要真实现
    testImplementation("org.json:json:20240303")
}

// Room 导出 schema，便于核对迁移是否正确
ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}
