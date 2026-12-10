"""A small HTTP server so the phone can send a PDF to the PC and get the score back.

  GET  /          a page for converting from any browser on the network
  GET  /ping      {"app": "pianotrainer-omr", "version": ...}: the app's "Test connection"
  POST /convert   body = the PDF, header X-Filename = its name; answers with the package zip

One conversion runs at a time (Audiveris takes a lot of memory). Results are cached by
the PDF's hash, so sending the same file again answers immediately.
"""
from __future__ import annotations

import hashlib
import json
import os
import socket
import tempfile
import threading
import traceback
import urllib.parse
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

from . import __version__
from .convert import convert, ConvertError

MAX_PDF_BYTES = 100 * 1024 * 1024

PAGE = """<!doctype html><meta name=viewport content="width=device-width">
<title>Piano Trainer converter</title>
<style>body{font-family:system-ui;max-width:40em;margin:2em auto;padding:0 1em}</style>
<h2>Piano Trainer converter</h2>
<p>Pick a PDF. The converted score downloads when it's ready (usually 20 to 60 seconds).</p>
<input type=file id=f accept=application/pdf> <span id=s></span>
<script>
f.onchange=async()=>{const file=f.files[0];if(!file)return;s.textContent='Converting...';
const r=await fetch('/convert',{method:'POST',headers:{'X-Filename':encodeURIComponent(file.name)},body:file});
if(!r.ok){s.textContent='Failed: '+await r.text();return}
const b=await r.blob();const a=document.createElement('a');a.href=URL.createObjectURL(b);
a.download=file.name.replace(/\\.pdf$/i,'')+'.pianoscore.zip';a.click();s.textContent='Done'}
</script>"""


def lan_addresses() -> list[str]:
    out = set()
    try:
        s = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
        s.connect(("10.255.255.255", 1))  # no packet is sent; picks the LAN interface
        out.add(s.getsockname()[0])
        s.close()
    except OSError:
        pass
    try:
        for info in socket.getaddrinfo(socket.gethostname(), None, socket.AF_INET):
            out.add(info[4][0])
    except OSError:
        pass
    return sorted(a for a in out if not a.startswith("127."))


def serve(port: int = 8765, audiveris: str | None = None, cache_dir: str | None = None):
    cache_dir = cache_dir or os.path.join(tempfile.gettempdir(), "pianotrainer-omr-cache")
    os.makedirs(cache_dir, exist_ok=True)
    lock = threading.Lock()

    class Handler(BaseHTTPRequestHandler):
        server_version = f"pianotrainer-omr/{__version__}"

        def _send(self, code, body: bytes, ctype="text/plain; charset=utf-8", extra=None):
            self.send_response(code)
            self.send_header("Content-Type", ctype)
            self.send_header("Content-Length", str(len(body)))
            for k, v in (extra or {}).items(): self.send_header(k, v)
            self.end_headers()
            self.wfile.write(body)

        def do_GET(self):
            path = urllib.parse.urlparse(self.path).path
            if path == "/ping":
                self._send(200, json.dumps({"app": "pianotrainer-omr", "version": __version__}).encode(),
                           "application/json")
            elif path == "/":
                self._send(200, PAGE.encode(), "text/html; charset=utf-8")
            else:
                self._send(404, b"not found")

        def do_POST(self):
            if urllib.parse.urlparse(self.path).path != "/convert":
                return self._send(404, b"not found")
            length = int(self.headers.get("Content-Length") or 0)
            if length <= 0 or length > MAX_PDF_BYTES:
                return self._send(413, b"Send a PDF under 100 MB")
            data = self.rfile.read(length)
            if not data.startswith(b"%PDF"):
                return self._send(415, b"That isn't a PDF")
            name = urllib.parse.unquote(self.headers.get("X-Filename") or "score.pdf")
            name = os.path.basename(name.replace("\\", "/")) or "score.pdf"
            if not name.lower().endswith(".pdf"): name += ".pdf"
            digest = hashlib.sha256(data).hexdigest()[:24]
            cached = os.path.join(cache_dir, digest + ".pianoscore.zip")
            try:
                if not os.path.exists(cached):
                    with lock:
                        if not os.path.exists(cached):
                            with tempfile.TemporaryDirectory(prefix="ptomr-up-") as d:
                                pdf = os.path.join(d, name)
                                with open(pdf, "wb") as f: f.write(data)
                                convert(pdf, cached, audiveris)
                else:
                    print(f"Sending cached result for {name}")
                body = open(cached, "rb").read()
                stem = os.path.splitext(name)[0]
                self._send(200, body, "application/zip", {
                    "Content-Disposition": "attachment; filename*=UTF-8''" +
                                           urllib.parse.quote(stem + ".pianoscore.zip")})
            except ConvertError as e:
                self._send(422, str(e).encode())
            except Exception as e:  # keep serving after a bad file
                traceback.print_exc()
                self._send(500, f"Conversion failed: {e}".encode())

        def log_message(self, fmt, *args):
            print(f"{self.address_string()} {fmt % args}")

    httpd = ThreadingHTTPServer(("0.0.0.0", port), Handler)
    print(f"Piano Trainer converter {__version__} is running.")
    for a in lan_addresses() or ["<this PC's IP address>"]:
        print(f"  In the app's Settings, set the PC converter address to  {a}:{port}")
    print("  Keep this window open while importing. Press Ctrl+C to stop.")
    try:
        httpd.serve_forever()
    except KeyboardInterrupt:
        pass
