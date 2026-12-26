"""Makes documents for the test and checks what the phone made of them."""
import re, sys
from pypdf import PdfReader
what, path = sys.argv[1:3]
def words(p): return [re.sub(r"\s+", " ", x.extract_text()) for x in PdfReader(p).pages]
if what == "make":
    from reportlab.lib.pagesizes import letter
    from reportlab.pdfgen import canvas
    c = canvas.Canvas(path + "/second.pdf", pagesize=letter)
    for i in (1, 2): c.setFont("Helvetica", 14); c.drawString(72, 700, f"Second document, page {i}"); c.showPage()
    c.save()
    c = canvas.Canvas(path + "/lease.pdf", pagesize=letter)
    c.setFont("Times-Bold", 20); c.drawString(72, 710, "Lease agreement")
    c.setFont("Times-Roman", 12); c.drawString(72, 670, "The lease starts on March 1, 2027 and the rent is $750 a month."); c.drawString(72, 650, "Tenant: Asha Rao, phone 306 555 0100.")
    c.save()
elif what == "merged":
    t = words(path); print(t); assert len(t) == 3 and "page 1" in t[0] and "page 2" in t[1] and "Lease" in t[2]
elif what == "edited":
    t = words(path)[0]; print(t); assert "starts on April 15, 2027 and the rent is $750 a month" in t and "March" not in t and "306 555 0100" in t and "Lease agreement" in t
elif what == "hidden":
    t = " ".join(words(path)); print(repr(t)); assert "0100" not in t
    import pypdfium2; pypdfium2.PdfDocument(path)[0].render(scale=1.5).to_pil().save(sys.argv[3])
