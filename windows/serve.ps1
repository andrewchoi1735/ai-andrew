# 윈도우 PC의 모델 서버. mac/serve.sh와 같은 일을 한다. 시험하지 않았다 (docs/windows.md).
# 이 PC 안(127.0.0.1)과 Tailscale 주소에만 연다. 휴대폰 앱은 %USERPROFILE%\.config\bonsai\api-key의 값을 Bearer로 보낸다.
# 값을 화면이나 문서에 옮기지 않는다. 실행: powershell -ExecutionPolicy Bypass -File windows\serve.ps1
# 환경 변수: CTX(문맥 토큰, 기본 16384), CACHE(프롬프트 보관 MB, 기본 1024), CKPT(문맥 체크포인트 수, 메모리 16GB대 4개, 24GB 이상 32개), NGL(GPU에 올릴 층, 기본 99), LLAMA(llama-server.exe 경로)
$ErrorActionPreference = 'Stop'

$Key = Join-Path $HOME '.config\bonsai\api-key'
if (-not (Test-Path $Key)) {
    New-Item -ItemType Directory -Force (Split-Path $Key) | Out-Null
    $bytes = New-Object byte[] 24
    [Security.Cryptography.RandomNumberGenerator]::Create().GetBytes($bytes)
    [IO.File]::WriteAllText($Key, (($bytes | ForEach-Object { $_.ToString('x2') }) -join '') + "`n")
    Write-Warning "새 열쇠를 만들었습니다. 다른 맥·PC와 같은 열쇠를 써야 하니, 이미 있는 열쇠가 있으면 이 파일을 그것으로 바꾸세요: $Key"
}

$Llama = if ($env:LLAMA) { $env:LLAMA } else { (Get-Command llama-server -ErrorAction SilentlyContinue).Source }
if (-not $Llama) { throw 'llama-server를 찾지 못했습니다. llama.cpp를 받고 PATH에 넣거나 LLAMA에 경로를 적으세요 (docs/windows.md).' }

$TS = Join-Path $env:ProgramFiles 'Tailscale\tailscale.exe'
if (-not (Test-Path $TS)) { throw 'Tailscale이 깔려 있지 않습니다 (docs/windows.md).' }
$IP = (& $TS ip -4 2>$null | Select-Object -First 1)
if (-not $IP) { throw 'Tailscale에 로그인돼 있지 않습니다.' }

$GB = [math]::Floor((Get-CimInstance Win32_ComputerSystem).TotalPhysicalMemory / 1GB)
if ($GB -lt 16) { throw "메모리 ${GB}GB로는 27B 모델(7GB)과 윈도우가 함께 올라가지 않습니다. 16GB 이상이어야 합니다." }
# 그래픽 메모리는 알 수 없어 작게 잡는다. GPU 메모리 12GB 이상이면 CTX=32768, CACHE=8192도 된다 (mac/serve.sh의 계산).
$Ctx = if ($env:CTX) { $env:CTX } else { 16384 }
$Cache = if ($env:CACHE) { $env:CACHE } else { 1024 }
$Ngl = if ($env:NGL) { $env:NGL } else { 99 }
# 문맥 체크포인트(--ctx-checkpoints, 기본 32개)는 하나가 약 150MB이고 시스템 메모리에 쌓인다. 메모리가 24GB 아래면 4개로 줄인다 (mac/serve.sh의 근거).
$Ckpt = if ($env:CKPT) { $env:CKPT } elseif ($GB -ge 24) { 32 } else { 4 }
Write-Host "메모리 ${GB}GB, 문맥 $Ctx, 프롬프트 보관 ${Cache}MB, 체크포인트 ${Ckpt}개, GPU 층 $Ngl, 주소 $env:COMPUTERNAME / $IP"

# 서버가 도는 동안 PC가 잠들지 않게 한다 (mac의 caffeinate). 이 창을 닫으면 풀린다. 전원 설정은 바꾸지 않는다.
Add-Type -Namespace Win32 -Name Power -MemberDefinition '[DllImport("kernel32.dll")] public static extern uint SetThreadExecutionState(uint flags);'
[Win32.Power]::SetThreadExecutionState([uint32]2147483649) | Out-Null  # ES_CONTINUOUS | ES_SYSTEM_REQUIRED

# 도구 정의와 시스템 프롬프트까지 읽은 캐시를 앱이 여기에 남기고, 서버를 다시 켜면 불러온다 (mac/serve.sh와 같다). 최근 둘만 남긴다.
$Slots = Join-Path $env:LOCALAPPDATA 'bonsai\slots'
New-Item -ItemType Directory -Force $Slots | Out-Null
Get-ChildItem $Slots -Filter *.bin | Sort-Object LastWriteTime -Descending | Select-Object -Skip 2 | Remove-Item

& $Llama -hf prism-ml/Ternary-Bonsai-2.5-27B-GGUF:Q2_0 `
    --host "127.0.0.1,$IP" --port 8080 --api-key-file $Key `
    -ngl $Ngl -fa on -c $Ctx --cache-ram $Cache --ctx-checkpoints $Ckpt -np 1 --min-p 0 --top-k 20 --no-webui --slot-save-path $Slots
