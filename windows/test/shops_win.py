"""Stand-ins for Amazon, Walmart and Shopify. They are strict: whatever the real ones need has to be there."""
import base64, gzip, json, re, time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import parse_qs, urlparse
BUSY = {"n": 0}; POLLS = {"n": 0}
def order(i, status, by, sku="OAT-1", q=2, left=2, cancel=False):
    return {"orderId": f"114-000000{i}-1", "createdTime": "2026-12-27T18:00:00Z", "salesChannel": {"marketplaceId": "ATVPDKIKX0DER"}, "proceeds": {"grandTotal": {"amount": "54.20", "currencyCode": "USD"}},
            "fulfillment": {"fulfillmentStatus": status, "fulfilledBy": "MERCHANT", "fulfillmentServiceLevel": "STANDARD", "shipByWindow": {"latestDateTime": by}},
            "orderItems": [{"orderItemId": "1", "quantityOrdered": q, "product": {"asin": "B0TEST", "title": "Oats, 1 kg", "sellerSku": sku, "price": {"unitPrice": {"amount": "27.10", "currencyCode": "USD"}}}, "fulfillment": {"quantityFulfilled": q - left, "quantityUnfulfilled": left}, **({"cancellation": {"cancellationRequest": {"requester": "BUYER", "cancelReason": "x"}}} if cancel else {})}]}
class H(BaseHTTPRequestHandler):
    def log_message(self, *a): pass
    def out(self, c, b, kind="application/json"):
        b = b if isinstance(b, bytes) else json.dumps(b).encode(); self.send_response(c); self.send_header("Content-Type", kind); self.send_header("Content-Length", str(len(b))); self.end_headers(); self.wfile.write(b); print(self.command, self.path[:220], c, flush=True)
    def do_GET(self): self.do("")
    def do_POST(self): self.do(self.rfile.read(int(self.headers.get("Content-Length") or 0)).decode())
    def do(self, body):
        u = urlparse(self.path); p, q = u.path, {k: v[0] for k, v in parse_qs(u.query).items()}; h = self.headers; form = {k: v[0] for k, v in parse_qs(body).items()}
        if p == "/api.amazon.com/auth/o2/token": return self.out(200, {"access_token": "Atza|1", "expires_in": 3600}) if form == {"grant_type": "refresh_token", "refresh_token": "Atzr|good", "client_id": "amzn1.id", "client_secret": "s3cret-amz"} else self.out(400, {"error": "invalid_grant", "error_description": "The request has an invalid grant parameter : refresh_token"})
        if p.startswith("/sellingpartnerapi-na.amazon.com"):
            a = p.split(".com", 1)[1]
            if h.get("x-amz-access-token") != "Atza|1": return self.out(401, {"errors": [{"message": "no token"}]})
            if a == "/orders/2026-01-01/orders":
                BUSY["n"] += 1
                if BUSY["n"] == 1: return self.out(429, {"errors": [{"code": "QuotaExceeded", "message": "You exceeded your quota"}]})
                if not re.match(r"\d{4}-\d\d-\d\dT\d\d:\d\d:\d\dZ$", q.get("createdAfter", "")) or q.get("marketplaceIds") != "ATVPDKIKX0DER": return self.out(400, {"errors": [{"message": "bad request"}]})
                if "RECIPIENT" in q["includedData"]: return self.out(403, {"errors": [{"code": "Unauthorized", "message": "Access to requested resource is denied."}]})
                if q.get("paginationToken") == "p 2/+": return self.out(200, {"orders": [order(3, "SHIPPED", "2026-12-20T07:59:59Z", left=0), order(4, "UNSHIPPED", "2030-01-10T07:59:59Z", cancel=True)]})
                return self.out(200, {"orders": [order(1, "UNSHIPPED", "2026-12-20T07:59:59Z"), order(2, "PENDING", "2030-01-10T07:59:59Z")], "pagination": {"nextToken": "p 2/+"}})
            if a == "/fba/inventory/v1/summaries" and q.get("details") == "true" and q.get("granularityType") == "Marketplace" and q.get("granularityId") == q.get("marketplaceIds"): return self.out(200, {"payload": {"inventorySummaries": [{"asin": "B0TEST", "sellerSku": "OAT-1", "productName": "Oats", "totalQuantity": 60, "inventoryDetails": {"fulfillableQuantity": 40, "inboundWorkingQuantity": 5, "inboundShippedQuantity": 7, "inboundReceivingQuantity": 0, "reservedQuantity": {"totalReservedQuantity": 6}, "unfulfillableQuantity": {"totalUnfulfillableQuantity": 2}}}]}})
            if a == "/reports/2021-06-30/reports" and self.command == "POST": r = json.loads(body); return self.out(202, {"reportId": "77"}) if r["reportType"] == "GET_RESTOCK_INVENTORY_RECOMMENDATIONS_REPORT" and r["marketplaceIds"] == ["ATVPDKIKX0DER"] else self.out(400, {"errors": [{"message": "bad report"}]})
            if a == "/reports/2021-06-30/reports/77": POLLS["n"] += 1; return self.out(200, {"reportId": "77", "processingStatus": "DONE" if POLLS["n"] > 2 else "IN_PROGRESS", **({"reportDocumentId": "doc 1"} if POLLS["n"] > 2 else {})})
            if a == "/reports/2021-06-30/documents/doc%201": return self.out(200, {"reportDocumentId": "doc 1", "url": "http://127.0.0.1:8098/file", "compressionAlgorithm": "GZIP"})
        if p == "/file": return self.out(200, gzip.compress('Merchant SKU\tProduct Name\tRecommended replenishment qty\nOAT-1\tOats 12" bag\t120\nRYE-2\tCaf\u00e9 rye\t0\n'.encode("latin-1")), "text/plain")
        if p == "/marketplace.walmartapis.com/v3/token": return self.out(200, {"access_token": "wm1", "expires_in": 900}) if h.get("Authorization") == "Basic " + base64.b64encode(b"wid:s3cret-wm").decode() and h.get("WM_QOS.CORRELATION_ID") and h.get("WM_SVC.NAME") and form == {"grant_type": "client_credentials"} else self.out(401, {"error": [{"code": "UNAUTHORIZED.GMP_GATEWAY_API", "description": "Unauthorized"}]})
        if p.startswith("/marketplace.walmartapis.com/v3/"):
            a = p.split(".com", 1)[1]
            if h.get("WM_SEC.ACCESS_TOKEN") != "wm1" or not h.get("WM_QOS.CORRELATION_ID"): return self.out(401, {"error": [{"description": "Unauthorized"}]})
            def po(n, st, addr): return {"purchaseOrderId": n, "customerOrderId": "9", "orderDate": 1798300800000, "shippingInfo": {"estimatedShipDate": 1798646400000, "estimatedDeliveryDate": 1798905600000, "methodCode": "Standard", "postalAddress": {"name": "A B", "address1": addr, "address2": None, "city": "Reno", "state": "NV", "postalCode": "89501", "country": "USA"}}, "orderLines": {"orderLine": [{"lineNumber": "1", "item": {"productName": "Oats", "sku": "OAT-1"}, "charges": {"charge": [{"chargeType": "PRODUCT", "chargeAmount": {"currency": "USD", "amount": 20.5}, "tax": {"taxAmount": {"currency": "USD", "amount": 1.5}}}]}, "orderLineQuantity": {"unitOfMeasurement": "EACH", "amount": "3"}, "orderLineStatuses": {"orderLineStatus": [{"status": st}]}}]}}
            if a == "/v3/orders":
                if q.get("shipNodeType") == "WFSFulfilled": return self.out(404, {"errors": {"error": [{"code": "CONTENT_NOT_FOUND.GMP_ORDER_API", "description": "No order found"}]}})
                if q.get("soIndex") == "2": return self.out(200, {"list": {"meta": {"nextCursor": "?limit=200&hasMoreElements=false&soIndex=3"}, "elements": {"order": [po("2002", "Shipped", "5 Elm Rd")]}}})
                return self.out(200, {"list": {"meta": {"totalCount": 2, "nextCursor": "?limit=200&hasMoreElements=true&soIndex=2"}, "elements": {"order": [po("2001", "Acknowledged", "PO Box 7")]}}}) if q.get("shipNodeType") == "SellerFulfilled" and "createdStartDate" in q else self.out(400, {"error": "bad"})
        if p == "/my-shop.myshopify.com/admin/oauth/access_token": return self.out(200, {"access_token": "shp1", "scope": "read_orders", "expires_in": 86399}) if form == {"grant_type": "client_credentials", "client_id": "sid", "client_secret": "s3cret-shp"} else self.out(400, {"error": "invalid_client"})
        if p.startswith("/my-shop.myshopify.com/admin/api/") and p.endswith("/graphql.json"):
            if h.get("X-Shopify-Access-Token") != "shp1": return self.out(401, {"errors": "[API] Invalid API key or access token"})
            r = json.loads(body); n = r["variables"]["n"]
            node = lambda name, st: {"name": name, "createdAt": "2026-12-28T10:00:00Z", "cancelledAt": None, "displayFinancialStatus": "PAID", "displayFulfillmentStatus": st, "risk": {"recommendation": "INVESTIGATE"}, "totalPriceSet": {"shopMoney": {"amount": "80.0", "currencyCode": "CAD"}}, "shippingLine": {"title": "Express"}, "shippingAddress": {"name": "C D", "address1": "1 A St", "address2": "", "city": "Saskatoon", "provinceCode": "SK", "zip": "S7K 1A1", "countryCodeV2": "CA"}, "fulfillments": [], "lineItems": {"nodes": [{"sku": "OAT-1", "title": "Oats", "quantity": 4, "unfulfilledQuantity": 4}]}}
            return self.out(200, {"data": {"orders": {"pageInfo": {"hasNextPage": n is None, "endCursor": "c1"}, "nodes": [node("#1001", "UNFULFILLED") if n is None else node("#1000", "FULFILLED")]}}}) if "created_at:>=" in r["variables"]["q"] else self.out(200, {"errors": [{"message": "bad query"}]})
        self.out(404, {"errors": [{"message": "nothing at " + p}]})
ThreadingHTTPServer(("127.0.0.1", 8098), H).serve_forever()
