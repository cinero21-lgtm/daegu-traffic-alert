plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.devtools.ksp")
}

if (file("google-services.json").exists()) {
    apply(plugin = "com.google.gms.google-services")
}

android {
    namespace = "com.daegu.trafficalert"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.daegu.trafficalert"
        minSdk = 26
        targetSdk = 35
        // 빌드번호는 android/build-number.txt 단일 소스 (scripts/release-android.sh 가 자동 증가)
        val buildNo = rootProject.file("build-number.txt").takeIf { it.exists() }?.readText()?.trim()?.toIntOrNull() ?: 1
        versionCode = buildNo
        versionName = "0.3.$buildNo"

        val kakaoKey = System.getenv("KAKAO_MAP_APP_KEY") ?: ""
        val backendUrl = System.getenv("DAEGU_BACKEND_URL") ?: ""
        val itsApiKey = System.getenv("ITS_API_KEY") ?: ""
        val googleMapsKey = System.getenv("GOOGLE_MAPS_API_KEY") ?: ""
        manifestPlaceholders["KAKAO_MAP_APP_KEY"] = kakaoKey
        buildConfigField("String", "KAKAO_MAP_APP_KEY", "\"$kakaoKey\"")
        buildConfigField("String", "BACKEND_BASE_URL", "\"$backendUrl\"")
        buildConfigField("String", "DEFAULT_ITS_API_KEY", "\"$itsApiKey\"")
        buildConfigField("String", "DEFAULT_GOOGLE_MAPS_API_KEY", "\"$googleMapsKey\"")
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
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

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

dependencies {
    implementation(project(":core-domain"))

    implementation(platform("androidx.compose:compose-bom:2024.10.01"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.6")
    implementation("androidx.navigation:navigation-compose:2.8.3")

    // 로컬 캐시(Room + DataStore)
    implementation("androidx.room:room-runtime:2.7.1")
    implementation("androidx.room:room-ktx:2.7.1")
    ksp("androidx.room:room-compiler:2.7.1")
    implementation("androidx.datastore:datastore-preferences:1.1.1")

    // 홈 위젯(Glance) & 백그라운드 보조(WorkManager)
    implementation("androidx.glance:glance-appwidget:1.1.1")
    implementation("androidx.work:work-runtime-ktx:2.9.1")

    // Firebase (FCM + Firestore)
    implementation(platform("com.google.firebase:firebase-bom:33.5.1"))
    implementation("com.google.firebase:firebase-messaging-ktx")
    implementation("com.google.firebase:firebase-firestore-ktx")

    // 위치 서비스 (FusedLocationProviderClient)
    implementation("com.google.android.gms:play-services-location:21.3.0")

    // 카카오맵 Android SDK
    implementation("com.kakao.maps.open:android:2.11.9")

    testImplementation(kotlin("test"))
}
