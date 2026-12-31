"""A pretend order portal and the routine for it, as the laptop packs it."""
import json, re, sys
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import parse_qs
POS = {n: {"qty": q, "status": s, "by": b, "times": 0, "got": "", "carrier": ""} for n, q, s, b in [(4501, 12, "Shipped", "12/20/2026"), (4502, 19, "New", "12/20/2026"), (4503, 26, "On hold", "12/20/2026"), *[(4504 + i, 30 + i, "Shipped", "12/20/2026") for i in range(20)], (4530, 243, "New", "1/15/2040")]}
VISITS = []
S = {"in": False, "files": []}
def state(): open(sys.argv[1], "w").write(" ".join(f"{n}:{p['got']}:{p['carrier']}:{p['times']}" for n, p in POS.items() if p["times"]) + f" files={len(S['files'])}:{any(b'INVOICE-7-TOTAL' in f for f in S['files'])}")
class H(BaseHTTPRequestHandler):
    def log_message(self, *a): print(self.command, self.path, flush=True)
    def out(self, h, code=200, kind="text/html; charset=utf-8", **k):
        b = h.encode(); self.send_response(code); self.send_header("Content-Type", kind); self.send_header("Content-Length", str(len(b))); [self.send_header(x.replace("_", "-"), v) for x, v in k.items()]; self.end_headers(); self.wfile.write(b)
    def to(self, u): self.send_response(303); self.send_header("Location", u); self.send_header("Content-Length", "0"); self.end_headers()
    def do_POST(self):
        b = self.rfile.read(int(self.headers.get("Content-Length") or 0)); f = {k: v[0] for k, v in parse_qs(b.decode("latin-1")).items()} if b"form-data" not in b[:400] else {}
        if self.path == "/login": S["in"] = f.get("pw") == "hunter2zz"; return self.to("/orders")
        if self.path == "/files": S["files"].append(b); state(); return self.to("/files")
        p = POS[int(self.path[4:])]; p.update(got=f.get("q", ""), carrier=f.get("c", ""), status="Shipped", times=p["times"] + 1); state(); self.to("/sent/" + self.path[4:])
    def do_GET(self):
        w = lambda t, h: self.out(f"<!doctype html><html lang=en><title>{t}</title><style>body{{font:16px sans-serif;margin:24px}}</style>{h}")
        if self.path == "/orders.csv": return self.out("PO,Units\r\n7,3\r\n8,0\r\n", kind="text/csv", Content_Disposition="attachment; filename=orders.csv")
        if self.path == "/account":
            m = re.search(r"account=(\d+)", self.headers.get("Cookie", ""))
            if m: return w("Account", f"<h1>Welcome back in account {m[1]}</h1>")
            VISITS.append(1); return self.out(f"<!doctype html><title>Account</title><h1>New here, account {len(VISITS)}</h1>", Set_Cookie=f"account={len(VISITS)}; Max-Age=99999; Path=/")
        if not S["in"]: return w("Vendor Portal", "<h1>Sign in</h1><form method=post action=/login><p><label>Password <input type=password name=pw autofocus></label><p><button>Sign in</button></form>")
        if self.path.startswith("/po/"): n = int(self.path[4:]); return w(f"PO {n}", f"<h1>Purchase order {n}</h1><table><tr><td>Quantity ordered<td>{POS[n]['qty']} units</table><form method=post><p>Quantity shipped <input name=q><p><label>Carrier <select name=c><option>Choose<option>FedEx<option>UPS Ground</select></label><p><button>Submit shipment</button></form>")
        if self.path.startswith("/sent/"): return w("Sent", f"<h1>Shipment sent for {self.path[6:]}</h1><a href=/orders>All orders</a>")
        if self.path == "/files": return w("Invoices", f"<h1>Invoices</h1><p>{len(S['files'])} received</p><a href=/orders.csv>Get the list</a><form method=post enctype=multipart/form-data><p><label>Invoice <input type=file name=f></label><p><button onclick=\"return confirm('Send this invoice?')\">Send invoice</button></form>")
        w("Vendor Portal", "<h1>Open purchase orders</h1><table border=1 cellpadding=9><tr><th>PO number<th>Ship by<th>Status</tr>" + "".join(f"<tr><td><a href=/po/{n}>PO {n}</a><td>{p['by']}<td>{p['status']}</tr>" for n, p in POS.items()) + "</table>")
B = "http://10.0.2.2:8093"
lists = [l for l in json.load(open("app/src/main/assets/logic.json")) if l["name"] == "Orders to ship"]
ship = [{"do": "web", "url": B + "/orders"}, {"do": "each", "of": {"kind": "link", "like": "^PO (\\d+)$"}, "as": "po", "there": {"name": "Open purchase orders"}, "once": True, "fields": {"status": "Status", "ship by": "Ship by"}, "steps": [
    {"do": "decide", "logic": "Orders to ship", "with": {"status": "{po.status}", "ship by": "{po.ship by}"}, "as": "todo"}, {"do": "case", "of": "{todo}", "cases": {"Ship": [{"do": "click", "at": {"item": "po"}}, {"do": "wait", "at": {"name": "Purchase order {po}"}}, {"do": "read", "at": {"like": "^\\d+ units$"}, "as": "qty", "match": "(\\d+)"},
        {"do": "type", "at": {"kind": "text box", "near": "Quantity shipped"}, "text": "{qty}"}, {"do": "choose", "at": {"kind": "drop-down", "name": "Carrier"}, "option": "UPS Ground"}, {"do": "click", "at": {"kind": "button", "name": "Submit shipment"}, "risk": "send"}, {"do": "wait", "at": {"name": "Shipment sent for {po}"}}, {"do": "click", "at": {"kind": "link", "name": "All orders"}}], "Leave, Hold, Wait, Check": []}}]}, {"do": "say", "text": "All new orders are shipped."}]
inv = [{"do": "web", "url": B + "/files"}, {"do": "click", "at": {"kind": "link", "name": "Get the list"}}, {"do": "file", "how": "wait", "file": "orders*.csv", "as": "list"}, {"do": "rows", "file": "{list}", "as": "o", "when": "{o.Units} > 0", "steps": [{"do": "upload", "at": {"kind": "file box"}, "file": "invoice {o.PO}.txt"}, {"do": "click", "at": {"kind": "button", "name": "Send invoice"}, "risk": "send"}, {"do": "wait", "at": {"name": "1 received"}}]}, {"do": "say", "text": "Invoices are sent."}]
if __name__ == "__main__":
    for f, r in (("ship.halo", {"Name": "Ship orders", "Sum": "Ships every new order.", "Says": ["ship my orders"], "Steps": ship, "Allow": [], "Done": [], "When": ""}), ("invoices.halo", {"Name": "Invoices", "Sum": "Sends the invoices.", "Says": ["send my invoices"], "Steps": inv, "Allow": ["send:send invoice"], "Done": [], "When": ""}), ("desk.halo", {"Name": "Desk", "Steps": [{"do": "open", "app": "Excel"}]})): json.dump({"halo": 1, "routine": r, "logic": lists, "tables": []}, open("/tmp/" + f, "w"))
    state(); ThreadingHTTPServer(("0.0.0.0", 8093), H).serve_forever()
