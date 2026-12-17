# 윈도우에서 쓰기

> **시험하지 않았다.** 맥에서 쓰는 순서를 윈도우에 옮겨 적은 것이다. 해 보고 다른 점이 있으면 이슈로 알려 주면 고친다.

윈도우에서는 두 가지를 할 수 있다. 둘 중 하나만 해도 된다.

- **A. 윈도우 PC를 모델 서버로** 쓴다 (맥 대신).
- **B. 윈도우에서 앱을 빌드**해 휴대폰에 깐다.

휴대폰은 안드로이드여야 한다.

## A. 윈도우 PC를 모델 서버로

### 0. 준비물

- 메모리 16GB 이상.
- 그래픽 카드: NVIDIA(메모리 12GB 이상 권장)가 가장 무난하다. 모델 7GB + 사진 해석 0.9GB + 문맥(16K면 약 1GB)이 그래픽 메모리에 올라간다. 모자라면 `NGL`로 일부만 올리고 나머지는 CPU가 한다 (느려진다).
- 디스크 여유 15GB 이상.
- [Tailscale](https://tailscale.com/download/windows): 휴대폰과 같은 계정으로 로그인.

### 1. llama.cpp 받기

[llama.cpp 릴리스](https://github.com/ggml-org/llama.cpp/releases)에서 그래픽 카드에 맞는 압축 파일을 받아 푼다.

| 그래픽 카드 | 파일 |
|---|---|
| NVIDIA | `llama-b<번호>-bin-win-cuda-<버전>-x64.zip` (같은 페이지의 `cudart-…` 파일도 같은 폴더에 푼다) |
| AMD, 인텔 | `llama-b<번호>-bin-win-vulkan-x64.zip` |
| 없음 | `llama-b<번호>-bin-win-cpu-x64.zip` (아주 느리다) |

- 빌드 번호가 11556 이상이어야 이 모델의 양자화(Q2_0)를 읽는다.
- Q2_0이 CUDA·Vulkan에서 제대로 도는지는 확인하지 않았다. 글이 깨지거나 열리지 않으면 CPU 파일로 시험해 본다.
- 푼 폴더를 PATH에 넣거나, `LLAMA` 환경 변수에 `llama-server.exe`의 전체 경로를 적는다.

### 2. 열쇠

모든 서버가 같은 열쇠를 쓴다. 이미 맥에서 쓰고 있으면 그 맥의 `~/.config/bonsai/api-key`를 윈도우의 `%USERPROFILE%\.config\bonsai\api-key`로 복사한다 (USB나 비밀번호 관리자로 옮기고, 메신저·메일로 보내지 않는다). 처음이면 3단계의 스크립트가 새로 만든다.

### 3. 서버 실행

저장소 폴더의 PowerShell에서:

```powershell
powershell -ExecutionPolicy Bypass -File windows\serve.ps1
```

- 처음에는 모델(약 8GB)을 받는다.
- 윈도우 방화벽이 물으면 **개인 네트워크**만 허용한다.
- 창이 열려 있는 동안 서버가 돌고 PC가 잠들지 않는다. 창을 닫으면 꺼진다.
- 그래픽 메모리가 넉넉하면 문맥을 늘린다: `$env:CTX=32768; $env:CACHE=8192` 뒤에 다시 실행.

### 4. 확인과 앱에 알리기

PC에서 `curl.exe http://127.0.0.1:8080/health`가 `{"status":"ok"}`를 돌려주면 된다.
앱을 빌드하는 컴퓨터의 `servers` 파일에 이 PC를 한 줄 더한다: `http://<PC의 Tailscale 이름>:8080`. 그다음 앱을 다시 빌드해 깐다 (앱은 목록에서 닿는 첫 서버를 쓴다).

## B. 윈도우에서 앱 빌드

1. [Android Studio](https://developer.android.com/studio)를 깐다 (JDK와 Android SDK가 함께 온다). 저장소의 `android` 폴더를 한 번 열면 `android\local.properties`(SDK 위치)가 생긴다.
2. SDK의 `platform-tools` 폴더(`adb.exe`)를 PATH에 넣는다. 휴대폰은 개발자 옵션의 USB 디버깅을 켜고 USB로 잇는다.
3. 설정 파일 (저장소 밖, `%USERPROFILE%\.config\bonsai\`):
   - `servers`: 서버 주소, 한 줄에 하나 (`http://<맥이나 PC의 Tailscale 이름>:8080`)
   - `api-key`: 서버 열쇠
   - `naver` (선택): 네이버 검색 API의 Client ID와 Secret, 두 줄
4. 빌드와 설치:
   ```powershell
   cd android
   .\gradlew.bat assembleDebug
   adb install -r app\build\outputs\apk\debug\app-debug.apk
   powershell -ExecutionPolicy Bypass -File keys.ps1
   ```
5. 테스트: `.\gradlew.bat testDebugUnitTest`

`mac/`의 다른 스크립트(`bench.sh`, `cjk-tokens.sh`)는 맥용이다. 한자 금지 목록(`cjk-tokens.json`)은 저장소에 있어 모델을 바꾸지 않으면 다시 만들 필요가 없다.
