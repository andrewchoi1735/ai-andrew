# 개인 비서 (로컬 AI)

내 안드로이드 휴대폰에서 쓰는 생활 비서. 나 혼자 쓴다. 코드는 공개할 수 있지만 서비스로 배포하지 않는다. 목표, 정책(P1~P7), 단계와 측정 결과는 [GOAL.md](GOAL.md)에 있다. 코드를 바꾸기 전에 관련 정책을 확인한다.

## Architecture

디렉터리로만 나눈 모노레포다. JS 패키지가 없어 workspace 도구는 쓰지 않는다.

```
android/ 앱 ──Tailscale──▶ mac/ llama-server :8080 (Ternary Bonsai 2.5 27B, OpenAI 호환 API)
 └ 대화 화면, 에이전트 루프,  └─────▶ mac/control.py :8081 (맥 조종, 정해진 명령 다섯 개)
   승인 게이트, 도구, A2UI 카드
```

맥에는 모델 서버와 맥 조종을 받는 작은 프로그램(`control.py`)만 있다. 에이전트 루프, 승인, 도구 실행은 전부 앱 안에서 일어난다. `control.py`는 명령 하나만 받고 대화나 데이터를 받지 않는다 ([docs/mac.md](docs/mac.md)).

## Packages

- `mac/`: 모델 서버 실행 스크립트(`serve.sh`), 휴대폰이 시키는 맥 조종(`control.py`, 파이썬 표준 라이브러리만), 측정(`bench.sh`), 금지 토큰 목록 만들기(`cjk-tokens.sh`). llama.cpp(Homebrew)와 Tailscale 앱이 필요하다.
- `windows/`: 윈도우 PC를 모델 서버로 쓸 때의 `serve.ps1` (`mac/serve.sh`와 같은 설정, 시험하지 않음). 순서는 [docs/windows.md](docs/windows.md).
- `android/`: Kotlin + Jetpack Compose 앱(`app/`). 의존성은 Compose와 Activity, 워치와 주고받는 `play-services-wearable`뿐이다. 갤럭시 워치 앱(`wear/`, 말하면 휴대폰이 답한다, [docs/watch.md](docs/watch.md))과 둘이 같이 쓰는 마스코트(`shared/`)도 여기 있다.

## Integration Points

앱과 맥의 계약은 아래가 전부다. 이 절이 단일 출처다.

**주소와 인증.** `http://<맥의 Tailscale 주소나 이름>:8080`. 서버가 될 맥은 여러 대일 수 있다: 앱을 빌드하는 맥의 `~/.config/bonsai/servers`에 한 줄에 하나씩 순서대로 적고(없으면 빈 목록이라 앱은 OFFLINE), 앱은 그중 닿는 첫 맥을 쓴다. 저장소에는 주소를 두지 않는다. Tailscale 이름(`<이름>.<tailnet>.ts.net`)이나 IP로 적는다. 평문 HTTP는 그 목록의 호스트에만 허용한다: 빌드가 목록으로 `network.xml`을 만든다. 앱은 Tailscale의 VPN에 묶은 연결로만 맥에 말을 건다 (`overTailscale`): 꺼져 있으면 아무것도 보내지 않고 OFFLINE이다. 모든 요청에 `Authorization: Bearer <열쇠>`. 열쇠는 `~/.config/bonsai/api-key` 하나를 모든 서버 맥이 같이 쓴다. 열쇠는 APK에 넣지 않고 `sh android/keys.sh`로 휴대폰에 넣는다 (앱이 Keystore로 암호화한다, [SECURITY.md](SECURITY.md)). 서버는 127.0.0.1과 Tailscale 주소에만 열린다. 새 맥에 서버를 세우는 순서는 [docs/second-mac.md](docs/second-mac.md).

**살아 있는지.** 앱은 화면에 있는 동안 1분마다(닿지 않으면 15초마다) `GET /health`로 맥에 닿는지 본다 (열쇠 없이 열리는 llama-server 기본 경로). 닿지 않으면 윗줄에 OFFLINE과 안내 띠를 보인다. 그동안에도 타이머, 알람, 오늘 남은 일정은 앱이 모델 없이 알아듣고 바로 한다 (`offline()`). 맥에 새로 닿으면 `GET /props`로 그 맥의 문맥 크기를 읽어 대화 기록 길이를 맞추고(메모리가 작은 맥은 문맥이 짧다. 기록이 차면 차례가 끝난 뒤 앞부분을 모델의 요약으로 바꾼다: 요약 부탁은 지금 기록 끝에 붙여 보내 캐시를 깨지 않는다), 시스템 프롬프트와 기록을 `max_tokens` 1로 한 번 보내 프롬프트 캐시를 미리 채운다. 처음 보는 시스템 프롬프트에서 첫 질문이 12초 → 5초가 됐다. 그 전에, 그리고 1분마다 확인할 때 서버가 막 켜졌으면(`GET /slots`의 `id_task`가 없으면. 서버가 3초 만에 다시 뜨면 앱은 끊긴 것을 못 본다) 도구 정의와 시스템 프롬프트(기억 앞)까지 읽은 캐시를 `POST /slots/0?action=restore`로 불러오고, 파일이 없으면 `/completion`(`n_predict` 0)으로 그 앞부분만 읽혀 `action=save`로 남긴다. 파일 이름은 프롬프트로 정한다(`p<해시>.bin`). 서버는 `--slot-save-path ~/.cache/bonsai/slots`로 켜고 최근 둘만 남긴다. 다시 켠 서버의 첫 질문이 40초 → 1.4초.

**모델 호출.** `POST /v1/chat/completions`. 보통 질문은 `stream: true`(SSE)로 받아 글이 오는 대로 화면에 띄운다 (첫 글자 약 1초). 도구 호출도 스트리밍 조각을 앱이 이어 붙인다. 사진 질문(`response_format`)은 스트리밍 없이 받는다. 답이 시작되기 전에 끊기면 1초 뒤 한 번만 다시 보낸다 (받은 것도 한 일도 없어 안전하다. 거절(401 등), 3분 넘게 답이 없는 것, 답하다 끊긴 것은 다시 보내지 않는다).

| 필드 | 값 |
|---|---|
| `messages` | `system` 하나 + 대화 기록. 사용자 말 앞에 `[지금: 2026-11-27T10:00 (금)]` 줄을 붙인다 |
| 사진 | 사용자가 사진을 보낸 차례에만 그 사용자 말의 `content`를 `[{"type":"image_url","image_url":{"url":"data:image/jpeg;base64,…"}}, {"type":"text","text":"…"}]`로 보낸다. 긴 변 1024px JPEG. 차례가 끝나면 기록에서 `[사진]` 글로 바꾼다. 사진 차례는 도구를 부르지 않고 한 번에 답하며, 도구 정의는 그대로 두고(캐시) `response_format`(json_schema)으로 답을 두 모양 중 하나로 받는다: `{mode: 글, to, lines[] ({o, t}, 15줄까지)}` 또는 `{mode: 무엇, name, confidence: 높음·보통·낮음, facts[] (3개까지), answer}`. 글이면 말은 앱이 "사진 속 글을 옮겼어요."로 붙인다 (모델이 쓰면 번역을 되풀이해 느리다). 세 번째 모양 `{mode: 일정, title, start, end, place, allDay}`이면 앱이 게이트로 `calendar_add`를 실행한다 (청첩장, 포스터). mode가 글이면 사진 번역(`TranslateCard`), 무엇이면 사진 카드(`DetailCard`). 사진 질문은 temperature 0.2로 묶는다. 형식 안내 글(`rule`)은 기록에 남기지 않는다. 맥의 서버는 이미지 해석 파일(mmproj)을 `-hf`로 함께 받아 둔다 |
| 웹 페이지 | 사용자가 앱 안에서 연 페이지를 읽게 한 차례에만 그 사용자 말의 `content`를 글 조각 둘(`PAGE_ASK`로 시작하는 말, 페이지 글 1,500자까지와 안내 `PAGE_RULE`)로 보낸다. 바깥 글이라 도구 호출이 와도 돌리지 않고, 차례가 끝나면 페이지 글은 기록에서 뺀다 |
| 공유받은 글 | 다른 앱의 [공유]로 받은 글은 그 사용자 말 뒤에 `[공유받은 글]`과 `[글 끝]`으로 감싸고 안내(`SHARED_RULE`)와 함께 붙인다 (3,000자까지, `SHARED_MAX`). 이어서 물을 수 있게 기록에 남긴다. 도구는 부를 수 있지만 바깥 글을 읽은 차례로 다룬다 (`Gate.turn(outside = true)`) |
| `tools` | 앱의 도구 정의 (OpenAI `function` 형식) |
| `chat_template_kwargs` | `{"enable_thinking": false}` (P7) |
| 샘플링 | `temperature` 0.7, `top_p` 0.8, `presence_penalty` 0 (1.5면 이름과 장소를 베껴 쓰다 틀린다) |
| `logit_bias` | 한자·가나 토큰 5만 9천 개를 `false`(금지)로 (`android/.../assets/cjk-tokens.json`, `mac/cjk-tokens.sh`가 만든다). 모델이 한국어 답에 가끔 한자를 섞어서다 ("온记录입니다"). 사용자가 번역·외국어·나라 이름(일본, 중국, 대만, 홍콩)을 말한 차례와 사진 질문에는 붙이지 않는다. 약 900KB지만 샘플링 값이라 캐시를 깨지 않고 속도도 같다. 모델 파일을 바꾸면 스크립트를 다시 돌린다 |

시스템 프롬프트와 도구 정의는 요청마다 같아야 한다 (기억이 바뀔 때만 예외. 그 차례는 시작할 때의 기억으로 끝내고, 끝난 뒤 앱이 새 기억으로 캐시를 채운다). 바뀌면 llama-server의 프롬프트 캐시가 깨져 첫 답이 수십 초 걸린다. 바뀌는 값(지금 시각)은 사용자 말에 붙인다.

**맥 조종.** `POST http://<같은 맥>:8081/run`, 같은 열쇠(Bearer), 본문 `{"action", "value"}`. 앱이 지금 쓰는 모델 서버 맥으로 간다. 명령(`status`, `volume`, `lock`, `open`, `quit`)과 입력 검사는 `mac/control.py`가 정하고, 틀리면 400과 `{"error": 이유}`(앱이 모델에 넘긴다). 표와 B(화면을 보고 누르기)는 재 보고 접었다 (과제 50%, 한 걸음 9초). 설계와 측정은 [docs/mac.md](docs/mac.md). 맥에서 `python3 mac/control.py`로 켠다.

**A2UI 카드.** 카드 도구(`show_*`)의 입력이 그대로 카드의 속성이 된다. 앱 안에서 아래 메시지로 바꿔 렌더러에 넘긴다.

```json
{"version": "1.0", "createSurface": {"surfaceId": "s1", "catalogId": "assistant/catalog/v1",
  "components": [{"id": "root", "component": "ScheduleCard", "title": "...", "items": [...]}]}}
```

| component | 도구 | 속성 |
|---|---|---|
| `ScheduleCard` | `calendar_read`, `calendar_left`, `calendar_add`, `calendar_update`, `calendar_delete` (모두 앱이 만든다) | `title`, `note` (제목 아래 한 줄, 선택), `badges[]` (작은 꼬리표, 선택, 3개까지), `items[]` (`day`: `2026-11-28`, `start`/`end`: `HH:MM`이고 종일이면 빈 문자열, `title`, `place`, `eventId` (선택). 1~20개) |
| `ListCard` | `contacts_find`, `calls_recent`, `sms_read`, `notifications_read`, `search` (앱이 만든다) | `kind` (`contacts`, `calls`, `messages`, `notes`, `search`), `title`, `items[]` (`time`, `title`, `sub`, `number`, `warn`, `link` (검색 결과의 웹 주소. http·https만 연다), `reply` (답장할 수 있는 알림의 id). 1~20개). 줄마다 [전화] [문자] [카톡] 버튼이 있다. 사용자가 직접 누르는 것이라 승인 카드를 거치지 않는다: [전화]는 번호를 넣은 다이얼 화면만 연다 (잘못 눌러도 걸리지 않게), [문자]는 문자 앱의 쓰기 화면, [카톡]은 카카오톡이 깔려 있으면 앱만 연다 (번호로 채팅방을 여는 길이 없다). 답장할 수 있는 알림에는 [답장]이 있다: 누르면 입력창 위에 그 대화방이 뜨고, 다음에 적거나 말한 글을 모델 없이 그대로 `note_reply`로 게이트에 넘긴다 (승인 카드는 똑같이 민다) |
| `HealthCard` | `health_read` (앱이 만든다) | `title`, `note` (선택), `days[]` (1~7개: `day`, `steps` (없으면 -1), `sleep` (`start`, `end`, `minutes`, `deep`, `rem`, `light`, `awake`. 없으면 null), `heart` (`avg`, `min`, `max`. 없으면 null), `workouts[]` (`name`, `minutes`)). 수면·걸음·심박 타일, 수면 단계 막대, 여러 날이면 날마다 막대. "삼성 헬스에서 보기"는 삼성 헬스 앱을 연다 |
| `DetailCard` | `alarm_set`, `timer_set`, `location_now`, `directions`, `taxi_open`, `weather`, `date_calc`, `app_usage`, `mac`, 사진 질문 (앱이 만든다) | `kind` (`alarm`, `timer`, `location`, `photo`, `route`, `weather`, `date`, `taxi`, `mac`, `usage`), `by` (길찾기 수단: `public`, `car`, `walk`), `photo` (사진 파일), `confidence`, `title`, `value` (크게 보일 값), `lines[]` (4줄까지), `bars[]` (사용 시간의 줄마다 막대 길이 0~100, 선택), `endsAt` (타이머가 끝나는 시각, epoch ms. 남은 시간이 1초마다 줄어든다), `watch` (워치의 시계에 맞춘 알람·타이머면 참. "시계에서 보기"를 그리지 않는다), `lat`·`lon` (위치의 지도 버튼). 알람·타이머는 "시계에서 보기", 위치는 "지도에서 보기", 택시는 "카카오 T 열기" |
| `TranslateCard` | `translate`, 사진 번역 (앱이 만든다) | `from`, `to` (언어 코드. 사진이면 `from`은 `photo`), `lines[]` (`o` 원문, `t` 번역. 20줄까지), `photo` (선택). 번역은 그 나라 말 목소리로 읽고 [번역 복사]가 있다 |

`ScheduleCard`의 일정을 누르거나 "캘린더에서 보기"를 누르면 휴대폰의 캘린더 앱이 열린다. `eventId`가 있으면 그 일정을, 없으면 그 날짜와 시각을 연다. 카드는 모두 앱이 도구 결과로 만든다. 모델에게 카드를 맡기면 가끔 글로만 답해서, 모델이 카드를 그리는 도구(`show_schedule`)는 뺐다. `eventId`는 `calendar_add`의 카드만 채운다.

카드는 필요해질 때 하나씩 늘린다 (GOAL.md의 다섯 개가 목표). 승인 카드는 카탈로그에 넣지 않는다 (P1).

**승인 카드 (2등급).** 앱이 직접 그린다. 2등급이 아니어도 `Tool.asks`가 참인 입력은 같은 카드를 띄운다: 맥에서 링크 열기(사이트 이름과 주소 전체), 남이 쓴 글을 읽은 차례의 기억하기. 묻는 한 문장("엄마에게 문자를 보낼까요?", `Approval.question`), 받는 사람(연락처 이름, 번호. 연락처에 없으면 붉은 경고), 보낼 내용을 게이트가 실행할 입력 그대로 보여 준다(`approval()`). 끝의 90%까지 밀어야 승인되고, 누르기나 말로는 승인되지 않는다. 워치에서 시킨 2등급은 휴대폰에 승인 알림을 띄우고 같은 카드를 기다린다 (2분, 워치에서는 승인하지 않는다, docs/watch.md W4). 저장할 때는 결과 한 줄만 남긴다.

**도구.** 등급은 GOAL.md P2를 따른다.

| 도구 | 등급 | 입력 | 결과 |
|---|---|---|---|
| `calendar_read` | 0 | `start`, `end` (현지 시각) | `ScheduleCard`를 보여 주고 `events[]` (`title`, `start`, `end`, `place`, `allDay`) |
| `calendar_add` | 1 | `title`, `start`, `end` (빈 문자열이면 1시간), `place`, `allDay` (참이면 `start`·`end`는 날짜이고 `end`는 마지막 날. 비우면 하루), `private` (참이면 비공개) | `done`, `calendar`. 앱이 넣은 일정을 `ScheduleCard`로 직접 보여 주고 카드에 되돌리기 버튼을 붙인다 |
| `calendar_update` | 1 | `id` (이 대화에서 `calendar_read`·`calendar_add`가 보여 준 일정만), `title`, `start`, `end`, `place` (바꿀 것만, 나머지는 빈 문자열. 시작만 바꾸면 길이를 유지) | 바꾼 일정을 `ScheduleCard`(note에 바꾸기 전)로 보여 주고 되돌리기. 반복 일정은 고치지 않는다 |
| `calendar_delete` | 1 | `id` (같은 조건) | 지운 일정을 `ScheduleCard`로 보여 주고 되돌리기(같은 내용으로 다시 넣는다. 알림·참석자는 돌아오지 않는다). 반복 일정은 지우지 않는다 |
| `calendar_left` | 0 | 없음 | 오늘 남은 일정 카드(앱이 만듦)와 `summary` (개수, 다음 일정까지 남은 시간은 앱이 계산) |
| `remember` | 1 | `fact` (1~100자) | 휴대폰에 저장하고 되돌리기 알림. 남이 쓴 글(`Tool.outside`: 문자, 알림, 검색 결과, 일정)을 읽은 차례에는 승인 카드를 민 뒤에만. 기억은 50개까지, 시스템 프롬프트 뒤에 붙는다 |
| `forget` | 1 | `fact` (기억 목록의 문장 그대로) | 지우고 되돌리기 알림 |
| `contacts_find` | 0 | `name` (1~30자) | `ListCard`(연락처)를 보여 주고 `contacts[]` (`name`, `numbers[]`). 10명까지 |
| `calls_recent` | 0 | `limit` (선택, 1~20) | `ListCard`를 보여 주고 `calls[]` (`name`, `number`, `kind`: 받음·건 전화·부재중·거절, `at`, `seconds`) |
| `sms_read` | 0 | `number` (선택), `limit` (선택, 1~20) | `ListCard`를 보여 주고 `messages[]` (`from`, `number`, `at`, `body`). 인증번호로 보이면 숫자를 가린다(P5). 바깥 글이라는 `note`가 붙는다 |
| `notifications_read` | 0 | `app` (선택, 앱 이름. 앱이 "카톡"을 카카오톡으로 맞춘다) | 지금 떠 있는 알림을 최근 것부터 15개까지 `ListCard`(notes)로 보여 주고 `notifications[]` (답장할 수 있는 대화면 `id`, `app`, `title`, `at`, `text` 150자까지)와 `count`. 음악처럼 계속 떠 있는 것과 우리 앱의 알림은 뺀다. 인증번호로 보이면 숫자를 가린다(P5). 바깥 글이라는 `note`가 붙는다. 사용자가 휴대폰 설정에서 알림 접근을 켜야 하고, 꺼져 있으면 [알림 접근 켜기] 줄을 띄운다. 알림을 지우지 않는다. 답장은 `note_reply` |
| `note_reply` | 2 | `id` (지금 떠 있는 알림의 것만), `text` (1~500자) | 알림의 [답장] 칸(`RemoteInput`)으로 카톡·메신저에 답한다. 승인 카드를 민 뒤에만. 카드의 받는 곳은 모델의 말이 아니라 알림의 대화방 이름이고, 단체방이면 "방에 있는 모두가 봐요"를 붙인다. `id`에 방 이름이 들어 있어 그 사이 알림이 다른 방으로 바뀌면 보내지 않는다. 보낸 뒤 5초 안에 앱이 그 알림을 지우거나 고치지 않으면 "보내졌는지 확인하지 못했다"고 한다. 메일 알림과 답장 칸이 없는 알림에는 `id`가 없다. 먼저 말을 걸지는 못한다 |
| `sms_send` | 2 | `number` (전화번호 꼴), `text` (1~500자) | 승인 카드를 민 뒤에만 보낸다. 조각마다 통신사에 넘어간 결과를 30초까지 기다려 실패면 "실행하지 못했다" (안 오면 보낸 것으로 본다) |
| `health_read` | 0 | `day` (마지막 날, 오늘이나 그 전), `from` (선택, 첫날. 7일 안. 이번 주면 월요일) | `HealthCard`를 보여 주고 `summary` (날마다 수면 시간·단계, 걸음, 심박, 운동과 여러 날의 합계·평균을 앱이 계산한 글). 기록이 시작되기 전의 빈 날은 빼고 카드의 `note`에 적는다. 수면은 깬 날짜에 붙는다 |
| `app_usage` | 0 | `day`, `from` (`health_read`와 같다), `app` (선택, 앱 이름 하나) | 앱을 화면에 띄운 시간을 `DetailCard`(usage)로. `summary`(날마다의 시간, 합계, 하루 평균, 많이 쓴 앱 8개)는 앱이 계산한다. 휴대폰의 사용 기록(`UsageStatsManager.queryEvents`)을 앱이 직접 센다(`useTime`): 홈 화면, 화면이 꺼진 동안, 앱 목록에 없는 창은 빼고, 나눠 쓴 화면은 합계에 한 번만. 이름은 비슷한 것 가운데 가장 가까운 하나. 못 찾으면 쓴 앱 이름들을 모델에 알려 준다. 사용자가 휴대폰 설정에서 사용 정보 접근을 켜야 하고, 꺼져 있으면 [사용 정보 접근 켜기] 줄을 띄운다 |
| `alarm_set` | 1 | `time` (24시간 HH:MM), `label` (선택), `repeat` (선택, 반복할 요일 월~일. 한 번이면 빈 배열) | 시계 앱에 맞추고 `DetailCard`. 되돌리기는 없다 (삼성 시계는 DISMISS_ALARM에 알람 목록만 연다). 끄기는 카드의 "시계에서 보기"로 사용자가. 다음에 울릴 때와 남은 시간은 앱이 계산한다. 한 번 울리는 알람은 날짜를 고를 수 없다. 워치에서 말했으면 워치의 시계에 맞춘다 (docs/watch.md "워치 시계") |
| `timer_set` | 1 | `seconds` (1~86400), `label` (선택) | 시계 앱에서 시작하고 `DetailCard`(남은 시간이 줄어든다). 되돌리기는 없다 (삼성 시계는 DISMISS_TIMER를 받고도 타이머를 그대로 둔다). 워치에서 말했으면 워치의 시계에 |
| `location_now` | 0 | 없음 | 대략적인 위치(동네). 모델에는 동네 이름과 정확도만, 좌표는 카드의 지도 버튼에만 쓴다 |
| `directions` | 0 | `to` (목적지 이름, 1~40자), `by` (선택: 대중교통·자동차·걷기) | 목적지 주소(Geocoder)와 지금 위치에서의 직선 거리를 `DetailCard`(route)로. 버튼은 깔린 지도 앱마다(네이버 지도 `nmap://route/…`, 카카오맵 `kakaomap://route?…`), 둘 다 없으면 `geo:`. 걸리는 시간은 지어내지 않고 지도 앱 버튼으로 보게 한다 |
| `taxi_open` | 1 | `to` (목적지 이름, 1~40자) | 넘겨주기 (GOAL.md P2 풀이, P8). 목적지를 Geocoder로 찾아 카카오 T를 그 좌표를 넣은 채로 연다 (`kakaot://taxi/set?dest_lat=&dest_lng=&ref=assistant`, `Phone.taxi`). 탑승 위치 확인과 호출은 사용자가 카카오 T에서 누른다. 주소와 "호출은 직접"을 담은 `DetailCard`(taxi, [카카오 T 열기])를 남기고 되돌리기는 없다. 모델에는 "아직 부르지 않았다"를 알린다. 카카오 T가 없으면 그렇게 답한다 |
| `weather` | 0 | `place` (선택, 비우면 지금 위치), `day` (선택, 오늘~6일 뒤) | Open-Meteo 예보를 `DetailCard`(weather)로. 인터넷으로는 소수점 한 자리로 줄인 좌표만 나간다(P3 예외). 요약 글은 앱이 만든다. 카드에 삼성 날씨 앱을 여는 버튼(그 앱은 데이터를 열어 주지 않는다) |
| `search` | 0 | `query` (1~50자, 개인 정보를 넣지 않는다), `kind` (선택: 웹·뉴스·장소·블로그. 백과는 전문 용어 사전뿐이라 뺐다) | 네이버 검색(NAVER API HUB `naverapihub.apigw.ntruss.com/search/v1/{webkr,news,local,blog}`, 헤더 `X-NCP-APIGW-API-KEY-ID`·`X-NCP-APIGW-API-KEY`) 결과를 `ListCard`(search, 제목에 검색어)로. 모델에는 5개까지와 "바깥 글" note (P5). 열쇠는 네이버 클라우드 콘솔의 API HUB Application에서 받아 맥의 `~/.config/bonsai/naver` (첫 줄 Client ID, 둘째 줄 Secret)에 두면 `keys.sh`가 모델 열쇠와 함께 휴대폰에 넣는다. 없으면 검색만 안 된다 |
| `date_calc` | 0 | `days` (오늘부터 며칠 뒤, 전이면 음수) 또는 `date` (그날, 둘 중 하나만) | 앱이 센 날짜와 요일을 `DetailCard`(date)로. `days`면 기념일 셈(오늘을 1일째)도 한 줄. `date`면 D-숫자. 모델은 날짜를 직접 세면 틀린다 (100일 뒤를 2월 5일로) |
| `watch` | 1 | `what` (날씨·걸음), `at` (확인할 현지 시각, 7일 안), `place` (날씨면 1~40자), `goal` (걸음 목표, 비우면 10000) | 그 시각에 휴대폰이 맥 없이 확인해 알림으로 알린다: 날씨는 그 장소의 지금 날씨·남은 시간 비 확률·최저, 걸음은 목표보다 적을 때만. 휴대폰의 `settings`에 두고 아침 알림처럼 5분 창으로 예약한다. 알림 한 줄(`notice`)과 되돌리기(예약 지우기). 알림 권한(걸음이면 백그라운드 건강 기록도)을 이때 묻는다 |
| `mac` | 1 (링크 열기는 승인 카드) | `action` (`status`, `volume`, `lock`, `open`, `quit`), `value` (음량 0~100, 영어 앱 이름이나 http(s) 주소) | 지금 쓰는 맥의 `control.py`에 보내고 결과를 `DetailCard`(mac)로. 음량은 되돌리기(전 값으로). 맥이 거절하면 그 이유를, 닿지 않으면 "control.py를 켜 두라"를 모델에 |
| `translate` | 0 | `original`, `translated` (1~1000자), `from`, `to` (언어 코드) | `TranslateCard`. 번역은 모델이 하고 앱은 보여 주고 읽는다 |
| `call` | 2 | `number` | 승인 카드를 민 뒤에만 건다 (`ACTION_CALL`) |

## Change Propagation

계약 변경은 이 문서 → `GOAL.md`(정책이 바뀔 때) → `android/` 순서로 한다. `mac/serve.sh`의 샘플링이나 포트를 바꾸면 이 문서의 표와 `windows/serve.ps1`도 바꾼다. `android/keys.sh`를 바꾸면 `android/keys.ps1`도 같이 바꾼다. `mac/control.py`의 명령을 바꾸면 docs/mac.md의 표, 이 문서의 `mac` 도구 줄, `Tools.kt`의 `mac` 설명을 같이 바꾼다.

## Cross-Package Rules

- 도구 실행은 `android/.../Gate.kt`의 `execute`만 거친다. 다른 길을 만들지 않는다.
- 2등급 도구는 사용자가 승인 카드를 끝까지 밀어야 실행된다. 2등급 이상을 추가하면 `GateTest` 수준의 테스트로 승인 없이 실행되지 않음을 확인한다.
- 모델이 낸 입력은 믿지 않는다. 도구마다 `validate`가 형식을 확인하고, 시각 같은 값은 앱이 맞춘다 (P6).
- 대화, 일정, 문자, 건강 데이터를 맥에 저장하지 않는다. `serve.sh`에 요청 내용을 남기는 로그 옵션을 켜지 않는다 (P3).
- 열쇠 값을 코드, 문서, 대화에 적지 않는다. 파일 이름으로만 가리킨다.
- 다른 앱은 링크(인텐트)로 열기만 한다. 다른 앱의 화면을 읽거나 대신 누르는 기능(접근성 서비스)은 넣지 않는다. 돈이 나가는 일은 그 앱에서 사용자가 누른다.
- 다른 사람이 쓰는 것을 전제로 한 기능(가입, 여러 사용자, 스토어 배포)을 넣지 않는다. 다른 사람이 자기 기기에서 빌드할 수 있게 하는 것(설정을 저장소 밖에 두기, 세우는 순서 문서)까지는 한다.
- 저장소에 개인 값(맥·휴대폰 주소, tailnet 이름, 기기 이름, 계정)을 적지 않는다. 주소는 `~/.config/bonsai/servers`에만 두고 문서에는 `<맥 주소>`처럼 쓴다.
