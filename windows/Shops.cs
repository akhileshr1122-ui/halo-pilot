using System.Globalization;
using System.IO.Compression;
using System.Net;
using System.Net.Http.Headers;
using System.Security.Cryptography;
using System.Text;
using System.Text.Json;
using System.Text.Json.Nodes;
using System.Text.RegularExpressions;

namespace HaloPilot;

/// <summary>
/// Amazon, Walmart and Shopify through their own interfaces, with the user's own keys. Only reading: orders, stock and reports.
/// The keys are locked with the user's Windows account, are never written to the log and never go to Claude.
/// </summary>
public sealed class Shop
{
    public string Name { get; set; } = ""; public string Kind { get; set; } = "amazon"; public string Where { get; set; } = "US"; public string Keys { get; set; } = "";
    public static readonly (string Kind, string Title, (string Key, string Label, bool Secret)[] Asks, string How)[] Kinds =
    {
        ("amazon", "Amazon", new[] { ("id", "Client ID (LWA)", false), ("secret", "Client secret (LWA)", true), ("refresh", "Refresh token", true) }, "In Seller Central: Apps and Services > Develop Apps. Register once as a private developer, add an app with the roles Inventory and Order Tracking, Amazon Fulfillment, and for addresses Direct-to-Consumer Shipping. “View” under LWA credentials shows the first two. “Authorize” gives the refresh token."),
        ("walmart", "Walmart Marketplace", new[] { ("id", "Client ID", false), ("secret", "Client secret", true) }, "At developer.walmart.com, sign in as Marketplace seller. API Key Management shows both for Production keys."),
        ("shopify", "Shopify", new[] { ("shop", "Shop address, such as my-shop.myshopify.com", false), ("id", "Client ID", false), ("secret", "Client secret, or an older token that begins with shpat_", true) }, "In Shopify's Dev Dashboard, create an app for your own shop with the scopes read_orders, read_products and read_inventory, and install it. Its settings show both."),
    };
    public static readonly Dictionary<string, (string Id, string Region)> Markets = new(StringComparer.OrdinalIgnoreCase) { ["US"] = ("ATVPDKIKX0DER", "na"), ["CA"] = ("A2EUQ1WTGCTBG2", "na"), ["MX"] = ("A1AM78C64UM0Y8", "na"), ["BR"] = ("A2Q3Y263D00KWC", "na"), ["UK"] = ("A1F83G8C2ARO7P", "eu"), ["DE"] = ("A1PA6795UKMFR9", "eu"), ["FR"] = ("A13V1IB3VIYZZH", "eu"), ["IT"] = ("APJ6JRA9NG5V4", "eu"), ["ES"] = ("A1RKKUPIHCS9HS", "eu"), ["IN"] = ("A21TJRUUN4KGV", "eu"), ["JP"] = ("A1VC38T7YXB528", "fe"), ["AU"] = ("A39IBJ37TRP1C6", "fe") };
    /// <summary>What can be asked for, and the headings that come back.</summary>
    public static readonly Dictionary<string, string[]> Gives = new() { ["amazon"] = new[] { "orders", "order items", "inventory", "report" }, ["walmart"] = new[] { "orders", "order items", "inventory", "wfs inventory" }, ["shopify"] = new[] { "orders", "order items", "inventory" } };
    public const string OrderHeads = "order, status, created, ship by, deliver by, total, currency, quantity, left, items, skus, fulfilled by, service, cancel requested, paid, risk, tracking, buyer, address, city, state, zip, country", ItemHeads = "order, status, sku, asin, title, quantity, left, price, currency, ship by", StockHeads = "sku, asin, title, available, inbound, reserved, unsellable, total";
    /// <summary>Amazon's reports under the names people use. The long names work as well.</summary>
    public static readonly Dictionary<string, string> Reports = new(StringComparer.OrdinalIgnoreCase) { ["all orders"] = "GET_FLAT_FILE_ALL_ORDERS_DATA_BY_ORDER_DATE_GENERAL", ["unshipped orders"] = "GET_FLAT_FILE_ACTIONABLE_ORDER_DATA_SHIPPING", ["listings"] = "GET_MERCHANT_LISTINGS_ALL_DATA", ["fba inventory"] = "GET_FBA_MYI_UNSUPPRESSED_INVENTORY_DATA", ["inventory health"] = "GET_FBA_INVENTORY_PLANNING_DATA", ["restock"] = "GET_RESTOCK_INVENTORY_RECOMMENDATIONS_REPORT", ["stranded inventory"] = "GET_STRANDED_INVENTORY_UI_DATA", ["fba returns"] = "GET_FBA_FULFILLMENT_CUSTOMER_RETURNS_DATA", ["reimbursements"] = "GET_FBA_REIMBURSEMENTS_DATA", ["storage fees"] = "GET_FBA_STORAGE_FEE_CHARGES_DATA", ["fees preview"] = "GET_FBA_ESTIMATED_FBA_FEES_TXT_DATA", ["sales and traffic"] = "GET_SALES_AND_TRAFFIC_REPORT", ["returns"] = "GET_FLAT_FILE_RETURNS_DATA_BY_RETURN_DATE" };

    public static List<Shop> All => Shelf.Load<Shop>("shops");
    public static Shop? Find(string n) { var l = All; n = n.Trim(); return l.FirstOrDefault(s => s.Name.Equals(n, StringComparison.OrdinalIgnoreCase)) ?? (l.Where(s => s.Kind.Equals(n, StringComparison.OrdinalIgnoreCase)).ToList() is { Count: 1 } one ? one[0] : null); }
    public void Lock(Dictionary<string, string> k) => Keys = Convert.ToBase64String(ProtectedData.Protect(Encoding.UTF8.GetBytes(JsonSerializer.Serialize(k)), Salt, DataProtectionScope.CurrentUser));
    static readonly byte[] Salt = Encoding.UTF8.GetBytes("Halo Pilot shops");
    Dictionary<string, string> Open() { try { return JsonSerializer.Deserialize<Dictionary<string, string>>(ProtectedData.Unprotect(Convert.FromBase64String(Keys), Salt, DataProtectionScope.CurrentUser))!; } catch (Exception e) when (e is CryptographicException or FormatException or JsonException) { throw new Player.Stuck($"The keys of {Name} can't be opened on this computer. Please enter them again."); } }
    public void Save() => Shelf.Save("shops", Name, this); public void Delete() => Shelf.Delete("shops", Name);

    // ---- Asking

    static readonly HttpClient web = new(new HttpClientHandler { AutomaticDecompression = DecompressionMethods.All }) { Timeout = TimeSpan.FromSeconds(100) };
    /// <summary>In tests, a stand-in answers instead of the shops.</summary>
    static string Host(string real) => Program.Testing && Environment.GetEnvironmentVariable("HALO_SHOPS") is { Length: > 0 } t ? t + "/" + Regex.Replace(real, "^https://", "") : real;
    static readonly Dictionary<string, (string Token, DateTime Until)> tokens = new();
    CancellationToken stop; string amz = "", id = "";

    JsonNode Send(Func<HttpRequestMessage> make, string what)
    {
        for (int i = 0; ; i++)
        {
            using var m = make(); m.Headers.UserAgent.ParseAdd("HaloPilot/1.0"); HttpResponseMessage r; string t;
            try { r = web.Send(m, stop); using var s = new StreamReader(r.Content.ReadAsStream(stop)); t = s.ReadToEnd(); } catch (Exception e) when (e is HttpRequestException or IOException || e is TaskCanceledException && !stop.IsCancellationRequested) { if (i < 3) { Pause(2 << i); continue; } throw new Player.Stuck($"I can't reach {Title}: {e.Message}"); }
            using (r)
            {
                int c = (int)r.StatusCode; if (c == 429 || c >= 500) { if (i < 7) { var s = r.Headers.RetryAfter?.Delta?.TotalSeconds ?? Math.Min(60, 2 << i); Log.Write($"shop: {what}: {c}, again in {s:0} s"); Pause((int)Math.Clamp(s, 1, 90)); continue; } throw new Player.Stuck($"{Title} is too busy right now ({c})."); }
                if (c >= 400) { Log.Write($"shop: {what}: {c} {Bare(t, 300)}"); throw new Refused(c, Why(c, t)); }
                try { return JsonNode.Parse(t.Length == 0 ? "{}" : t)!; } catch (JsonException) { throw new Player.Stuck($"{Title} gave an answer I can't read."); }
            }
        }
    }
    sealed class Refused : Exception { public int Code; public Refused(int c, string m) : base(m) => Code = c; }
    static string Bare(string t, int n) => Eyes.Clean(Regex.Replace(t, "(?i)(\"?(?:access_token|refresh_token|client_secret)\"?\\s*[:=]\\s*\"?)[^\",&}]+", "$1…"), n);
    string Title => Kinds.First(k => k.Kind == Kind).Title;
    string Why(int c, string t)
    {
        var said = Regex.Match(t, "\"(?:message|error_description|description|info)\"\\s*:\\s*\"((?:\\\\\"|[^\"])+)\"").Groups[1].Value; if (said.Length == 0) said = Regex.Match(t, "\"(?:error|errors)\"\\s*:\\s*\"([^\"]+)\"").Groups[1].Value; said = Bare(said, 200);
        return c switch { 401 => $"{Title} does not accept the keys of {Name}. Please check them. {said}", 400 when t.Contains("invalid_grant") || t.Contains("invalid_client") => $"{Title} does not accept the keys of {Name}. {said}", 403 => $"{Title} does not allow this with these keys: a role or scope may be missing. {said}", 404 => $"{Title} does not know that. {said}", _ => $"{Title} said no ({c}): {said}" };
    }
    void Pause(int s) { if (stop.WaitHandle.WaitOne(s * 1000)) stop.ThrowIfCancellationRequested(); }
    static HttpRequestMessage Get(string u) => new(HttpMethod.Get, Host(u)); static HttpRequestMessage Form(string u, params (string, string)[] f) => new(HttpMethod.Post, Host(u)) { Content = new FormUrlEncodedContent(f.Select(x => new KeyValuePair<string, string>(x.Item1, x.Item2))) };

    string Token()
    {
        lock (tokens) if (tokens.TryGetValue(Kind + "|" + Name + "|" + Keys.GetHashCode(), out var t) && t.Until > DateTime.UtcNow) return t.Token; var k = Open(); JsonNode a;
        if (Kind == "amazon") a = Send(() => Form("https://api.amazon.com/auth/o2/token", ("grant_type", "refresh_token"), ("refresh_token", k["refresh"]), ("client_id", k["id"]), ("client_secret", k["secret"])), "sign-in");
        else if (Kind == "walmart") a = Send(() => { var m = Form("https://marketplace.walmartapis.com/v3/token", ("grant_type", "client_credentials")); m.Headers.Authorization = new AuthenticationHeaderValue("Basic", Convert.ToBase64String(Encoding.UTF8.GetBytes(k["id"] + ":" + k["secret"]))); Walmart(m, null); return m; }, "sign-in");
        else { if (k["secret"].StartsWith("shpat_")) return k["secret"]; a = Send(() => Form($"https://{Address(k["shop"])}/admin/oauth/access_token", ("grant_type", "client_credentials"), ("client_id", k["id"]), ("client_secret", k["secret"])), "sign-in"); }
        var x = a["access_token"]?.ToString() ?? throw new Player.Stuck($"{Title} gave no access."); int s = int.TryParse(a["expires_in"]?.ToString(), out var n) ? n : 900; lock (tokens) tokens[Kind + "|" + Name + "|" + Keys.GetHashCode()] = (x, DateTime.UtcNow.AddSeconds(Math.Max(60, s - 120))); return x;
    }
    static void Walmart(HttpRequestMessage m, string? token) { m.Headers.Add("WM_SVC.NAME", "Halo Pilot"); m.Headers.Add("WM_QOS.CORRELATION_ID", Guid.NewGuid().ToString()); m.Headers.Accept.ParseAdd("application/json"); if (token != null) m.Headers.Add("WM_SEC.ACCESS_TOKEN", token); }
    static string Address(string s) { s = Regex.Replace(s.Trim().ToLowerInvariant(), "^https?://|/.*$", ""); if (!s.Contains('.')) s += ".myshopify.com"; return Regex.IsMatch(s, @"^[a-z0-9][a-z0-9-]*\.myshopify\.com$") ? s : throw new Player.Stuck("The shop address has to look like my-shop.myshopify.com."); }

    /// <summary>A list, one row for each. `with`: days, or from and to; status; report.</summary>
    public List<Dictionary<string, string>> Ask(string get, Dictionary<string, string> with, CancellationToken stop)
    {
        this.stop = stop; with = new(with, StringComparer.OrdinalIgnoreCase); get = get.Trim().ToLowerInvariant(); if (!Gives[Kind].Contains(get)) throw new Player.Stuck($"{Title} gives {string.Join(", ", Gives[Kind])}, not “{get}”.");
        var to = Expr.Date(with.GetValueOrDefault("to", "")); var from = Expr.Date(with.GetValueOrDefault("from", "")) ?? DateTime.Today.AddDays(-(double)(Expr.Num(with.GetValueOrDefault("days", "")) ?? 7)); if (to?.TimeOfDay == TimeSpan.Zero) to = to.Value.AddDays(1); var status = with.GetValueOrDefault("status", "").Trim();
        List<Dictionary<string, string>> l; try { l = Kind switch { "amazon" => Amazon(get, from, to, status, with.GetValueOrDefault("report", "")), "walmart" => FromWalmart(get, from, to), _ => FromShopify(get, from, to) }; } catch (Refused e) { throw new Player.Stuck(e.Message.Trim()); }
        if (status.Length > 0 && get.StartsWith("order")) l = l.Where(r => status.Split(',').Any(s => r["status"].Equals(s.Trim(), StringComparison.OrdinalIgnoreCase))).ToList(); Log.Write($"shop: {Name}: {l.Count} rows of {get}"); return l;
    }
    static string S(JsonNode? n, params string[] path) { foreach (var p in path) n = n is JsonObject o ? o[p] : null; return n is JsonValue v ? v.ToString() : ""; }
    static IEnumerable<JsonNode> L(JsonNode? n, params string[] path) { foreach (var p in path) n = n is JsonObject o ? o[p] : null; return (n as JsonArray)?.OfType<JsonNode>() ?? Enumerable.Empty<JsonNode>(); }
    static string Word(string s) => s.Length == 0 ? "" : char.ToUpperInvariant(s[0]) + s[1..].ToLowerInvariant().Replace('_', ' ');
    /// <summary>The shops give times in UTC. What counts for the user is their own day.</summary>
    static string Day(string s, bool time = false) => s.Length == 0 ? "" : long.TryParse(s, out var ms) && ms > 100_000_000_000 ? DateTimeOffset.FromUnixTimeMilliseconds(ms).ToLocalTime().ToString(time ? "yyyy-MM-dd HH:mm" : "yyyy-MM-dd", CultureInfo.InvariantCulture) : DateTimeOffset.TryParse(s, CultureInfo.InvariantCulture, DateTimeStyles.AssumeUniversal, out var d) ? d.ToLocalTime().ToString(time ? "yyyy-MM-dd HH:mm" : "yyyy-MM-dd", CultureInfo.InvariantCulture) : s;
    static string Iso(DateTime d) => d.ToUniversalTime().ToString("yyyy-MM-dd'T'HH:mm:ss'Z'", CultureInfo.InvariantCulture); static string Q(string s) => Uri.EscapeDataString(s);
    static Dictionary<string, string> Row(string heads, params string[] v) { var h = heads.Split(", "); var d = new Dictionary<string, string>(StringComparer.OrdinalIgnoreCase); for (int i = 0; i < h.Length; i++) d[h[i]] = i < v.Length ? v[i] : ""; return d; }
    static string Lines(params string[] p) => string.Join(", ", p.Where(x => x.Trim().Length > 0)); static string Total(IEnumerable<string> l) => l.Sum(x => Expr.Num(x) ?? 0).ToString("0.##", CultureInfo.InvariantCulture);

    // ---- Amazon

    JsonNode Amz(string path) { var t = Token(); return Send(() => { var m = Get(amz + path); m.Headers.Add("x-amz-access-token", t); return m; }, path.Split('?')[0]); }
    List<Dictionary<string, string>> Amazon(string get, DateTime from, DateTime? to, string status, string report)
    {
        if (!Markets.TryGetValue(Where, out var mk)) throw new Player.Stuck($"I don't know Amazon {Where}."); id = mk.Id; amz = $"https://sellingpartnerapi-{mk.Region}.amazon.com"; var l = new List<Dictionary<string, string>>(); string next = "";
        if (get == "report") return Report(report, from, to);
        if (get == "inventory")
        {
            do { var a = Amz($"/fba/inventory/v1/summaries?details=true&granularityType=Marketplace&granularityId={id}&marketplaceIds={id}" + (next.Length > 0 ? "&nextToken=" + Q(next) : "")); foreach (var x in L(a, "payload", "inventorySummaries")) { var d = x["inventoryDetails"]; l.Add(Row(StockHeads, S(x, "sellerSku"), S(x, "asin"), S(x, "productName"), S(d, "fulfillableQuantity"), Total(new[] { S(d, "inboundWorkingQuantity"), S(d, "inboundShippedQuantity"), S(d, "inboundReceivingQuantity") }), S(d, "reservedQuantity", "totalReservedQuantity"), S(d, "unfulfillableQuantity", "totalUnfulfillableQuantity"), S(x, "totalQuantity"))); } next = S(a, "pagination", "nextToken"); } while (next.Length > 0 && l.Count < 100_000); return l;
        }
        // Addresses and names need a role of their own. Without it, the rest still comes.
        var data = "FULFILLMENT,PROCEEDS,CANCELLATION,PACKAGES,BUYER,RECIPIENT"; var want = status.Split(',').Select(s => s.Trim().ToUpperInvariant().Replace(' ', '_')).Where(s => s is "UNSHIPPED" or "PARTIALLY_SHIPPED" or "SHIPPED" or "CANCELLED" or "PENDING" or "UNFULFILLABLE" or "PENDING_AVAILABILITY").ToList();
        do
        {
            JsonNode a; string Path() => $"/orders/2026-01-01/orders?marketplaceIds={id}&createdAfter={Q(Iso(from))}" + (to is { } t && t < DateTime.Now.AddMinutes(-3) ? "&createdBefore=" + Q(Iso(t)) : "") + (want.Count > 0 ? "&fulfillmentStatuses=" + string.Join(",", want) : "") + $"&includedData={data}&maxResultsPerPage=100" + (next.Length > 0 ? "&paginationToken=" + Q(next) : "");
            try { a = Amz(Path()); } catch (Refused e) when (e.Code == 403 && data.Contains("BUYER")) { data = "FULFILLMENT,PROCEEDS,CANCELLATION,PACKAGES"; Log.Write("shop: no role for names and addresses"); a = Amz(Path()); }
            foreach (var o in L(a, "orders"))
            {
                var f = o["fulfillment"]; var items = L(o, "orderItems").ToList(); var ad = o["recipient"]?["deliveryAddress"]; var st = Word(S(f, "fulfillmentStatus")); var by = Day(S(f, "shipByWindow", "latestDateTime"));
                if (get == "order items") { foreach (var i in items) l.Add(Row(ItemHeads, S(o, "orderId"), st, S(i, "product", "sellerSku"), S(i, "product", "asin"), S(i, "product", "title"), S(i, "quantityOrdered"), S(i, "fulfillment", "quantityUnfulfilled"), S(i, "product", "price", "unitPrice", "amount"), S(i, "product", "price", "unitPrice", "currencyCode"), by)); continue; }
                l.Add(Row(OrderHeads, S(o, "orderId"), st, Day(S(o, "createdTime"), true), by, Day(S(f, "deliverByWindow", "latestDateTime")), S(o, "proceeds", "grandTotal", "amount"), S(o, "proceeds", "grandTotal", "currencyCode"), Total(items.Select(i => S(i, "quantityOrdered"))), Total(items.Select(i => S(i, "fulfillment", "quantityUnfulfilled"))), string.Join("; ", items.Select(i => S(i, "product", "title"))), string.Join("; ", items.Select(i => S(i, "product", "sellerSku"))), S(f, "fulfilledBy") == "AMAZON" ? "Amazon" : "You", S(f, "fulfillmentServiceLevel"), items.Any(i => i["cancellation"]?["cancellationRequest"] != null) ? "yes" : "no", st.StartsWith("Pending") ? "no" : "yes", "", string.Join("; ", L(o, "packages").Select(p => S(p, "trackingNumber")).Where(x => x.Length > 0)), S(o, "buyer", "buyerName"), Lines(S(ad, "addressLine1"), S(ad, "addressLine2"), S(ad, "addressLine3"), S(ad, "city"), (S(ad, "stateOrRegion") + " " + S(ad, "postalCode")).Trim()), S(ad, "city"), S(ad, "stateOrRegion"), S(ad, "postalCode"), S(ad, "countryCode")));
            }
            next = S(a, "pagination", "nextToken");
        } while (next.Length > 0 && l.Count < 50_000);
        // Without the role for addresses there is no such column: better than an empty one, which would look like a mistake of the buyer.
        if (get == "orders" && l.All(r => r["address"].Length == 0)) foreach (var r in l) foreach (var k in new[] { "buyer", "address", "city", "state", "zip", "country" }) r.Remove(k); return l;
    }
    List<Dictionary<string, string>> Report(string name, DateTime from, DateTime? to)
    {
        name = name.Trim(); var type = Reports.GetValueOrDefault(name) ?? (Regex.IsMatch(name, "^GET_[A-Z0-9_]+$") ? name : throw new Player.Stuck($"I don't know the report “{name}”. I know {string.Join(", ", Reports.Keys)}.")); var t = Token(); var end = to ?? DateTime.Now.AddMinutes(-3);
        var ask = new JsonObject { ["reportType"] = type, ["marketplaceIds"] = new JsonArray(id), ["dataStartTime"] = Iso(from), ["dataEndTime"] = Iso(end > DateTime.Now.AddMinutes(-3) ? DateTime.Now.AddMinutes(-3) : end) }; if (type == "GET_SALES_AND_TRAFFIC_REPORT") ask["reportOptions"] = new JsonObject { ["dateGranularity"] = "DAY", ["asinGranularity"] = "SKU" };
        var a = Send(() => { var m = new HttpRequestMessage(HttpMethod.Post, Host(amz + "/reports/2021-06-30/reports")) { Content = new StringContent(ask.ToJsonString(), Encoding.UTF8, "application/json") }; m.Headers.Add("x-amz-access-token", t); return m; }, "report"); var rid = S(a, "reportId"); string doc = "";
        for (int i = 0; ; i++) { var r = Amz("/reports/2021-06-30/reports/" + Q(rid)); var st = S(r, "processingStatus"); if (st == "DONE") { doc = S(r, "reportDocumentId"); break; } if (st == "CANCELLED") return new(); if (st == "FATAL") throw new Player.Stuck($"Amazon could not make the report {name}. Often it was asked for a moment ago: try later."); if (i > 80) throw new Player.Stuck($"Amazon is still working on the report {name}."); Pause(Program.Testing ? 1 : Math.Min(30, 5 + i * 3)); }
        var d = Amz("/reports/2021-06-30/documents/" + Q(doc)); byte[] b; try { b = web.GetByteArrayAsync(Program.Testing ? S(d, "url") : Https(S(d, "url")), stop).GetAwaiter().GetResult(); } catch (HttpRequestException e) { throw new Player.Stuck("The report can't be loaded: " + e.Message); }
        if (S(d, "compressionAlgorithm") == "GZIP") { using var z = new GZipStream(new MemoryStream(b), CompressionMode.Decompress); using var o = new MemoryStream(); z.CopyTo(o); b = o.ToArray(); }
        var utf = new UTF8Encoding(false, true); string text; try { text = utf.GetString(b); } catch (DecoderFallbackException) { text = Encoding.Latin1.GetString(b); } text = text.TrimStart('\uFEFF');
        return text.TrimStart().StartsWith('{') ? Sheets.Flat(JsonNode.Parse(text)!) : Sheets.Table(Sheets.Csv(text));
    }
    static string Https(string u) => u.StartsWith("https://") ? u : throw new Player.Stuck("The report has a strange address.");

    // ---- Walmart

    JsonNode Wal(string path) { var t = Token(); return Send(() => { var m = Get("https://marketplace.walmartapis.com" + path); Walmart(m, t); return m; }, path.Split('?')[0]); }
    List<Dictionary<string, string>> FromWalmart(string get, DateTime from, DateTime? to)
    {
        var l = new List<Dictionary<string, string>>();
        if (get == "wfs inventory") { for (int off = 0; ; off += 300) { var a = Wal($"/v3/fulfillment/inventory?limit=300&offset={off}"); var p = L(a, "payload", "inventory").ToList(); foreach (var x in p) { var n = L(x, "shipNodes").ToList(); l.Add(Row(StockHeads, S(x, "sku"), "", "", Total(n.Select(y => S(y, "availToSellQty"))), "", "", "", Total(n.Select(y => S(y, "onHandQty"))))); } if (p.Count == 0 || off + 300 >= (Expr.Num(S(a, "headers", "totalCount")) ?? 0)) return l; } }
        if (get == "inventory") { string c = ""; do { var a = Wal("/v3/inventories?limit=50" + (c.Length > 0 ? "&nextCursor=" + Q(c) : "")); foreach (var x in L(a, "elements", "inventories")) { var n = L(x, "nodes").ToList(); l.Add(Row(StockHeads, S(x, "sku"), "", "", Total(n.Select(y => S(y, "availToSellQty", "amount"))), "", Total(n.Select(y => S(y, "reservedQty", "amount"))), "", Total(n.Select(y => S(y, "inputQty", "amount"))))); } var was = c; c = S(a, "meta", "nextCursor"); if (c == was) break; } while (c.Length > 0 && l.Count < 100_000); return l; }
        foreach (var node in new[] { "SellerFulfilled", "WFSFulfilled" })
        {
            var q = $"?createdStartDate={Q(Iso(from))}" + (to is { } t ? "&createdEndDate=" + Q(Iso(t)) : "") + $"&limit=200&shipNodeType={node}"; for (int page = 0; page < 100; page++)
            {
                JsonNode a; try { a = Wal("/v3/orders" + q); } catch (Refused e) when (e.Code == 404 || node[0] == 'W' && e.Code is 400 or 403 && node[0] == 'W') { break; }
                foreach (var o in L(a, "list", "elements", "order"))
                {
                    var lines = L(o, "orderLines", "orderLine").ToList(); string St(JsonNode i) => S(L(i, "orderLineStatuses", "orderLineStatus").LastOrDefault(), "status"); var all = lines.Select(St).Distinct().ToList(); var open = lines.Where(i => St(i) is "Created" or "Acknowledged").ToList(); var st = all.Count == 1 ? all[0] : open.Count > 0 && all.Any(s => s is "Shipped" or "Delivered") ? "Partially shipped" : open.Count > 0 ? St(open[0]) : all.FirstOrDefault(s => s != "Cancelled") ?? ""; var sh = o["shippingInfo"]; var ad = sh?["postalAddress"]; var by = Day(S(sh, "estimatedShipDate"));
                    string Sum(JsonNode i) => Total(L(i, "charges", "charge").SelectMany(c => new[] { S(c, "chargeAmount", "amount"), S(c, "tax", "taxAmount", "amount") })); var cur = S(L(lines.FirstOrDefault(), "charges", "charge").FirstOrDefault(), "chargeAmount", "currency");
                    if (get == "order items") { foreach (var i in lines) l.Add(Row(ItemHeads, S(o, "purchaseOrderId"), St(i), S(i, "item", "sku"), "", S(i, "item", "productName"), S(i, "orderLineQuantity", "amount"), St(i) is "Created" or "Acknowledged" ? S(i, "orderLineQuantity", "amount") : "0", S(L(i, "charges", "charge").FirstOrDefault(c => S(c, "chargeType") == "PRODUCT"), "chargeAmount", "amount"), cur, by)); continue; }
                    l.Add(Row(OrderHeads, S(o, "purchaseOrderId"), st, Day(S(o, "orderDate"), true), by, Day(S(sh, "estimatedDeliveryDate")), Total(lines.Select(Sum)), cur, Total(lines.Select(i => S(i, "orderLineQuantity", "amount"))), Total(open.Select(i => S(i, "orderLineQuantity", "amount"))), string.Join("; ", lines.Select(i => S(i, "item", "productName"))), string.Join("; ", lines.Select(i => S(i, "item", "sku"))), node[0] == 'W' ? "Walmart" : "You", S(sh, "methodCode"), lines.Any(i => S(i, "intentToCancel").Length > 0) ? "yes" : "no", "yes", "", string.Join("; ", lines.SelectMany(i => L(i, "orderLineStatuses", "orderLineStatus")).Select(s => S(s, "trackingInfo", "trackingNumber")).Where(x => x.Length > 0).Distinct()), S(ad, "name"), Lines(S(ad, "address1"), S(ad, "address2"), S(ad, "city"), (S(ad, "state") + " " + S(ad, "postalCode")).Trim()), S(ad, "city"), S(ad, "state"), S(ad, "postalCode"), S(ad, "country")));
                }
                var c = S(a, "list", "meta", "nextCursor"); if (c.Length == 0 || c.Contains("hasMoreElements=false")) break; q = c.StartsWith('?') ? c : "?" + c;
            }
        }
        return l;
    }

    // ---- Shopify

    const string Version = "2026-10";
    List<Dictionary<string, string>> FromShopify(string get, DateTime from, DateTime? to)
    {
        var l = new List<Dictionary<string, string>>(); var host = Address(Open()["shop"]); string? next = null;
        var q = get == "inventory" ? "query($n:String){ productVariants(first:100, after:$n){ pageInfo{hasNextPage endCursor} nodes{ sku displayName inventoryQuantity } } }"
            : "query($n:String,$q:String){ orders(first:40, after:$n, query:$q, sortKey:CREATED_AT){ pageInfo{hasNextPage endCursor} nodes{ name createdAt cancelledAt displayFinancialStatus displayFulfillmentStatus requiresShipping risk{recommendation} totalPriceSet{shopMoney{amount currencyCode}} shippingLine{title} shippingAddress{name address1 address2 city provinceCode zip countryCodeV2} fulfillments(first:10){trackingInfo{number}} lineItems(first:50){nodes{ sku title quantity unfulfilledQuantity originalUnitPriceSet{shopMoney{amount currencyCode}} }} } } }";
        do
        {
            var body = new JsonObject { ["query"] = q, ["variables"] = new JsonObject { ["n"] = next, ["q"] = $"created_at:>='{Iso(from)}'" + (to is { } t ? $" AND created_at:<'{Iso(t)}'" : "") } }.ToJsonString(); JsonNode a;
            for (int i = 0; ; i++) { var tk = Token(); a = Send(() => { var m = new HttpRequestMessage(HttpMethod.Post, Host($"https://{host}/admin/api/{Version}/graphql.json")) { Content = new StringContent(body, Encoding.UTF8, "application/json") }; m.Headers.Add("X-Shopify-Access-Token", tk); return m; }, "graphql"); if (a["errors"] is not JsonArray { Count: > 0 } er) break; if (S(er[0], "extensions", "code") == "THROTTLED" && i < 8) { Pause(2 + i); continue; } throw new Player.Stuck("Shopify said: " + Bare(S(er[0], "message"), 240)); }
            var d = a["data"]?[get == "inventory" ? "productVariants" : "orders"];
            foreach (var o in L(d, "nodes"))
            {
                if (get == "inventory") { l.Add(Row(StockHeads, S(o, "sku"), "", S(o, "displayName"), S(o, "inventoryQuantity"), "", "", "", S(o, "inventoryQuantity"))); continue; }
                var items = L(o, "lineItems", "nodes").ToList(); var ad = o["shippingAddress"]; var pay = Word(S(o, "displayFinancialStatus")); var st = S(o, "cancelledAt").Length > 0 ? "Cancelled" : Word(S(o, "displayFulfillmentStatus")); if (st == "Partially fulfilled") st = "Partially shipped";
                if (get == "order items") { foreach (var i in items) l.Add(Row(ItemHeads, S(o, "name"), st, S(i, "sku"), "", S(i, "title"), S(i, "quantity"), S(i, "unfulfilledQuantity"), S(i, "originalUnitPriceSet", "shopMoney", "amount"), S(i, "originalUnitPriceSet", "shopMoney", "currencyCode"))); continue; }
                l.Add(Row(OrderHeads, S(o, "name"), st, Day(S(o, "createdAt"), true), "", "", S(o, "totalPriceSet", "shopMoney", "amount"), S(o, "totalPriceSet", "shopMoney", "currencyCode"), Total(items.Select(i => S(i, "quantity"))), Total(items.Select(i => S(i, "unfulfilledQuantity"))), string.Join("; ", items.Select(i => S(i, "title"))), string.Join("; ", items.Select(i => S(i, "sku"))), "You", S(o, "shippingLine", "title"), "no", pay is "Paid" or "Partially refunded" ? "yes" : "no", S(o, "risk", "recommendation") switch { "CANCEL" => "high", "INVESTIGATE" => "medium-high", "" or "NONE" => "", _ => "low" }, string.Join("; ", L(o, "fulfillments").SelectMany(f => L(f, "trackingInfo")).Select(x => S(x, "number")).Where(x => x.Length > 0)), S(ad, "name"), Lines(S(ad, "address1"), S(ad, "address2"), S(ad, "city"), (S(ad, "provinceCode") + " " + S(ad, "zip")).Trim()), S(ad, "city"), S(ad, "provinceCode"), S(ad, "zip"), S(ad, "countryCodeV2")));
            }
            next = S(d, "pageInfo", "hasNextPage") == "true" ? S(d, "pageInfo", "endCursor") : null;
        } while (next != null && l.Count < 50_000); return l;
    }
}
