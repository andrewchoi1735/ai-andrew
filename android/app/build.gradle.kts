import java.net.URI

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

// 열쇠(모델 서버, 네이버 검색)는 APK에 넣지 않는다. 휴대폰에 따로 넣는다: android/keys.sh (Keys, AndroidPhone.kt).

// 모델 서버(맥) 목록. 위에서부터 닿는 첫 맥을 쓴다. ~/.config/bonsai/servers에 한 줄에 하나
// (예: http://<맥의 Tailscale 이름>.<tailnet>.ts.net:8080). 저장소에는 주소를 두지 않는다.
// 평문 HTTP는 이 목록의 호스트에만 허용한다: 아래에서 res/xml/network.xml을 만든다. 파일이 없으면 빈 목록(앱은 OFFLINE).
val servers = File(System.getProperty("user.home"), ".config/bonsai/servers")
    .takeIf { it.exists() }?.readLines()?.map { it.trim() }?.filter { it.isNotEmpty() && !it.startsWith("#") }
    .orEmpty()
val hosts = servers.map { url ->
    URI(url).host?.takeIf { Regex("[A-Za-z0-9.-]+").matches(it) } ?: error("~/.config/bonsai/servers: 주소를 읽지 못했어요: $url")
}.distinct()
val netRes = layout.buildDirectory.dir("generated/net/res").get().asFile
// 설정 단계가 아니라 빌드 때 쓴다: 같은 실행의 clean이 지워도 다시 만든다.
val networkConfig = tasks.register("networkConfig") {
    inputs.property("hosts", hosts)
    outputs.dir(netRes)
    doLast {
        File(netRes, "xml").mkdirs()
        File(netRes, "xml/network.xml").writeText(
            "<?xml version=\"1.0\" encoding=\"utf-8\"?>\n" +
            "<!-- 빌드가 ~/.config/bonsai/servers로 만든다. 평문 HTTP는 그 맥들에만 허용하고, 그 구간은 Tailscale(WireGuard)이 암호화한다. -->\n" +
            "<network-security-config>\n" +
            // domain이 하나도 없는 domain-config는 휴대폰이 거부해 앱이 켜지지 않는다
            (if (hosts.isEmpty()) "" else "    <domain-config cleartextTrafficPermitted=\"true\">\n" +
                hosts.joinToString("") { "        <domain includeSubdomains=\"false\">$it</domain>\n" } + "    </domain-config>\n") +
            "</network-security-config>\n"
        )
    }
}
tasks.named("preBuild") { dependsOn(networkConfig) }

android {
    namespace = "me.andrew.assistant"
    compileSdk { version = release(37) { minorApiLevel = 1 } }
    defaultConfig {
        applicationId = "me.andrew.assistant"
        minSdk = 34 // Health Connect 플랫폼 API
        targetSdk = 37
        versionCode = 1
        versionName = "0.1"
        buildConfigField("String", "MODEL_URLS", "\"${servers.joinToString(" ")}\"")
    }
    sourceSets.getByName("main").res.srcDir(netRes)
    sourceSets.getByName("main").kotlin.srcDir("../shared") // 마스코트(Pet.kt)는 워치와 같이 쓴다
    buildFeatures {
        compose = true
        buildConfig = true
    }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2026.11.01"))
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.13.0")
    // 워치와 주고받기 (Data Layer, docs/watch.md W3). 휴대폰 앱의 의존성 예외는 이것 하나다.
    implementation("com.google.android.gms:play-services-wearable:19.0.0")
    testImplementation("junit:junit:4.13.2")
    // 안드로이드의 org.json은 단위 테스트에서 비어 있어 실제 구현을 넣는다.
    testImplementation("org.json:json:20260814")
}
