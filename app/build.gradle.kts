import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

val gitCommit: String = runCatching {
    providers.exec { commandLine("git", "rev-parse", "--short", "HEAD") }
        .standardOutput.asText.get().trim()
}.getOrElse { "（未知）" }

val appVersionName: String = providers.gradleProperty("appVersionName").orNull ?: "1.0"
val appVersionCode: Int = providers.gradleProperty("appVersionCode").orNull?.toIntOrNull() ?: 1

val buildTime: String = LocalDateTime.now()
    .format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"))

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "com.mg4.sentrykeeper"
    compileSdk = 37

    defaultConfig {
        applicationId = "com.mg4.sentrykeeper"
        // minSdk 只是安装门槛：代码只用 API 26+ 的东西，28 更宽容
        minSdk = 28
        // 车机是 Android 11 / SDK 30：不要升到 31+，会引入前台服务类型、通知权限等新行为
        targetSdk = 30
        versionCode = appVersionCode
        versionName = appVersionName

        // 「关于」弹窗展示用：构建时间 + git 短哈希（配置期注入）
        buildConfigField("String", "BUILD_TIME", "\"$buildTime\"")
        buildConfigField("String", "GIT_COMMIT", "\"$gitCommit\"")
    }

    signingConfigs {
        // 公开签名密钥（alias androiddebugkey / 口令 android）：入库在 app/keystore/public.keystore，
        // 只为让增量更新能装上，不构成任何身份证明
        create("debugKey") {
            storeFile = rootProject.file("app/keystore/public.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }

    buildTypes {
        debug {
            isDebuggable = true
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
            isDebuggable = false
            signingConfig = signingConfigs.getByName("debugKey")
            // 目标车机 ro.product.cpu.abi=arm64-v8a；release 只带这一个 ABI。
            // debug 不过滤，保留 x86_64 便于模拟器开发。
            ndk {
                abiFilters += "arm64-v8a"
            }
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

    packaging {
        resources {
            excludes += setOf("/META-INF/AL2.0", "/META-INF/LGPL2.1")
        }
    }

    lint {
        abortOnError = true
        checkReleaseBuilds = false
        // 车机 targetSdk 必须保持 30；这不是 Google Play 分发应用。
        disable += "ExpiredTargetSdkVersion"
    }
}

dependencies {
    implementation(platform(libs.androidx.compose.bom))

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.viewmodel.ktx)
    implementation(libs.androidx.lifecycle.service)

    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.extended)
    implementation(libs.androidx.compose.ui.tooling.preview)

    implementation(libs.androidx.datastore.preferences)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.okio)
    implementation(libs.kotlinx.coroutines.android)

    debugImplementation(libs.androidx.compose.ui.tooling)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
}
