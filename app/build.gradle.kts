plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.purposegate"
    compileSdk = 37

    defaultConfig {
        applicationId = "com.purposegate"
        minSdk = 33
        targetSdk = 37
        // 版本变化会让桌面重新读取图标，换图标后不需要用户手动删掉再添加桌面快捷方式。
        versionCode = 7
        versionName = "2.2.0"
    }

    buildTypes {
        debug {
            ndk.abiFilters += listOf("arm64-v8a", "x86_64")
        }

        create("device") {
            ndk.abiFilters += "arm64-v8a"
            signingConfig = signingConfigs.getByName("debug")
            matchingFallbacks += listOf("release")
            optimization {
                enable = true
            }
        }

        release {
            ndk.abiFilters += "arm64-v8a"
            optimization {
                enable = true
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }
    testOptions { unitTests.isIncludeAndroidResources = true }
    buildFeatures {
        compose = true
        buildConfig = true
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.11.0")
    implementation("org.lsposed.hiddenapibypass:hiddenapibypass:6.2")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.11.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel-ktx:2.11.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")
    implementation("androidx.compose.ui:ui:1.12.0")
    implementation("androidx.compose.ui:ui-tooling-preview:1.12.0")
    implementation("androidx.compose.foundation:foundation:1.12.0")
    implementation("androidx.compose.material:material-icons-core:1.7.8")
    implementation("androidx.compose.material:material-ripple:1.12.0")
    implementation("androidx.compose.material3:material3:1.5.0-beta01")
    implementation("sh.calvin.reorderable:reorderable:3.1.0")
    implementation("io.github.suqi8.coui.kmp:coui-ui:2.1.0")
    implementation("io.github.suqi8.coui.kmp:coui-blur-android:2.1.0")
    implementation("top.yukonga.miuix.kmp:miuix-blur-android:0.9.4")
    implementation("com.amap.api:3dmap-location-search:11.3.100_loc11.3.000_sea9.8.1")
    implementation("net.jafama:jafama:2.3.2")
    implementation("org.maplibre.gl:android-sdk:13.4.0")
    implementation("androidx.work:work-runtime-ktx:2.12.0")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("com.materialkolor:material-kolor:4.1.1")
    implementation("androidx.appcompat:appcompat:1.6.1")
    implementation("androidx.drawerlayout:drawerlayout:1.1.1")
    testImplementation("junit:junit:4.13.2")
    testImplementation("androidx.compose.ui:ui-test-junit4:1.12.0")
    testImplementation("org.robolectric:robolectric:4.17")
    debugImplementation("androidx.compose.ui:ui-tooling:1.12.0")
    debugImplementation("androidx.compose.ui:ui-test-manifest:1.12.0")
}

kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_21) } }
layout.buildDirectory.set(file("build-upgraded"))
