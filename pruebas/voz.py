"""Mide aciertos y falsos disparos de «va de nuevo» con Vosk, en voces sintéticas y con ruido."""
import json, re, io, wave, unicodedata, itertools, time
import numpy as np
from scipy.signal import resample_poly
from piper import PiperVoice, SynthesisConfig
from vosk import Model, KaldiRecognizer, SetLogLevel
SetLogLevel(-1)
VOCES = ["es_AR-daniela-high", "es_MX-ald-medium", "es_MX-claude-high", "es_ES-davefx-medium", "es_ES-sharvard-medium"]
SI = ["Va de nuevo.", "va de nuevo", "Es porque miras el guion, uy, va de nuevo.", "Hoy te muestro cómo, perdón, va de nuevo.", "¿Sabías que casi nadie...? No. Va de nuevo.", "Bueno, va de nuevo."]
LINEAS = ["Vamos a hablar de algo nuevo.", "Mañana va a llover en Tucumán.", "Es porque miras el guion en vez de mirar a la cámara.", "Hoy te muestro cómo grabo de corrido", "¿Sabías que casi nadie termina de ver tus Reels?", "Esto va a cambiar todo."]
NO = ["¿Sabías que casi nadie termina de ver tus Reels?", "Es porque miras el guion en vez de mirar a la cámara.", "La semana que viene se viene un producto nuevo.", "Vamos a hablar de algo nuevo.",
      "Esto va a cambiar todo.", "El dólar va de mal en peor.", "Mañana va a llover en Tucumán.", "Empezamos de nuevo con las previas.", "Te va a encantar el nuevo menú.", "Se juega todo en el segundo tiempo.",
      "Guardá este video para después.", "Nada nuevo bajo el sol.", "Y así fue como volvió a ganar."]
def norm(t): return re.sub(r"\s+", " ", re.sub(r"[^a-z0-9 ]", " ", unicodedata.normalize("NFD", t.lower()).encode("ascii", "ignore").decode())).strip()
ORDEN = re.compile(r"(?:^| )(?:va|vas|ba) de ?nuevo$")
def voz(v, t, ls):
    x = b"".join(c.audio_int16_bytes for c in v.synthesize(t, syn_config=SynthesisConfig(length_scale=ls)))
    a = np.frombuffer(x, np.int16).astype(float)
    return resample_poly(a, 16000, v.config.sample_rate)
m = Model("vosk-model-small-es-0.42")
PALABRA = re.compile(r"[a-záéíóúüñ]+")
def gram(linea):
    ps = PALABRA.findall(linea.lower())
    return json.dumps(sorted(set(ps)) + [" ".join(ps), "va de nuevo", "perdón", "uy", "no", "bueno", "[unk]"], ensure_ascii=False)
def oye(a, linea):
    """Devuelve qué reglas disparan: libre, contexto (gramática de la frase), ambas (contexto confirmado por la libre)"""
    g, f = KaldiRecognizer(m, 16000, gram(linea)), KaldiRecognizer(m, 16000)
    a = np.concatenate([np.zeros(8000), a, np.zeros(20000)]); a = np.clip(a + np.random.randn(len(a)) * 25, -32768, 32767).astype(np.int16)
    out = {"libre": False, "contexto": False, "ambas": False}; tg = tf = ""; ig = iF = 0; hist = []
    for i in range(0, len(a), 1600):
        b = a[i:i+1600].tobytes()
        def paso(r, prev, k):
            if r.AcceptWaveform(b): t = norm(json.loads(r.Result())["text"]); return (t or prev), 99
            p = norm(json.loads(r.PartialResult())["partial"])
            return (prev, k) if not p else (p, k + 1 if p == prev else 0)
        tg, ig = paso(g, tg, ig); tf, iF = paso(f, tf, iF)
        L = bool(ORDEN.search(tf)) and iF >= 4; C = bool(ORDEN.search(tg)) and ig >= 4
        out["libre"] |= L; out["contexto"] |= C
        out["ambas"] |= L or (C and bool(re.search(r"(?:nuev|nuebo)[a-z]*$", tf)))
    return out, tg + " // " + tf
def tarea(nv):
    np.random.seed(1); v = PiperVoice.load(nv + ".onnx"); R = {}; msgs = []
    for ls, snr in itertools.product([0.8, 1.0, 1.2], [None, 12]):
        casos = [(t, True, l) for t, l in zip(SI, LINEAS)] + [(t, False, t) for t in NO] + [(t, False, NO[(k + 5) % len(NO)]) for k, t in enumerate(NO)]
        for n, (t, pos, linea) in enumerate(casos):
            a = voz(v, t, ls); a = a / (abs(a).max() + 1) * 9000
            if snr: a = a + np.random.randn(len(a)) * a.std() / 10 ** (snr / 20)
            o, txt = oye(a, linea); clase = "si" if pos else "no_lee" if t == linea else "no_improvisa"
            for k, h in o.items():
                x = R.setdefault((k, clase), [0, 0]); x[0] += h; x[1] += 1
                if h != pos and k == "ambas": msgs.append(f"{'FALLA' if pos else 'FALSO'} {nv} {ls} {snr} | {t} => {txt}")
    return R, msgs
def arranque():
    """¿Cuánto afecta lo que se oye antes de la frase? (silencio digital, ruido, segundos previos)"""
    np.random.seed(1); R = {}
    for nv in VOCES:
        v = PiperVoice.load(nv + ".onnx")
        for t, l in list(zip(SI, LINEAS)) + [("Sabías que casi, uy, va de nuevo.", "¿Sabías que casi nadie")]:
            a = voz(v, t, 1.0); a = a / (abs(a).max() + 1) * 9000
            for ruido, previo in itertools.product([0, 8, 40], [0.1, 0.5, 2.0]):
                x = np.concatenate([np.zeros(int(previo * 16000)), a, np.zeros(20000)]); x = np.clip(x + np.random.uniform(-ruido, ruido, len(x)) if ruido else x, -32768, 32767).astype(np.int16)
                g = KaldiRecognizer(m, 16000, gram(l)); h = False; u = ""; n = 0
                for i in range(0, len(x), 800):
                    if g.AcceptWaveform(x[i:i+800].tobytes()): u = norm(json.loads(g.Result())["text"]) or u; n = 99
                    else:
                        p = norm(json.loads(g.PartialResult())["partial"])
                        if p: n = n + 1 if p == u else 0; u = p
                    h |= bool(ORDEN.search(u)) and n >= 7
                c = R.setdefault((ruido, previo), [0, 0]); c[0] += h; c[1] += 1
    for k_, (a, b) in R.items(): print(f"RESUMEN ruido previo ±{k_[0]}, {k_[1]} s antes: {a}/{b}")
INICIO = re.compile(r"(?:puntero|punteros|punter|puntera|apuntero|puntos)(?: [a-z]+)? (?:comenzar|comenza|comienza|comience|empezar)$")
def decodifica(a, g):
    x = np.concatenate([np.zeros(8000), a, np.zeros(20000)]); x = np.clip(x + np.random.uniform(-40, 40, len(x)), -32768, 32767).astype(np.int16)
    r = KaldiRecognizer(m, 16000, g); u = []; n = 0; p0 = ""; tail = []
    for i in range(0, len(x), 800):
        if r.AcceptWaveform(x[i:i+800].tobytes()): u.append(norm(json.loads(r.Result())["text"])); p0 = ""; n = 0
        else:
            p = norm(json.loads(r.PartialResult())["partial"]); n = n + 1 if p == p0 else 0; p0 = p
            if p and n >= 7: tail.append(p)
    u.append(norm(json.loads(r.FinalResult())["text"])); return tail + [t for t in u if t], " | ".join(t for t in u if t)
def v2(nv):
    np.random.seed(2); v = PiperVoice.load(nv + ".onnx"); R = {}; ms = []
    def c(k, h): x = R.setdefault(k, [0, 0]); x[0] += h; x[1] += 1
    GI = {"A": ["puntero comenzar", "punteros comenzar", "puntero", "comenzar", "hola", "bueno", "[unk]"],
          "B": ["puntero comenzar", "punteros comenzar", "puntero equis comenzar", "puntero comienza", "puntero", "punteros", "comenzar", "a", "el", "de", "que", "y", "no", "vamos", "bueno", "[unk]"]}
    for ls, snr in itertools.product([0.85, 1.0, 1.15], [None, 12]):
        def di(t):
            a = voz(v, t, ls); a = a / (abs(a).max() + 1) * 9000
            return a + np.random.randn(len(a)) * a.std() / 10 ** (snr / 20) if snr else a
        for k, g in GI.items():
            for t in ("Punterox, comenzar.", "Punteróx comenzar", "Bueno, Punterox, comenzar."):
                ts, u = decodifica(di(t), json.dumps(g, ensure_ascii=False)); h = any(INICIO.search(x) for x in ts); c("inicio " + k, h)
                if not h: ms.append(f"FALLA inicio {k} {nv} {ls} {snr} {t} => {u}")
            for t in NO + ["Vamos a comenzar.", "Bueno, a ver si está grabando.", "Un puntero del torneo."]:
                ts, u = decodifica(di(t), json.dumps(g, ensure_ascii=False)); h = any(INICIO.search(x) for x in ts); c("inicio falso " + k, h)
                if h: ms.append(f"FALSO inicio {k} {nv} {t} => {u}")
        for q in range(0, 12, 2):
            l = NO[q] + " " + NO[q + 1]; ts, u = decodifica(di(l), gram(l)); h = any(ORDEN.search(x) for x in ts); c("larga leída, falso", h)
            if h: ms.append(f"FALSO larga {nv} {l} => {u}")
            ps = l.split(); med = " ".join(ps[: len(ps) * 2 // 3]) + "... uy, va de nuevo."
            ts, u = decodifica(di(med), gram(l)); h = any(ORDEN.search(x) for x in ts); c("larga con va de nuevo", h)
            if not h: ms.append(f"FALLA larga {nv} {ls} {snr} {med} => {u}")
    return R, ms
if __name__ == "__main__":
    import sys, multiprocessing as mp
    if "v2" in sys.argv:
        T = {}
        with mp.Pool(4) as p:
            for R, ms in p.imap_unordered(v2, VOCES):
                print("\n".join(ms), flush=True)
                for k, (a, b) in R.items(): x = T.setdefault(k, [0, 0]); x[0] += a; x[1] += b
        for k, (a, b) in sorted(T.items()): print(f"RESUMEN {k}: {a}/{b}")
        sys.exit()
    import sys
    arranque()
    if "todo" not in sys.argv: sys.exit()
    LINEAS_ = None
    import multiprocessing as mp
    T = {}
    with mp.Pool(4) as p:
        for R, ms in p.imap_unordered(tarea, VOCES):
            print("\n".join(ms), flush=True)
            for k, (a, b) in R.items(): x = T.setdefault(k, [0, 0]); x[0] += a; x[1] += b
    for k, (a, b) in sorted(T.items()): print(f"RESUMEN {k[0]:9} {k[1]:13} dispara {a}/{b}")
