"""Is the order, not white and not the list before it, drawn between the title and the question of a routine's window? Plain Python: reads the PNG itself."""
import struct, sys, zlib
b = open(sys.argv[1], "rb").read(); p = 8; d = b""
while p < len(b):
    n, k = struct.unpack(">I4s", b[p:p + 8])
    if k == b"IHDR": w, h, depth, kind = struct.unpack(">IIBB", b[p + 8:p + 18])
    if k == b"IDAT": d += b[p + 8:p + 8 + n]
    p += n + 12
assert depth == 8 and kind in (2, 6); c = 4 if kind == 6 else 3; d = zlib.decompress(d); row = bytearray(w * c); dark = 0
for y in range(h):
    o = y * (w * c + 1); f = d[o]; new = bytearray(d[o + 1:o + 1 + w * c])
    for i in range(w * c):
        a = new[i - c] if i >= c else 0; u = row[i]; q = row[i - c] if i >= c else 0
        if f == 1: new[i] = new[i] + a & 255
        elif f == 2: new[i] = new[i] + u & 255
        elif f == 3: new[i] = new[i] + (a + u) // 2 & 255
        elif f == 4: e = a + u - q; x, z, v = abs(e - a), abs(e - u), abs(e - q); new[i] = new[i] + (a if x <= z and x <= v else u if z <= v else q) & 255
    row = new
    if .14 * h < y < .62 * h: dark += sum(1 for i in range(0, w * c, c) if new[i] < 120)
print("dark points:", dark); sys.exit(not 400 < dark < 12000)  # the order has about 5,000, the list before it 32,000
