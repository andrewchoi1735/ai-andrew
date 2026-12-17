#!/bin/sh
# 열쇠를 휴대폰의 우리 앱에 넣는다. 앱은 다음에 화면이 앞에 올 때 Keystore로 암호화하고 평문을 지운다 (Keys, AndroidPhone.kt).
# 값은 표준 입력으로만 흘려서 명령줄·기록에 남지 않는다. 디버그 빌드(run-as)에서만 된다. 앱을 지우고 다시 깔면 다시 돌린다.
set -eu
dir="$HOME/.config/bonsai"
[ -s "$dir/api-key" ] || { echo "$dir/api-key 가 없습니다" >&2; exit 1; }
{
  head -n1 "$dir/api-key"
  if [ -s "$dir/naver" ]; then head -n2 "$dir/naver"; else echo "네이버 열쇠 없음: 검색만 안 됩니다" >&2; fi
} | adb shell "run-as me.andrew.assistant sh -c 'umask 077; cat > files/keys.in'"
echo "넣었습니다. 앱을 열면 (이미 열려 있으면 다른 화면에 갔다 돌아오면) 씁니다."
