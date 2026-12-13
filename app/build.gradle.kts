plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "dev.torbridge.vpn"
    compileSdk = 34

    defaultConfig {
        applicationId = "dev.torbridge.vpn"
        minSdk = 29
        targetSdk = 34
        versionCode = 1
        versionName = "1.0"

        ndk {
            (project.findProperty("abi") as String?)?.split(",")?.let { abiFilters.addAll(it) }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    buildFeatures {
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlin {
        compilerOptions {
            jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
        }
    }

    packaging {
        resources.excludes += "META-INF/*"
        jniLibs {
            useLegacyPackaging = true
        }
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("com.google.android.material:material:1.12.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.4")
    implementation("androidx.viewpager2:viewpager2:1.1.0")
    implementation("androidx.fragment:fragment-ktx:1.8.4")
    implementation("androidx.recyclerview:recyclerview:1.3.2")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")

    // Tor 0.4.9.18 (libtor.so + jtorctl). https://github.com/guardianproject/tor-android
    implementation("info.guardianproject:tor-android:0.4.9.5")

    // obfs4 / snowflake pluggable transports. https://github.com/tladesignz/IPtProxy
    implementation("com.netzarchitekten:IPtProxy:5.10.0")

    // tun2socks. Download hev-socks5-tunnel.aar from
    // https://github.com/heiher/hev-socks5-tunnel/releases into app/libs/
    implementation(files("libs/hev-socks5-tunnel-2.21.0.aar"))
}
