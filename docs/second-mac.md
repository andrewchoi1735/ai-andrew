# 다른 맥(맥북 에어)을 모델 서버로 세우기

집의 맥북 에어처럼 다른 맥에서도 모델 서버를 띄워, 휴대폰 앱이 닿는 맥을 골라 쓰게 하는 순서다.
에어 앞에서 1~6을, 앱을 빌드하는 맥(맥북 프로)에서 7을 한다. 30분쯤 걸리고, 대부분은 모델(약 8GB)을 받는 시간이다.

## 0. 준비물

- Apple Silicon(M 칩) 맥, 메모리 16GB 이상. 8GB 맥에서는 이 모델이 돌지 않는다.
- 디스크 여유 15GB 이상.
- 휴대폰에서 쓰는 Tailscale 계정.

메모리 확인:

```bash
sysctl -n hw.memsize | awk '{print $1/1073741824 " GB"}'
```

## 1. Homebrew 설치

이미 있으면 건너뛴다 (`brew --version`이 나오면 있다).

```bash
/bin/bash -c "$(curl -fsSL https://raw.githubusercontent.com/Homebrew/install/HEAD/install.sh)"
```

설치가 끝나면 화면 끝에 나오는 "Next steps"의 두 줄(`echo ... >> ~/.zprofile`, `eval ...`)을 그대로 실행한다.

## 2. Tailscale 설치와 로그인

1. App Store에서 Tailscale을 설치한다. `/Applications/Tailscale.app`에 깔려야 한다 (serve.sh가 이 경로를 쓴다).
2. 메뉴 막대의 Tailscale에서 휴대폰과 같은 계정으로 로그인한다.
3. 확인 (100.으로 시작하는 주소가 나오면 된다):

```bash
/Applications/Tailscale.app/Contents/MacOS/Tailscale ip -4
```

## 3. 파일 두 개 옮기기

맥북 프로에서 에어로 AirDrop으로 보낸다.

| 파일 | 맥북 프로의 위치 | 왜 |
|---|---|---|
| `api-key` | `~/.config/bonsai/api-key` | 앱은 열쇠를 하나만 안다. 에어도 같은 열쇠여야 한다 |
| `serve.sh` | 프로젝트의 `mac/serve.sh` | 서버를 띄우는 스크립트 |

`~/.config`는 숨은 폴더라 맥북 프로에서 아래 명령으로 Finder에 띄운 뒤 AirDrop으로 보낸다. 열쇠 파일의 내용은 화면이나 메신저에 붙여 넣지 않는다.

```bash
open -R ~/.config/bonsai/api-key
```

```bash
open -R ~/Andrew/mac/serve.sh
```

에어에서는 받은 파일(다운로드 폴더)을 제자리로 옮긴다:

```bash
mkdir -p ~/.config/bonsai ~/bonsai
```

```bash
mv ~/Downloads/api-key ~/.config/bonsai/ && chmod 600 ~/.config/bonsai/api-key
```

```bash
mv ~/Downloads/serve.sh ~/bonsai/ && chmod +x ~/bonsai/serve.sh
```

네이버 검색 열쇠와 `cjk-tokens.sh`는 옮기지 않는다. 둘 다 앱을 빌드하는 맥에서만 쓴다.

## 4. 서버 띄우기

```bash
cd ~/bonsai && ./serve.sh
```

- llama.cpp가 없으면 Homebrew로 먼저 깐다.
- 첫 실행은 모델을 받느라 오래 걸린다. 다음부터는 1분 안에 뜬다.
- 맨 앞에 이런 줄이 나오면 메모리에 맞춰 설정이 골라진 것이다:
  `메모리 16GB, 문맥 16384, 프롬프트 보관 1024MB, 주소 ...`
  (16GB 맥은 문맥 16K, 24GB 이상은 32K)
- `listening on` 줄이 나오면 다 뜬 것이다.
- 이 터미널 창을 닫거나 Ctrl-C를 누르면 서버가 멈춘다. 창을 열어 둔다.
- 휴대폰에서 이 맥을 말로 조종하려면(소리, 화면 끄기, 앱 열기) `mac/control.py`도 같이 옮겨 새 창에서 `python3 ~/bonsai/control.py`를 켠다 ([mac.md](mac.md)). 파이썬이 없으면 맥이 개발자 도구 설치를 묻는다.

## 5. 잘 떴는지 확인

에어에서, 새 터미널 창을 열고:

```bash
curl -s http://127.0.0.1:8080/health
```

`{"status":"ok"}`가 나오면 된다. 실제로 답하는지 (열쇠 값은 화면에 나오지 않는다):

```bash
curl -s http://127.0.0.1:8080/v1/chat/completions -H "Authorization: Bearer $(cat ~/.config/bonsai/api-key)" -H 'Content-Type: application/json' -d '{"messages":[{"role":"user","content":"안녕, 한 문장으로 자기소개 해 줘"}],"chat_template_kwargs":{"enable_thinking":false}}'
```

한국어 답이 `content`에 나오면 된다. 처음 한 번은 수십 초 걸릴 수 있다.

## 6. 덮개와 전원

- serve.sh는 서버가 도는 동안 맥이 잠들지 않게 한다 (`caffeinate`). 화면은 꺼져도 된다.
- **전원에 꽂고 덮개를 연 채로 둔다.** 덮개를 닫으면 잠들고 비서도 멈춘다.
- 저전력 모드는 끈다 (시스템 설정 → 배터리). 켜 두면 많이 느려진다.

## 7. 앱이 에어를 쓰게 하기 (맥북 프로에서)

1. 에어의 Tailscale 이름을 확인한다. 목록에서 에어 줄의 이름이다 (예: `macbook-air`):

```bash
/Applications/Tailscale.app/Contents/MacOS/Tailscale status
```

2. 서버 목록 파일을 만든다. **위에서부터 닿는 첫 맥을 쓰니 순서가 우선순위다.** 맥북 프로 줄도 꼭 적는다:

```bash
printf 'http://<맥북 프로 이름>.<tailnet>.ts.net:8080\nhttp://<에어 이름>.<tailnet>.ts.net:8080\n' > ~/.config/bonsai/servers
```

   이름은 1의 목록에서, `<tailnet>`은 Tailscale 관리 화면(DNS)의 tailnet 이름으로 바꾼다. 에어를 먼저 쓰고 싶으면 두 줄의 순서를 바꾼다.

3. 맥북 프로에서 에어에 닿는지:

```bash
curl -s http://<에어 이름>.<tailnet>.ts.net:8080/health
```

4. 앱을 다시 빌드해 휴대폰에 설치한다 (Claude에게 "서버 목록 넣고 빌드해 줘"라고 해도 된다):

```bash
cd ~/Andrew/android && ./gradlew assembleDebug && adb install -r app/build/outputs/apk/debug/app-debug.apk
```

앱은 1분마다 목록의 맥에 닿는지 보고, 닿는 첫 맥을 쓴다. 맥북 프로가 꺼져 있으면 1분 안에 에어로 넘어간다. 넘어간 직후 첫 질문은 에어가 캐시를 채우느라 조금 더 걸린다. 맥마다 앞부분 캐시 파일(약 700MB, `~/.cache/bonsai/slots`)을 처음 한 번 만들고, 다음부터는 서버를 다시 켜도 불러온다.

## 안 될 때

| 증상 | 확인할 것 |
|---|---|
| `Tailscale에 로그인돼 있지 않습니다` | 2를 다시. 메뉴 막대의 Tailscale이 연결돼 있는지 |
| `brew: command not found` | 1의 "Next steps" 두 줄을 실행했는지. 터미널을 새로 연다 |
| `새 열쇠를 만들었습니다`가 나옴 | 열쇠를 옮기기 전에 띄웠다. 3의 열쇠를 다시 옮기고(덮어쓴다) 서버를 다시 띄운다 |
| 앱에 "맥의 모델에 닿지 못했어요" (윗줄은 ONLINE) | 열쇠가 맥북 프로와 다르다 (401). 3을 다시 |
| 윗줄이 계속 OFFLINE | 휴대폰의 Tailscale이 켜져 있는지. 휴대폰 Tailscale 설정에서 "Use Tailscale DNS"가 켜져 있는지 (이름으로 찾는 데 필요) |
| 윗줄이 계속 OFFLINE인데 맥에서 `tailscale ping`은 된다 | 맥에 Cloudflare WARP가 켜져 있으면 휴대폰에서 맥으로 오는 연결이 끊긴다 (둘 다 `100.x` 주소를 쓴다, 2026-12-14). WARP를 끄면 된다. 휴대폰 Tailscale 기록(`adb logcat`)에 `open-conn-track: timeout opening ... :8080`이 남는다 |
| 모델이 안 올라가거나 아주 느림 | 다른 앱을 닫고 `CTX=8192 ./serve.sh`로 띄운다 |
| 답이 맥북 프로보다 느림 | 정상이다. 에어는 메모리 대역폭이 맥북 프로의 절반 이하라 글 만드는 속도가 2~3배 느리다 |

## 나중에

- 맥북 프로에서 `mac/serve.sh`가 바뀌면 에어에도 다시 옮긴다.
- 모델 파일을 바꾸면 맥북 프로에서 `mac/cjk-tokens.sh`를 다시 돌리고 앱을 빌드한다 (두 맥이 같은 모델이어야 한다).
