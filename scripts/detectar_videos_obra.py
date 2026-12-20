# Detección precalculada para «Videos de obra» (web/src/videosObra/detecciones/).
# Uso: python detectar_videos_obra.py yolov8s-worldv2.pt clip.mp4 salida.json 8 [imgsz=640] [cenital]
# Requiere ultralytics y los pesos de CLIP ViT-B/32. La vista cenital usa imgsz 1280 y el modo cenital.
import sys, json, os, cv2
from ultralytics import YOLOWorld
os.environ.setdefault("YOLO_OFFLINE","1")
modelo, clip, salida, paso_fps = sys.argv[1], sys.argv[2], sys.argv[3], float(sys.argv[4])
IMGSZ = int(sys.argv[5]) if len(sys.argv) > 5 else 640
CENITAL = len(sys.argv) > 6 and sys.argv[6] == "cenital"  # desde arriba se reconoce mejor la tolva cargada
CLASES = ["person", "hard hat", "orange vest", "reflective vest", "excavator", "backhoe loader", "yellow construction machine", "truck", "dump truck", "tower crane"]
CORTO = ["persona", "casco", "chaleco", "chaleco", "excavadora", "excavadora", "excavadora", "camion", "camion", "grua"]
if CENITAL:
    CLASES = CLASES + ["truck bed full of dirt"]; CORTO = CORTO + ["camion"]
UMBRAL = {"persona":0.25,"casco":0.2,"chaleco":0.3,"excavadora":0.08,"camion":0.07,"grua":0.35}
MAQ = {"excavadora","camion","grua"}
def iou(a,b):
    ax2,ay2,bx2,by2=a[1]+a[3],a[2]+a[4],b[1]+b[3],b[2]+b[4]
    iw=max(0,min(ax2,bx2)-max(a[1],b[1])); ih=max(0,min(ay2,by2)-max(a[2],b[2])); i=iw*ih
    return max(i/(a[3]*a[4]+b[3]*b[4]-i+1e-9), i/(min(a[3]*a[4], b[3]*b[4])+1e-9) - 0.2)
m = YOLOWorld(modelo); m.set_classes(CLASES)
cap = cv2.VideoCapture(clip); fps = cap.get(cv2.CAP_PROP_FPS); n = int(cap.get(cv2.CAP_PROP_FRAME_COUNT))
W, H = int(cap.get(3)), int(cap.get(4)); cada = max(1, round(fps/paso_fps)); cuadros=[]; i=0
while True:
    ok, f = cap.read()
    if not ok: break
    if i % cada == 0:
        r = m.predict(f, imgsz=IMGSZ, conf=0.15, verbose=False)[0]
        det=[]
        for b, c, k in zip(r.boxes.xyxy.tolist(), r.boxes.conf.tolist(), r.boxes.cls.tolist()):
            cl = CORTO[int(k)]
            if c < UMBRAL[cl]: continue
            x1,y1,x2,y2 = b
            det.append([cl, round(x1/W,4), round(y1/H,4), round((x2-x1)/W,4), round((y2-y1)/H,4), round(c,2)])
        # Una sola caja por máquina: si dos se cruzan mucho (o son del mismo tipo y se tocan), queda la de mayor confianza.
        det.sort(key=lambda x: -x[5]); fin=[]
        for x in det:
            if x[0] in MAQ and any(y[0] in MAQ and (iou(x,y)>0.5 or (y[0]==x[0] and iou(x,y)>0)) for y in fin): continue
            fin.append(x)
        det=fin
        cuadros.append({"t": round(i/fps,3), "d": det})
    i+=1
json.dump({"ancho":W,"alto":H,"duracion":round(n/fps,2),"modelo":"YOLO-World v2 s","imgsz":IMGSZ,"cuadros":cuadros}, open(salida,"w"), separators=(",",":"))
print(clip, len(cuadros))
