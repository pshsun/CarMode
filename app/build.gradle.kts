plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.carmode.app"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.carmode.app"
        minSdk = 26
        targetSdk = 35
        // GitHub 빌드 번호로 버전을 올려서, 앱 안 업데이트가 새 버전을 알아보게 함
        val build = (System.getenv("BUILD_NUMBER") ?: "1").toInt()
        versionCode = build
        versionName = "1.$build"
        // 앞차 인식 라이브러리: 휴대폰(64/32비트)과 에뮬레이터용만 넣어 용량을 줄임
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a", "x86_64") }
    }

    // 인식 모델은 압축하지 않아야 바로 읽을 수 있음
    androidResources { noCompress += "tflite" }

    // 항상 같은 서명키로 빌드해서, 새 버전을 지우지 않고 덮어 설치할 수 있게 합니다.
    signingConfigs {
        create("shared") {
            storeFile = file("carmode.keystore")
            storePassword = "carmode"
            keyAlias = "carmode"
            keyPassword = "carmode"
        }
    }

    buildTypes {
        debug {
            signingConfig = signingConfigs.getByName("shared")
        }
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("shared")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    testOptions {
        unitTests.isReturnDefaultValues = true
    }
}

dependencies {
    val camerax = "1.3.4"
    implementation("androidx.camera:camera-core:$camerax")
    implementation("androidx.camera:camera-camera2:$camerax")
    implementation("androidx.camera:camera-lifecycle:$camerax")
    implementation("androidx.camera:camera-video:$camerax")
    implementation("androidx.lifecycle:lifecycle-service:2.8.7")
    implementation("androidx.core:core:1.13.1")
    implementation("com.google.mediapipe:tasks-vision:0.10.14")
    testImplementation("junit:junit:4.13.2")
}
