"""Halo Pilot helper. Runs in Termux and lets the Halo Pilot app talk to the user's own Claude Code
(in Ubuntu, signed in by the user, unmodified). Only this phone can reach it, and only with the app's token.
Claude gets no tools: it can only write text. The app decides what to do with that text.
One task is one conversation. One Claude is always started ahead, so a task does not wait for it."""
import hashlib, hmac, json, os, queue, secrets, signal, subprocess, sys, threading, time, urllib.error, urllib.request
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

PORT = 8378
HOME = os.path.dirname(os.path.abspath(__file__))
TOKEN = open(os.path.join(HOME, "token")).read().strip()
MODELS = ("claude-sonnet-5-6", "claude-haiku-5-5")
VERSION = 1
PROOF = os.path.join(HOME, "answered")  # Claude has answered on this phone at least once.
SPARE_S, TASK_S, LIFE_S, SILENCE_S, MOST = 600, 900, 3600, 60, 8_000_000
RUN = r'''
export PATH="$HOME/.local/bin:$PATH" DISABLE_AUTOUPDATER=1 CLAUDE_CODE_MAX_RETRIES=2
unset ANTHROPIC_API_KEY ANTHROPIC_AUTH_TOKEN ANTHROPIC_BASE_URL
mkdir -p ~/.halopilot/empty && cd ~/.halopilot/empty || exit 1
head -c "$2" > "../$3.txt"
command -v claude >/dev/null || { echo "claude: not found" >&2; exit 127; }
exec claude -p --input-format stream-json --output-format stream-json --verbose --safe-mode --tools "" \
  --disallowedTools "*" --permission-prompts none --no-session-persistence --model "$1" --effort low --system-prompt-file "../$3.txt"
'''


class Problem(Exception): pass


class Claude:
    def __init__(self, model, system):
        self.key, self.born, self.used, self.err, self.turn = (model, system), time.time(), time.time(), [], threading.Lock()
        data = system.encode()
        self.p = subprocess.Popen(["proot-distro", "login", "ubuntu", "--", "bash", "-c", RUN, "halopilot", model, str(len(data)), hashlib.sha256(data).hexdigest()[:12]],
                                  stdin=subprocess.PIPE, stdout=subprocess.PIPE, stderr=subprocess.PIPE, start_new_session=True)
        self.lines = queue.Queue()
        threading.Thread(target=self._read, daemon=True).start()
        threading.Thread(target=lambda: [self.err.append(l.decode("utf-8", "replace")) for l in self.p.stderr], daemon=True).start()
        try: self.p.stdin.write(data); self.p.stdin.flush()
        except OSError: pass

    def _read(self):
        for line in self.p.stdout: self.lines.put(line)
        self.lines.put(None)

    def alive(self): return self.p.poll() is None

    def ask(self, content):
        """One step: what the phone shows goes in, Claude's text comes out."""
        with self.turn:
            self.used = time.time()
            try: self.p.stdin.write(json.dumps({"type": "user", "message": {"role": "user", "content": content}}).encode() + b"\n"); self.p.stdin.flush()
            except OSError: pass
            while True:
                try: line = self.lines.get(timeout=SILENCE_S)
                except queue.Empty: self.stop(); raise Problem("Claude took too long. Try again.")
                if line is None: time.sleep(.2); self.lines.put(None); raise Problem(explain("".join(self.err)[-600:]))
                try: e = json.loads(line)
                except ValueError: continue
                if e.get("type") == "result":
                    self.used = time.time()
                    if e.get("is_error"): raise Problem(explain(str(e.get("result") or e.get("errors") or "")))
                    return e.get("result") or ""

    def stop(self):
        try: os.killpg(self.p.pid, signal.SIGKILL)
        except OSError: pass
        try: self.p.wait(5)
        except subprocess.TimeoutExpired: pass


def explain(text):
    t = text.lower()
    if any(w in t for w in ("/login", "not logged in", "oauth", "authentication", "401")):
        return "Claude Code is signed out. In Termux: type proot-distro login ubuntu, then claude, and sign in."
    if "claude: not found" in t or "command not found" in t: return "Claude Code is not installed in Ubuntu."
    if "allocated block" in t: return "This version of Claude Code crashes on phones. Install 2.1.346 again."
    if "limit" in t and ("usage" in t or "reached" in t or "hit" in t): return "Your Claude plan has reached its limit for now: " + " ".join(text.split())[-200:]
    if "ubuntu" in t and ("not installed" in t or "not found" in t or "no such" in t): return "Ubuntu is not installed in Termux."
    return "Claude Code said: " + (" ".join(text.split())[-300:] or "nothing, and stopped. Try again.")


lock, spare, tasks, used = threading.Lock(), None, {}, time.time()


def ready(model, system):
    global spare
    with lock:
        if spare and spare.key == (model, system) and spare.alive() and time.time() - spare.born < SPARE_S: return
        old, spare = spare, Claude(model, system)
    if old: old.stop()


def begin(model, system):
    """A new task. The one before is over: only one thing may steer the phone."""
    global spare
    with lock:
        c, spare = spare, None
        old = list(tasks.values()); tasks.clear()
        if not (c and c.key == (model, system) and c.alive()):
            if c: old.append(c)
            c = Claude(model, system)
        name = secrets.token_hex(8); tasks[name] = c
    for o in old: o.stop()
    return name


class Web(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.0"
    def log_message(self, *a): pass

    def say(self, code, body):
        b = json.dumps(body).encode()
        try: self.send_response(code); self.send_header("content-type", "application/json"); self.send_header("content-length", str(len(b))); self.end_headers(); self.wfile.write(b)
        except OSError: pass  # The app no longer wants this answer.

    def ok(self):
        # Other apps and web pages could reach this address too, so the token is checked on everything.
        if hmac.compare_digest(self.headers.get("x-halo", "").encode(), TOKEN.encode()): return True
        self.say(403, {"error": "token"})

    def do_GET(self):
        if self.ok(): self.say(200, {"ok": True, "version": VERSION, "tested": os.path.exists(PROOF)})

    def do_POST(self):
        global used
        if not self.ok(): return
        used = time.time()
        if self.path == "/quit": self.say(200, {}); threading.Thread(target=leave).start(); return
        try:
            size = int(self.headers.get("content-length", 0))
            if size > MOST: self.say(413, {"error": "size"}); return
            q = json.loads(self.rfile.read(size) or b"{}")
            if self.path in ("/ready", "/begin"):
                if q["model"] not in MODELS: self.say(400, {"error": "model"}); return
                if self.path == "/ready": ready(q["model"], q["system"]); self.say(200, {})
                else: self.say(200, {"task": begin(q["model"], q["system"])})
            elif self.path == "/step":
                with lock: c = tasks.get(q["task"])
                if not c: self.say(410, {"error": "over"}); return
                text = c.ask(q["content"]); open(PROOF, "w").close(); self.say(200, {"text": text})
            elif self.path == "/end":
                with lock: c = tasks.pop(q["task"], None)
                if c: c.stop()
                self.say(200, {})
            else: self.say(404, {"error": "path"})
        except Problem as p: self.say(502, {"say": str(p)})
        except (KeyError, TypeError, ValueError): self.say(400, {"error": "request"})
        finally: used = time.time()


def leave():
    time.sleep(.2)
    with lock: all_ = list(tasks.values()) + ([spare] if spare else [])
    for c in all_: c.stop()
    subprocess.call(["termux-wake-unlock"], stderr=subprocess.DEVNULL)
    os._exit(0)


def tidy():
    global spare
    while True:
        time.sleep(30)
        if time.time() - used > LIFE_S: leave()
        gone = []
        with lock:
            if spare and (not spare.alive() or time.time() - spare.born > SPARE_S): gone.append(spare); spare = None
            for n, c in list(tasks.items()):
                if not c.alive() or time.time() - c.used > TASK_S: gone.append(tasks.pop(n))
        for c in gone: c.stop()


def call(path, body=None):
    r = urllib.request.Request(f"http://127.0.0.1:{PORT}{path}", None if body is None else json.dumps(body).encode(), {"x-halo": TOKEN})
    return json.loads(urllib.request.build_opener(urllib.request.ProxyHandler({})).open(r, timeout=90).read())


def serve():
    try: s = ThreadingHTTPServer(("127.0.0.1", PORT), Web)
    except OSError: return  # Already running.
    s.daemon_threads = True
    # Keeps Android from putting Termux to sleep in the middle of a task.
    try: subprocess.call(["termux-wake-lock"], stderr=subprocess.DEVNULL)
    except OSError: pass
    threading.Thread(target=tidy, daemon=True).start()
    s.serve_forever()


def start():
    subprocess.Popen([sys.executable, os.path.abspath(__file__), "serve"], start_new_session=True, stdin=subprocess.DEVNULL, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
    for _ in range(50):
        try: call("/health"); return True
        except OSError: time.sleep(.2)


def setup():
    try: call("/quit", {}); time.sleep(1)
    except OSError: pass
    print("Starting the helper...")
    if not start(): print("The helper did not start. Close Termux, open it and try again."); return
    print("Asking Claude a test question...")
    at = time.time()
    try:
        t = call("/begin", {"model": MODELS[0], "system": "Reply with one short sentence."})["task"]
        text = call("/step", {"task": t, "content": "Say that you are ready."})["text"]; call("/end", {"task": t})
        print(f"\nClaude: {text.strip()}\n\nREADY ({time.time() - at:.1f} s). Go back to Halo Pilot.")
    except urllib.error.HTTPError as e: print("\nNOT READY:", json.loads(e.read()).get("say", "the helper refused"))
    except OSError as e: print("\nNOT READY:", e)


if __name__ == "__main__":
    what = sys.argv[1] if len(sys.argv) > 1 else "open"
    if what == "serve": serve()
    elif what == "setup": setup()
    else: print("Halo Pilot helper is running." if start() else "The helper did not start.")
