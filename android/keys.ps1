# 열쇠를 휴대폰의 우리 앱에 넣는다. keys.sh와 같은 일을 한다 (윈도우). 시험하지 않았다 (docs/windows.md).
# 앱은 다음에 화면이 앞에 올 때 Keystore로 암호화하고 평문을 지운다. 값은 표준 입력으로만 흘려 명령줄에 남지 않는다.
# 디버그 빌드(run-as)에서만 된다. 실행: powershell -ExecutionPolicy Bypass -File keys.ps1
$ErrorActionPreference = 'Stop'
$dir = Join-Path $HOME '.config\bonsai'
$key = Join-Path $dir 'api-key'
if (-not (Test-Path $key) -or (Get-Item $key).Length -eq 0) { throw "$key 가 없습니다" }
$lines = @(Get-Content $key -TotalCount 1)
$naver = Join-Path $dir 'naver'
if ((Test-Path $naver) -and (Get-Item $naver).Length -gt 0) { $lines += @(Get-Content $naver -TotalCount 2) }
else { Write-Warning '네이버 열쇠 없음: 검색만 안 됩니다' }
# 윈도우의 줄 끝(CRLF)은 앱이 읽을 때 지운다 (Keys.load의 trim).
$lines | adb shell "run-as me.andrew.assistant sh -c 'umask 077; cat > files/keys.in'"
Write-Host '넣었습니다. 앱을 열면 (이미 열려 있으면 다른 화면에 갔다 돌아오면) 씁니다.'
