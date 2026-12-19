# Ternary Bonsai 2.5 27B 맥에서 돌리기

개인 비서 앱에서 쓰는 설정이다. 맥북 프로 M4 Pro, 메모리 24GB에서 측정했다.
파이썬은 쓰지 않는다. llama.cpp의 `llama-server` 하나만 띄우고, 앱이 OpenAI 호환 API로 직접 부른다.

## 1. 설치

필요한 것: Apple Silicon 맥(메모리 16GB 이상 권장), Homebrew.

```bash
brew install llama.cpp
llama-server --version     # build 11556 이상이어야 Q2_0을 읽는다 (우리는 1.1.0, build 12774)
```

- 이미 깔려 있으면 `brew upgrade llama.cpp`로 올린다. 오래된 빌드는 Q2_0을 몰라서 열리지 않거나 글이 깨진다.
- llama-cpp-python, transformers, Ollama 같은 다른 경로는 쓰지 않는다. 안에 든 llama.cpp가 오래됐거나, 맥의 GPU나 2비트 양자화를 제대로 못 쓴다.

## 2. 서버 실행

```bash
llama-server -hf prism-ml/Ternary-Bonsai-2.5-27B-GGUF:Q2_0 \
  --host 127.0.0.1 --port 8080 \
  -ngl 99 -fa on -c 32768 -np 1 --min-p 0 --top-k 20 --no-webui
```

| 옵션 | 뜻 |
|---|---|
| `-hf …:Q2_0` | Hugging Face에서 Q2_0 파일(약 8GB)을 받는다. 첫 실행 때 `~/.cache/huggingface`에 받고, 사진을 읽는 파일(mmproj)도 같이 받는다 |
| `-ngl 99` | 모든 층을 GPU(Metal)에 올린다. 빠지면 CPU로 돌아 몇 배 느려진다 |
| `-fa on` | flash attention |
| `-c 32768 -np 1` | 대화 칸 하나에 32K를 통째로 준다. `-np 4`로 두면 칸마다 8K로 나뉜다 |
| `--min-p 0 --top-k 20` | 기본 샘플링 (요청에서 덮어쓰는 값은 아래 3장) |

다른 기기(휴대폰 등)에서 부르려면 다음을 더한다.
- `--host 127.0.0.1,<Tailscale 주소>`: 인터넷 전체가 아니라 VPN 주소에만 연다.
- `--api-key-file <열쇠 파일>`: 요청에 `Authorization: Bearer <열쇠>`를 요구한다.

열쇠는 `openssl rand -hex 24`로 만든다. `0.0.0.0`으로 열지 않는다.

## 3. 요청 설정 (가장 중요)

`POST /v1/chat/completions`, 스트리밍 없음.

```json
{
  "messages": [
    {"role": "system", "content": "…(늘 같은 글)…"},
    {"role": "user", "content": "[지금: 2026-11-30T10:00 (월)]\n내일 일정 뭐 있어?"}
  ],
  "tools": [ … OpenAI function 형식 … ],
  "chat_template_kwargs": {"enable_thinking": false},
  "temperature": 0.7,
  "top_p": 0.8,
  "presence_penalty": 0,
  "max_tokens": 2048
}
```

1. **생각 모드를 끈다.** `"chat_template_kwargs": {"enable_thinking": false}`. 기본은 켜져 있다. 켜도 맞히는 비율은 같고 2~7배 느렸다(잡담 4초 → 29초).
   - 파이썬 `openai` 라이브러리는 모르는 인자를 받지 않는다. `extra_body={"chat_template_kwargs": {"enable_thinking": False}}`로 넣는다.
   - 요청을 고치기 어려우면 서버 쪽에서 끈다. `llama-server`에 `--reasoning off`를 더한다(build 12774의 `--help`에 있다).
   - 꺼졌는지는 응답에서 본다. `choices[0].message`에 `reasoning_content`가 없고, `content`에 `<think>`도 없어야 한다.
2. **시스템 프롬프트와 도구 정의를 매번 글자 하나 다르지 않게 보낸다.** 그래야 서버의 프롬프트 캐시가 앞부분을 다시 계산하지 않는다.
   - 깨지면 첫 답이 수십 초 걸린다.
   - 지금 시각처럼 바뀌는 값은 시스템 프롬프트가 아니라 사용자 말 앞에 붙인다.
3. **presence_penalty는 0.** 제조사 권장값 1.5에서는 이름과 장소를 베껴 쓰다 틀렸다("연세치과" → "연세치와").
4. **사진**: 그 차례 사용자 말의 `content`를 `[{"type":"image_url","image_url":{"url":"data:image/jpeg;base64,…"}}, {"type":"text","text":"…"}]`로 보낸다.
   - 긴 변 1024px JPEG로 줄인다.
   - 다음 차례부터는 기록에서 이미지를 빼고 `[사진]` 글로 바꾼다. 남겨 두면 매번 다시 읽느라 느려진다.
   - 사진 질문은 temperature 0.2로 낮춘다. 0.7에서는 "치icken", "카фе"처럼 다른 글자가 섞였다.
5. 답을 정해진 JSON으로 받고 싶으면 `response_format`에 `{"type":"json_schema", …}`를 넣는다. 도구 정의는 그대로 둔다(캐시).
6. 앱의 읽기 제한 시간은 넉넉히(우리는 180초) 둔다. 첫 요청이나 캐시가 깨진 요청은 오래 걸린다.
7. 체감 속도는 `"stream": true`로 크게 나아진다. 같은 긴 답이 전체 14초여도 첫 글자는 약 1초에 보인다. 도구 호출도 스트리밍되며 `delta.tool_calls`의 `index`별로 `function.arguments` 조각을 이어 붙인다.

## 4. 확인

```bash
time curl -s http://127.0.0.1:8080/v1/chat/completions \
  -H 'Content-Type: application/json' \
  -d '{"messages":[{"role":"user","content":"안녕, 한 문장으로 자기소개 해 줘"}],
       "chat_template_kwargs":{"enable_thinking":false},
       "temperature":0.7,"top_p":0.8,"presence_penalty":0}'
```

`--api-key-file`을 켰다면 `-H "Authorization: Bearer $(cat <열쇠 파일>)"`을 더한다.

우리 맥(M4 Pro 24GB)에서 잰 값:

| 항목 | 값 |
|---|---|
| 출력 | 초당 약 19토큰 |
| 입력 처리 | 초당 60~95토큰 |
| 한국어 잡담 | 약 4초 |
| 도구 부르는 질문 | 첫 요청 약 12초, 캐시가 맞으면 2~4초 |

이보다 몇 배 느리면 아래 표를 본다. 같은 조건으로 비교하려면 `mac/bench.sh`를 돌린다. 잡담, 캐시 없음/있음, 긴 답, 생각 켬의 다섯 가지를 재고, 열쇠가 없으면 열쇠 없이 부른다(`URL=… ./bench.sh`).

우리 맥의 `bench.sh` 결과 (2026-11-30):

| 항목 | 전체 | 입력 처리 | 출력 |
|---|---|---|---|
| 짧은 잡담 (생각 끔) | 4.9초 | 43토큰 | 21토큰, 19.2/초 |
| 긴 앞부분 2,279토큰, 캐시 없음 | 24.8초 | 97/초 | 19.0/초 |
| 같은 앞부분, 캐시 있음 | 1.4초 | 22토큰만 새로 계산 | 18.9/초 |
| 긴 답 158토큰 | 8.8초 | | 18.9/초 |
| 짧은 잡담 (생각 켬) | 10.8초 | | 127토큰 중 대부분이 생각 |

## 5. 느리거나 이상할 때

| 증상 | 원인 |
|---|---|
| 매번 첫 답이 수십 초 | 시스템 프롬프트·도구 정의가 요청마다 달라 캐시가 깨짐 (시각, 무작위 ID, 순서가 바뀌는 목록) |
| 모든 답이 느림 | 생각 모드 켜짐, `-ngl` 없음, 다른 앱이 GPU 메모리를 많이 씀 |
| 안 열리거나 글이 깨짐 | llama.cpp가 오래됨, 다른 양자화 파일 |
| 이름·숫자를 틀리게 베낌 | presence_penalty가 높음 |
| 메모리가 모자람 (16GB 맥) | GPU 몫은 모델 7.0GB + 사진 해석 0.9GB + 문맥 KV(1K 토큰에 64MB). macOS는 16GB 맥의 GPU에 약 10.7GB만 내준다. `-c 16384`로 줄이고, 지난 프롬프트 보관 캐시 `--cache-ram`(기본 8GB)을 1024로 줄인다. 긴 대화에서 스왑이 계속 늘면 문맥 체크포인트 `--ctx-checkpoints`(기본 32개, 하나에 약 150MB)를 4로 줄인다 |
| 긴 대화에서 앞을 잊거나 오류 | `-np`가 2 이상이라 컨텍스트가 나뉨, 또는 기록이 32K를 넘음 (오래된 말부터 잘라 낸다) |
| 일본어·중국어가 섞임 | 모델의 버릇. 프롬프트로는 막히지 않는다. 요청의 `logit_bias`에 한자·가나 토큰을 모두 `false`로 넣으면 아예 고르지 못한다 (우리 모델은 5만 9천 개, `mac/cjk-tokens.sh`가 `/detokenize`로 뽑는다). 서버의 `--logit-bias`는 명령 줄 길이 제한에 걸리고, 요청에 `logit_bias`가 있으면 서버 기본값을 지운다. 번역을 부탁받은 차례에는 빼야 한다 |
| 도구를 안 부르고 글로 지어냄 | 도구 설명이 모호함. "앞에서 본 것이라도 매번 다시 불러라"를 시스템 프롬프트에 적는다 |

## 6. 모델에게 맡기지 않는 것

27B를 2비트로 줄인 작은 모델이라, 다 맡기면 성능이 낮게 느껴진다. 아래는 앱이 하고 모델은 결과를 전하기만 한다.

| 앱이 맡는 일 | 이유 |
|---|---|
| 개수, 합계, 평균, 남은 시간, 다음 알람 계산 | 모델이 직접 더하면 틀린다. 일주일 걸음 합계가 42,480인데 41,680이라고 했다 |
| 목록·일정 화면 | 모델에게 그리게 하면 줄이거나 글로만 답한다. 도구 결과로 앱이 카드를 그린다 |
| 모델이 낸 입력 검사 | 시각 형식이 매번 다르다(`+09:00`이 붙거나 안 붙음). 앱이 검사하고 맞춘다 |
| 말투 유지 | 도구 결과 글에 "해요체로 답하세요"를 적는다. 모델이 결과 글의 말투를 따라 한다 |
