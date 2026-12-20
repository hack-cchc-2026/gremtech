# Uso: python censurar_videos_obra.py clip.mp4 detecciones.json salida.mp4  (luego ffmpeg -c:v libx264 -crf 27 -an -movflags +faststart)
# Hornea la censura (cabezas pixeladas) en el video usando las cajas precalculadas, igual que la web.
import sys, json, cv2, bisect
clip, det, salida = sys.argv[1:4]
d = json.load(open(det)); ts = [q["t"] for q in d["cuadros"]]
cap = cv2.VideoCapture(clip); fps = cap.get(5); W, H = int(cap.get(3)), int(cap.get(4))
out = cv2.VideoWriter(salida, cv2.VideoWriter_fourcc(*"mp4v"), fps, (W, H)); i = 0
def personas(t):
    k = bisect.bisect_right(ts, t + 1e-6) - 1
    cerca = [d["cuadros"][j] for j in (k - 1, k, k + 1) if 0 <= j < len(ts)]  # margen: la detección va a 8 cps
    return [x for q in cerca for x in q["d"] if x[0] == "persona"]
while True:
    ok, f = cap.read()
    if not ok: break
    for _, x, y, w, h, _c in personas(i / fps):
        hp = max(h * H * 0.24, 10); wp = max(min(w * W * 0.75, hp * 1.1), 10)
        x0 = int(max(0, (x + w / 2) * W - wp / 2)); y0 = int(max(0, y * H - hp * 0.08))
        x1 = int(min(W, x0 + wp)); y1 = int(min(H, y0 + hp))
        if x1 - x0 < 2 or y1 - y0 < 2: continue
        roi = f[y0:y1, x0:x1]
        small = cv2.resize(roi, (6, max(3, round(6 * (y1 - y0) / (x1 - x0)))), interpolation=cv2.INTER_AREA)
        f[y0:y1, x0:x1] = cv2.resize(small, (x1 - x0, y1 - y0), interpolation=cv2.INTER_NEAREST)
    out.write(f); i += 1
out.release(); print(salida, i)
