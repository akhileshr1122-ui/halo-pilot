using System.Text.Json.Nodes;

namespace HaloPilot;

/// <summary>Routines against a small pretend order portal.</summary>
public static class RoutineTest
{
    sealed class Po { public string No = "", Item = "", Qty = "", Status = "New", Shipped = "", Carrier = ""; public bool Label; public int Times; }
    sealed class Portal : IWorld
    {
        public List<Po> Pos = new(); public string Page = "list"; public int Part, Loads, Asked, Repairs; public string Submit = "Submit shipment"; public List<string> Log = new(); public Func<string, string, bool?> Yes = (_, _) => true; public bool Always, Signed = true; public Func<JsonObject, string, JsonArray?> Fix = (_, _) => null; public List<Dictionary<string, string>> Table = new(); public int Clock;
        public Dictionary<string, string> Boxes = new(); Po Now_ => Pos.First(p => p.No == Page);
        public DateTime Now => new(2026, 12, 29, 9, 5, 0); public string Place() => Page; public string App() => "msedge";
        static Thing T(string kind, string name, double x, double y, double w = 100, string value = "", bool text = false, bool off = false) => new() { Kind = kind, Name = name, X = x, Y = y, W = w, H = 20, Value = value, Text = text, Off = off };
        public List<Thing> See()
        {
            var l = new List<Thing>(); if (Loads > 0) { Loads--; l.Add(T("text", "Loading", 10, 10)); return l; }
            if (!Signed) { l.Add(T("text", "Sign in", 10, 10)); l.Add(new Thing { Kind = "text box", Name = "Password", Secret = true, Text = true, X = 10, Y = 40, W = 100, H = 20 }); return l; }
            if (Page == "list")
            {
                l.Add(T("text", "Purchase Orders", 10, 10)); foreach (var (h, x) in new[] { ("PO number", 10), ("Item", 150), ("Status", 300), ("Open", 400) }) l.Add(T("column", h, x, 40));
                int y = 70; foreach (var p in Pos.Skip(Part * 3).Take(3)) { l.Add(T("link", "PO " + p.No, 10, y)); l.Add(T("text", "PO " + p.No, 10, y)); l.Add(T("text", p.Item, 150, y)); l.Add(T("text", p.Status, 300, y)); l.Add(T("link", "View", 400, y)); y += 30; }
                l.Add(new Thing { Kind = "button", Name = "Next page", X = 10, Y = 300, W = 80, H = 20, Enabled = (Part + 1) * 3 < Pos.Count });
            }
            else
            {
                var p = Now_; l.Add(T("text", "Order " + p.No, 10, 10)); l.Add(T("text", "Quantity ordered", 10, 50)); l.Add(T("text", p.Qty + " units", 200, 50)); l.Add(T("text", "Quantity shipped", 10, 90)); l.Add(T("text box", "", 200, 90, 120, Boxes.GetValueOrDefault("q", ""), true)); l.Add(T("drop-down", "Carrier", 200, 130, 120, Boxes.GetValueOrDefault("c", "")));
                l.Add(T("check box", "Label printed", 200, 170, 120, Boxes.GetValueOrDefault("l", "off"))); l.Add(T("button", Submit, 200, 210)); l.Add(T("link", "Back to list", 10, 250, off: true));
            }
            return l;
        }
        public void Press(Thing t, string how)
        {
            Log.Add("press " + t.Name); if (t.Name == "Next page") Part++; else if (t.Name == "Back to list") { Page = "list"; Loads = 2; } else if (t.Name == "Label printed") Boxes["l"] = "on";
            else if (t.Name == Submit) { var p = Now_; p.Shipped = Boxes.GetValueOrDefault("q", ""); p.Carrier = Boxes.GetValueOrDefault("c", ""); p.Label = Boxes.GetValueOrDefault("l") == "on"; p.Status = "Shipped"; p.Times++; Boxes.Clear(); Loads = 1; }
            else { var no = t.Name == "View" ? Pos.Skip(Part * 3).Take(3).ElementAt((int)((t.Y - 70) / 30)).No : t.Name[3..]; Page = no; Boxes.Clear(); Loads = 2; }
        }
        public bool Write(Thing t, string text, bool add) { Boxes["q"] = (add ? Boxes.GetValueOrDefault("q", "") : "") + text; return true; } public bool Choose(Thing t, string o) { Boxes["c"] = o; return true; }
        public void Keys(string k) => Log.Add("keys " + k); public void Open(string a) => Log.Add("open " + a); public void Web(string u) { Log.Add("web " + u); Page = "list"; Part = 0; Loads = 3; } public void Wait(int ms) { Clock += ms; } public void Settle() { }
        public bool? Approve(string risk, string ask, string detail, out bool always) { Asked++; Log.Add($"asks {risk} {ask}"); if (ask == "Please sign in") Signed = true; always = Always; return Yes(risk, ask); }
        public string Ask(string t) => "UPS"; public void Tell(string t) => Log.Add("tells " + t); public void Show(string t) { } public List<Dictionary<string, string>> Rows(string f) => Table; public JsonArray? Repair(Routine r, JsonObject s, string why) { Repairs++; Log.Add("repair " + why); return Fix(s, why); }
    }

    public const string Ship = """
    [{"do":"web","url":"https://portal.test/orders"},
     {"do":"ask","text":"Which carrier?","as":"carrier"},
     {"do":"each","of":{"kind":"link","like":"^PO (\\d+)$","row":"New"},"as":"po","there":{"name":"Purchase Orders"},"next":{"name":"Next page","kind":"button"},"once":true,"steps":[
       {"do":"click","at":{"item":"po"}},
       {"do":"wait","at":{"name":"Order {po}"}},
       {"do":"read","at":{"kind":"text","like":"units$","row":"Quantity ordered"},"as":"qty","match":"(\\d+)"},
       {"do":"type","at":{"kind":"text box","near":"Quantity shipped"},"text":"{qty}"},
       {"do":"choose","at":{"name":"Carrier","kind":"drop-down"},"option":"{carrier}"},
       {"do":"tick","at":{"name":"Label printed"},"on":true},
       {"do":"click","at":{"name":"Submit shipment","kind":"button"},"risk":"send"},
       {"do":"click","at":{"name":"Back to list"}}]},
     {"do":"say","text":"All orders are shipped on {today}."}]
    """;

    public static void Run(Action<string, bool> ok)
    {
        void Same(string what, object want, object got) => ok($"{what}: wanted {want}, got {got}", Equals(want, got));
        List<Po> Five() => new[] { ("1001", "24", "New"), ("1002", "12", "Shipped"), ("1003", "36", "New"), ("1004", "48", "New"), ("1005", "6", "New") }.Select(x => new Po { No = x.Item1, Item = "Flax " + x.Item1, Qty = x.Item2, Status = x.Item3 }).ToList();
        Routine New(string steps = Ship) => new() { Name = "Sam's Club orders " + Guid.NewGuid().ToString("N")[..6], Says = new() { "submit the sam's club POs", "do my purchase orders" }, Steps = (JsonArray)JsonNode.Parse(steps)! };
        Same("the steps are right", 0, Routine.Check(JsonNode.Parse(Ship)).Count);

        var p = new Portal { Pos = Five(), Always = true }; var r = New(); var end = new Player(r, p).Run();
        Same("works off every new order", "1001:24:UPS:True:1 1002:::False:0 1003:36:UPS:True:1 1004:48:UPS:True:1 1005:6:UPS:True:1", string.Join(" ", p.Pos.Select(x => $"{x.No}:{x.Shipped}:{x.Carrier}:{x.Label}:{x.Times}")));
        Same("tells", "All orders are shipped on 2026-12-29.", end); Same("asks for sending once, then it is allowed", 1, p.Asked); Same("needs no Claude", 0, p.Repairs); ok("has no order twice: " + r.Done.Count, r.Done.Count == 4);
        // The portal forgets: an order that Halo has sent already shows up as new again.
        p.Pos[0].Status = "New"; p.Page = "list"; new Player(r, p).Run(); Same("never sends the same order twice", 1, p.Pos[0].Times);
        p = new Portal { Pos = Five(), Always = false }; new Player(New(), p).Run(); Same("asks each time when not allowed for good", 4, p.Asked);
        p = new Portal { Pos = Five(), Yes = (_, _) => false }; end = new Player(New(), p).Run(); Same("a no ends it", "Okay, I stopped there.", end); Same("and nothing was sent", 0, p.Pos.Sum(x => x.Times));
        p = new Portal { Pos = Five(), Yes = (_, _) => null }; end = new Player(New(), p).Run(); ok("no answer ends it: " + end, end.Contains("needs your yes"));
        p = new Portal { Pos = Five(), Signed = false }; new Player(New(), p).Run(); Same("waits for the sign-in", 4, p.Pos.Sum(x => x.Times)); ok("and asked for it", p.Log.Contains("asks  Please sign in"));
        p = new Portal { Pos = new() }; end = new Player(New(), p).Run(); Same("an empty list is no trouble", "All orders are shipped on 2026-12-29.", end);

        // The portal was changed: Claude is asked once, then never again.
        p = new Portal { Pos = Five(), Always = true, Submit = "Send shipment", Fix = (s, why) => (JsonArray)JsonNode.Parse("""[{"do":"click","at":{"name":"Send shipment","kind":"button"},"risk":"send"}]""")! }; r = New(); new Player(r, p).Run();
        Same("learns a changed button", 4, p.Pos.Sum(x => x.Times)); Same("with one question to Claude", 1, p.Repairs); Same("and keeps it", 1, r.Fixes); ok("in its steps", r.Steps.ToJsonString().Contains("Send shipment") && !r.Steps.ToJsonString().Contains("Submit shipment"));
        p = new Portal { Pos = Five(), Submit = "Send shipment", Always = true }; new Player(r, p).Run(); Same("the next time it needs nobody", 0, p.Repairs);
        p = new Portal { Pos = Five(), Submit = "Gone" }; string stuck = ""; try { new Player(New(), p).Run(); } catch (Player.Stuck e) { stuck = e.Message; } ok("says where it is stuck: " + stuck, stuck.Contains("Submit shipment")); Same("and sent nothing", 0, p.Pos.Sum(x => x.Times));

        // All links are called the same.
        p = new Portal { Pos = Five(), Always = true }; new Player(New(Ship.Replace("""{"kind":"link","like":"^PO (\\d+)$","row":"New"}""", """{"kind":"link","name":"View","row":"New"}""").Replace("""{"do":"wait","at":{"name":"Order {po}"}},""", "")), p).Run(); Same("tells links apart by their row", 4, p.Pos.Sum(x => x.Times));
        // Without the way back it must not think it is done.
        p = new Portal { Pos = Five(), Always = true }; stuck = ""; var one = (JsonArray)JsonNode.Parse(Ship)!; ((JsonArray)one[2]!["steps"]!).RemoveAt(7); r = New(); r.Steps = one; try { new Player(r, p).Run(); } catch (Player.Stuck e) { stuck = e.Message; } ok("notices when it is not back at the list: " + stuck, stuck.Contains("not back at the list. 1 of 2 are done"));
        p = new Portal { Pos = Five() }; stuck = ""; try { new Player(New(Ship.Replace("Purchase Orders", "Open Invoices")), p).Run(); } catch (Player.Stuck e) { stuck = e.Message; } ok("never calls a wrong page an empty list: " + stuck, stuck.Contains("can't find the list"));
        // Rows of a sheet.
        p = new Portal { Pos = Five(), Always = true, Table = new() { new() { ["PO"] = "1003", ["Qty"] = "30" }, new() { ["PO"] = "1005", ["Qty"] = "5" } } };
        new Player(New("""[{"do":"web","url":"https://portal.test"},{"do":"rows","file":"C:\\orders.csv","as":"row","steps":[{"do":"if","at":{"name":"PO {row.PO}"},"gone":true,"steps":[{"do":"click","at":{"name":"Next page"}}]},{"do":"click","at":{"name":"PO {row.PO}","kind":"link"}},{"do":"type","at":{"near":"Quantity shipped","kind":"text box"},"text":"{row.Qty}"},{"do":"click","at":{"name":"Submit shipment"}},{"do":"web","url":"https://portal.test"}]}]"""), p).Run();
        Same("fills in from a sheet", "30 5", p.Pos[2].Shipped + " " + p.Pos[4].Shipped);
        // Money and deleting always ask, whatever was allowed.
        p = new Portal { Pos = Five(), Always = true, Submit = "Pay now" }; r = New(Ship.Replace("Submit shipment", "Pay now")); new Player(r, p).Run(); Same("paying asks every time", 4, p.Asked); Same("and is never kept", 0, r.Allow.Count);

        foreach (var (bad, why) in new[] { ("[]", "no steps"), ("""[{"do":"run","cmd":"x"}]""", "not a step"), ("""[{"do":"click","at":{}}]""", "where"), ("""[{"do":"type","at":{"name":"A"},"text":"{po}"}]""", "not known"), ("""[{"do":"click","at":{"like":"("}}]""", "regular"), ("""[{"do":"web","url":"javascript:x"}]""", "https"), ("""[{"do":"each","of":{"kind":"link"},"as":"x y","there":{"name":"A"},"steps":[{"do":"say","text":"hi"}]}]""", "one plain word") }) { var c = Routine.Check(JsonNode.Parse(bad)); ok($"turns down {bad}: {string.Join("; ", c)}", c.Any(x => x.Contains(why))); }
        var plain = string.Join("\n", Routine.Tell((JsonArray)JsonNode.Parse(Ship)!)); ok("plain words:\n" + plain, plain.Contains("For each link “PO 123” in the row with “New”, as {po}, never the same one twice:") && plain.Contains("    Type “{qty}” in text box “Quantity shipped”"));

        var now = new DateTime(2026, 12, 29, 9, 5, 0);
        foreach (var (q, want) in new[] { ("today", "2026-12-29"), ("today:MM/dd/yyyy", "12/29/2026"), ("today-7", "2026-12-22"), ("last monday", "2026-12-28"), ("monday", "2026-12-28"), ("last tuesday", "2026-12-22"), ("sunday-7:MMM d", "Dec 20"), ("first of last month", "2026-11-01"), ("end of last month:yyyyMMdd", "20261130"), ("next friday", "2027-01-01") }) Same(q, want, Times.Of(q, now) ?? "nothing"); Same("a name is no date", true, Times.Of("po", now) == null);
        foreach (var (q, want) in new[] { ("every monday at 9", "2027-01-04 09:00"), ("weekdays at 8:30", "2026-12-30 08:30"), ("every day at 5 pm", "2026-12-29 17:00"), ("daily at 9:05", "2026-12-30 09:05"), ("on the 1st at 9 am", "2027-01-01 09:00"), ("Tuesdays and Fridays at 10", "2026-12-29 10:00"), ("on the 31st at noon", "2026-12-31 12:00") }) Same(q, want, Times.Next(q, now)?.ToString("yyyy-MM-dd HH:mm") ?? "nothing"); foreach (var q in new[] { "sometimes", "every monday", "at 9", "every day at 27" }) Same(q + " is no time", true, Times.Next(q, now) == null);

        var some = new[] { new Routine { Name = "Weekly report", Says = new() { "send the weekly report email" } }, new Routine { Name = "Sam's Club orders", Says = new() { "submit the sam's club POs", "do my purchase orders" } } };
        foreach (var (q, want) in new[] { ("weekly report", "Weekly report"), ("run the weekly report", "Weekly report"), ("Do my purchase orders.", "Sam's Club orders"), ("submit sam's club POs", "Sam's Club orders"), ("run Sam's Club orders", "Sam's Club orders"), ("start weekly report routine", "Weekly report") }) Same(q, want, Routine.Asked(q, some)?.Name ?? "none"); foreach (var q in new[] { "open the report", "what's the weather", "submit", "order a pizza", "run" }) Same(q, "none", Routine.Asked(q, some)?.Name ?? "none");
        foreach (var (q, want, more) in new[] { ("learn this", "Learn", ""), ("Watch and learn.", "Learn", ""), ("Let me teach you how to submit a PO", "Learn", "submit a PO"), ("I want to teach you something", "Learn", ""), ("can I teach you to send the weekly report", "Learn", "send the weekly report"), ("new routine", "Learn", ""), ("show my routines", "List", ""), ("What have you learned?", "List", ""), ("run the weekly report every monday at 9", "When", "every monday at 9"), ("schedule sam's club orders for every weekday at 8:30 am", "When", "every weekday at 8:30 am"), ("do my purchase orders", "Run", ""), ("show my photos", "None", ""), ("open youtube every day at 9", "None", ""), ("learn more about Rome", "None", ""), ("watch my screen", "None", ""), ("teach me french", "None", "") })
        { var w = Routine.Wants(q, some); Same(q, want, w.W.ToString()); if (want is "Learn" or "When") Same(q + " (what)", more, w.When); }
        foreach (var (q, want) in new[] { ("That's it.", "True"), ("done", "True"), ("Okay cancel", ""), ("cancel", "False"), ("only the new ones", ""), ("this number is always the same", "") }) Same(q + " while watching", want, Routine.Over(q)?.ToString() ?? "");
    }
}
