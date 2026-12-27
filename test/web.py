"""A web site full of trouble, for testing downloads that repair themselves."""
import zipfile, io
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import parse_qs
seen = {}
z = io.BytesIO(); zf = zipfile.ZipFile(z, "w"); zf.writestr("a.txt", "photos"); zf.close(); ZIP = z.getvalue()
PDF = b"%PDF-1.4\n1 0 obj<</Type/Catalog/Pages 2 0 R>>endobj 2 0 obj<</Type/Pages/Kids[]/Count 0>>endobj\ntrailer<</Root 1 0 R>>\n%%EOF"
BIG = bytes(i * 7 % 251 for i in range(3_000_000))
class H(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"
    def log_message(self, *a): pass
    def out(self, code, body=b"", type_="application/octet-stream", **h):
        self.send_response(code); self.send_header("Content-Type", type_); self.send_header("Content-Length", str(len(body)))
        for k, v in h.items(): self.send_header(k.replace("_", "-"), v)
        self.end_headers()
        if self.command != "HEAD": self.wfile.write(body)
    def do_POST(self):
        q = parse_qs(self.rfile.read(int(self.headers.get("Content-Length", 0))).decode()); print("POST", q, flush=True)
        self.out(200, f"<title>Sent</title><h1>Thank you {q.get('name', ['?'])[0]}</h1>".encode(), "text/html")
    def do_HEAD(self): self.do_GET()
    def do_GET(self):
        p = self.path; n = seen[p] = seen.get(p, 0) + (self.command == "GET"); print(self.command, p, self.headers.get("Referer"), self.headers.get("Range"), flush=True)
        if p == "/":
            zipped = "/new/photo-set.zip" if n > 1 else "/old/photo-set.zip"
            return self.out(200, f'<title>Test files</title><h1>Files</h1><a href="/secret/report.pdf">The report</a> <a href="{zipped}">Photo set</a> <a href="/go/music.mp3">Music</a> <a href="/busy/notes.txt">Notes</a> <a href="/broken/big.bin">Big one</a>'.encode(), "text/html")
        if p.startswith("/turnedaway"): return self.out(200, b"<title>Sorry</title><p>Our systems have detected unusual traffic from your computer network.</p>", "text/html")
        if p == "/form": return self.out(200, b'<title>Form</title><form method=post action=/form><label>Your name <input name=name required></label><br><label>Password <input type=password name=pw></label><br><button>Apply now</button></form>', "text/html")
        if p == "/secret/report.pdf": return self.out(200, PDF, "application/pdf") if "Windows" in self.headers.get("User-Agent", "") else self.out(403)
        if p == "/new/photo-set.zip": return self.out(200, ZIP, "application/zip")
        if p == "/go/music.mp3": return self.out(200, b'<title>Wait</title><a href="/real/music.mp3">Download music</a>', "text/html")
        if p == "/real/music.mp3": return self.out(200, b"ID3" + bytes(5000), "audio/mpeg")
        if p == "/busy/notes.txt": return self.out(503) if n < 2 else self.out(200, b"notes", "text/plain")
        if p == "/broken/big.bin":
            r = self.headers.get("Range")
            if r and r != "bytes=0-0": at = int(r[6:].split("-")[0]); return self.out(206, BIG[at:], Content_Range=f"bytes {at}-{len(BIG) - 1}/{len(BIG)}")
            self.send_response(200); self.send_header("Content-Length", str(len(BIG))); self.end_headers()
            if self.command != "HEAD": self.wfile.write(BIG[:1_000_000]); self.wfile.flush(); self.close_connection = True; self.connection.close()
            return
        self.out(410 if p.startswith("/old") else 404)
ThreadingHTTPServer(("0.0.0.0", 8090), H).serve_forever()
