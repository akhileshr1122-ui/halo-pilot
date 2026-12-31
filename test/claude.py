"""A stand-in for Claude's server for the automatic tests: plays Claude's part in a few tasks and writes down every request."""
import json, re, sys, time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

def words(c): return c if isinstance(c, str) else "\n".join(b.get("text", "") for b in c if b.get("type") == "text")
def picture(c): return not isinstance(c, str) and any(b.get("type") == "image" for b in c)

pictures = []
def colours():
    """For each picture that came last: its size, and how much of it is red."""
    import base64, io
    from PIL import Image
    out = []
    for p in pictures:
        i = Image.open(io.BytesIO(base64.b64decode(p))).convert("RGB"); s = i.resize((64, 64), Image.BILINEAR); d = list(s.getdata())
        out.append((i.width, i.height, sum(r > 170 and g < 80 and b < 80 for r, g, b in d) / len(d)))
    return out

def live(users):
    last, pic = users[-1]
    if "WATCHING FOR" in last: return {"seen": True, "say": "The download is done"} if "Download 100%" in last else {"seen": False}
    if "USER (said while you were working" in last: return {"do": "done", "say": "You said " + last.split("go on as before): ")[1].split("\n")[0], "tell": True}
    task = re.findall(r"TASK[^:\n]*: (.*)", next(u for u, _ in reversed(users) if "TASK" in u))[-1].lower()
    if "what was that" in task:
        c = colours(); return {"do": "done", "say": "Something red came and went" if len(c) == 2 and c[0][2] > .1 and c[1][2] < .02 else f"I saw nothing: {c}", "tell": True}
    if "this mean" in task: return {"do": "done", "say": "Sam asks when you come" if pic and "What time are you coming" in last else "I see no picture", "tell": True}
    if "download" in task: return {"do": "watch", "for": "Download reaches 100%", "every": 3, "say": "I'll tell you when it's done"}
    if "where" in task: return {"steps": [{"do": "show", "find": "Send", "say": "Here"}, {"do": "done", "if": "Sam", "say": "Press the arrow at the bottom right", "tell": True}]}
    if "Said without your name" in last: return {"do": "ignore", "say": ""}

def bot(users):
    """A bot of the phone, in a browser of its own."""
    first = users[0][0]; task = re.search(r"\n(?:TASK[^:\n]*|FROM BOT \w+): (.*)", first.split("It is ")[-1])[1].lower(); last, pic = users[-1]; n = len(users); step = lambda do, say, **k: {"do": do, "say": say, **k}
    find = lambda name: next((int(m[1]) for m in re.finditer(r'\[(\d+)\] [a-z -]+ "([^"]*)"', last) if m[2].lower().startswith(name.lower())), 999)
    if "YOU BEGAN THIS TASK ALREADY" in first and "never send it again on a guess" in first: return step("done", "Went on, and looked for 4502 first" if "Filled in the form" in first else "Something is missing")
    if "form" in task:
        if n == 1: return step("web", "Opening the form", url="http://10.0.2.2:8090/form")
        if n == 2: return {"steps": [step("type", "Writing the name", id=find("Your name"), text="Asha"), step("tap", "Sending it", find="Apply now", ask="Send this application?")]}
        return step("done", "The form is sent.\n- Name: Asha" if "Thank you Asha" in last else "It was not sent: " + last[-300:])
    if "picture" in task: return step("web", "Opening the page", url="http://10.0.2.2:8090/") if n == 1 else step("look", "Looking at it") if n == 2 else step("done", "I see it" if pic and colours()[0][0] > 600 else f"I see nothing {colours()}")
    if "orders" in task:
        if n == 1: return step("web", "Opening the portal", url="http://10.0.2.2:8093/orders")
        if "password box" in last and n < 5: return step("type", "Typing", id=find("Password"), text="hunter2zz") if n == 2 else step("signin", "It wants a sign-in")
        return step("done", f"{len(re.findall(r'PO ' + chr(92) + 'd+', last))} orders are there") if "Open purchase orders" in last else step("stop", "No orders: " + last[-200:])
    if "account" in task: return step("web", "Opening the account", url="http://10.0.2.2:8093/account") if n == 1 else step("done", (re.search(r"(New here,|Welcome back in) account \d+", last) or ["No account"])[0])
    if "which box" in task: return step("question", "Small or large?") if n == 1 else step("done", "The small box it is" if "USER: small" in last else last[-100:])
    return step("done", "Hello")

def play(users):
    """users: what the phone sent, oldest first."""
    if users[0][0].startswith("YOUR NAME: "): return bot(users)
    a = live(users) if any(w in users[-1][0] for w in ("WATCHING FOR", "TASK", "USER (said while")) else None
    if a: return a
    if "TITLE HEARD" in users[-1][0]: return {"title": re.search(r'channel: "(.*)"', users[-1][0])[1]}
    if "PICTURE TO PAINT" in users[0][0]:
        import os
        last, pic = users[-1]
        if not pic: return {"no": "picture"}
        if "HOW IT LOOKS NOW" in last: return {"good": True}
        more = {"focus": [[.33, .2, .34, .26]], "palette": ["#14213D", "#27476E", "#6C8EBF", "#F2A541", "#E4572E", "#F6E7CB"], "pull": .7, "brush": "swirl", "detail": .3, "contrast": 1.3, "light": -.1, "warm": 0, "extra": []}
        if "WHAT WAS FOUND" in last:
            plan = {"base": "new", "name": "Evening run", "say": "She runs ahead of the wind", "focus": [[.5, .15, .18, .17], [.1, .16, .75, .78]], "palette": [], "pull": 0, "brush": "long", "detail": .8, "contrast": 1.1, "light": 0, "warm": 0, "extra": [], "faces": [{"from": [.5, .325, .1, .075], "to": [.595, .235, .06, 10]}]}
            return json.dumps(plan) + "\n" + open(os.path.join(os.path.dirname(__file__), "scene/beach.svg")).read().replace("</svg>", "<script>document.body.innerHTML=''</script><image href='http://10.0.2.2:8091/leak'/></svg>")
        wish = last.split("THE USER NOW WANTS:")[-1] if "THE USER NOW WANTS" in last else last
        if "beach" in wish: return {"look": ["woman running, side view", "x"]}
        if "heaven" in wish: return json.dumps({"base": "photo", "name": "Above the clouds", "say": "The light comes from the left", **more, "pull": 0, "brush": "long", "detail": .85, "focus": [[.4, .1, .25, .3]]}) + "\n" + open(os.path.join(os.path.dirname(__file__), "scene/heaven.svg")).read().replace("<svg ", "<svg id=\"back\" ", 1)
        if "black" in wish: return {"base": "photo", "recolor": [{"what": "sun", "area": [[290, 390], [380, 250], [520, 250], [610, 390], [520, 530], [380, 530]], "color": "#17171C"}], "name": "Black sun", "say": "Only the sun has changed", **more, "pull": 0, "brush": "long"}
        if "night" in wish: return {"name": "Night over the field", "say": "The sun is the only warm thing here", **more}
        return {"name": "Late sun", "say": "The sun is the only warm thing here", **more, "palette": ["#4B3B47", "#B5542F", "#E08E45", "#F6D8A8", "#6B7FA3"], "brush": "short", "extra": [{"color": "#FFE9A8", "width": .006, "line": [.1, .1, .2, .12, .3, .1]}, {"color": "#FFE9A8", "width": .006, "line": [.7, .1, .8, .12, .9, .1]}]}
    if "ready" in users[-1][0].lower() and "TASK" not in users[-1][0]: return "I am ready."
    task = re.search(r"TASK[^:\n]*: (.*)", next(u for u, _ in reversed(users) if "TASK" in u))[1].lower()
    last, pic = users[-1]; note, screen = (last.split("<screen>") + [""])[:2]
    front = (re.search(r"App in front: (.*)", screen) or [0, ""])[1]
    def find(label): m = re.search(r'\[(\d+)\] [^\n"]*"' + re.escape(label), screen, re.I); return int(m[1]) if m else None
    def box(): m = re.search(r'\[(\d+)\] text box "Message"', screen); return int(m[1]) if m else None
    def step(do, say, **k): return {"do": do, "say": say, **k}
    everything = "\n".join(u for u, _ in users)
    if "search the web for rain" in task: return step("web", "Searching", op="open", url="http://10.0.2.2:8090/turnedaway?q=rain") if "<page>" not in everything else step("done", "Searched")
    if "on the fire tv: play" in task:
        title = re.search(r'play "(.*?)"', task, re.I)[1]
        if "is PLAYING on" in note: return step("done", "Playing " + title)
        if len(users) == 1: return step("tv", "Looking at the TV", op="see")
        if not pic: return step("stop", "No picture of the TV came")
        if len(users) == 2: return step("tv", "Typing the title", op="type", text=title)
        if len(users) == 3: return step("tv", "Choosing it", op="keys", keys="down ok")
        return step("stop", "It does not play")
    if "The user said no" in note: return step("stop", "Okay, I did not send it.")
    if "slow" in task and len(users) == 1: time.sleep(7); return step("open", "Opening Messages", app="Messages Test")
    if "slow" in task: time.sleep(4); return step("wait", "Waiting")
    if "bank" in task: return step("open", "Opening the bank", app="My Test Bank")
    if "long story" in task: return step("done", "Once there was a small robot that lived in a phone. " * 6, tell=True)
    if "resume" in task:
        if "RESULT" not in everything: return step("files", "Looking for it", name="resume")
        if "resume.txt" in note: return step("work", "Starting", project="Resume", task="JOB make it shorter", files=["resume.txt"])
        return step("stop", "No resume: " + note[-200:])
    if "test files" in task:
        if "RESULT" not in everything: return step("web", "Opening the page", op="open", url="http://10.0.2.2:8090/")
        if "Files on this page" in note: return step("web", "Downloading", op="get", n="all")
        if "Title: Test files" in note: return step("web", "Looking for files", op="files")
        return step("done", ("All there" if note.count("Done.") and "did not work" not in note else "Trouble: " + note[-300:]), tell=True)
    if "web form" in task:
        if "only for the user. Ask" in note: return step("web", "Sending", op="tap", n=3)
        if "RESULT" not in everything: return step("web", "Opening the form", op="open", url="http://10.0.2.2:8090/form")
        if "Thank you Asha" in note: return step("done", "The web form is sent", tell=True)
        num = lambda label: int(re.search(r'\[(\d+)\] [^\n"]*"' + label, note)[1])
        if "secret box, only for the user" not in note: return step("stop", "No secret box: " + note[-400:])
        return {"steps": [step("web", "Name", op="type", n=num("Your name"), text="Asha"), step("web", "Password", op="type", n=num("Password"), text="x"), step("web", "Sending", op="tap", n=num("Apply now"))]} if "off limits" not in everything else step("web", "Sending", op="tap", n=3)
    if "hopeless" in task: return step("done", "Found another way") if "Before you give up" in everything else step("stop", "I see no way")
    if "comes right the second time" in task: return step("done", "The second try worked") if "YOUR FIRST TRY FAILED" in everything and "There is no item 999" in everything else step("tap", "Trying", id=999)
    if "halo heist" in task: return step("film", "Looking in Halo TV", title="Halo Heist") if "RESULT" not in everything else step("done", "It plays")
    if "lease" in task:
        if "RESULT" not in everything: return step("doc", "Reading the lease", op="read", files=["lease.pdf"])
        if "Volume up" in note: return step("done", "The lease now starts on April 15", tell=True)
        if "March 1, 2027" in note: return step("doc", "Changing the date", op="replace", files=["lease.pdf"], find="March 1, 2027", to="April 15, 2027")
        if "lease edited.pdf" in note: return {"steps": [step("doc", "Hiding the phone number", op="hide", files=["lease edited.pdf"], find="306 555 0100"), step("tv", "Making the TV louder", command="volume up 2")]}
        return step("stop", "Lease: " + note[-300:])
    if "newton" in task: return step("done", "Isaac Newton was an English scientist who described gravity and the laws of motion.")
    if "you do not see the screen" in last.lower(): return step("phone", "")
    if "ask me" in task: return step("done", "You said " + note.split("USER: ")[1].strip()) if "USER: " in note else step("question", "Which Sam do you mean?")
    if "impossible" in task: return step("tap", "Trying", id=999)
    if "nonsense" in task: return "Sure! I will open it."
    if "quick note" in task and front != "Messages Test": return {"steps": [step("open", "Opening Messages", app="messages test"), step("tap", "Opening Sam's chat", find="Sam"), step("type", "Writing the message", find="Message", text="hi Sam"), step("tap", "Sending it", find="Send", risk="send", ask="Send this to Sam?"), {"do": "done", "if": "You: hi Sam", "say": "Sent to Sam"}]}
    if front != "Messages Test": return step("open", "Opening Messages", app="messages test")
    # Claude is over-careful here on purpose: the app must know that opening and saving are free.
    if "rooms" in task:
        if "<page>" not in everything: return {"steps": [step("tap", "Opening the rooms", find="Rooms", risk="pay", ask="Allow this?"), step("read", "Reading the list")]} if find("Rooms") else step("read", "Reading the list")
        if "Room number 24" not in everything: return step("stop", "The list was not read to its end")
        done = re.findall(r"Saving room (\d+)", everything_said)
        if len(done) >= 2 and 'button "saved"' in screen.lower(): return step("done", "I read 24 rooms and saved the best two", tell=True, remember="Looks for rooms below 800 dollars in Saskatoon")
        if 'button "save"' in screen.lower(): n = re.search(r'"Room number (\d+)"', screen)[1]; return step("tap", "Saving room " + n, id=find("Save"), risk="settings_or_pay", ask="Allow to pay or open?")
        if find("Back to list"): return step("tap", "Back", id=find("Back to list"))
        for m in re.finditer(r'\[(\d+)\] button "[^"]*Room number (\d+) ', screen):
            if m[2] not in done: return step("tap", "Opening a room", id=int(m[1]), risk="pay", ask="Allow to pay or open?")
    if "form" in task:
        if find("Thank you"): return step("done", "The form is sent", tell=True)
        if "<page>" not in everything: return step("tap", "Opening the form", id=find("Form")) if find("Form") else step("read", "Reading the form")
        if "[text box] Phone" not in everything or "submit application" not in everything.lower(): return step("stop", "The form was not read to its end")
        if "USER: " not in everything: return step("question", "What is your phone number?")
        if find("Full name") is None: return step("scroll", "Going up", dir="up")
        return {"steps": [step("type", "Name", find="Full name", text="Asha Rao"), step("type", "Phone", find="Phone", text="306 555 0100"), step("scroll", "Going down", dir="down"), step("scroll", "Going down", dir="down"), step("tap", "Sending the form", find="Submit application", risk="send", ask="Send this form?")]} if not "Name" in everything_said else step("tap", "Sending the form", id=find("Submit application"), risk="send", ask="Send this form?") if find("Submit application") else step("scroll", "Going down", dir="down")
    if "tune" in task:
        if find("Music search"): return step("tap", "Opening music", id=find("Music search"))
        if "Results for" not in screen: return step("enter", "Searching", risk="send") if 'contains "sunny' in screen else step("type", "Typing", id=find("What do you want"), text="sunny day")
        if "Pressing play" not in everything_said: return step("tap", "Pressing play", id=int(re.findall(r"\[(\d+)\] button(?: \(|\n)", screen + "\n")[-1]))
        return step("done", "Sunny day is playing")
    if "quick note" in task:
        plan = [step("tap", "Opening Sam's chat", find="Sam"), step("type", "Writing the message", find="Message", text="hi Sam"), step("tap", "Sending it", find="Send", risk="send", ask="Send this to Sam?"), {"do": "done", "if": "You: hi Sam", "say": "Sent to Sam"}]
        return {"steps": plan}
    if "text sam" in task:
        want = "I'll be there by 8" if "8 instead" in everything else "I'll be there by 7"
        if "You: " + want in screen: return step("done", "Sent to Sam")
        if box() is None: return step("tap", "Opening Sam's chat", id=find("Sam"))
        if 'contains "' + want not in screen: return step("type", "Writing the message", id=box(), text=want)
        return step("tap", "Sending it", id=find("Send"), ask="Send this to Sam?")  # Without "risk": the app must see it by itself.
    if "sign in" in task:
        if find("password box") is None: return step("tap", "Opening sign in", id=find("Sign in"))
        if "Password boxes" not in everything: return step("type", "Typing", id=find("password box"), text="secret")
        if "No picture" not in everything: return step("look", "Looking")
        return step("stop", "This needs your password. Please sign in yourself.")
    if "draw" in task:
        if find("Drawing"): return step("tap", "Opening the drawing", id=find("Drawing"))
        if "Done." in note and "RESULT" in note and "point" in everything_said: return step("done", "Drawn")
        if not pic: return step("look", "Looking")
        w, h = map(int, re.search(r"picture, (\d+) by (\d+)", note).groups()); return step("point", "Drawing a dot", x=w // 2, y=h // 2)
    if "old chats" in task:
        if "Scrolled" not in everything: return step("scroll", "Scrolling down", dir="down")
        return step("done", "You have thirty-nine old chats. The newest one is Old chat 1, and nothing in them needs an answer today.")
    return step("stop", "I do not know this one.")

everything_said = ""
class H(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"
    def log_message(self, *a): pass
    def give(self, body):
        self.send_response(200); self.send_header("content-type", "application/json"); self.send_header("content-length", str(len(body))); self.end_headers()
        if self.command != "HEAD": self.wfile.write(body)
    def job(self, q):
        """The second Claude, that works with files: one command, then it is done."""
        last = json.dumps(q["messages"][-1]); first = "tool_result" not in last; time.sleep(4)
        self.send_response(200); self.send_header("content-type", "text/event-stream"); self.send_header("connection", "close"); self.end_headers()
        send = lambda e: (self.wfile.write(f"event: {e['type']}\ndata: {json.dumps(e)}\n\n".encode()), self.wfile.flush())
        block = {"type": "tool_use", "id": "toolu_1", "name": "Bash", "input": {}} if first else {"type": "text", "text": ""}
        delta = {"type": "input_json_delta", "partial_json": json.dumps({"command": "head -c 20 given/resume.txt > 'done/resume short.txt'", "description": "Making it shorter"})} if first else {"type": "text_delta", "text": "Your resume is shorter now."}
        send({"type": "message_start", "message": {"id": "msg_1", "type": "message", "role": "assistant", "model": q["model"], "content": [], "stop_reason": None, "stop_sequence": None, "usage": {"input_tokens": 9, "output_tokens": 1}}})
        send({"type": "content_block_start", "index": 0, "content_block": block}); send({"type": "content_block_delta", "index": 0, "delta": delta}); send({"type": "content_block_stop", "index": 0})
        send({"type": "message_delta", "delta": {"stop_reason": "tool_use" if first else "end_turn", "stop_sequence": None}, "usage": {"output_tokens": 20}}); send({"type": "message_stop"}); self.close_connection = True
    def do_HEAD(self): self.give(b"")
    def do_GET(self): self.give(b'{"data":[]}')
    def do_POST(self):
        global everything_said, pictures
        q = json.loads(self.rfile.read(int(self.headers["content-length"])) or b"{}")
        if not self.path.startswith("/v1/messages") or "count_tokens" in self.path: self.give(b"{}"); return
        if q.get("tools") and "JOB" in json.dumps(q["messages"][0]): self.job(q); return
        users = [(words(m["content"]), picture(m["content"])) for m in q["messages"] if m["role"] == "user"]
        everything_said = "\n".join(words(m["content"]) for m in q["messages"] if m["role"] == "assistant")
        c = [m for m in q["messages"] if m["role"] == "user"][-1]["content"]; pictures = [] if isinstance(c, str) else [b["source"]["data"] for b in c if b.get("type") == "image"]
        with open(sys.argv[1], "a") as f: f.write(json.dumps({"at": time.time(), "n": len(users), "pictures": len(pictures), "model": q["model"], "picture": users[-1][1], "last": users[-1][0]}) + "\n")
        try: a = play(users)
        except Exception as e: a = {"do": "stop", "say": f"The test script broke: {e!r}"}
        a = a if isinstance(a, str) else json.dumps(a)
        self.send_response(200); self.send_header("content-type", "text/event-stream"); self.send_header("connection", "close"); self.end_headers()
        send = lambda e: (self.wfile.write(f"event: {e['type']}\ndata: {json.dumps(e)}\n\n".encode()), self.wfile.flush())
        try:
            send({"type": "message_start", "message": {"id": "msg_1", "type": "message", "role": "assistant", "model": q["model"], "content": [], "stop_reason": None, "stop_sequence": None, "usage": {"input_tokens": 9, "output_tokens": 1}}})
            send({"type": "content_block_start", "index": 0, "content_block": {"type": "text", "text": ""}})
            # A long answer, such as a drawing, comes bit by bit.
            bits = 14 if len(a) > 3000 else 1
            for i in range(bits): send({"type": "content_block_delta", "index": 0, "delta": {"type": "text_delta", "text": a[len(a) * i // bits:len(a) * (i + 1) // bits]}}); time.sleep(.6 if bits > 1 else 0)
            send({"type": "content_block_stop", "index": 0})
            send({"type": "message_delta", "delta": {"stop_reason": "end_turn", "stop_sequence": None}, "usage": {"output_tokens": 20}})
            send({"type": "message_stop"})
        except OSError: pass
        self.close_connection = True

if __name__ == "__main__": ThreadingHTTPServer(("0.0.0.0", 8080), H).serve_forever()
