"""The stand-in for Claude's server, with the Windows tasks."""
import os, re, sys, time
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

def play(users):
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
claude.ThreadingHTTPServer(("127.0.0.1", 8080), claude.H).serve_forever()
