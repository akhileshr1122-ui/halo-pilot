"""The stand-in for Claude's server, with the Windows tasks."""
import json, os, re, sys, time
sys.path.insert(0, os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "..", "test"))
import claude

def live(users):
    last, pic = users[-1]; # Claude Code puts a message that was interrupted and the next one together.
    note = last.split("[Request interrupted by user]")[-1].split("<screen>")[0]
    if "WATCHING FOR" in last: return {"seen": True, "say": "The download is done"} if "Download 100%" in last else {"seen": False}
    if "USER SAYS NOW: " in note: return {"do": "done", "say": "You said " + note.split("USER SAYS NOW: ")[1].split("\n")[0], "tell": True}
    start = next(u for u, _ in reversed(users) if "TASK" in u); task = re.findall(r"TASK[^:\n]*: (.*)", start)[-1].lower()
    if "what was that" in task:
        c = claude.colours(); return {"do": "done", "say": "Something red came and went" if len(c) == 2 and c[0][2] > .1 and c[1][2] < .02 else f"I saw nothing: {c}", "tell": True}
    if "this mean" in task: return {"do": "done", "say": "Sam asks when you come" if pic and "when do you come" in last else "I see no picture", "tell": True}
    if "download" in task: return {"do": "watch", "for": "Download reaches 100%", "every": 3, "say": "I'll tell you when it's done"}
    if "where" in task: return {"do": "done", "say": "Press Send", "tell": True} if "RESULT: Shown" in last else {"do": "show", "id": next((int(m[1]) for m in re.finditer(r'\[(\d+)\] button "Send"', last)), 0), "text": "Click here to send", "say": "Here"}
    if "think hard" in task: time.sleep(12); return {"do": "done", "say": "Thought about it"}
    return {"do": "ignore", "say": ""} if "Said without your name" in start else None

ORDER = [{"do": "click", "at": {"item": "po"}}, {"do": "wait", "at": {"name": "Purchase order {po}"}}, {"do": "read", "at": {"like": "^\\d+ units$"}, "as": "qty", "match": "(\\d+)"}]
SEND = [{"do": "type", "at": {"kind": "text box", "near": "Quantity shipped"}, "text": "{qty}"}, {"do": "choose", "at": {"kind": "drop-down", "name": "Carrier"}, "option": "UPS Ground"}, {"do": "tick", "at": {"kind": "check box", "name": "Label printed"}, "on": True},
        {"do": "click", "at": {"kind": "button", "name": "Transmit ASN"}, "risk": "send"}, {"do": "wait", "at": {"name": "Shipment sent for {po}"}}]
def change(users):
    first = users[0][0]
    if "Leave orders under 10 units for me" not in first or "Purchase order" not in first or '- "Orders to ship"' not in first: return {"stop": "Something is missing in the message"}
    steps = [{"do": "web", "url": "http://127.0.0.1:8099/orders"}, {"do": "each", "of": {"kind": "link", "like": "^PO (\\d+)$"}, "as": "po", "there": {"name": "Open purchase orders"}, "fields": {"status": "Status"}, "when": "{po.status} is New", "once": True, "steps": ORDER + [
        {"do": "decide", "logic": "Small orders", "with": {"units": "{qty}"}, "as": "todo"}, {"do": "case", "of": "{todo}", "cases": {"Ship": SEND, "Check": []}}, {"do": "click", "at": {"kind": "link", "name": "All orders"}}]}, {"do": "say", "text": "Shipped."}]
    lists = [{"name": "Small orders", "about": "Small orders are for you.", "fields": [{"name": "units", "about": "Units", "example": "12"}], "settings": {"least": "10"}, "rules": [{"when": "{units} < {least}", "then": {"action": "Check"}, "why": "Only {units} units"}, {"when": "{units} >= {least}", "then": {"action": "Ship"}, "why": "Enough"}, {"when": "always", "then": {"action": "Check"}, "why": "?"}], "samples": [{"units": "9", "want": "Check"}, {"units": "10", "want": "Ship"}]}]
    return {"name": "Ship orders", "says": ["ship my orders"], "sum": "Ships new orders of 10 units or more.", "steps": steps, "logic": lists}
def rules(users):
    ok = len(users) > 1; return {"name": "New rules", "about": "Big orders wait for you.", "fields": [{"name": "total", "about": "Order total", "example": "80"}], "settings": {"limit": "500"}, "rules": [{"when": "{total} > {limit}", "then": {"action": "Hold" if ok else "Ship"}, "why": "Over {limit}"}, {"when": "{total} is a number", "then": {"action": "Ship"}, "why": "Fine"}, {"when": "always", "then": {"action": "Check"}, "why": "No total"}], "samples": [{"total": "501", "want": "Hold"}, {"total": "500", "want": "Ship"}, {"total": "", "want": "Check"}]}
def power(users):
    f = users[0][0]; return {"stop": "The flow holds a password"} if "hunter2" in f else {"name": "Weekly file", "says": ["get the weekly file"], "sum": "Gets the file.", "steps": [{"do": "web", "url": "http://127.0.0.1:8099/orders"}, {"do": "stop", "text": "Halo runs no scripts."}]}

def lesson(users):
    first, last = users[0][0], users[-1][0]
    if last.startswith("REPAIR") or first.startswith("REPAIR"):
        return {"steps": [{"do": "click", "at": {"kind": "button", "name": "Transmit ASN"}, "risk": "send"}]} if 'button "Transmit ASN"' in last else {"say": "The button is not there"}
    if len(users) == 1:
        # What a person needs to understand the work has to be in the trace.
        for w in ['address ', '/orders', 'click link "PO 4501"', 'row: ', 'near "Quantity shipped"', 'it now holds "12"', 'choose "UPS Ground" in drop-down "Carrier"', 'click check box "Label printed"', 'click button "Submit shipment"', 'click link "All orders"', "THE USER SAYS: only the ones that are new", "Quantity ordered", "12 units", "Open purchase orders", "Shipment sent for 4501"]:
            if w not in first: return {"stop": "The trace lacks: " + w}
        return {"question": "Is the carrier always UPS Ground?"}
    url = re.search(r"address (\S+/orders)", first)[1]; url = url if url.startswith("http") else "http://" + url
    steps = [{"do": "web", "url": url}, {"do": "each", "of": {"kind": "link", "like": "^PO (\\d+)$", "row": "New"}, "as": "po", "there": {"name": "Open purchase orders"}, "once": True, "steps": [
        {"do": "click", "at": {"item": "po"}}, {"do": "wait", "at": {"name": "Purchase order {po}"}}, {"do": "read", "at": {"like": "^\\d+ units$"}, "as": "qty", "match": "(\\d+)"},
        {"do": "type", "at": {"kind": "text box", "near": "Quantity shipped"}, "text": "{qty}" if len(users) > 2 else "{amount}"}, {"do": "choose", "at": {"kind": "drop-down", "name": "Carrier"}, "option": "UPS Ground"}, {"do": "tick", "at": {"kind": "check box", "name": "Label printed"}, "on": True},
        {"do": "click", "at": {"kind": "button", "name": "Submit shipment"}, "risk": "send"}, {"do": "wait", "at": {"name": "Shipment sent for {po}"}}, {"do": "click", "at": {"kind": "link", "name": "All orders"}}]}, {"do": "say", "text": "All new orders are shipped."}]
    return {"name": "Ship orders", "says": ["ship my orders", "submit my purchase orders"], "sum": "Opens every new order, fills in the quantity, UPS Ground and the label, and submits it. Shipped orders are left alone.", "did": ["4501"], "steps": steps}

def learned(users):
    """Steps from what a bot did."""
    first = users[0][0]; assert "never" not in first[:3]
    if "open orders" not in first.lower().split("what was told")[0]: return {"stop": "Somebody has to choose the box each time."}
    if not all(x in first for x in ("open the address http://127.0.0.1:8099", "<screen>", "Open purchase orders", "orders are new")): return {"stop": "The trace lacks something: " + first[-300:]}
    return {"name": "Count new orders", "says": ["count the new orders"], "sum": "Counts the orders on the portal that are new.", "steps": [{"do": "web", "url": "http://127.0.0.1:8099/orders"}, {"do": "set", "as": "n", "value": "0"},
        {"do": "each", "of": {"kind": "link", "like": "^PO (\\d+)$", "row": "New"}, "as": "po", "there": {"name": "Open purchase orders"}, "steps": [{"do": "set", "as": "n", "value": "{n} + 1"}]}, {"do": "say", "text": "{n} orders are new, counted without Claude."}]}

def bot(users):
    first = users[0][0]; task = re.search(r"\n(?:TASK[^:\n]*|FROM BOT \w+): (.*)", first.split("It is ")[-1])[1].lower(); last, pic = users[-1]; every = "\n".join(u for u, _ in users); n = len(users)
    step = lambda do, say, **k: {"do": do, "say": say, **k}; url = "http://127.0.0.1:8099"
    if "YOUR JOB: " not in first or "THE USER'S RULES:" not in first: return step("stop", "Something is missing in the message")
    if "USER SAYS NOW: only 5" in last: return step("done", "Okay, only 5.")
    if "YOU BEGAN THIS TASK ALREADY" in first and "never send it again on a guess" in first: return step("done", "Went on, and looked for 4502 first." if "PO 4502" in first and "Filled in the form" in first else "Something is missing")
    if "two tabs" in task:
        if n == 1: return step("web", "Opening the orders", url=url + "/orders")
        if n == 2: return step("web", "Opening the invoices beside it", url=url + "/files", new=True)
        if n == 3: return step("tab", "Going back to the orders", to=1) if "Your tabs: 1" in last and "Invoices" in last else step("stop", "There are no two tabs: " + last[:200])
        return step("done", "Two tabs work." if "Open purchase orders" in last else "Wrong tab")
    if "open orders" in task:
        if n == 1: return step("web", "Opening the open orders", url=url + "/orders")
        if "password box" in last: return step("signin", "The portal wants a sign-in")
        return step("done", f"{len(re.findall(r'^New$', last, re.M))} orders are new.\n- They are on the first page.", remember="The orders are on the portal under /orders")
    if "ship " in task:
        no = re.search(r"\d{4}", task)[0]
        if n == 1: return step("web", "Opening the order", url=f"{url}/po/{no}")
        if "said no to this" in last: return step("done", "Okay, I did not send it.")
        if "Shipment sent" in last or "/sent/" in last: return step("done", f"PO {no} is shipped.")
        units = re.search(r"(\d+) units", last)[1]; q = re.search(r'\[(\d+)\] text box "Quantity shipped"', last) or re.search(r"\[(\d+)\] text box", last); c = re.search(r"\[(\d+)\] drop-down", last)
        return {"steps": [step("type", "Filling in the quantity", id=int(q[1]), text=units), step("choose", "Choosing the carrier", find="Carrier", option="UPS Ground"), step("tap", "Submitting it", find="Submit shipment", ask=f"Submit the shipment for PO {no}?")]} if "Filling" not in every else step("stop", "It was filled in twice")
    if "add up" in task:
        if n == 1: return step("count", "Adding it up", file="bot-orders.csv", where="{Status} is Shipped", by="State", sum=["Total"], save="Shipped by state.xlsx")
        return step("done", "Texas has 41.5" if "TX | 3 | 41.5" in last and "Total | 4 | 51.5" in last else "Wrong: " + last[:300])
    if "every morning" in task: return step("schedule", "Planning it", what="Check the open orders", when="every weekday at 8:30") if n == 1 else step("done", "I do that from now on.")
    if "tell reports" in task: return step("hand", "Handing it on", to="Reports", text="Please add up the shipped orders") if n == 1 else step("done", "Reports does it.")
    if "which box" in task: return step("question", "The small or the big box?") if n == 1 else step("done", "Then the " + ("small" if "USER: the small one" in last else "wrong") + " box.")
    if "paypal" in task: return step("web", "Opening it", url="https://www.paypal.com") if n == 1 else step("done", "It is off limits" if "off limits" in last else "It opened!")
    if "picture" in task: return step("web", "Opening it", url=url + "/orders") if n == 1 else step("look", "Looking") if n == 2 else step("done", "I see it" if pic else "There was no picture")
    if "slow" in task: time.sleep(9); return step("done", "Slowly done")
    if "forever" in task: return step("wait", "Waiting")
    return step("stop", "I do not know this one.")

def play(users):
    if users[0][0].startswith("YOUR NAME: "): return bot(users)
    if users[0][0].startswith("BOT\n"): return learned(users)
    if users[0][0].startswith(("LESSON", "REPAIR")): return lesson(users)
    if users[0][0].startswith("CHANGE"): return change(users)
    if users[0][0].startswith("POWER AUTOMATE"): return power(users)
    if "THE USER SAYS: " in users[0][0]: return rules(users)
    if "WATCHING FOR" in users[-1][0] or any("The live view is on" in u for u, _ in users): return live(users) or {"do": "stop", "say": "I do not know this one."}
    task = re.search(r"TASK[^:\n]*: (.*)", next(u for u, _ in users if "TASK" in u))[1].lower()
    last, pic = users[-1]; note = last.split("<screen>")[0]; every = "\n".join(u for u, _ in users)
    step = lambda do, say, **k: {"do": do, "say": say, **k}
    find = lambda w: next((int(m[1]) for m in re.finditer(r'\[(\d+)\] (.*)', last) if w.lower() in m[2].lower()), None)
    if "newton" in task: return step("done", "Isaac Newton was an English scientist who described gravity.")
    if "you do not see the screen" in last.lower(): return step("computer", "")
    if "text sam" in task:
        if "Messages Test" not in last: return step("open", "Opening Messages", app="messages test")
        want = "I'll be there by " + task[-1]
        return {"steps": [step("type", "Writing the message", find="Message", text=want), step("tap", "Sending it", find="Send", ask="Send this to Sam?"), {"do": "done", "if": "You: " + want, "say": "Sent to Sam"}]}
    if "how to send" in task: return {"steps": [step("show", "Showing you", find="Send", id=find('"Send"'), text="Click here to send it")]} if "Shown" not in every else step("done", "Click Send, the button in the ring.", tell=True)
    if "be slow" in task: return step("done", "Nine it is") if "USER SAYS NOW: make it nine instead" in every else step("wait", "Waiting")
    if "sign in" in task: return step("type", "Typing the code", id=find("password box"), text="secret") if "RESULT" not in every else step("stop", "This needs your password. Please type it yourself.") if "typed by the user" in every else step("stop", "The password was typed!")
    if "picture" in task: return step("look", "Looking") if "RESULT" not in every else step("done", "I see the picture") if pic else step("stop", "There was no picture")
    if "dhurandhar" in task: return step("done", "That would play")
    return step("stop", "I do not know this one.")

claude.play = play
class Others(claude.H):
    """Other AIs, too: one that speaks like OpenAI and Gemini, with a key, and what Codex talks to."""
    busy = 0
    def do_GET(self):
        if not self.path.startswith("/oai/"): return super().do_GET()
        if self.headers.get("authorization") != "Bearer good-key": return self.no(401, "Incorrect API key provided")
        self.give(json.dumps({"object": "list", "data": [{"id": "models/tiny-2-flash", "created": 5}, {"id": "models/tiny-embedding", "created": 9}, {"id": "tiny-1", "created": 1}]}).encode())
    def no(self, code, why, **h):
        b = json.dumps([{"error": {"code": code, "message": why}}]).encode(); self.send_response(code); [self.send_header(k.replace("_", "-"), v) for k, v in h.items()]; self.send_header("content-length", str(len(b))); self.end_headers(); self.wfile.write(b)
    def do_POST(self):
        if not self.path.startswith(("/oai/", "/codex/")): return super().do_POST()
        raw = self.rfile.read(int(self.headers["content-length"])); q = json.loads(raw)
        with open(sys.argv[1], "a") as f: f.write(json.dumps({"at": time.time(), "other": self.path, "body": raw.decode()[-1500:]}) + "\n")
        def text(c): return (c, False) if isinstance(c, str) else ("\n".join(b.get("text", "") for b in c), any("image" in b["type"] for b in c))
        if self.path.startswith("/oai/"):
            if self.headers.get("authorization") != "Bearer good-key": return self.no(401, "Incorrect API key provided")
            Others.busy += 1
            if Others.busy == 1: return self.no(429, "Too many requests", retry_after="1")
            m = q["messages"]; assert m[0]["role"] == "system" and "schedule" in m[0]["content"] and q["model"] == "tiny-2-flash"
            a = play([text(x["content"]) for x in m if x["role"] == "user"]); a = a if isinstance(a, str) else json.dumps(a)
            return self.give(json.dumps({"choices": [{"message": {"role": "assistant", "content": a}}], "usage": {"prompt_tokens": 120, "completion_tokens": 9, "prompt_tokens_details": {"cached_tokens": 20}}}).encode())
        users = [text(x["content"]) for x in q["input"] if x.get("role") == "user"]; users = [u for u in users if not u[0].startswith("<environment")]; mine = "schedule" in json.dumps([x for x in q["input"] if x.get("role") == "developer"]) + (q.get("instructions") or "")
        a = play(users) if mine else {"do": "stop", "say": "My instructions are missing"}; a = a if isinstance(a, str) else json.dumps(a); self.send_response(200); self.send_header("content-type", "text/event-stream"); self.send_header("connection", "close"); self.end_headers()
        for e in [{"type": "response.created", "response": {"id": "r1"}}, {"type": "response.output_item.done", "output_index": 0, "item": {"type": "message", "role": "assistant", "id": "m1", "content": [{"type": "output_text", "text": a}]}}, {"type": "response.completed", "response": {"id": "r1", "usage": {"input_tokens": 100, "input_tokens_details": {"cached_tokens": 20}, "output_tokens": 7, "output_tokens_details": {"reasoning_tokens": 0}, "total_tokens": 107}}}]:
            self.wfile.write(f"event: {e['type']}\ndata: {json.dumps(e)}\n\n".encode())
        self.close_connection = True
claude.ThreadingHTTPServer(("127.0.0.1", 8080), Others).serve_forever()
