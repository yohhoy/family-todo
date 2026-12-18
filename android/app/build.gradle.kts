import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

// google-services.json はリポジトリに入れない（.gitignore 済み）。
// 置いたときだけ Google Services プラグインを適用し、無くてもビルドだけは通るようにする。
if (file("google-services.json").exists()) {
    apply(plugin = "com.google.gms.google-services")
} else {
    logger.warn("app/google-services.json がありません。エミュレータ用の設定でない限り Firebase は動きません（手順書7章）。")
}

/** android/local.properties（コミットしない）から値を読む */
val localProps = Properties().apply {
    rootProject.file("local.properties").takeIf { it.exists() }?.inputStream()?.use { load(it) }
}

/** 設定値。コマンドの -P で渡した値を優先し、無ければ local.properties から読む */
fun setting(name: String, default: String): String =
    (project.findProperty(name) as String?) ?: localProps.getProperty(name, default)

/** android/keystore.properties（コミットしない）。リリース署名の設定 */
val keystoreProps = Properties().apply {
    rootProject.file("keystore.properties").takeIf { it.exists() }?.inputStream()?.use { load(it) }
}

android {
    namespace = "jp.yoh.android.familytodo"
    // 最新の AndroidX が Android 37.1 以上でのコンパイルを要求する
    compileSdk {
        version = release(37) {
            minorApiLevel = 2
        }
    }

    defaultConfig {
        // 配布後は変えない（設計書14章）
        applicationId = "jp.yoh.android.familytodo"
        // 家族の端末は Android 17 以降に限る
        minSdk = 37
        targetSdk = 37
        versionCode = 1
        versionName = "0.1.0"

        // Workers の URL（例: https://family-todo-workers.xxxx.workers.dev）。local.properties の familytodo.workerBaseUrl
        buildConfigField(
            "String",
            "WORKER_BASE_URL",
            "\"${setting("familytodo.workerBaseUrl", "")}\"",
        )

        // E2E テスト（src/androidTest）。テストごとにアプリのデータを消してから始める
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        testInstrumentationRunnerArguments["clearPackageData"] = "true"
    }

    testOptions {
        execution = "ANDROIDX_TEST_ORCHESTRATOR"
    }

    signingConfigs {
        if (keystoreProps.getProperty("storeFile") != null) {
            create("release") {
                storeFile = rootProject.file(keystoreProps.getProperty("storeFile"))
                storePassword = keystoreProps.getProperty("storePassword")
                keyAlias = keystoreProps.getProperty("keyAlias")
                keyPassword = keystoreProps.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        debug {
            // local.properties に familytodo.useFirebaseEmulators=true と書いたときだけ、
            // 手元の Firebase エミュレータ（adb reverse した 127.0.0.1）につなぐ
            buildConfigField(
                "boolean",
                "USE_FIREBASE_EMULATORS",
                setting("familytodo.useFirebaseEmulators", "false").toBoolean().toString(),
            )
        }
        release {
            buildConfigField("boolean", "USE_FIREBASE_EMULATORS", "false")
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("release")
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
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    debugImplementation(libs.androidx.compose.ui.tooling)

    // ウィジェット
    implementation(libs.androidx.glance.appwidget)
    implementation(libs.androidx.glance.material3)

    // 端末内の保存と、通知後・定期の取得
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.androidx.work.runtime.ktx)

    // Googleサインイン（Credential Manager）
    implementation(libs.androidx.credentials)
    implementation(libs.androidx.credentials.play.services.auth)
    implementation(libs.googleid)

    // Firebase
    implementation(platform(libs.firebase.bom))
    implementation(libs.firebase.auth)
    implementation(libs.firebase.firestore)
    implementation(libs.firebase.messaging)
    implementation(libs.firebase.installations)
    implementation(libs.kotlinx.coroutines.play.services)
    implementation(libs.kotlinx.serialization.json)

    // 一覧の長押しドラッグでの並べ替え
    implementation(libs.reorderable)

    testImplementation(libs.junit)

    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.uiautomator)
    androidTestImplementation(libs.androidx.glance.appwidget.testing) // ウィジェットの中身（TodoWidgetContentTest）
    androidTestImplementation(libs.androidx.test.services.storage) // スクリーンショットの保存（ScreenshotTour）
    androidTestUtil(libs.androidx.test.orchestrator)
    androidTestUtil(libs.androidx.test.services)
}
