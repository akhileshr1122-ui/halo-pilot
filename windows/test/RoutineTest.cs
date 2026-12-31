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
        public string Ask(string t) => "UPS"; public void Tell(string t) => Log.Add("tells " + t); public void Show(string t) { } public List<Dictionary<string, string>> Rows(string f) => Table; public Dictionary<string, List<Dictionary<string, string>>> Files = new(); public string Save(string f, List<Dictionary<string, string>> l, bool add) { Files[f] = l; return f; } public string Handle(string how, string f, string to) { Log.Add($"file {how} {f} {to}".Trim()); return f; } public JsonArray? Repair(Routine r, JsonObject s, string why) { Repairs++; Log.Add("repair " + why); return Fix(s, why); }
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
        // Every so often, in a while, one time only.
        var t9 = new DateTime(2026, 12, 31, 5, 30, 0); string F(DateTime? d) => d?.ToString("yyyy-MM-dd HH:mm") ?? "no";
        foreach (var (q, want, again) in new[] { ("every hour", "2026-12-31 06:30", "2026-12-31 07:30"), ("hourly", "2026-12-31 06:30", "2026-12-31 07:30"), ("every 2 hours", "2026-12-31 07:30", "2026-12-31 09:30"), ("every 30 minutes", "2026-12-31 06:00", "2026-12-31 06:30"), ("every half hour", "2026-12-31 06:00", "2026-12-31 06:30"),
            ("in 1 hour", "2026-12-31 06:30", "no"), ("after an hour", "2026-12-31 06:30", "no"), ("in 45 minutes", "2026-12-31 06:15", "no"), ("in 3 days", "2027-01-03 05:30", "no"), ("tomorrow at 9", "2027-01-01 09:00", "no"), ("today at 5 pm", "2026-12-31 17:00", "no"), ("next monday at 9", "2027-01-04 09:00", "no"), ("on 2027-01-15 at 9:30", "2027-01-15 09:30", "no"),
            ("every 3 days at 9", "2026-12-31 09:00", "2027-01-03 09:00"), ("every other day at 9 am", "2026-12-31 09:00", "2027-01-02 09:00"), ("every 10 days", "2027-01-10 05:30", "2027-01-20 05:30"), ("every 2 weeks on monday at 9", "2027-01-04 09:00", "2027-01-18 09:00"), ("every other monday at 9", "2027-01-04 09:00", "2027-01-18 09:00"), ("every week", "2027-01-07 05:30", "2027-01-14 05:30"),
            ("every hour from 9 am to 5 pm on weekdays", "2026-12-31 09:00", "2026-12-31 10:00"), ("every 2 hours between 8 and 18", "2026-12-31 08:00", "2026-12-31 10:00"), ("every weekday at 8:30", "2026-12-31 08:30", "2027-01-01 08:30"), ("every day at 6 am", "2026-12-31 06:00", "2027-01-01 06:00"), ("every month on the 1st at 9", "2027-01-01 09:00", "2027-02-01 09:00"), ("every monday at 9", "2027-01-04 09:00", "2027-01-11 09:00"), ("every minute", "no", ""), ("every hour or so maybe", "no", ""), ("every 0 days", "no", ""), ("tomorrow", "no", ""), ("sometimes", "no", "") })
        { var a = Times.Next(q, t9); ok($"{q}: {want}", F(a) == want); if (a != null) { var b = Times.Next(q, a.Value, a); ok($"{q}, again: {again}", F(b) == again); } }
        ok("friday evening to monday", F(Times.Next("every hour from 9 am to 5 pm on weekdays", new DateTime(2027, 1, 1, 17, 0, 0), new DateTime(2027, 1, 1, 17, 0, 0))) == "2027-01-04 09:00"); ok("after two weeks without the computer: one time, then on from there", F(Times.Next("every 3 days at 9", new DateTime(2027, 1, 20, 12, 0, 0), new DateTime(2027, 1, 3, 9, 0, 0))) == "2027-01-21 09:00"); ok("one time only", Times.Once("in 1 hour") && Times.Once("tomorrow at 9") && !Times.Once("every hour") && !Times.Once("every monday at 9"));
        foreach (var (q, want) in new[] { ("every monday at 9", "2027-01-04 09:00"), ("weekdays at 8:30", "2026-12-30 08:30"), ("every day at 5 pm", "2026-12-29 17:00"), ("daily at 9:05", "2026-12-30 09:05"), ("on the 1st at 9 am", "2027-01-01 09:00"), ("Tuesdays and Fridays at 10", "2026-12-29 10:00"), ("on the 31st at noon", "2026-12-31 12:00") }) Same(q, want, Times.Next(q, now)?.ToString("yyyy-MM-dd HH:mm") ?? "nothing"); foreach (var q in new[] { "sometimes", "every monday", "at 9", "every day at 27" }) Same(q + " is no time", true, Times.Next(q, now) == null);

        var some = new[] { new Routine { Name = "Weekly report", Says = new() { "send the weekly report email" } }, new Routine { Name = "Sam's Club orders", Says = new() { "submit the sam's club POs", "do my purchase orders" } } };
        foreach (var (q, want) in new[] { ("weekly report", "Weekly report"), ("run the weekly report", "Weekly report"), ("Do my purchase orders.", "Sam's Club orders"), ("submit sam's club POs", "Sam's Club orders"), ("run Sam's Club orders", "Sam's Club orders"), ("start weekly report routine", "Weekly report") }) Same(q, want, Routine.Asked(q, some)?.Name ?? "none"); foreach (var q in new[] { "open the report", "what's the weather", "submit", "order a pizza", "run" }) Same(q, "none", Routine.Asked(q, some)?.Name ?? "none");
        foreach (var (q, want, more) in new[] { ("learn this", "Learn", ""), ("Watch and learn.", "Learn", ""), ("Let me teach you how to submit a PO", "Learn", "submit a PO"), ("I want to teach you something", "Learn", ""), ("can I teach you to send the weekly report", "Learn", "send the weekly report"), ("new routine", "Learn", ""), ("show my routines", "List", ""), ("What have you learned?", "List", ""), ("run the weekly report every monday at 9", "When", "every monday at 9"), ("schedule sam's club orders for every weekday at 8:30 am", "When", "every weekday at 8:30 am"), ("do my purchase orders", "Run", ""), ("show my photos", "None", ""), ("open youtube every day at 9", "None", ""), ("learn more about Rome", "None", ""), ("watch my screen", "None", ""), ("teach me french", "None", "") })
        { var w = Routine.Wants(q, some); Same(q, want, w.W.ToString()); if (want is "Learn" or "When") Same(q + " (what)", more, w.When); }
        foreach (var (q, want) in new[] { ("That's it.", "True"), ("done", "True"), ("Okay cancel", ""), ("cancel", "False"), ("only the new ones", ""), ("this number is always the same", "") }) Same(q + " while watching", want, Routine.Over(q)?.ToString() ?? "");
        Rules(ok);
    }

    /// <summary>Decisions, the cheapest rate, lookups and lists: on copies of pages, as in a dry run.</summary>
    static void Rules(Action<string, bool> ok)
    {
        void Same(string what, object want, object got) => ok($"{what}: wanted {want}, got {got}", Equals(want + "", got + "")); var now = new DateTime(2026, 12, 29, 9, 5, 0); JsonArray J(string s) => (JsonArray)JsonNode.Parse(s)!;
        static Thing T(string kind, string name, double x, double y, string value = "", bool text = false) => new() { Kind = kind, Name = name, X = x, Y = y, W = 100, H = 20, Value = value, Text = text };
        Copies.Page List() { var p = new Copies.Page { App = "msedge", Title = "Orders", Url = "https://shop.test/orders" }; p.Things.Add(T("text", "Manage orders", 10, 10)); foreach (var (h, x) in new[] { ("Order", 10), ("Status", 150), ("Ship by", 300), ("Total", 450), ("Ship to", 600) }) p.Things.Add(T("column", h, x, 40)); int y = 70; foreach (var o in new[] { ("901", "Unshipped", "12/28/2026", "$410.00", "12 Main St, Austin, TX 78701"), ("902", "Shipped", "12/28/2026", "$20.00", "5 Elm Rd, Reno, NV 89501"), ("903", "Unshipped", "12/30/2026", "$35.00", "PO Box 7, Reno, NV 89501"), ("904", "On hold", "12/30/2026", "$35.00", "8 Oak Rd, Reno, NV 89501"), ("905", "Unshipped", "soon", "$35.00", "8 Oak Rd, Reno, NV 89501") }) { p.Things.Add(T("link", "Order " + o.Item1, 10, y)); p.Things.Add(T("cell", o.Item2, 150, y)); p.Things.Add(T("cell", o.Item3, 300, y)); p.Things.Add(T("cell", o.Item4, 450, y)); p.Things.Add(T("cell", o.Item5, 600, y)); y += 30; } return p; }
        var rates = new Copies.Page { App = "msedge", Title = "Buy a label for 901", Url = "https://shop.test/orders/901/label" }; rates.Things.Add(T("text", "Label for order 901", 10, 10)); foreach (var (h, x) in new[] { ("Service", 40), ("Price", 200), ("Arrives", 340) }) rates.Things.Add(T("column", h, x, 40)); int yy = 70; foreach (var (s, p, d) in new[] { ("UPS Ground", "$9.10", "Jan 5, 2027"), ("USPS Ground Advantage", "$7.40", "Jan 4, 2027"), ("FedEx 2Day", "$18.00", "Dec 31, 2026"), ("USPS Priority Mail", "$11.20", "Dec 31, 2026"), ("UPS Next Day Air", "$41.00", "Dec 30, 2026") }) { rates.Things.Add(T("choice", s, 10, yy, "off")); rates.Things.Add(T("text", s, 40, yy)); rates.Things.Add(T("text", p, 200, yy)); rates.Things.Add(T("text", d, 340, yy)); yy += 30; } rates.Things.Add(T("check box", "Signature", 10, 300, "off")); rates.Things.Add(T("button", "Buy label", 10, 340)); 
        var sent = new Copies.Page { App = "msedge", Title = "Done", Url = "https://shop.test/orders/901/done" }; sent.Things.Add(T("text", "Label bought for order 901", 10, 10)); sent.Things.Add(T("link", "Manage orders", 10, 50));
        var c = new Copies(); var after = List(); after.Things.First(x => x.Name == "Unshipped").Name = "Shipped"; c.Pages.AddRange(new[] { List(), rates, sent, after }); c.Moves.AddRange(new[] { new Copies.Move { From = 0, On = c.Pages[0].Things.First(t => t.Name == "Order 901"), Row = "Unshipped", To = 1 }, new Copies.Move { From = 1, On = rates.Things.First(t => t.Name == "Buy label"), To = 2 }, new Copies.Move { From = 2, On = sent.Things[1], To = 3 } });
        const string Labels = """
        [{"do":"web","url":"https://shop.test/orders"},
         {"do":"each","of":{"kind":"link","like":"^Order (\\d+)$"},"as":"o","there":{"name":"Manage orders","kind":"text"},"fields":{"status":"Status","ship by":"Ship by","total":"Total","address":"Ship to"},"steps":[
           {"do":"decide","logic":"Orders to ship","with":{"status":"{o.status}","ship by":"{o.ship by}","total":"{o.total}","address":"{o.address}"},"as":"todo"},
           {"do":"add","to":"report","row":{"Order":"{o}","What":"{todo}","Why":"{todo.why}"}},
           {"do":"case","of":"{todo}","cases":{"Ship":[
              {"do":"decide","logic":"Shipping labels","with":{"address":"{o.address}","value":"{o.total}"},"as":"label"},
              {"do":"click","at":{"item":"o"}},{"do":"wait","at":{"name":"Label for order {o}"}},
              {"do":"pick","of":{"kind":"choice"},"fields":{"service":"Service","price":"Price","arrives":"Arrives"},"when":"fits({rate.service}, {label.carriers}) and {rate.arrives} is on or before 2027-01-04","best":"price","as":"rate"},
              {"do":"click","at":{"item":"rate"}},{"do":"if","when":"{label.signature} is yes","steps":[{"do":"tick","at":{"name":"Signature"}}]},
              {"do":"click","at":{"name":"Buy label"},"risk":"pay"},{"do":"wait","at":{"name":"Label bought for order {o}"}},{"do":"click","at":{"name":"Manage orders"}}],
            "Hold, Leave, Wait":[]}}]},
         {"do":"save","rows":"report","file":"labels {today}.xlsx"},{"do":"say","text":"Labels are done."}]
        """;
        var bad = Routine.Check(J(Labels)); ok("the label routine is right: " + string.Join("; ", bad), bad.Count == 0);
        var a = Paper.Try(new Routine { Name = "Labels", Steps = J(Labels) }, c, now); var all = string.Join("\n", a.Lines);
        ok("the dry run gets to its end: " + a.End + "\n" + all, a.Good && a.End == "Labels are done. 1 needs you."); Same("cheapest that is in time", 1, Regex_(all, "click “USPS Ground Advantage”.*?tick|click “USPS Ground Advantage”\nclick “Signature”")); ok("a PO box gets the post", all[all.IndexOf("click “Order 903”", StringComparison.Ordinal)..].Contains("click “USPS Ground Advantage”")); ok("shipped and held ones are left alone", !all.Contains("click “Order 902”") && !all.Contains("click “Order 904”")); ok("a date that is none is for the user: " + a.Lines.Last(), all.Contains("you look at 905: I can't compare “soon”")); ok("it would ask before paying, twice", Regex_(all, "here I would ask you: Buy label") == 2); ok("saves the list", all.Contains("save 5 rows as labels 2026-12-29.xlsx"));
        var plain = string.Join("\n", Routine.Tell(J(Labels))); ok("in plain words:\n" + plain, plain.Contains("Decide with “Orders to ship”, as {todo}") && plain.Contains("Pick the one with the lowest price, only when fits"));
        var none = Paper.Try(new Routine { Name = "x", Steps = J(Labels.Replace("Buy label\"},\"risk", "Buy it\"},\"risk")) }, c, now); ok("a dry run finds a wrong button: " + none.End, !none.Good && none.End.Contains("Buy it"));
        var skip = Paper.Try(new Routine { Name = "x", Steps = J(Labels.Replace("Buy label\"},\"risk", "Buy it\"},\"risk").Replace("\"fields\":{\"status\"", "\"problem\":\"skip\",\"fields\":{\"status\"")) }, c, now); ok("one that fails does not stop the others: " + skip.End, skip.End.Contains("2 did not work") && skip.Lines.Any(l => l.StartsWith("did not work: 901")));

        var pack = JsonNode.Parse(new Routine { Name = "Labels", Steps = J(Labels) }.Pack())!; ok("packs its rules for the phone", pack["logic"]!.AsArray().Count == 2 && pack["routine"]!["Steps"]!.AsArray().Count == 4 && pack["logic"]![0]!["Rules"]!.AsArray().Count > 5); ok("knows what stays on the computer", new Routine { Steps = J("""[{"do":"open","app":"Excel"}]""") }.Bound().Length > 0 && new Routine { Steps = J(Labels) }.Bound() == "");
        // Loops, tables, tries and checks.
        var p1 = new Portal { Table = new() { new() { ["PO"] = "7", ["Qty"] = "3", ["Carrier"] = "ups" }, new() { ["PO"] = "8", ["Qty"] = "0", ["Carrier"] = "ups" }, new() { ["PO"] = "9", ["Qty"] = "5", ["Carrier"] = "fedex" }, new() { ["PO"] = "10", ["Qty"] = "x", ["Carrier"] = "ups" } } };
        var rs = new Routine { Name = "Table " + Guid.NewGuid().ToString("N")[..5], Steps = J("""[{"do":"set","as":"sum","value":"0"},{"do":"rows","file":"a.csv","as":"r","problem":"skip","steps":[{"do":"if","when":"{r.Qty} = 0","steps":[{"do":"next"}]},{"do":"map","text":"{r.Carrier}","table":"TestCodes","as":"code"},{"do":"set","as":"sum","value":"{sum} + {r.Qty} * 2"},{"do":"add","to":"out","row":{"PO":"{r.PO}","Code":"{code}"}}]},{"do":"loop","times":"5","as":"i","steps":[{"do":"if","when":"{i} > 3","steps":[{"do":"leave"}]},{"do":"keys","keys":"f{i}"}]},{"do":"rows","table":"out","as":"q","when":"{q.PO} > 7","steps":[{"do":"keys","keys":"down"}]},{"do":"try","times":2,"steps":[{"do":"check","when":"{sum} is 99","text":"The sum is {sum}"}],"else":[{"do":"set","as":"end","text":"{problem}"}]},{"do":"save","rows":"out","file":"out.csv"},{"do":"say","text":"{end}"}]""") };
        ok("these steps are right: " + string.Join("; ", Routine.Check(rs.Steps)), Routine.Check(rs.Steps).Count == 0); if (Tables.Find("TestCodes") is { } old) old.Delete(); var pl = new Player(rs, p1); var end = pl.Run(); Same("sums, tries, and says why", "The sum is 16 1 did not work.", end.Replace("16.", "16")); Same("leaves the loop", "keys f1,keys f2,keys f3", string.Join(",", p1.Log.Where(x => x.StartsWith("keys f")))); Same("goes through its own list", 1, p1.Log.Count(x => x == "keys down")); Same("looks up", "7=UPS,9=UPS", string.Join(",", p1.Files["out.csv"].Select(x => x["PO"] + "=" + x["Code"]))); Same("and keeps what it asked", "UPS", Tables.Find("TestCodes")!.Rows["fedex"]); Tables.Find("TestCodes")!.Delete(); ok("tells which did not work", pl.Failed.Single().StartsWith("10: "));
        foreach (var (s, why) in new[] { ("""[{"do":"next"}]""", "only makes sense"), ("""[{"do":"decide","logic":"Nothing","with":{},"as":"a"}]""", "no logic"), ("""[{"do":"decide","logic":"Orders to ship","with":{"colour":"x"},"as":"a"}]""", "no field"), ("""[{"do":"if","when":"{x} is 1","steps":[{"do":"say","text":"a"}]}]""", "not known"), ("""[{"do":"if","when":"1 is","steps":[{"do":"say","text":"a"}]}]""", "missing"), ("""[{"do":"case","of":"{today}","cases":{"A":[{"do":"zap"}]}}]""", "not a step"), ("""[{"do":"file","how":"delete","file":"a"}]""", "copy, move") }) { var b = Routine.Check(JsonNode.Parse(s)); ok($"turns down {s}: {string.Join("; ", b)}", b.Any(x => x.Contains(why))); }

        // Sheets go out and come back as they were.
        var rows = new List<Dictionary<string, string>> { new() { ["PO"] = "0012", ["Name"] = "Oats, \"big\" & <co>", ["Total"] = "12.50" }, new() { ["PO"] = "114-998877665544332211", ["Name"] = "=1+1", ["Total"] = "-3" } }; foreach (var f in new[] { "a.csv", "a.xlsx" }) { using var m = new MemoryStream(Sheets.Write(f, rows)); var back = Sheets.Read(f, m); ok($"{f} comes back: {string.Join(" / ", back.Select(x => string.Join("|", x.Values)))}", back.Count == 2 && back[0].SequenceEqual(rows[0]) && back[1]["PO"] == rows[1]["PO"] && back[1]["Name"].EndsWith("=1+1") && back[1]["Total"] == "-3"); }
        File.WriteAllBytes(Path.Combine(Path.GetTempPath(), "halo-test.xlsx"), Sheets.Write("a.xlsx", rows)); foreach (var x in Routine.All.Where(x => x.Name.StartsWith("Sam's Club orders ") || x.Name.StartsWith("Table "))) x.Delete();
    }
    static int Regex_(string t, string p) => System.Text.RegularExpressions.Regex.Matches(t, p, System.Text.RegularExpressions.RegexOptions.Singleline).Count;
}
