#!/bin/sh
# 맥의 모델 서버. 이 맥 안(127.0.0.1)과 Tailscale 주소에만 연다. 설정의 근거는 GOAL.md "0단계 결과".
# 휴대폰 앱은 ~/.config/bonsai/api-key의 값을 Bearer로 보낸다. 값을 화면이나 문서에 옮기지 않는다.
#
# 어느 맥에서나 이 파일 하나로 돈다 (루트 CLAUDE.md "주소와 인증"). 새 맥에 세우는 순서는 docs/second-mac.md.
set -e
KEY="$HOME/.config/bonsai/api-key"
if [ ! -f "$KEY" ]; then
  mkdir -p "$(dirname "$KEY")"
  (umask 077; openssl rand -hex 24 > "$KEY")
  echo "새 열쇠를 만들었습니다. 다른 맥의 열쇠를 쓰려면 이 파일을 그것으로 바꾸세요: $KEY" >&2
fi
command -v llama-server >/dev/null || brew install llama.cpp
TS=/Applications/Tailscale.app/Contents/MacOS/Tailscale
IP=$("$TS" ip -4) || { echo "Tailscale에 로그인돼 있지 않습니다" >&2; exit 1; }
# 메모리에 맞춘다 (2026-11-30, -lv 4로 잰 GPU 몫): 모델 7.0GB + 사진 해석 0.9GB + 계산 0.3GB + 문맥 KV(1K 토큰에 64MB, 32K면 2GB).
# 32K면 GPU에 약 10.3GB. 16GB 맥은 macOS가 GPU에 3분의 2(약 10.7GB)까지만 내줘 빠듯해서 16K(약 9.3GB)로 줄인다.
# 지난 프롬프트를 보관하는 캐시(--cache-ram, 기본 8GB)도 16GB 맥에서는 1GB로 줄인다. 앱은 서버의 문맥 크기를 읽어 기록을 맞춰 자른다.
# 문맥 체크포인트(--ctx-checkpoints, 기본 32개)도 16GB 맥에서는 4개로 줄인다. 이 모델은 하나가 약 150MB라 긴 대화에서 쌓이면 스왑으로 밀린다.
# (2026-12-19, 맥북 에어 M3 16GB, 14.5K토큰까지 자라는 대화 13분: 늘어난 스왑 8.7GB → 3.7GB, 생성 속도와 응답 시간은 같거나 조금 나았다.
#  앱이 앞 기록을 잘라 내거나 바꾸면 처음부터 다시 읽는 일이 조금 늘 수 있다.)
GB=$(( $(sysctl -n hw.memsize) / 1073741824 ))
if [ "$GB" -lt 16 ]; then echo "메모리 ${GB}GB로는 27B 모델(7GB)과 macOS가 함께 올라가지 않습니다. 16GB 이상이어야 합니다" >&2; exit 1; fi
if [ "$GB" -ge 24 ]; then DEFAULT_CTX=32768; DEFAULT_CACHE=8192; DEFAULT_CKPT=32; else DEFAULT_CTX=16384; DEFAULT_CACHE=1024; DEFAULT_CKPT=4; fi
CTX=${CTX:-$DEFAULT_CTX}
CACHE=${CACHE:-$DEFAULT_CACHE}
CKPT=${CKPT:-$DEFAULT_CKPT}
echo "메모리 ${GB}GB, 문맥 ${CTX}, 프롬프트 보관 ${CACHE}MB, 체크포인트 ${CKPT}개, 주소 $(hostname -s) / $IP" >&2
# 도구 정의와 시스템 프롬프트까지 읽은 캐시를 앱이 여기에 남기고, 서버를 다시 켜면 불러온다 (Llm.restore, 첫 질문 40초 → 1.4초).
# 기억과 대화 앞에서 자른 것이라 개인 데이터가 없다 (P3). 하나에 약 700MB라 최근 둘만 남긴다.
SLOTS="$HOME/.cache/bonsai/slots"
mkdir -p "$SLOTS"
ls -t "$SLOTS"/*.bin 2>/dev/null | tail -n +3 | while read -r f; do rm -f "$f"; done
# caffeinate: 서버가 도는 동안 맥이 잠들지 않게 한다 (화면은 꺼져도 된다). 맥북은 전원에 꽂고 덮개를 연 채로 둔다. 덮으면 잠든다.
exec caffeinate -is llama-server -hf prism-ml/Ternary-Bonsai-2.5-27B-GGUF:Q2_0 \
  --host "127.0.0.1,$IP" --port 8080 --api-key-file "$KEY" \
  -ngl 99 -fa on -c "$CTX" --cache-ram "$CACHE" --ctx-checkpoints "$CKPT" -np 1 --min-p 0 --top-k 20 --no-webui --slot-save-path "$SLOTS"
