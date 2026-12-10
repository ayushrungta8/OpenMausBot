from http.server import BaseHTTPRequestHandler, HTTPServer
import hashlib
import json
from pathlib import Path
import subprocess
from threading import Thread

INSTALLER = "OpenMausBot-Client-0.1.198-fork.10-arm64.dmg"
INSTALLER_CONTENT = b"isolated installer fixture"

class Fixture(BaseHTTPRequestHandler):
    installer_requests = 0

    def do_GET(self):
        if self.path == "/release":
            tag = "ayush-v0.1.198-fork.10"
            assets = ["OpenMausBot-android.apk", INSTALLER]
            body = json.dumps({
                "tag_name": tag,
                "draft": False,
                "prerelease": False,
                "assets": [
                    {
                        "name": name,
                        "state": "uploaded",
                        "browser_download_url": f"https://github.com/ayushrungta8/OpenMausBot/releases/download/{tag}/{name}",
                    }
                    for name in assets
                ],
            }).encode()
            content_type = "application/json"
        elif self.path == "/SHA256SUMS-macos.txt":
            body = f"{hashlib.sha256(INSTALLER_CONTENT).hexdigest()}  {INSTALLER}\n".encode()
            content_type = "text/plain"
        elif self.path == f"/{INSTALLER}":
            Fixture.installer_requests += 1
            if Fixture.installer_requests == 1:
                self.send_error(503)
                return
            body = INSTALLER_CONTENT
            content_type = "application/octet-stream"
        else:
            body = b"<!doctype html><title>OpenMausBot client fixture</title><p>Connected</p>"
            content_type = "text/html; charset=utf-8"
        self.send_response(200)
        self.send_header("Content-Type", content_type)
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)


with HTTPServer(("127.0.0.1", 0), Fixture) as server:
    Thread(target=server.serve_forever, daemon=True).start()
    try:
        binary = Path("staging/OpenMausBot Client.app/Contents/MacOS/OpenMausBot Client")
        subprocess.run([binary, "--fixture", f"http://127.0.0.1:{server.server_port}/"],
                       check=True, timeout=30)
    finally:
        server.shutdown()
