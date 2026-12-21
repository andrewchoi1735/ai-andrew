plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

// 갤럭시 워치 앱 (docs/watch.md). 휴대폰 앱과 applicationId가 같아야 둘이 서로를 찾는다 (Data Layer).
android {
    namespace = "me.andrew.assistant.wear"
    compileSdk { version = release(37) { minorApiLevel = 1 } }
    defaultConfig {
        applicationId = "me.andrew.assistant"
        minSdk = 34
        targetSdk = 37
        versionCode = 1
        versionName = "0.1"
    }
    sourceSets.getByName("main").kotlin.srcDir("../shared") // 마스코트(Pet.kt)
    buildFeatures { compose = true }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2026.11.01"))
    implementation("androidx.wear.compose:compose-material3:1.7.2")
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.wear.tiles:tiles:1.6.2")
    implementation("androidx.wear.protolayout:protolayout-material3:1.4.2")
    implementation("androidx.wear.watchface:watchface-complications-data-source-ktx:1.3.0")
    implementation("androidx.concurrent:concurrent-futures:1.3.0")
    implementation("com.google.android.gms:play-services-wearable:19.0.0") // 휴대폰과 주고받기 (W3)
    testImplementation("junit:junit:4.13.2")
}
