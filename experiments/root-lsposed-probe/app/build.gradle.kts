plugins {
    id("com.android.application")
}

android {
    namespace = "io.github.community.gtp.hookprobe"
    compileSdk = 36

    defaultConfig {
        applicationId = "io.github.community.gtp.hookprobe"
        minSdk = 30
        targetSdk = 35
        versionCode = 2
        versionName = "0.3.0"
        ndk {
            abiFilters += "arm64-v8a"
        }
    }

    buildTypes {
        debug {
            isMinifyEnabled = false
        }
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures {
        prefab = true
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }


    packaging {
        jniLibs {
            useLegacyPackaging = false
        }
        resources {
            merges += "META-INF/xposed/*"
        }
    }
}

dependencies {
    compileOnly("io.github.libxposed:api:101.0.1")
    implementation("com.bytedance.android:shadowhook:1.1.1")
    testImplementation("junit:junit:4.13.2")
}
