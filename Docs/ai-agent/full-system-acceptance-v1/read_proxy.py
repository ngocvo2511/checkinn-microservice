"""Test-owned GET-only transparent recorder. No response body rewriting or credentials logging."""
import json
import os
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
import threading
import time
import urllib.error
import urllib.request

ROOT = Path(__file__).resolve().parents[3]
LIVE = (ROOT / os.environ.get('CHECKINN_GEMINI_RUNTIME_DIR', '.local/evidence/batch-10b8')).resolve()
if not LIVE.is_relative_to((ROOT / '.local').resolve()):
    raise RuntimeError('Evidence must remain below .local/')
OUTPUT = LIVE / 'reads.jsonl'
STARTS = LIVE / 'read-starts.jsonl'
LOCK = threading.Lock()


class Proxy(BaseHTTPRequestHandler):
    def log_message(self, *args): pass
    def do_GET(self):
        row = {'method': 'GET', 'path': self.path, 'at': time.time()}
        with LOCK:
            with STARTS.open('a', encoding='utf-8') as output: output.write(json.dumps(row) + '\n')
        try:
            request = urllib.request.Request('http://127.0.0.1:8080' + self.path)
            for name in ('Accept', 'X-Request-ID', 'traceparent'):
                if self.headers.get(name): request.add_header(name, self.headers[name])
            try: response = urllib.request.urlopen(request, timeout=12)
            except urllib.error.HTTPError as response_error: response = response_error
            with response:
                data = response.read(); row['status'] = response.code
                self.send_response(response.code)
                self.send_header('Content-Type', response.headers.get('Content-Type', 'application/json'))
                self.send_header('Content-Length', str(len(data))); self.end_headers(); self.wfile.write(data)
        except Exception as failure:
            row['status'] = -1; row['failure'] = type(failure).__name__
            try: self.send_error(502)
            except OSError: pass
        finally:
            with LOCK:
                with OUTPUT.open('a', encoding='utf-8') as output: output.write(json.dumps(row) + '\n')
    def do_POST(self): self.send_error(405)


if __name__ == '__main__':
    ThreadingHTTPServer(('127.0.0.1', 18080), Proxy).serve_forever()
