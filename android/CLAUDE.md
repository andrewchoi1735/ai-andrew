# android

## Stack

- Kotlin 2.3, Jetpack Compose (BOM 2026.12.00), Material 3. AGP 9.5(내장 Kotlin), Gradle 9.9.
- compileSdk 37.1, targetSdk 37, minSdk 34 (Health Connect 플랫폼 API). 휴대폰은 Android 17.
- 의존성은 `activity-compose`와 Compose, 워치와 주고받는 `play-services-wearable`(2026-12-21, W3)뿐이다. HTTP는 `HttpURLConnection`, JSON은 안드로이드의 `org.json`. 새 의존성을 넣지 않는다.
- 예외는 워치 앱(`wear/`) 하나다 (2026-12-20): Wear Compose Material 3, Tiles·ProtoLayout Material 3, 시계 화면 조각(complications data source), `concurrent-futures`, `play-services-wearable`. 설계는 [docs/watch.md](../docs/watch.md).

## Commands

```bash
./gradlew testDebugUnitTest                 # 단위 테스트
LIVE=1 ./gradlew :app:testDebugUnitTest --tests '*LiveTest*' -i   # 맥의 실제 모델과 에이전트 루프 (맥에서 serve.sh가 돌아야 한다)
ASK="$(cut -f1 app/src/test/general.tsv | paste -sd'|' -)" LIVE=1 FRESH=1 REAL_SEARCH=1 ./gradlew :app:testDebugUnitTest --tests '*LiveTest*' -i --rerun   # 범용 질문 평가 세트 (둘째 칸이 기대 답, 채점은 사람이)
./gradlew assembleDebug                     # app/build/outputs/apk/debug/app-debug.apk
# 실제 모델 테스트(LIVE)는 :app:만 돌린다. 그냥 testDebugUnitTest --tests '*LiveTest*'면 그 테스트가 없는 wear에서 "테스트 없음"으로 실패한다
./gradlew :wear:assembleDebug               # 워치 앱: wear/build/outputs/apk/debug/wear-debug.apk. 아래 "워치"
TOOLS=1 LIVE=1 ./gradlew :app:testDebugUnitTest --tests '*LiveTest*' -i --rerun   # 도구 고르기 채점: tools.tsv 질문마다 새 대화로, 부른 도구가 둘째 칸과 같은지, 셋째 칸의 입력 확인(도구.칸=값·~값·!~값)이 맞는지, 입력 오류 수와 질문당 시간 (MIN=숫자면 도구를 그보다 적게 맞을 때 실패). 프롬프트·도구 설명을 바꾸면 돌린다. 모델 답이 매번 달라 세 번 돌려 본다. DUMP=파일이면 시스템 프롬프트와 도구 정의를 JSON으로 적는다. CTX=8192면 그 문맥의 맥처럼 기록을 자른다 (긴 대화 재기)
adb install -r app/build/outputs/apk/debug/app-debug.apk
sh keys.sh                                  # 열쇠를 휴대폰에 넣는다 (처음 깔 때, 앱을 지웠다 다시 깔았을 때). 윈도우는 keys.ps1 (docs/windows.md)
adb shell am start -n me.andrew.assistant/.MainActivity --ez demoHome true   # 디버그 빌드의 화면 확인용 예시: demoHome은 가짜 일정의 첫 화면, demo는 예시 대화(files/photos/demo.jpg가 있으면 메뉴판 사진), offline을 더하면 맥에 닿지 않는 화면. 실제 데이터를 읽지 않아 README 사진(docs/screens)을 찍을 때 쓴다. 휴대폰의 앱을 두고 따로 깔려면 applicationIdSuffix를 잠깐 붙인다
adb shell "am start -n me.andrew.assistant/.Ask --es ask '서울 날씨 알려 줘'"   # 디버그 빌드: 떠 있는 앱에 말을 보낸다. `.Ask`(src/debug)는 adb만 열 수 있다: 다른 앱이 비서에게 말을 시키지 못하게 (adb input은 한글을 못 쓴다). 개인 데이터가 나오지 않는 질문으로 확인한다
```

열쇠는 APK에 넣지 않는다. `sh keys.sh`가 맥의 `~/.config/bonsai/api-key`와 `naver`(첫 줄 Client ID, 둘째 줄 Secret)를 표준 입력으로 앱의 `files/keys.in`에 넣고, 앱은 화면에 올 때(`onResume`) `Keys.load`가 Keystore AES-GCM으로 암호화해 `files/keys.bin`에 두고 평문을 지운다. 앱을 지우면 다시 돌린다. 모델 열쇠가 없으면 보내기 전에 안내하고(휴대폰에서 바로 하는 말은 한다), 네이버 열쇠가 없으면 검색 도구만 "열쇠가 없다"고 답한다. 보안 전체는 루트의 SECURITY.md.

## Structure

```
app/src/main/java/me/andrew/assistant/
  Gate.kt          Tool, 승인 게이트. 도구 실행의 유일한 길
  Assistant.kt     앱에 하나뿐인 비서: 에이전트, 게이트, 모델(Llm), 휴대폰, 기억, 지금 쓰는 맥. 대화 화면은 붙었다 떨어지는 Ui(카드, 승인 카드, 권한 창)다. 붙은 화면이 없으면 2등급은 거절한다 (docs/watch.md W2). 워치 차례의 2등급은 알림을 띄우고 화면이 붙기를 기다린다 (W4)
  Tools.kt         도구 정의(모델용 설명, 등급, 입력 검증, 실행), Phone·Screen 인터페이스, 시각 맞추기
  Agent.kt         시스템 프롬프트, 맥의 모델 호출(Llm), 에이전트 루프
  A2ui.kt          A2UI 메시지 만들기와 카드 렌더러
  AndroidPhone.kt  실제 휴대폰: 권한 묻기와 캘린더 조회·쓰기, 열쇠(Keys)
  Watch.kt         워치의 말 받기(WatchListener, /ask → /doing·/answer)와 카드를 워치용 세 칸으로 줄이기(watchCard), 쓱 보기 글 넣기(/glance, sendGlance)
  Background.kt    앱 밖에서 도는 것: 아침 브리핑(Morning, MorningReceiver)과 홈 화면 위젯(Widget). 모델을 부르지 않는다
  Motion.kt        움직임: 떠오르기(rise), 누름(press), 타자(Typewriter), 훑는 빛, 점, 이퀄라이저, 자라기(grow). Compose 기본 애니메이션만
  Notes.kt         쌓인 알림 읽기와 답장(`NoteListener`). 물을 때만 읽고, 알림이 올 때 도는 코드를 넣지 않는다. 답장(`reply`)은 `note_reply`(2등급)만 부른다
  Web.kt           앱 안의 웹 화면: 사용자가 연 페이지 보여 주기, [읽고 다시 답하기]·[읽고 요약하기]
  MainActivity.kt  대화 화면
(network.xml은 빌드가 서버 목록으로 만든다. 평문 HTTP를 그 맥들에만 허용)
app/src/main/res/drawable/ic_launcher_*.xml   앱 아이콘(마스코트의 기본 얼굴, `Pet.kt`와 같은 120칸 좌표를 줄여 그린다. README의 `docs/mascot.svg`도 같은 그림). mipmap-anydpi의 적응형 아이콘이 앞면·바탕·테마용(monochrome)을 묶는다. ic_spark는 알림 아이콘
app/src/test/      단위 테스트(CoreTest)와 실제 모델 테스트(LiveTest)
shared/me/andrew/assistant/Pet.kt   마스코트: 표정(Mood) 여섯과 숨쉬기·깜빡임(Pet), 첫 화면에서 만지면 반응하고 혼자 노는 LivelyPet, 느린 시계(slowClock), 워치 타일용 한 장(drawPet). 그림 파일 없이 Canvas로 그린다. app과 wear가 같이 쓴다 (두 build.gradle.kts의 kotlin.srcDir)
wear/src/main/java/me/andrew/assistant/wear/
  Main.kt          워치 앱 화면: 처음(마스코트, 다음 일정, 걸음, [말하기]), 기다리는 중, 답(이름표, 제목, 큰 값, 줄 셋, 비서의 말, 아래 [말하기]). 들은 말을 휴대폰에 `/ask`로 보내고 `/doing`·`/answer`를 받는다
  Tile.kt          타일 (ProtoLayout Material 3). 마스코트는 Pet.kt를 PNG로 그려 넣는다
  Complications.kt 시계 화면 조각: 다음 일정(SHORT_TEXT, LONG_TEXT), 걸음(RANGED_VALUE 고리, SHORT_TEXT)
  Glance.kt        쓱 보기 글(다음 일정, 걸음)의 저장과 타일·조각 새로 그리기 요청. GlanceListener가 휴대폰의 `/glance`를 받는다
```

## Domain Rules

- 도구를 추가할 때는 `Tools.kt`의 `tools()`에 넣고, 루트 `CLAUDE.md`의 도구 표도 바꾼다. 휴대폰 API는 `Phone` 인터페이스에 메서드를 더하고 `AndroidPhone`에 구현한다. 테스트는 가짜 `Phone`을 쓴다.
- 도구의 `run`은 화면을 직접 건드리지 않고 `Screen`(카드, 알림)으로 알린다.
- 1등급(되돌릴 수 있는 쓰기)은 실행하고 `screen.card(surface, undo)`로 카드 아래에 되돌리기 버튼을 붙인다. 휴대폰에 쓴 내용은 모델의 말에 맡기지 않고 도구가 실제로 쓴 값으로 카드를 만들어 보여 준다 (`added()`).
- 카드를 추가하면 `A2ui.kt`에 확인 함수(`from`)와 렌더러를 넣고, 도구의 `validate`가 같은 확인 함수를 쓴다. 렌더러는 형식이 틀리거나 모르는 카드를 받아도 예외를 던지지 않는다.
- 권한은 `AndroidPhone`의 `need()`로 그 일을 하려는 순간에 묻는다. 거절되면 `Denied`를 던지고 게이트가 모델에 알린다. 권한을 추가하면 `AndroidManifest.xml`에도 넣는다.
- 캘린더는 사용자 본인의 것(`mine()`)만 읽는다. 취소된 일정과 거절한 초대는 뺀다. 상태가 비어 있는(NULL) 일정은 남긴다 (`IFNULL`): 삼성이 아닌 휴대폰의 기본 캘린더는 상태를 비워 두는데, `NULL != 2`는 참이 아니라 일정이 통째로 빠졌다 (2026-12-18 에뮬레이터, 우리 앱이 넣은 일정도 같다). 종일 일정은 UTC 자정으로 저장돼 있어 UTC로 읽고 날짜로 다시 거른다.
- 건강은 Health Connect 플랫폼 API(`HealthConnectManager`)로 읽는다. 라이브러리를 넣지 않는다. 삼성 헬스가 Health Connect에 쓰도록 휴대폰에서 켜고, 삼성 헬스에서 한 번 동기화해야 기록이 들어온다(켜기만 하면 비어 있다). 삼성 헬스는 걸음을 하루짜리 기록 하나로 쓴다. 권한 창이 뜨려면 `AndroidManifest`의 `VIEW_PERMISSION_USAGE` activity-alias가 있어야 한다. 수면은 깬 날짜에 붙인다(삼성 헬스와 같다).
- 알람·타이머는 우리 앱이 울리지 않고 휴대폰 시계 앱에 `AlarmClock` 인텐트로 맡긴다(`EXTRA_SKIP_UI`). 되돌리기는 없다: 삼성 시계는 `DISMISS_ALARM`에 알람 목록만 열고 `DISMISS_TIMER`는 도는 타이머도 울리는 타이머도 그대로 둔다 (2026-12-16 휴대폰에서 확인). 카드가 "되돌렸어요"라고 거짓말하지 않게 버튼을 뺐다 (`alarmSetsAndShowsWithoutAFakeUndo`). 위치는 `ACCESS_COARSE_LOCATION`만 받는다.
- 사진: 입력창의 카메라 버튼으로 찍거나(`TakePicture`, `FileProvider`) 앨범(사진 선택기, 권한 없음)에서 고른다. `ImageDecoder`로 방향을 맞추고 1024px로 줄여 `filesDir/photos`에 둔다. 모델에는 그 차례에만 보내고 `Agent`가 끝나면 기록에서 뺀다.
- 아침 브리핑과 위젯은 맥 없이 돈다: 앱이 캘린더와 건강 기록을 직접 읽고 글은 `morning()`, `glance()`가 만든다. 앱 밖에서는 권한을 묻지 못하니 이미 허용된 것만 쓴다(`quietPhone`). 건강 기록을 앱 밖에서 읽으려면 `READ_HEALTH_DATA_IN_BACKGROUND`가 있어야 하고, 아침 브리핑을 켤 때 묻는다. 아침 알림은 정확한 알람 권한 없이 5분 창(`setWindow`)으로 예약하고, 휴대폰을 다시 켜면 `MorningReceiver`가 다시 예약한다. 다시 예약할 때 오늘 것이 아직 안 울렸으면(한 시간 안) 내일로 넘기지 않는다 (`nextDaily`, 마지막으로 울린 날은 `settings`의 `rang0`·`rang2`, `DailyTest`). 위젯은 30분마다, 그리고 앱이 답할 때마다 새로 그린다. 그때 워치의 쓱 보기 글(`watchGlance`: 다음 일정 제목·시작, 걸음)도 `/glance`로 넣는다 (같은 글이면 Data Layer가 보내지 않는다). 짝지은 워치가 이어져 있으면 위젯이 없어도 다음 일정이 시작할 때나 30분 뒤에 다시 넣는다 (`nextGlance`, 알람 동작 `GLANCE`). 워치가 없으면 예약하지 않는다. 위젯의 마이크는 `listen` 엑스트라로 앱을 열어 바로 듣는다 (`launchMode="singleTask"`).
- 첫 화면: 상자 없는 인사 글과 날짜, 마스코트(`LivelyPet`, 길게 누르면 듣는 얼굴을 하고 음성으로 말하기, 톡 치거나 쓰다듬으면 반응), 먼저 챙겨 주기를 모은 흰 카드 하나(줄마다 "준호 전화를 못 받았어요" / "15:22" 두 줄과 그 아래 버튼), 오늘 남은 일정 카드. 3시간 안의 다음 일정(`Nudge.soon`)은 일정 카드에 이미 있어 글은 쓰지 않고 버튼만 카드 바로 위에 "다음 일정 [가는 길] [30분 전 알람]"으로 둔다 (아래에 두면 화면 밖으로 밀렸다). 그다음 아래에 "이렇게 말해 보세요" 예시(`quick`, 누르면 바로 묻는다)와 [더 보기]. 챙길 것이나 일정이 있으면 예시는 옆으로 넘기는 한 줄이다 (두 줄이면 일정 카드가 가려졌다). 상자를 늘리지 않는다 (2026-12-18, 처음 쓰는 사람이 한눈에 보게). [더 보기]는 사용 예시 화면(`Guide`, `guide`)을 연다: 설정과 같은 모양으로 [‹ 처음으로], 큰 제목, 묶음마다 민트 제목과 흰 카드(`Group`)에 예시 말과 짧은 안내. "모든 걸 한다"가 아니라 "이렇게도 쓸 수 있다"만 보여 준다. 다른 앱을 여는 기능은 "그 앱을 열어 줘요"처럼 안내 한 줄로만 적는다. 사진 예시는 찍자마자 그 말로 묻는다(`autoAsk`). 앱을 열면 30분 안에 하던 대화만 이어서 열고, 그보다 오래됐으면 첫 화면으로 연다.
- 기다리는 줄(`Working`)은 생각하는 얼굴의 작은 마스코트와 하는 일을 보여 준다(`doingText`): 검색이면 검색어, 도구 뒤에는 "찾은 것 정리하는 중", 5초가 넘으면 지난 초. 검색 답은 15~30초 걸린다.
- 윗줄의 점과 글은 맥 연결 상태다(연결하는 중, 맥과 연결됨, 맥에 닿지 않아요). 닿지 않으면 졸고 있는 마스코트의 `Offline` 띠와 [다시 시도]. 모델을 기다리는 동안 보내기 버튼이 멈추기(■)가 되고, 멈추면(`job` 취소) 맥과의 연결을 바로 끊고(`cuttable`) 남은 도구를 돌리지 않는다. 도구가 받은 취소(`CancellationException`)를 삼키지 않는다: `catch (e: Exception)`을 쓰는 곳에서는 먼저 다시 던진다. 미리 채우기(`warm`)는 앱을 떠나도 끊지 않는다. 보내기에 실패하면 보낸 말과 사진을 입력창에 되돌린다. 비서의 말은 길게 누르면 복사된다.
- 움직임(`Motion.kt`, `Pet.kt`): 마스코트는 천천히 숨 쉬고 4.5초마다 눈을 깜빡이며, 표정의 꾸밈(소리 물결, 생각 풍선, Zz, 반짝임, 돋보기)이 조금씩 움직인다. 새 카드는 빛이 한 번 쓸고 지나간다(`shine`). `press`는 누를 때 짧게 진동한다. 대화 화면: 내 말은 오른쪽에서 튀어 들어오고(`slideIn`), 비서의 말은 민트 커서와 함께 찍히며 소리로 읽는 동안 앞의 점이 숨 쉰다. 새 카드 안의 줄은 차례로 떠오른다(`LocalFresh`, `cascade`). 진행 문구는 위로 밀리며 바뀌고, 기다리는 동안 입력창 테두리에 빛이 흐르며, 마이크·보내기·멈추기는 튀듯 바뀐다. 항목이 생기거나 사라지면 `animateItem`으로 자리를 옮긴다.
- 그림만 있는 버튼에는 `press(name = …)`으로 이름을 붙인다 (화면 읽기, `uiautomator`로도 찾는다). 목록(`LazyColumn`)의 줄 안에서 `status`처럼 비워질 수 있는 상태를 `!!`로 읽지 않고 값을 붙잡아 넘긴다: 줄이 사라지기 전에 비워지면 앱이 죽는다.
- 새로 생긴 말과 카드만 떠오르고 비서의 말만 타자처럼 찍힌다 (`firstNew`, `played`). 저장된 대화를 열 때와 스크롤로 다시 볼 때는 움직이지 않는다.
- 맥으로 가는 연결은 `overTailscale`(AndroidPhone.kt)로만 연다 (`Llm`의 `open`, `mac`). `URL.openConnection`으로 바로 열면 Tailscale이 꺼졌을 때 같은 주소로 답하는 아무 기계에나 열쇠와 기억이 평문으로 나간다 (2026-12-28 에뮬레이터에서 재현).
- 남이 쓴 글을 모델에 넘기는 도구를 더하면 `outside = true`를 붙인다. 되돌릴 수 없거나 밖으로 내보낼 수 있는 입력이 있으면 `asks`로 승인 카드를 띄우고 `approval()`과 `Approval.words`에 글을 넣는다 (`FooledTest`).
- 2등급(문자 보내기, 전화 걸기)은 `Gate`의 `ask`가 `Item.Ask` 승인 카드를 띄우고 사용자가 끝까지 밀 때까지 기다린다. 카드 내용은 `approval()`이 실행할 입력으로 만든다. 카드는 처음 보는 사람도 읽히게 묻는 한 문장(`question`), 받는 사람 한 줄(첫 글자 동그라미, 번호는 `PhoneNumberUtils`로 "010-1234-5678"), "보낼 내용" 말풍선, 밀기와 "끝까지 밀어야 보내져요"뿐이다. 끝나면 "✓ 승인했어요" 또는 "취소했어요. 보내지 않았어요.". 2등급 도구를 더하면 `PeopleTest`처럼 승인 없이 실행되지 않음을 테스트한다.
- 일정 고치기·지우기는 `tools()`의 `seen`(이 대화에서 앱이 보여 준 일정)에 있는 id만 받는다. 휴대폰 쪽(`row()`)은 반복 일정과 본인 캘린더가 아닌 것을 null로 거절하고, 고치기 전 값을 되돌리기에 쓴다.
- 길찾기·날씨의 장소 이름은 `Geocoder.getFromLocationName`으로 찾는다(한국 안을 먼저). 날씨는 `HttpURLConnection`으로 Open-Meteo를 부르고, 좌표는 소수점 한 자리로 줄여 보낸다. 지도 앱 버튼은 `<queries>`에 적은 앱(네이버 지도, 카카오맵)만 보인다.
- 앱을 앞으로 가져올 때 `adb shell monkey`를 쓰지 않는다: 끝날 때 회전 잠금을 풀어(`thawRotation`) 휴대폰의 자동 회전을 켠다. `adb shell am start -n me.andrew.assistant/.MainActivity`를 쓴다. 휴대폰 설정(회전, 소리, 화면 밝기)을 바꾸는 명령은 쓰지 않는다.
- 다른 앱은 링크로 열기만 한다 (택시는 `taxiUri()`로 목적지를 넣은 카카오 T, 길찾기는 지도 앱 버튼). 다른 앱의 화면을 읽거나 누르는 접근성 서비스는 넣지 않는다.
- 맥에 닿지 않을 때(`online == false`이거나 모델 호출이 실패하면) `offline()`이 알아듣는 말(타이머, 알람, 오늘 남은 일정)은 같은 게이트로 휴대폰에서 바로 하고 `offlineSaid()`가 결과대로 말한다: 했으면 "맥에 닿지 않아 휴대폰에서 바로 했어요."와 도구의 `summary`, 실패했거나 권한이 없으면 하지 못했다고. 정해진 꼴만 알아듣고(상대 시각·반복 알람, 끄기·고치기·일정 넣기는 모른다) 나머지는 전처럼 입력창에 되돌린다. 모델이 도구를 이미 돌리고 끊겼으면 두 번 하지 않는다. 꼴을 더하면 `OfflineTest`에 넣는다.
- 워치(`Watch.kt`, docs/watch.md W3): `WatchListener`가 `/ask`를 받아 `Assistant.watchAgent`(게이트·모델은 같고 기록만 따로)로 답한다. 휴대폰 화면의 차례와 겹치지 않게 `Assistant.turns`로 한 번에 하나만 돌고, 그동안 카드·알림은 `Assistant.watch`로 모은다: 대화 화면이 붙어 있어도 그리지 않고 권한도 묻지 않는다. 2등급은 `approveFromWatch`가 워치에 "휴대폰에서 밀어 주세요", 휴대폰에 승인 알림(`Approvals`)을 띄우고 화면(`Assistant.uis`)이 붙으면 그 승인 카드를 기다린다 (2분, W4). 바꾸면 `WatchApprovalTest`를 돌린다. 워치의 대화는 `chats/w<시각>.json`으로 저장하고 30분 안이면 이어 가며, 목록에서는 "워치 · "를 붙인다. 답은 `watchAnswer`(말 160자까지)와 마지막 카드의 `watchCard`(이름표, 제목, 큰 값, 줄 셋)다. 카드를 더하면 `watchCard`와 `WatchCardTest`에도 넣는다. 맥에 닿지 않으면 `offline()`으로 휴대폰에서 바로 한다. 차례마다 기록을 파일에서 다시 읽으니 기록을 바꾸면 파일에도 넣는다 (`saveHistory`). 기록 길이(`fit`)도 차례마다 그 맥에 맞춘다.
- 맥 조종(`mac`, docs/mac.md): `AndroidPhone.mac`이 지금 쓰는 모델 서버 주소의 포트만 8081로 바꿔 `control.py`를 부른다. 무엇을 할 수 있는지는 맥이 정하니 `validate`는 형식만 본다. 맥이 거절한 이유(`MacRefused`)는 맥이 만든 글이라 모델에 넘긴다. 명령을 바꾸면 `MacTest`를 고친다.
- 받은 문자는 바깥 글이다 (P5). `masked()`로 인증번호를("123-456"처럼 끊어 쓴 것도) 가리고, 결과에 바깥 글이라는 `note`를 붙인다.
- 읽기 도구(0등급)는 모두 결과를 앱이 만든 카드로 보여 주고 모델에는 한두 문장만 맡긴다. `PeopleTest.everyReadShowsACard`가 카드 없이 끝나는 읽기 도구를 잡는다.
- 카드는 도구를 불러야 뜬다. 같은 대화에서 다시 물으면 모델이 앞의 답을 되풀이하고 도구를 건너뛰어서, `SYSTEM`에 "앞에서 본 것이라도 매번 다시 부른다"를 넣었다.
- 도구 결과의 지시문은 "해요체로"를 적는다. 모델이 결과 글의 말투(합니다체)를 따라 한다.
- 오류 메시지에 개인 데이터(일정 제목, 번호)를 넣지 않는다. 게이트는 예외 내용을 모델에 넘기지 않는다.
- 한자·가나는 `Llm.korean`이 `assets/cjk-tokens.json`을 `logit_bias`로 붙여 막는다. 사용자가 번역·외국어나 나라 이름(일본, 중국, 대만, 홍콩)을 말하면(`foreign`) 막지 않은 `chat`을 쓴다. 목록은 모델 파일에 묶여 있어 모델을 바꾸면 `mac/cjk-tokens.sh`로 다시 만든다.
- 답은 스트리밍으로 받는다 (`Llm.chat`의 `grow`, `stream()`). 받는 대로 `Item.Said(live = true)` 한 줄을 바꿔 그리고(커서가 남는다), 다 받으면 `say`가 마무리하고 소리로 읽는다. 쓰는 동안은 "생각하는 중" 줄을 감추고 글의 끝을 따라 내려간다. 끝에 붙어 있는 동안은 다 받은 뒤에도 타자처럼 찍히며 자라는 글과 카드를 따라간다 (`canScrollForward`를 스크롤이 멈춘 뒤에 보고, 손으로 올리면 멈추고 끝까지 내리면 다시. 움직이는 중에만 보면 저장된 대화를 열 때 마지막 버튼 줄이 화면 밖에 남았다). 줄이 생길 때만 따라가니 답의 끝이 입력창 뒤에 가려졌다 (2026-12-18). `grow`는 받는 스레드에서 불려 `runOnUiThread`로 넘긴다. 사진 질문은 JSON으로 묶여 스트리밍하지 않는다. 글이 같은 말의 되풀이에 빠지면 `looped()`가 알아채 끊고 앞의 문장까지만 남긴다 (`loopingAnswerIsCutAtTheLastSentence`). 기록에는 모델이 쓴 그대로 넣고 `**`는 화면에서만 지운다 (맥의 캐시).
- `SYSTEM`과 도구 정의는 요청마다 같아야 한다 (맥의 프롬프트 캐시). 지금 시각은 사용자 말 앞에 붙인다.
- 화면을 돌려도 대화가 사라지지 않게 `configChanges`로 액티비티를 다시 만들지 않는다.
- 뒤로 가기: 대화 목록·사용 예시가 열려 있으면 닫고, 맨 위 화면에서는 2초 안에 두 번 눌러야 앱이 닫힌다 (한 번이면 "한 번 더 누르면 닫혀요"). 이 처리(`BackHandler`)는 가장 먼저 등록해 우선순위를 가장 낮게 둔다. 뒤로 가기를 받는 화면을 더하면 그 뒤에 등록한다.
- 배터리: 늘 움직이는 그림은 `rememberInfiniteTransition`을 쓰지 않고 `slowClock(fps)`(Motion.kt)를 그리는 단계(Canvas, `offset { }`)에서만 읽는다. 무한 애니메이션은 화면 주사율(120Hz)대로 다시 그려, 가만히 둔 첫 화면이 10초에 1,211프레임, CPU 한 코어의 64%를 썼다 → `slowClock(24)`로 210프레임, 17% (2026-12-17, 휴대폰의 `dumpsys gfxinfo`와 `top`). 마스코트는 평소 24, 움직이는 몸짓 동안만 60. 깜빡이지 않는 점(`Pulse`)은 시계를 돌리지 않는다. 기다리는 동안만 도는 것(ScanLine, Dots, Equalizer, 입력창 빛)은 그대로 둔다. 잴 때는 디버그 예시 화면(`--ez demoHome true`)에서 재고, 앱을 다시 띄울 때 `am start -S`(강제 종료)를 쓰지 않는다: 휴대폰이 접근성을 꺼 버린다.
- 마스코트 놀이(`LivelyPet`, 첫 화면만): 톡 치면 통 튀며 웃고, 1.5초 안에 네 번 치면 어지러워하고, 좌우로 쓰다듬으면(끌기 방향이 두 번 바뀌면, 0.8초 안의 끌기는 이어 센다) 눈을 감고 하트, 끌어서 옮기면 놓은 자리에서 떨어져 통 튄다. 길게 누르면 말하기. 가만히 두면 4~8초마다 두리번거리기·폴짝·새싹 흔들기·하품·걸어가기, 45초(밤 23~5시는 20초) 만지지 않으면 졸고, 깨우면 놀란다. 사흘 넘게 안 열었으면 인사가 "오랜만이에요!"(`settings`의 `seen`). 앱 상태 표정(듣는 중, 맥에 닿지 않아 졸음)이 Idle이 아니면 혼자 놀지 않는다.
- 화면 크기: 대화 화면 전체를 가운데 640dp 안에 그린다(태블릿, 가로). 화면 높이가 720dp보다 낮거나 글자 크기가 1.3배 이상이면(`compact`) 첫 화면의 예시를 옆으로 넘기는 한 줄로, 마스코트를 104dp로 줄인다. 에뮬레이터에서 보통 폰, 360×640dp에 글자 1.3배, 800×1280dp 태블릿, 가로를 확인했다. 기종이 달라도 에뮬레이터에서만 바꾼다 (`wm size`, `wm density`, `font_scale`): 사용자의 휴대폰 설정은 바꾸지 않는다.
- 삼성이 아닌 폰: 건강 카드의 버튼은 삼성 헬스가 없으면 Health Connect 화면을 연다(`<queries>`에 그 인텐트). 날씨 앱 버튼은 삼성 날씨가 없으면 보이지 않는다. 알람·타이머는 `AlarmClock` 인텐트라 어느 시계 앱이든 받는다.
- 위젯(`res/layout/widget.xml`): 옅은 민트에서 흰색으로 번지는 바탕, 마스코트(`widget_pet`, 앱 아이콘과 같은 그림), 한국어 날짜("12월 17일 목요일", 시각은 늦어 보여 넣지 않는다), 걸음 꼬리표(기록이 없으면 숨긴다), 다음 일정, 마이크.
- 대화는 하나에 파일 하나로 `filesDir/chats/<만든 시각>.json`에 화면과 `Agent.history`를 답이 끝날 때마다 저장한다. 목록은 파일의 수정 시각 순이다. 백업은 끈다(`allowBackup="false"`, P3). 되돌리기는 저장하지 않는다. 기록이 한도(`Agent.MAX_CHARS`, 문맥에 맞춘 `maxChars`)의 4분의 3을 넘으면(`crowded`) 차례가 끝난 뒤 화면(워치는 답을 보낸 뒤)이 `compact()`를 뒤에서 부른다: 뒤쪽 절반만 남기고 앞부분은 모델이 쓴 3~5줄 요약(`[앞 대화 요약]`)으로 남긴 첫 사용자 말 앞에 붙이고 파일에 저장한 뒤 맥의 캐시를 채운다 (`crowdedHistoryIsSummarizedBehindAndWarmed`). 요약을 기다리는 동안 다른 대화를 열었으면 그만둔다 (`compactLeavesAnotherChatAloneAndSaves`). 그 전에 말해 넘치면 오래된 말부터 잘린다.
- 화면은 늘 밝은 모드에 부드러운 민트 한 색이다(누구나 무난하게, 2026-12-17). 색은 `MainActivity.kt`의 `Bright`(테마)와 `Paper`·`Mint`·`MintSoft`뿐이고, 민트 글자·버튼은 흰 바탕·흰 글자와 대비 4.5:1을 넘게 고른 `Mint`(#1F7F5C)를 쓴다. 고정폭 글씨와 영문 꼬리표는 쓰지 않는다: 카드의 작은 꼬리표(`Hud`)도 한국어다 ("일정 3개", "확인이 필요해요"). 마스코트(`Pet`, 머리에 새싹이 난 동글동글한 생물, 표정 `Mood` 여섯: 기본·듣는 중·생각 중·기뻐요·졸려요·살펴보는 중(지금은 쓰지 않는다))는 그림 파일 없이 120칸 좌표로 직접 그린다. 아이콘 라이브러리 대신 직접 그린다(`Mic`, `RoundButton`). 위젯과 아침 알림도 같은 색이다.
- 알아서 챙기는 느낌(GOAL.md, 모두 모델 없이 앱 코드): 하는 일이 바뀌면 앞의 일을 `doneText()`로 한 일("캘린더 봤어요")로 바꿔 기다리는 줄 위에 체크로 쌓고, 두 단계 이상이면 그 차례의 맨 앞에 `Item.Steps`("2단계로 찾았어요 ›", 누르면 펼침)를 남긴다. 첫 화면의 먼저 챙겨 주기는 `nudges()`(일정·통화 → 두 줄까지, 버튼 `Step`: ask·alarm·dial·sms)가 만든다. 첫 화면에서는 권한을 묻지 않는다: 통화 기록은 이미 허용했을 때만 읽는다. alarm은 게이트로 `alarm_set`을 바로 부르고, dial·sms는 다이얼·문자 쓰기 화면만 연다. 답 카드 아래 버튼은 `nextSteps()`가 카드 종류로 정하고 누르면 그 말로 묻는다 (마지막 차례의 마지막 카드, 그 뒤에 비서의 말이 붙어도). 같은 도구를 두 번 부르면 두 단계로 센다 (서울 날씨, 부산 날씨). 규칙을 바꾸면 `AgenticTest`를 고친다.
- 대화 목록과 설정(2026-12-18): 윗줄의 목록 버튼은 지난 대화만 보이는 `Chats`를 열고, 맨 위의 "설정 ›" 줄이 `Settings`를 연다 (뒤로 가기: 설정 → 목록 → 대화). 설정은 처음 쓰는 사람도 알아보게 묶음(알림, 읽어 주기, 기억, 홈 화면)마다 흰 카드(`Group`) 하나, 줄(`Setting`)마다 제목·한 줄 설명·오른쪽 조작(스위치 `Toggle`, 값, `Arrow`). 받는 시각, 목소리 고르기, 기억 목록은 켜거나 눌렀을 때만 펼친다. 설명은 한 줄로 짧게, "맥"·"엔진" 같은 말은 쓰지 않는다 (읽어 주는 프로그램 이름은 `engineName()`으로 "삼성", "구글"). 한국어 설명은 `.phrase`(`LineBreak.WordBreak.Phrase`와 언어 `ko-KR`)로 낱말 중간에서 줄을 바꾸지 않는다. Phrase는 글의 언어가 한국어일 때만 먹어 언어를 같이 정한다 (영어로 둔 에뮬레이터에서 "있어\n요"로 끊겼다). 두 줄 넘게 늘어날 수 있는 한국어 글(대화의 말풍선과 비서의 말도)에는 붙인다. 설정 줄을 더하면 맞는 묶음에 넣고 `Line()`으로 나눈다.
- 하루 정리(`Evening`, Background.kt): 차례가 끝날 때마다 거친 단계를 `Evening.log`로 `settings`에 오늘 날짜와 함께 쌓고(날짜가 바뀌면 비운다), 정한 시각(켜면 21:30)에 `recap()`이 묶어 알린다. 검색어는 잠금 화면에 보이지 않게 "검색했어요"로 바꾸고(`recapLabel`), 한 일이 없는 날은 보내지 않는다. 아침 브리핑과 같은 `daily()` 예약, 같은 설정 화면(`Daily`). 맥 없이 돈다.
- 네이버에서 확인: 마지막 차례가 비서의 말 한 번뿐이고(카드도 알림도 없이) 길거나 사실을 물었으면 아래에 버튼을 붙인다 (`checkUrl`). 누르면 앱 안의 웹 화면(`Web`)이 열리고 [읽고 다시 답하기]를 누를 때만 그 페이지의 글(`pageText`)로 `Agent.send(page = …)`를 부른다. 페이지 차례에는 도구를 돌리지 않는다 (`pageIsReadOnceWithoutToolsAndLeavesHistory`). 앱이나 모델이 페이지를 열거나 누르는 코드, `addJavascriptInterface`를 넣지 않는다.
- 밖에서 온 것(위젯의 마이크, 옆 버튼 `ACTION_ASSIST`, [공유] `ACTION_SEND`)은 `arrive()` 하나가 받는다. 공유받은 것은 붙이기만 하고 저절로 보내지 않는다. 웹 페이지 하나(`sharedLink`)면 웹 화면으로, 글이면 입력창 위(`Clip`)로, 사진이면 고른 사진처럼. 공유받은 글은 `Agent.send(shared = …)`로만 넘긴다: 그래야 그 차례가 바깥 글을 읽은 차례가 된다 (`sharedTextIsOutsideTextForThatTurn`).
- 보이는 기억: 차례가 끝나면 `usedFacts()`가 기억 문장과 그 차례에 보인 글(비서의 말, 카드) 사이에 공백을 뺀 네 글자 넘는 같은 조각이 있고 사용자의 말에는 없으면 "기억을 썼어요: …" 한 줄을 붙인다. 모델 프롬프트는 바꾸지 않는다. 같은 낱말이 다른 도구에서 와도 기억으로 볼 수 있다 (`RecapTest`).
- 알려 주기(`watch`): `Watches`(Background.kt)가 `settings`의 JSON에 두고 시각마다 `MorningReceiver`를 깨운다(`CHECK`, 5분 창). 휴대폰을 다시 켜면 남은 것을 다시 예약한다. 확인과 알림 글은 맥 없이 `watchText()`가 만든다 (걸음이 목표를 채웠으면 알리지 않는다). 앱 밖이라 `quietPhone`만 쓴다. 규칙을 바꾸면 `WatchTest`를 고친다.
- 날씨의 오늘 비 확률은 시간별 예보로 지금부터 남은 시간만 센다 (`restOfDay`, 하루 값은 지나간 아침 비까지 세어 오후에 "비 100%"로 보였다). 카드는 "이따 비 10%".
- 첫 화면의 요약(`brief()`)은 앱이 캘린더를 직접 읽어 만든다. 모델을 부르지 않는다. 대화에서 요약을 물으면 `calendar_left`가 같은 카드와 `summary()`의 글을 낸다. 개수와 시간 계산은 모델에 맡기지 않는다.
- 기억(`Memory`)은 `filesDir/memory.json`에 저장하고 `SYSTEM + memory.prompt()`로 모델에 넘긴다. 기억이 바뀐 차례는 시작할 때의 기억으로 끝내고(`send`의 `head`), 끝나서 `stale`이면 화면(워치는 답을 보낸 뒤)이 `warm()`을 뒤에서 부른다 (`memoryChangeWaitsForTheNextTurnAndIsWarmedBehind`). 설정의 "기억"에서 보고 지운다. 카드 없는 1등급 결과는 `screen.notice(text, undo)`로 알린다.
- 스피커: 휴대폰의 `TextToSpeech`. 켜 두면 모델의 요약 답만 `speakable()`(시각을 "오후 1시 30분"으로, 기호를 뺌)로 읽는다. 카드는 자동으로 읽지 않고 카드의 [듣기]로만 `readout()`을 읽는다. 엔진(삼성·구글), 목소리, 빠르기는 설정의 "읽어 주기"에서 고른다. 인터넷이 필요한 목소리는 보이지 않는다 (P3). 설정은 `SharedPreferences`의 `voice`, `engine`, `voiceName`, `rate`.
- 서버 목록은 빌드할 때 `~/.config/bonsai/servers`에서 읽어 `BuildConfig.MODEL_URLS`(공백으로 구분)에 넣는다. 없으면 빈 목록이다 (앱은 OFFLINE, 저장소에 주소를 두지 않는다). 앱은 1분마다 목록에서 닿는 첫 맥을 고르고(`server`), 새로 닿으면 `Llm.context()`로 문맥 크기를 읽어 `Agent.fit()`으로 기록 길이를 맞추고 `Agent.warm()`으로 캐시를 채운다. 그 전에, 그리고 1분마다 서버가 막 켜졌으면 `Llm.restore()`가 맥에 남긴 앞부분 캐시(도구 정의와 `SYSTEM`까지)를 불러오거나 만들어 남긴다. 평문 HTTP는 그 목록의 호스트에만 열린다: 빌드가 `build/generated/net/res/xml/network.xml`을 만든다 (domain이 없는 domain-config는 휴대폰이 거부해 앱이 켜지지 않으니 빈 목록이면 뺀다).

## 워치

- 갤럭시 워치(Wear OS 6)용. applicationId가 휴대폰 앱과 같다 (Data Layer는 서명이 같은 같은 앱끼리만 주고받는다). [말하기]로 들은 말을 휴대폰에 보내고 답을 받는다 (W3). 쓱 보기 글(타일, 시계 화면 조각)은 휴대폰이 위젯을 새로 그릴 때 `/glance` 데이터로 넣는다. 지난 일정은 다음 글이 올 때까지 "남은 일정 없음"이다.
- 검은 바탕에 민트 한 색. 휴대폰의 민트(#1F7F5C)는 검은 바탕에서 어두워 #6ED3AC를 쓴다. 타일은 워치의 테마 색(보라)을 끄고(`allowDynamicTheme = false`) 같은 민트를 넣는다.
- 한 화면에 한 가지: 큰 값 하나와 말 한 줄, 아래 버튼(`EdgeButton`) 하나. 버튼 글은 다섯 자 안쪽 ("휴대폰에서 지도"는 두 줄로 꺾였다).
- 목록은 `ScalingLazyColumn`에 `autoCentering = null`과 세로 가운데 정렬. 가운데 맞춤을 켜 두면 목록이 끝에 있지 않다고 보고 아래 버튼이 접혀 글이 사라졌다.
- 작은 둥근 조각에 제목(title)을 넣으면 숫자와 겹친다: 걸음 고리는 숫자만.
- 에뮬레이터 (AVD `wear6`, `system-images;android-36;android-wear-signed;arm64-v8a`, `wearos_large_round`):

```bash
adb -e install -r wear/build/outputs/apk/debug/wear-debug.apk
adb -e shell am start -n me.andrew.assistant/me.andrew.assistant.wear.Main --ez demo true   # 예시 글을 넣는다. --es screen wait|answer 면 기다리는 화면, 답 화면
adb -e shell "am start -n me.andrew.assistant/me.andrew.assistant.wear.Ask --es ask '내일 일정 알려 줘'"   # 디버그 빌드: 말 대신 글로 휴대폰에 묻는다 (짝지은 휴대폰이 없으면 "휴대폰에 닿지 않아요")
adb -e shell am broadcast -a com.google.android.wearable.app.DEBUG_SURFACE --es operation add-tile --ecn component me.andrew.assistant/me.andrew.assistant.wear.Tile
adb -e shell am broadcast -a com.google.android.wearable.app.DEBUG_SYSUI --es operation show-tile --ei index 0
# 시계 화면 조각: 칸이 있는 시계 화면(AnalogArc)으로 바꾸고 칸 0~3에 넣는다 (type 3 짧은 글, 5 고리)
adb -e shell am broadcast -a com.google.android.wearable.app.DEBUG_SURFACE --es operation set-watchface --ecn component com.google.android.wearable.watchface.rwf/com.google.android.wearable.watchface.analogarc.AnalogArcWatchFaceService
adb -e shell am broadcast -a com.google.android.wearable.app.DEBUG_SURFACE --es operation set-complication --ecn component me.andrew.assistant/me.andrew.assistant.wear.NextSource --ecn watchface com.google.android.wearable.watchface.rwf/com.google.android.wearable.watchface.analogarc.AnalogArcWatchFaceService --ei slot 0 --ei type 3
```
