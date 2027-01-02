plugins {
    id("com.android.application")
}
android {
    namespace = "com.manutech.universalstreamplayer"
    compileSdk = 36
    // v0.9.55 release: single-request Home provider feed fix.\n    defaultConfig {
        applicationId = "com.manutech.universalplayer.clone"
        minSdk = 23
        targetSdk = 35
        versionCode = 95
        versionName = "0.9.55"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
        isCoreLibraryDesugaringEnabled = true
    }

    val novaKeystorePath = System.getenv("NOVA_KEYSTORE_PATH")
    val novaKeystorePassword = System.getenv("NOVA_KEYSTORE_PASSWORD")
    val novaKeyAlias = System.getenv("NOVA_KEY_ALIAS")
    val novaKeyPassword = System.getenv("NOVA_KEY_PASSWORD")

    if (!novaKeystorePath.isNullOrBlank() && !novaKeystorePassword.isNullOrBlank() &&
        !novaKeyAlias.isNullOrBlank() && !novaKeyPassword.isNullOrBlank()
    ) {
        signingConfigs {
            create("novaStable") {
                storeFile = file(novaKeystorePath)
                storePassword = novaKeystorePassword
                keyAlias = novaKeyAlias
                keyPassword = novaKeyPassword
            }
        }
        buildTypes {
            getByName("debug") {
                signingConfig = signingConfigs.getByName("novaStable")
            }
            getByName("release") {
                signingConfig = signingConfigs.getByName("novaStable")
                isMinifyEnabled = false
            }
        }
    } else {
        buildTypes {
            getByName("release") {
                isMinifyEnabled = false
            }
        }
    }
}
dependencies {
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.11.0")
    implementation("androidx.work:work-runtime-ktx:2.10.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("com.google.android.material:material:1.12.0")
    implementation("androidx.media3:media3-exoplayer:1.5.1")
    implementation("androidx.media3:media3-exoplayer-hls:1.5.1")
    implementation("androidx.media3:media3-exoplayer-dash:1.5.1")
    implementation("androidx.media3:media3-exoplayer-smoothstreaming:1.5.1")
    implementation("androidx.media3:media3-exoplayer-rtsp:1.5.1")
    implementation("androidx.media3:media3-ui:1.5.1")
    // CloudStream-style poster/provider image loading with request headers.
    implementation("io.coil-kt:coil:2.7.0")
    implementation("com.google.mlkit:text-recognition:16.0.1")

    // Use the Android target, not the plain JVM target: it supplies the real
    // Android Context bridge required by CloudStream-compatible providers.
    implementation("com.lagradost.api:library-android:1.0.1")
    // Match CloudStream's Android runtime support for NewPipe NIO and legacy TLS.
    coreLibraryDesugaring("com.android.tools:desugar_jdk_libs_nio:2.1.5")
    implementation("org.conscrypt:conscrypt-android:2.5.2")
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test:core:1.6.1")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.11.0")
}
