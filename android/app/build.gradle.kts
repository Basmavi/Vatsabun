plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

// Sunucu adresi ve iletişim e-postası derleme sırasında verilebilir:
//   gradle assembleDebug -PSERVER_URL=https://alan-adin.duckdns.org -PCONTACT_EMAIL=ben@ornek.com
fun prop(name: String, default: String): String =
    (project.findProperty(name) as String?)?.trim()?.takeIf { it.isNotEmpty() } ?: default

android {
    namespace = "com.vatsabun.app"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.vatsabun.app"
        minSdk = 26
        targetSdk = 34
        // Zamana bağlı: workflow sayacı sıfırlansa bile sürüm kodu hep artar (aksi halde "paket geçersiz" / düşürme hatası olur)
        versionCode = (System.currentTimeMillis() / 60000L).toInt()
        versionName = "2.9.1"
        // yalnız gerçek telefon mimarileri; Firefox motoru 64 bit ARM için
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") }
        buildConfigField("String", "DEFAULT_SERVER_URL", "\"${prop("SERVER_URL", "https://vatsabun.example.com")}\"")
        buildConfigField("int", "BUILD_NUMBER", prop("BUILD_NUMBER", "1"))
        buildConfigField("String", "KLIPY_KEY", "\"${prop("KLIPY_KEY", "")}\"")
        buildConfigField("String", "GITHUB_REPO", "\"${prop("GITHUB_REPO", "")}\"")
        buildConfigField("String", "CONTACT_EMAIL", "\"${prop("CONTACT_EMAIL", "")}\"")
    }

    // Sabit imza anahtarı: her derlemede aynı imza olsun ki yeni APK eskisinin üstüne güncelleme olarak kurulsun.
    signingConfigs {
        getByName("debug") {
            storeFile = file("vatsabun-debug.jks")
            storePassword = "vatsabun123"
            keyAlias = "vatsabun"
            keyPassword = "vatsabun123"
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
        // yerel kütüphaneler APK içinde sıkıştırılsın, indirme küçülsün
        jniLibs {
            useLegacyPackaging = true
        }
    }
}

// GeckoView daha yeni bir Kotlin kütüphanesi ister; derleyiciyle uyumlu kalsın diye sürüm sabitlenir
configurations.all {
    resolutionStrategy {
        force(
            "org.jetbrains.kotlin:kotlin-stdlib:2.0.21",
            "org.jetbrains.kotlin:kotlin-stdlib-jdk7:2.0.21",
            "org.jetbrains.kotlin:kotlin-stdlib-jdk8:2.0.21",
        )
    }
}

dependencies {
    // Firefox'un sayfa motoru (HTML dosyaları için). 153, bu derleme araçlarıyla uyumlu en yeni sürüm.
    implementation("org.mozilla.geckoview:geckoview-arm64-v8a:153.0.20260810162159")
    val composeBom = platform("androidx.compose:compose-bom:2024.10.01")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("com.journeyapps:zxing-android-embedded:4.3.0")  // QR tarama
    for (m in listOf("camera-camera2", "camera-lifecycle", "camera-video", "camera-view")) {
        implementation("androidx.camera:$m:1.3.4")  // yuvarlak video mesajı
    }
    // CameraX ListenableFuture döndürür; bu sınıf derleme sırasında da görünsün diye Guava açıkça eklenir
    implementation("com.google.guava:guava:33.3.1-android")
    implementation("com.google.zxing:core:3.5.3")                    // QR üretme
    // GeckoView kendi içinde org.webrtc taşıyor; çakışmasın diye paket adı livekit.org.webrtc olan sürüm
    implementation("io.github.webrtc-sdk:android-prefixed:144.7559.15")  // sesli/görüntülü arama (WebRTC)
    implementation("io.coil-kt:coil-compose:2.7.0")  // görsel/GIF gösterimi
    implementation("io.coil-kt:coil-gif:2.7.0")
    implementation("com.github.luben:zstd-jni:1.5.6-4@aar")  // G5B zstd katmanı
}
