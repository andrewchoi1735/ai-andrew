#!/usr/bin/env python3
"""휴대폰이 말로 시키는 맥 조종 (docs/mac.md A). 정해진 명령만 받는다.

    python3 mac/control.py          # 8081 포트, 127.0.0.1과 Tailscale 주소에만 연다
    python3 mac/control.py check    # 자체 확인 (입력 검사만, 맥을 건드리지 않는다)

인증은 모델 서버와 같은 ~/.config/bonsai/api-key (Bearer). 값을 화면이나 문서에 옮기지 않는다.
명령 목록과 입력 검사는 이 파일이 정한다: 휴대폰(모델)이 보낸 값을 믿지 않는다 (P6).
요청 내용을 로그로 남기지 않는다 (P3). 표준 라이브러리만 쓴다.
"""
import glob, hmac, json, os, re, subprocess, sys, threading
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

PORT = 8081
KEY = os.path.expanduser("~/.config/bonsai/api-key")
TS = "/Applications/Tailscale.app/Contents/MacOS/Tailscale"


def sh(*cmd):
    return subprocess.run(cmd, capture_output=True, text=True, timeout=10).stdout.strip()


def osa(script):
    return sh("osascript", "-e", script)


def apps():
    """깔린 앱 이름들 (보통 앱 폴더들만)."""
    dirs = ["/Applications", "/Applications/Utilities", "/System/Applications", "/System/Applications/Utilities", os.path.expanduser("~/Applications")]
    return sorted({os.path.basename(p)[:-4] for d in dirs for p in glob.glob(d + "/*.app")})


def app_named(name, installed):
    """이름이 같은 앱, 없으면 이름에 그 말이 든 앱이 하나뿐일 때 그 앱 ("chrome" → Google Chrome)."""
    n = name.strip().lower()
    same = [a for a in installed if a.lower() == n]
    if same:
        return same[0]
    part = [a for a in installed if n and n in a.lower()]
    return part[0] if len(part) == 1 else None


def check(action, value, installed):
    """입력이 틀리면 이유 (휴대폰이 모델에게 돌려준다), 맞으면 None."""
    if action not in ("status", "volume", "lock", "open", "quit"):
        return "action은 status, volume, lock, open, quit 가운데 하나입니다"
    if action == "volume" and not re.fullmatch(r"\d{1,3}", value) or action == "volume" and int(value) > 100:
        return "volume의 value는 0~100입니다"
    if action == "open" and not re.match(r"https?://", value) and not app_named(value, installed):
        return f"맥에 '{value[:30]}' 앱이 없습니다. 영어 앱 이름(Safari, Google Chrome)이나 http 주소로 다시 부르세요"
    if action == "quit" and not app_named(value, installed):
        return f"맥에 '{value[:30]}' 앱이 없습니다. 영어 앱 이름으로 다시 부르세요"
    if action == "open" and len(value) > 500:
        return "주소가 너무 깁니다"
    return None


def volume():
    v = osa("output volume of (get volume settings)")
    return int(v) if v.isdigit() else -1


def run(action, value):
    """실행하고 휴대폰에 돌려줄 결과. 개인 데이터(창 제목, 파일 이름)는 넣지 않는다."""
    if action == "status":
        batt = sh("pmset", "-g", "batt")
        pct = re.search(r"(\d+)%", batt)
        front = re.match(r'"([^"]*)"', sh("lsappinfo", "info", "-only", "name", sh("lsappinfo", "front")))
        return {"battery": int(pct.group(1)) if pct else -1, "charging": "AC Power" in batt,
                "volume": volume(), "front": front.group(1) if front else ""}
    if action == "volume":
        before = volume()
        osa(f"set volume output volume {int(value)}")
        return {"before": before, "volume": volume()}
    if action == "lock":
        # 화면을 끈다. 시스템 설정 > 잠금 화면의 "암호 요구"가 "즉시"면 잠긴다.
        sh("pmset", "displaysleepnow")
        return {}
    if action == "open":
        if re.match(r"https?://", value):
            sh("open", value)
            return {"opened": "link"}
        app = app_named(value, apps())
        sh("open", "-a", app)
        return {"opened": app}
    if action == "quit":
        app = app_named(value, apps())
        # 켜져 있지 않으면 건드리지 않는다 (quit만 보내면 앱이 켜졌다가 꺼진다). 저장하지 않은 문서가 있으면 앱이 묻는다.
        was = osa(f'if application "{app}" is running then\ntell application "{app}" to quit\nreturn "yes"\nend if\nreturn "no"')
        return {"app": app, "was_running": was == "yes"}


class Handler(BaseHTTPRequestHandler):
    timeout = 10  # 보내다 만 연결을 붙잡고 있지 않는다 (열쇠 없이도 걸어 둘 수 있다)

    def log_message(self, *args):  # 요청 내용을 남기지 않는다 (P3)
        pass

    def reply(self, code, body):
        data = json.dumps(body, ensure_ascii=False).encode()
        self.send_response(code)
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Content-Length", str(len(data)))
        self.end_headers()
        self.wfile.write(data)

    def do_POST(self):
        key = open(KEY).read().strip()
        if not hmac.compare_digest(self.headers.get("Authorization", "").encode(), ("Bearer " + key).encode()):
            return self.reply(401, {"error": "열쇠가 맞지 않습니다"})
        size = self.headers.get("Content-Length") or ""
        size = int(size) if re.fullmatch(r"[0-9]{1,6}", size) else 0
        if self.path != "/run" or not 0 < size <= 2048:
            return self.reply(400, {"error": "잘못된 요청입니다"})
        try:
            body = json.loads(self.rfile.read(size))
            action, value = str(body.get("action", "")), str(body.get("value", "")).strip()
        except (ValueError, AttributeError):
            return self.reply(400, {"error": "JSON이 아닙니다"})
        why = check(action, value, apps())
        if why:
            return self.reply(400, {"error": why})
        try:
            self.reply(200, run(action, value))
        except Exception:
            self.reply(500, {"error": "맥에서 실행하지 못했습니다"})


def serverchecks():
    """열쇠가 틀리거나 형식이 깨진 요청, 보내다 만 연결. 가짜 열쇠를 쓰고 맥을 건드리지 않는다."""
    import socket, tempfile
    global KEY, run
    before = KEY, run, Handler.timeout
    with tempfile.NamedTemporaryFile("w", suffix=".key") as f:
        f.write("test"); f.flush()
        KEY, run, Handler.timeout = f.name, lambda action, value: {}, 0.3
        server = ThreadingHTTPServer(("127.0.0.1", 0), Handler)
        threading.Thread(target=server.serve_forever, daemon=True).start()

        def ask(auth, size, body=b'{"action":"status"}'):
            with socket.create_connection(server.server_address, timeout=3) as s:
                s.sendall(f"POST /run HTTP/1.1\r\nAuthorization: {auth}\r\nContent-Length: {size}\r\n\r\n".encode() + body)
                return s.recv(100).split(b" ")[1:2]
        assert ask("Bearer test", 19) == [b"200"]
        assert ask("", 19) == ask("Bearer no", 19) == ask("Bearer é", 19) == [b"401"]
        assert ask("Bearer test", "abc") == ask("Bearer test", -1) == ask("Bearer test", 9999) == [b"400"]
        assert ask("Bearer test", 500) == []  # 덜 보내면 답 없이 끊는다
        server.shutdown()
        KEY, run, Handler.timeout = before


def selfcheck():
    installed = ["Safari", "Google Chrome", "Chrome Remote Desktop", "Music"]
    assert check("status", "", installed) is None
    assert check("rm", "", installed)
    assert check("volume", "30", installed) is None
    assert check("volume", "101", installed) and check("volume", "-1", installed) and check("volume", "abc", installed)
    assert check("open", "https://youtube.com", installed) is None
    assert check("open", "safari", installed) is None
    assert check("open", "file:///etc/passwd", installed)
    assert check("open", "Terminal; rm -rf ~", installed)
    assert app_named("google chrome", installed) == "Google Chrome"
    assert app_named("chrome", installed) is None  # 둘이 겹치면 고르지 않는다
    assert app_named("musi", installed) == "Music"
    assert check("quit", "Finder2", installed)
    serverchecks()
    print("ok")


def main():
    if not os.path.exists(KEY):
        sys.exit(f"열쇠가 없습니다: {KEY} (mac/serve.sh가 처음 돌 때 만든다)")
    try:
        ip = subprocess.run([TS, "ip", "-4"], capture_output=True, text=True, check=True).stdout.split()[0]
    except Exception:
        sys.exit("Tailscale에 로그인돼 있지 않습니다")
    servers = [ThreadingHTTPServer((host, PORT), Handler) for host in ("127.0.0.1", ip)]
    for s in servers[1:]:
        threading.Thread(target=s.serve_forever, daemon=True).start()
    print(f"맥 조종을 받습니다: 127.0.0.1, {ip} :{PORT}", file=sys.stderr)
    servers[0].serve_forever()


if __name__ == "__main__":
    selfcheck() if sys.argv[1:] == ["check"] else main()
