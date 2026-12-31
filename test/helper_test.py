"""Runs the helper against the real Claude Code, with a stand-in for Claude's server. Needs CLAUDE=path to claude."""
import base64, json, os, shutil, subprocess, sys, tempfile, threading, time, urllib.error, urllib.request
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

here = os.path.dirname(os.path.abspath(__file__)); d = tempfile.mkdtemp(); b, home = d + "/bin", d + "/ubuntu"
os.makedirs(b); os.makedirs(home + "/.local/bin"); seen = []


class Server(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"
    def log_message(self, *a): pass
    def give(self, body, code=200):
        self.send_response(code); self.send_header("content-type", "application/json"); self.send_header("content-length", str(len(body))); self.end_headers()
        if self.command != "HEAD": self.wfile.write(body)
    def do_HEAD(self): self.give(b"")
    def do_GET(self): self.give(b'{"data":[]}')
    def do_POST(self):
        q = json.loads(self.rfile.read(int(self.headers["content-length"])) or b"{}")
        if not self.path.startswith("/v1/messages") or "count_tokens" in self.path: self.give(b"{}"); return
        seen.append(q); last = json.dumps(q["messages"][-1])
        if "signed out" in last: self.give(b'{"type":"error","error":{"type":"authentication_error","message":"invalid"}}', 401); return
        if "slowly" in last: time.sleep(8)
        users = sum(m["role"] == "user" for m in q["messages"])
        # A job: first it uses a tool, then it is done.
        if "JOB" in json.dumps(q["messages"][0]) and q.get("tools"):
            self.job(q, last); return
        text = json.dumps({"n": users, "picture": '"image"' in last})
        self.send_response(200); self.send_header("content-type", "text/event-stream"); self.send_header("connection", "close"); self.end_headers()
        def send(e): self.wfile.write(f"event: {e['type']}\ndata: {json.dumps(e)}\n\n".encode()); self.wfile.flush()
        try:
            send({"type": "message_start", "message": {"id": "msg_1", "type": "message", "role": "assistant", "model": q["model"], "content": [], "stop_reason": None, "stop_sequence": None, "usage": {"input_tokens": 9, "output_tokens": 1}}})
            send({"type": "content_block_start", "index": 0, "content_block": {"type": "text", "text": ""}})
            send({"type": "content_block_delta", "index": 0, "delta": {"type": "text_delta", "text": text}})
            send({"type": "content_block_stop", "index": 0})
            send({"type": "message_delta", "delta": {"stop_reason": "end_turn", "stop_sequence": None}, "usage": {"output_tokens": 20}})
            send({"type": "message_stop"})
        except OSError: pass
        self.close_connection = True


def job_(self, q, last):
    self.send_response(200); self.send_header("content-type", "text/event-stream"); self.send_header("connection", "close"); self.end_headers()
    def send(e): self.wfile.write(f"event: {e['type']}\ndata: {json.dumps(e)}\n\n".encode()); self.wfile.flush()
    first = "tool_result" not in last
    if "forever" in json.dumps(q["messages"]): time.sleep(20)
    block = {"type": "tool_use", "id": "toolu_" + str(len(seen)), "name": "Bash", "input": {}} if first else {"type": "text", "text": ""}
    delta = {"type": "input_json_delta", "partial_json": json.dumps({"command": "ls given; python3 -c 'print(6*7)' > done/answer.txt", "description": "Working it out"})} if first else {"type": "text_delta", "text": "I wrote the answer."}
    try:
        send({"type": "message_start", "message": {"id": "msg_1", "type": "message", "role": "assistant", "model": q["model"], "content": [], "stop_reason": None, "stop_sequence": None, "usage": {"input_tokens": 9, "output_tokens": 1}}})
        send({"type": "content_block_start", "index": 0, "content_block": block}); send({"type": "content_block_delta", "index": 0, "delta": delta}); send({"type": "content_block_stop", "index": 0})
        send({"type": "message_delta", "delta": {"stop_reason": "tool_use" if first else "end_turn", "stop_sequence": None}, "usage": {"output_tokens": 20}}); send({"type": "message_stop"})
    except OSError: pass
    self.close_connection = True
Server.job = job_
api = ThreadingHTTPServer(("127.0.0.1", 0), Server); threading.Thread(target=api.serve_forever, daemon=True).start()


def script(p, s):
    with open(p, "w") as f: f.write("#!/bin/bash\n" + s)
    os.chmod(p, 0o755)


script(b + "/proot-distro", f'while [ "$1" != -- ]; do shift; done; shift\nexport HOME={home} HALO_NO_TOOLS=1\nexec "$@"\n')
for n in ("termux-wake-lock", "termux-wake-unlock"): script(f"{b}/{n}", "exit 0\n")
script(home + "/.local/bin/claude", f'export ANTHROPIC_BASE_URL=http://127.0.0.1:{api.server_port} ANTHROPIC_API_KEY=test CLAUDE_CODE_DISABLE_NONESSENTIAL_TRAFFIC=1 NO_PROXY=127.0.0.1\nexec {os.environ["CLAUDE"]} "$@"\n')
json.dump({"hasCompletedOnboarding": True, "customApiKeyResponses": {"approved": ["test"]}}, open(home + "/.claude.json", "w"))
shutil.copy(here + "/../app/src/main/assets/helper.py", d + "/helper.py"); open(d + "/token", "w").write("secret\n")
env = {**{k: v for k, v in os.environ.items() if "CLAUDE" not in k and "ANTHROPIC" not in k}, "PATH": b + ":" + os.environ["PATH"]}
web = urllib.request.build_opener(urllib.request.ProxyHandler({}))


def call(path, body=None, token="secret"):
    try: return 200, json.loads(web.open(urllib.request.Request("http://127.0.0.1:8378" + path, None if body is None else json.dumps(body).encode(), {"x-halo": token}), timeout=90).read())
    except urllib.error.HTTPError as e: return e.code, json.loads(e.read())


def claudes(): return int(subprocess.run(["pgrep", "-fc", "input-format stream-json.*system-prompt-file"], capture_output=True, text=True).stdout)


checks = 0
def ok(what, good, more=""):
    global checks
    checks += 1; print("PASS" if good else "FAIL", what, "" if good else more)
    if not good: raise SystemExit(1)


M, S = "claude-sonnet-5-6", "You steer a phone. é" * 900
try:
    out = subprocess.run([sys.executable, d + "/helper.py", "setup"], env=env, capture_output=True, text=True, timeout=90).stdout
    ok("the setup line ends with READY", "READY (" in out and "NOT READY" not in out, out)
    ok("health", call("/health") == (200, {"ok": True, "version": 6, "tested": True}))
    ok("a stranger is refused", all(call(p, x, t)[0] == 403 for t in ("", "wrong") for p, x in (("/health", None), ("/begin", {"model": M, "system": S}), ("/quit", {}))))
    ok("unknown model is refused", call("/begin", {"model": "x", "system": S})[0] == 400)
    ok("broken request is refused", call("/begin", {})[0] == 400 and call("/step", {"task": "x"})[0] == 410)
    call("/ready", {"model": M, "system": S}); time.sleep(5); seen.clear()
    t = call("/begin", {"model": M, "system": S})[1]["task"]
    at = time.time(); r = call("/step", {"task": t, "content": "screen one"}); first = time.time() - at
    ok("first step", r[0] == 200 and json.loads(r[1]["text"])["n"] == 1, r)
    q = seen[-1]
    ok("our instructions arrive whole", S in json.dumps(q["system"], ensure_ascii=False))
    ok("Claude has no tools", not q.get("tools"), q.get("tools"))
    ok("the right model", q["model"].startswith(M), q["model"])
    at = time.time(); r = call("/step", {"task": t, "content": "screen two"}); second = time.time() - at
    ok("second step is the same conversation", json.loads(r[1]["text"])["n"] == 2 and "screen one" in json.dumps(seen[-1]["messages"]), r)
    png = base64.b64encode(base64.b64decode("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNk+M9QDwADhgGAWjR9awAAAABJRU5ErkJggg==")).decode()
    r = call("/step", {"task": t, "content": [{"type": "image", "source": {"type": "base64", "media_type": "image/png", "data": png}}, {"type": "text", "text": "screen three"}]})
    ok("a picture reaches Claude", r[0] == 200 and json.loads(r[1]["text"])["picture"], r)
    print(f"     overhead per step: first {first:.2f} s, then {second:.2f} s")
    res = []; th = threading.Thread(target=lambda: res.append(call("/step", {"task": t, "content": "slowly now"}))); th.start(); time.sleep(1.5)
    at = time.time(); call("/cut", {"task": t}); th.join(20)
    ok("an answer can be cut short", time.time() - at < 3 and res[0][0] == 200 and res[0][1]["text"] == "", (time.time() - at, res))
    r = call("/step", {"task": t, "content": "the user says: the other one"})
    ok("and the conversation goes on", r[0] == 200 and "n" in json.loads(r[1]["text"]) and "screen one" in json.dumps(seen[-1]["messages"]), r)
    call("/cut", {"task": t}); time.sleep(.5); r = call("/step", {"task": t, "content": "again"}); ok("a cut that comes too late does no harm", r[0] == 200 and r[1]["text"], r)
    w = call("/begin", {"model": M, "system": S, "aside": True})[1]["task"]; ok("one that only watches leaves the task alone", call("/step", {"task": w, "content": "x"})[0] == 200 and call("/step", {"task": t, "content": "y"})[0] == 200)
    b = call("/begin", {"model": M, "system": S, "lane": "bot"})[1]["task"]; r = call("/step", {"task": b, "content": "z"}); ok("a bot works beside the task", r[0] == 200 and call("/step", {"task": t, "content": "y"})[0] == 200, r); ok("and what it used is counted", r[1]["used"][2] > 0, r[1]["used"]); q = call("/step", {"task": b, "content": "z"})[1]["used"]; ok("for each answer by itself", 0 < q[2] <= r[1]["used"][2] * 2, q); call("/end", {"task": b})
    ok("a stranger is turned away", call("/health", token="other")[0] == 403); open(d + "/token", "a").write("other\n"); ok("until the user sets up a second app", call("/health", token="other")[0] == 200)
    w2 = call("/begin", {"model": M, "system": S, "aside": True})[1]["task"]; ok("only one watches at a time", call("/step", {"task": w, "content": "x"})[0] == 410); call("/end", {"task": w2})
    res = []; th = threading.Thread(target=lambda: res.append(call("/step", {"task": t, "content": "slowly"}))); th.start(); time.sleep(1.5)
    at = time.time(); call("/end", {"task": t}); th.join(20)
    ok("Stop ends a step that is still running", time.time() - at < 3 and res[0][0] == 502, res)
    ok("a stopped task stays stopped", call("/step", {"task": t, "content": "more"})[0] == 410)
    a = call("/begin", {"model": M, "system": S})[1]["task"]; z = call("/begin", {"model": M, "system": S})[1]["task"]
    ok("a new task ends the old one", call("/step", {"task": a, "content": "x"})[0] == 410 and call("/step", {"task": z, "content": "x"})[0] == 200)
    r = call("/step", {"task": z, "content": "signed out"}); ok("signed out is explained", r[0] == 502 and "signed out" in r[1]["say"], r)
    work = os.path.abspath(d + "/../halo-work"); shutil.rmtree(work, ignore_errors=True)
    r = urllib.request.Request("http://127.0.0.1:8378/give", b"hello" * 1000, {"x-halo": "secret", "x-project": "../..%2Fetc%2FMy%20r%C3%A9sum%C3%A9", "x-name": "..%2F..%2Fcv%20old.txt"}); web.open(r, timeout=20).read()
    ok("a given file stays in the project's folder", os.listdir(work) == ["etcMy résumé"] and os.listdir(work + "/etcMy résumé/given") == ["cv old.txt"], os.listdir(work))
    def work_on(text):
        r = call("/work", {"project": "etcMy résumé", "text": text, "model": M}); lines = set()
        for _ in range(60):
            x = call("/working", {})[1]; lines.add(x["line"])
            if x["end"]: return r, x, lines
            time.sleep(.5)
    r, x, lines = work_on("JOB one")
    ok("a job uses tools and ends", x["end"] == "done" and x["say"] == "I wrote the answer." and "Working it out" in lines, (r, x, lines))
    ok("it says which file is new", x["files"] == ["answer.txt"], x)
    ok("the job knows its rules and has its tools", any("given/" in json.dumps(q["system"]) and {t["name"] for t in q.get("tools", [])} >= {"Bash", "Edit", "Read", "Write"} for q in seen))
    got = web.open(urllib.request.Request("http://127.0.0.1:8378/take", json.dumps({"project": "etcMy résumé", "name": "answer.txt"}).encode(), {"x-halo": "secret"}), timeout=20).read(); ok("the file comes back", got == b"42\n", got)
    ok("nothing else can be taken", call("/take", {"project": "etcMy résumé", "name": "../given/cv old.txt"})[0] == 404 and call("/take", {"project": "x", "name": "../../../token"})[0] == 404)
    seen.clear(); r, x, _ = work_on("JOB two"); ok("the next job in a project goes on with it", x["end"] == "done" and "JOB one" in json.dumps(seen[-1]["messages"]), x)
    call("/work", {"project": "b", "text": "JOB forever", "model": M}); time.sleep(3); ok("one job at a time", call("/work", {"project": "c", "text": "JOB", "model": M})[0] == 502)
    call("/halt", {}); time.sleep(2); ok("a job can be stopped", call("/working", {})[1]["end"] == "failed")
    # The app was installed anew: another token, while the helper from before still runs and holds the port.
    call("/ready", {"model": M, "system": S}); open(d + "/token", "w").write("newer\n")
    out = subprocess.run([sys.executable, d + "/helper.py", "setup"], env=env, capture_output=True, text=True, timeout=90).stdout
    ok("setup replaces the helper of an earlier install", "READY (" in out and "NOT READY" not in out, out)
    ok("only the new token opens it", call("/health")[0] == 403 and call("/health", None, "newer")[0] == 200)
    call("/quit", {}, "newer"); time.sleep(3); ok("quitting leaves nothing running", claudes() == 0, claudes())
    print(f"helper: all {checks} checks passed")
finally:
    subprocess.run(["pkill", "-f", d + "/helper.py"])
