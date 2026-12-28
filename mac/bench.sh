#!/bin/sh
# 모델 서버 속도 재기. serve.sh(또는 같은 llama-server)가 돌고 있어야 한다.
# 다른 맥과 비교할 때 이 파일을 그대로 돌린다. 숫자는 llama-server가 응답에 넣어 주는 timings다.
# 끝나면 서버의 프롬프트 캐시가 바뀌어 앱의 다음 첫 질문이 한 번 느리다.
set -e
URL=${URL:-http://127.0.0.1:8080}
KEY=$(cat "${KEY_FILE:-$HOME/.config/bonsai/api-key}" 2>/dev/null || true)
OUT=$(mktemp)
# 열쇠는 나만 읽는 파일로 curl에 준다. 명령줄에 적으면 도는 동안 프로세스 목록(ps)에 보인다.
HDR=$(mktemp)
trap 'rm -f "$OUT" "$OUT.t" "$HDR"' EXIT
[ -z "$KEY" ] || printf 'Authorization: Bearer %s\n' "$KEY" > "$HDR"

# 앱의 시스템 프롬프트와 도구 정의 크기(약 3천 토큰)를 흉내 낸 긴 앞부분
LONG=$(yes '당신은 사용자의 휴대폰에서 일정, 연락처, 문자, 건강 기록을 다루는 비서입니다. 해요체로 짧게 답합니다.' | head -n 80 | tr '\n' ' ')

# 이름, 생각(true/false), 시스템 프롬프트, 사용자 말, 최대 토큰
ask() {
  jq -n --arg sys "$3" --arg q "$4" --argjson think "$2" --argjson max "$5" '{
    messages: [{role: "system", content: $sys}, {role: "user", content: $q}],
    chat_template_kwargs: {enable_thinking: $think},
    temperature: 0.7, top_p: 0.8, presence_penalty: 0, max_tokens: $max}' |
  curl -s -o "$OUT" -w '%{time_total}' "$URL/v1/chat/completions" \
    -H 'Content-Type: application/json' -H "@$HDR" -d @- > "$OUT.t"
  jq -r --arg n "$1" --arg t "$(cat "$OUT.t")" '
    .timings as $m | (.choices[0].message.reasoning_content // "") as $r |
    "\($n)\t\($t | tonumber * 10 | round / 10)초\t입력 \($m.prompt_n)토큰 (캐시 \($m.cache_n // 0)) \($m.prompt_per_second | round)/초\t출력 \($m.predicted_n)토큰 \($m.predicted_per_second * 10 | round / 10)/초\t생각 \($r | length)자"' "$OUT"
}

N=$(date +%s)
printf '%s\n' "항목	전체	입력 처리	출력	생각"
ask "짧은 잡담 (생각 끔)"      false "비서입니다. $N" "안녕, 한 문장으로 자기소개 해 줘" 256
ask "긴 앞부분, 캐시 없음"     false "$N $LONG" "내일 아침에 뭐 하면 좋을까? 한 문장으로" 256
ask "긴 앞부분, 캐시 있음"     false "$N $LONG" "오늘 저녁은 뭐 먹을까? 한 문장으로" 256
ask "긴 답 (출력 속도)"        false "$N $LONG" "아침 운동의 좋은 점을 다섯 가지, 400자 정도로" 1024
ask "짧은 잡담 (생각 켬)"      true  "비서입니다. $N" "안녕, 한 문장으로 자기소개 해 줘" 4096
