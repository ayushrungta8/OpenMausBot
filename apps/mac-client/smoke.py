from http.server import BaseHTTPRequestHandler, HTTPServer
from pathlib import Path
import subprocess
from threading import Thread

class Fixture(BaseHTTPRequestHandler):
    def do_GET(self):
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
