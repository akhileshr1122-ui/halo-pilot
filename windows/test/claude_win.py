"""The stand-in for Claude's server, with the Windows tasks."""
import os, re, sys
sys.path.insert(0, os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "..", "test"))
import claude

def play(users):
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
