#!/bin/zsh
# 모델이 한자·가나를 고르지 못하게 할 토큰 번호를 뽑아 앱의 assets에 넣는다 (요청의 logit_bias).
# serve.sh가 도는 동안 돌린다. 모델(양자화 파일)을 바꾸면 번호가 달라지니 다시 돌리고 앱을 빌드한다.
set -e
URL=${URL:-http://127.0.0.1:8080}
KEY=$(cat ~/.config/bonsai/api-key)
# 열쇠는 나만 읽는 파일로 curl에 준다. 명령줄에 적으면 도는 동안 프로세스 목록(ps)에 보인다.
HDR=$(mktemp)
trap 'rm -f $HDR' EXIT
print -r -- "Authorization: Bearer $KEY" > $HDR
OUT=${0:A:h}/../android/app/src/main/assets/cjk-tokens.json
post() { curl -sf -H "@$HDR" -H 'Content-Type: application/json' "$URL/$1" -d @-; }
n=$(curl -sf -H "@$HDR" "$URL/v1/models" | jq '.data[0].meta.n_vocab')
# 토큰 사이에 \x01 토큰을 끼워 한 번에 여러 개를 글로 되돌리고, \x01로 나눠 번호를 센다.
sep=$(jq -n '{content: "\u0001"}' | post tokenize | jq '.tokens[0]')
mkdir -p "${OUT:h}"
for ((s = 0; s < n; s += 20000)); do
  jq -nc --argjson s $s --argjson n $n --argjson sep $sep '{tokens: [range($s; [$s + 20000, $n] | min) | if . == $sep then $sep else ., $sep end]}' |
    post detokenize | jq -j .content
done |
  perl -CSD -0001 -ne 'print $. - 1, "\n" if /[\x{3040}-\x{30ff}\x{3400}-\x{4dbf}\x{4e00}-\x{9fff}\x{f900}-\x{faff}]/' |
  jq -sc 'map([., false])' > "$OUT"
echo "$(jq length "$OUT")개 → $OUT"
