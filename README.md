<img src="docs/mascot.svg" width="120" align="right" alt="마스코트">

# AI 앤드류

한국어 | [English](README.en.md)

내 안드로이드 휴대폰에서 쓰는 생활 비서. 모델은 클라우드가 아니라 **집에 있는 맥**에서 돈다.
휴대폰 앱이 Tailscale로 맥의 `llama-server`(Ternary Bonsai 2.5 27B)를 부르고, 도구 실행과 승인은 전부 앱 안에서 한다.

혼자 쓰려고 만든 개인 프로젝트다. 서비스로 배포하지 않는다. 자기 기기에서 빌드해 써 보는 것은 환영한다.

```
워치 ──블루투스──▶ 휴대폰 ──Tailscale──▶ 맥
```

- 워치 (`android/wear`, 선택): 쓱 보기, 말하기
- 휴대폰 (`android/app`): 대화 화면, 에이전트 루프, 승인 게이트, 도구, 카드
- 맥 (`mac/`): `llama-server` :8080 (모델, OpenAI 호환 API), `control.py` :8081 (맥 조종, 명령 다섯 개)

<img src="docs/screens/demo.gif" width="300" alt="일정을 넣고, 온 메시지를 읽고, 밀어서 답장하고, 사용 시간을 보는 모습">

일정 넣기 → 온 메시지 읽기 → 밀어서 답장 → 앱 사용 시간. 에뮬레이터에서 실제 모델로 찍었다. 생각하는 시간은 4배 빠르게 돌리고 멈춘 부분은 잘랐다. 일정, 메신저, 사용 시간은 지어낸 것이다.

<p>
<img src="docs/screens/home.png" width="250" alt="첫 화면">
<img src="docs/screens/agentic.png" width="250" alt="거친 단계와 다음 할 일">
<img src="docs/screens/approval.png" width="250" alt="문자 승인 카드">
</p>
<p>
<img src="docs/screens/photo.png" width="250" alt="사진 번역">
<img src="docs/screens/health.png" width="250" alt="건강 카드">
<img src="docs/screens/offline.png" width="250" alt="맥에 닿지 않을 때">
</p>
<p>
<img src="docs/screens/watch-home.png" width="180" alt="워치 첫 화면">
<img src="docs/screens/watch-answer.png" width="180" alt="워치의 답">
</p>

첫 화면(먼저 챙겨 주기: 곧 있을 일정의 가는 길, 못 받은 전화), 거친 단계와 답 뒤의 다음 할 일, 문자 승인 카드(끝까지 밀어야 보낸다), 사진 번역, 건강 카드, 맥에 닿지 않을 때, 워치의 첫 화면과 답(에뮬레이터). 화면의 일정과 기록은 모두 디버그 빌드의 가짜 예시다.

## 할 수 있는 일

- 일정 보기·넣기·고치기·지우기 (되돌리기 있음)
- 알람·타이머 (휴대폰 시계 앱에 맡김)
- 연락처, 최근 통화, 문자 읽기 · 문자 보내기·전화 걸기 (끝까지 밀어야 실행되는 승인 카드)
- 쌓인 알림 읽기: "카톡 온 거 있어?", "엄마가 뭐래?" (휴대폰 설정에서 알림 접근을 켜면. "토요일에 간다고 답장해 줘"는 끝까지 밀어야 나간다. 알림이 떠 있는 대화에만)
- 걸음·수면·심박 (Health Connect)
- 앱 사용 시간: "오늘 유튜브 얼마나 봤어?", "이번 주 휴대폰 얼마나 썼어?" (휴대폰 설정에서 사용 정보 접근을 켜면)
- 날씨, 날짜 계산, 번역, 네이버 검색
- 길찾기 (주소·거리와 지도 앱 버튼), 택시 (카카오 T를 목적지를 넣은 채로 열기만, 호출은 직접)
- 사진 보고 묻기: 글 옮기기·번역, 무엇인지, 청첩장 → 일정
- 다른 앱에서 [공유]로 보내기: 글은 요약·번역·일정에 넣기, 웹 페이지는 앱 안에서 열어 세 줄 요약, 사진은 바로 묻기
- 옆 버튼을 길게 눌러 바로 말하기 (휴대폰 설정에서 디지털 어시스턴트로 고르면)
- 아침 브리핑 알림, 저녁의 하루 정리 알림(오늘 한 일과 내일 첫 일정), 홈 화면 위젯
- 알아서 챙기기: 첫 화면에 곧 있을 일정·못 받은 전화와 한 번 누르면 되는 버튼, 기다리는 동안 거치는 단계, 답 카드 뒤의 다음 할 일 (모두 모델 없이 앱이 만든다), 답에 기억이 쓰였으면 "기억을 썼어요" 꼬리표
- 알려 주기: "저녁 6시에 서울역 날씨 다시 보고 알려 줘", "만 보 못 채우면 밤 9시에 알려 줘" (그 시각에 휴대폰이 맥 없이 확인해 알림)
- 기억: "나는 오이를 못 먹어 기억해 줘"는 휴대폰에 저장해 답에 쓰고, 설정에서 보고 지운다
- 맥에 닿지 않아도 타이머·알람·오늘 남은 일정은 휴대폰에서 바로
- 맥 조종: "맥 소리 꺼 줘", "맥 배터리 얼마야", "맥에서 유튜브 열어 줘", "맥 화면 꺼 줘". 맥의 `control.py`가 정해진 명령 다섯 개(상태, 음량, 화면 끄기, 앱·링크 열기, 앱 끄기)만 받는다 ([docs/mac.md](docs/mac.md))
- 갤럭시 워치: 시계 화면과 타일에 다음 일정과 걸음, 워치에 대고 말하면 휴대폰이 답해 짧은 글과 작은 카드로. 워치에서 시킨 문자·전화도 휴대폰의 승인 카드를 밀어야 나간다 ([docs/watch.md](docs/watch.md)). 실제 워치로는 아직 써 보지 않았다

다른 앱은 링크로 열기만 하고, 그 앱의 화면을 읽거나 대신 누르지 않는다.

## 원칙

- **승인.** 밖으로 나가는 일(문자, 전화)은 사용자가 휴대폰의 카드를 끝까지 밀어야 한다. 워치나 말로는 승인되지 않는다. 돈이 나가는 일은 하지 않는다.
- **데이터는 휴대폰에.** 대화·일정·문자·건강 기록을 맥에 저장하지 않는다. 워치에는 마지막 답과 쓱 보기 글만 남는다. 날씨는 소수점 한 자리 좌표만, 검색은 검색어만 나간다.
- **모델을 믿지 않는다.** 도구 입력은 앱이 검증하고, 날짜·개수 계산은 앱이 한다.

자세한 정책은 [GOAL.md](GOAL.md), 보안은 [SECURITY.md](SECURITY.md), 앱과 맥의 계약은 [CLAUDE.md](CLAUDE.md).

## 세우기

필요한 것: Apple Silicon 맥(메모리 16GB 이상, 윈도우 PC도 된다), 안드로이드 14 이상 휴대폰, 두 기기에 같은 Tailscale 계정. 워치는 선택(갤럭시 워치 4 이후, Wear OS 6).

1. 맥에 모델 서버: [docs/model-setup.md](docs/model-setup.md) (`brew install llama.cpp`, `mac/serve.sh`). 맥을 하나 더 쓰려면 [docs/second-mac.md](docs/second-mac.md), 윈도우 PC는 [docs/windows.md](docs/windows.md).
2. 빌드하는 맥에 설정 파일 (저장소 밖):
   - `~/.config/bonsai/servers`: 서버 주소, 한 줄에 하나 (`http://<맥의 Tailscale 이름>:8080`)
   - `~/.config/bonsai/api-key`: 서버 열쇠 (아무 긴 무작위 문자열)
   - `~/.config/bonsai/naver` (선택): 네이버 검색 API의 Client ID와 Secret, 두 줄
3. 앱 빌드와 설치:
   ```bash
   cd android
   ./gradlew assembleDebug
   adb install -r app/build/outputs/apk/debug/app-debug.apk
   sh keys.sh    # 열쇠를 휴대폰에 넣는다 (APK에는 넣지 않는다)
   ```
4. 통화 기록, 문자, 알림 접근, 사용 정보 접근 권한은 스토어 밖 앱이라 휴대폰 설정에서 "제한된 설정 허용"을 한 번 켜야 받을 수 있다.
5. (선택) 맥 조종: 서버 맥에서 `python3 mac/control.py`를 켜 둔다. 같은 열쇠를 쓰고 파이썬 표준 라이브러리만 쓴다.
6. (선택) 워치: 휴대폰 앱과 같은 맥에서 빌드해야 둘이 서로를 찾는다 (서명이 같아야 한다). 워치의 개발자 옵션에서 무선 디버깅을 켜고 `adb connect` 한 뒤
   ```bash
   ./gradlew :wear:assembleDebug
   adb -s <워치> install -r wear/build/outputs/apk/debug/wear-debug.apk
   ```

테스트: `cd android && ./gradlew testDebugUnitTest`

## 자주 묻는 질문

**윈도우에서도 되나요?**
네, 윈도우 PC를 모델 서버로 쓰거나 윈도우에서 앱을 빌드할 수 있어요. 순서와 스크립트(`windows/serve.ps1`, `android/keys.ps1`)는 [docs/windows.md](docs/windows.md)에 있어요. 다만 윈도우에서는 아직 시험해 보지 않았어요. 휴대폰은 안드로이드여야 해요.

**삼성 폰이 아니어도 되나요? 태블릿은요?**
안드로이드 14 이상이면 돼요. 건강 기록은 Health Connect에서 읽어서, 삼성 헬스 대신 Health Connect에 기록을 남기는 다른 앱(구글 피트니스 등)이 있으면 돼요. 알람과 타이머는 휴대폰에 깔린 시계 앱에 맡겨요. 작은 화면, 큰 글자, 태블릿, 가로 화면은 에뮬레이터에서 확인했어요. 실제 기기는 갤럭시에서만 써 봤어요.

**로컬 모델 말고 API 키(OpenAI, Gemini 등)로 쓸 수 있나요?**
지금은 안 돼요. 이 앱은 "대화와 개인 데이터를 회사 서버로 보내지 않는다"를 원칙으로 집의 맥에서 도는 `llama-server`에 맞춰 만들었어요. 직접 바꾸려면 [`Agent.kt`](android/app/src/main/java/me/andrew/assistant/Agent.kt)의 `Llm`에서 아래를 고치면 돼요.
- 요청에 `model`(모델 이름)을 넣는다.
- `chat_template_kwargs`와 `logit_bias`를 뺀다. `logit_bias`는 Bonsai 토크나이저 전용 한자 금지 목록이라 다른 모델에서는 엉뚱한 글자를 막는다.
- `reachable()`의 `/health`와 `context()`의 `/props`는 llama-server에만 있다. 늘 연결된 것으로 두고 문맥 크기는 고정값으로 한다.
- `warm()`은 연결될 때마다 프롬프트를 한 번 보내 캐시를 채운다. 유료 API에서는 빼는 게 낫다.
- 서버 목록에 `https://…` 주소를 적고, `~/.config/bonsai/api-key`에 그 서비스의 열쇠를 넣는다.

이렇게 쓰면 대화, 일정, 문자, 건강 기록이 그 회사로 나가요.

**휴대폰으로 맥을 조종할 수 있나요?**
정해진 다섯 가지만 돼요: 배터리·음량·앞에 뜬 앱 보기, 음량 바꾸기, 화면 끄기, 앱이나 웹 주소 열기, 앱 끄기. 무엇을 할 수 있는지는 맥의 `control.py`가 정하고 셸을 거치지 않아요. 화면의 버튼을 이름으로 찾아 누르는 방식은 재 보니 지금 모델로는 절반만 되고 느려서 넣지 않았어요 ([docs/mac.md](docs/mac.md)).

**갤럭시 워치에서도 되나요?**
코드는 다 있지만 실제 워치로는 아직 확인하지 않았어요. 화면은 Wear OS 에뮬레이터에서 봤어요. 워치는 맥에 직접 닿지 않고 늘 휴대폰을 거쳐요. 수면·심박은 워치 → 삼성 헬스 → Health Connect로 들어와 휴대폰 앱이 읽어요.

**맥(서버)이 꺼져 있으면요?**
타이머, 알람, 오늘 남은 일정은 앱이 모델 없이 알아듣고 바로 해요. 나머지는 맥에 다시 닿을 때까지 기다려요.

## 라이선스

[MIT](LICENSE)

날씨 데이터: [Open-Meteo](https://open-meteo.com/) ([CC BY 4.0](https://creativecommons.org/licenses/by/4.0/))
