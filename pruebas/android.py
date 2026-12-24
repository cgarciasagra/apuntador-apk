"""Prueba completa en un Android virtual: maneja la app real por el depurador del WebView."""
import base64, json, os, re, subprocess, sys, time, urllib.request
import numpy as np, websocket
from piper import PiperVoice
from scipy.signal import resample_poly
os.makedirs("capturas", exist_ok=True); PKG = "ar.punterox.voz"; ACT = PKG + "/ar.apuntador.oido.MainActivity"; fallas = []
def adb(*a, b=False): r = subprocess.run(["adb", *a], capture_output=True); return r.stdout if b else (r.stdout + (r.stderr if a[0] == "install" else b"")).decode(errors="replace").strip()
def foto(n): open(f"capturas/{n}.png", "wb").write(adb("exec-out", "screencap", "-p", b=True))
def ok(n, c, x=""):
    print("PASS" if c else "FAIL", n, x, flush=True)
    if not c: fallas.append(n)
v = PiperVoice.load("es_AR-daniela-high.onnx")
def pcm(t):
    a = np.frombuffer(b"".join(c.audio_int16_bytes for c in v.synthesize(t)), np.int16).astype(float)
    a = resample_poly(a, 48000, v.config.sample_rate); a = a / abs(a).max() * 9000
    return base64.b64encode(np.concatenate([a, np.random.randn(48000) * 20]).astype("<i2").tobytes()).decode()
MAL, BIEN, INI = pcm("Sabías que casi nadie termina, uy, va de nuevo."), pcm("Sabías que casi nadie termina de ver tus Reels"), pcm("Punterox, comenzar.")
L1, L2M, L2, L3 = pcm("Sabías que casi nadie termina de ver tus videos."), pcm("La inflación del mes fue del, uy, va de nuevo."), pcm("La inflación del mes fue del dos coma cuatro por ciento según el informe oficial."), pcm("Hoy te muestro cómo grabo todo de corrido y sin olvidarme nada.")
# los archivos finales, tal como los va a instalar el usuario: solos, junto a la versión vieja y encima de sí mismos
for a, q in (("PunteroxCompleto", "ar.punterox.voz"), ("PunteroxSimple", "ar.punterox.simple")):
    for i in (1, 2): x = adb("install", "-r", f"salida/{a}.apk"); ok(f"se instala {a} ({i})", "Success" in x, x)
    adb("logcat", "-c"); print(adb("shell", "am", "start", "-W", "-n", q + "/ar.apuntador.oido.MainActivity")); time.sleep(12); vivo = bool(adb("shell", "pidof", q))
    if not vivo: externo = bool(re.search(re.escape(q) + r".*in dying proc com\.google", adb("logcat", "-d"))); print("POR QUÉ SE CERRÓ:\n" + "\n".join([l for l in adb("logcat", "-d").splitlines() if q in l or "AndroidRuntime" in l or "DEBUG" in l or "lowmemory" in l][-50:])); adb("shell", "am", "start", "-W", "-n", q + "/ar.apuntador.oido.MainActivity"); time.sleep(12); vivo = externo and bool(adb("shell", "pidof", q)); print("lo cerró Android al actualizar los servicios de Google:", externo, "- segundo intento:", vivo)
    ok(f"abre {a}", vivo); foto("0-" + a); adb("uninstall", q)
S = "ar.punterox.simple"; print(adb("install", "-r", "app/build/outputs/apk/simple/debug/app-simple-debug.apk"))
for x in ("RECORD_AUDIO", "POST_NOTIFICATIONS"): adb("shell", "pm", "grant", S, "android.permission." + x)
adb("shell", "appops", "set", S, "SYSTEM_ALERT_WINDOW", "allow"); print(adb("install", "-r", "app/build/outputs/apk/completo/debug/app-completo-debug.apk"))
adb("shell", "wm", "size", "540x1170"); adb("shell", "wm", "density", "220"); time.sleep(3) # menos carga para el equipo virtual
adb("logcat", "-c"); adb("shell", "am", "start", "-W", "-n", ACT); time.sleep(8)
def conectar():
    pid = adb("shell", "pidof", PKG); adb("forward", "tcp:9222", "localabstract:webview_devtools_remote_" + pid)
    u = json.load(urllib.request.urlopen("http://localhost:9222/json"))[0]["webSocketDebuggerUrl"]
    return websocket.create_connection(u, suppress_origin=True, timeout=30)
ws = conectar(); n = 0
def js(e):
    global n; n += 1
    ws.send(json.dumps({"id": n, "method": "Runtime.evaluate", "params": {"expression": e, "returnByValue": True, "userGesture": True, "awaitPromise": True}}))
    while True:
        m = json.loads(ws.recv())
        if m.get("id") == n:
            r = m["result"]
            if "exceptionDetails" in r: return "EXC " + json.dumps(r["exceptionDetails"])[:300]
            return r["result"].get("value")
def espera(e, s=30):
    t = time.time()
    while time.time() - t < s:
        if js(e) is True: return True
        time.sleep(.15)
    return False
P = "JSON.parse(Nativo.estado())"
def est(): p = json.loads(js("Nativo.estado()")); q = p["progreso"]; return f"{q['fase']} i={q['currentIndex']} regrab={q['retakes']} sordo={q['silenciado']} oido={q['oido']!r} aviso={q['aviso']!r} pos={q.get('pos')} cartel={q.get('cartel')}"
def fase(f, s=30): return espera(f"{P}.progreso.fase=='{f}'", s)
def tocar(texto):
    adb("shell", "uiautomator", "dump", "/sdcard/u.xml"); x = adb("shell", "cat", "/sdcard/u.xml")
    m = re.search(r'(?:text|content-desc|resource-id)="[^"]*(?:' + texto + r')[^"]*"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', x)
    if m: a = list(map(int, m.groups())); adb("shell", "input", "tap", str((a[0]+a[2])//2), str((a[1]+a[3])//2))
    return bool(m)
def grabaciones(): return "\n".join(l for l in adb("shell", "dumpsys", "audio").splitlines() if "silenced" in l or "source client" in l)[-900:]
try:
    foto("1-preparar"); print("estado", est()); js("activarPunterox()"); ok("sin permisos no arranca", js(P + ".activo") is False, js("$('toast').textContent"))
    adb("shell", "pm", "grant", PKG, "android.permission.RECORD_AUDIO"); adb("shell", "pm", "grant", PKG, "android.permission.POST_NOTIFICATIONS")
    for q in adb("shell", "pm", "list", "packages", "camera").replace("package:", "").split():
        for x in ("CAMERA", "RECORD_AUDIO", "ACCESS_FINE_LOCATION", "ACCESS_COARSE_LOCATION", "READ_EXTERNAL_STORAGE", "WRITE_EXTERNAL_STORAGE", "READ_MEDIA_VIDEO", "READ_MEDIA_IMAGES"): adb("shell", "pm", "grant", q, "android.permission." + x)
    adb("shell", "am", "start", "-a", "android.media.action.VIDEO_CAMERA"); time.sleep(10)
    for t in ("NEXT", "Next", "OK", "Allow", "While using"): tocar(t) and time.sleep(2)
    adb("shell", "am", "force-stop", "com.android.camera2"); adb("shell", "am", "start", "-n", ACT); time.sleep(4)
    adb("shell", "settings", "put", "secure", "enabled_accessibility_services", PKG + "/ar.apuntador.oido.Punterox"); adb("shell", "settings", "put", "secure", "accessibility_enabled", "1"); time.sleep(4)
    ok("servicio de accesibilidad activo", js(P + ".accesible") is True, est()); ok("modelo listo", espera(P + ".modelo", 60)); time.sleep(1); foto("2-listo")
    js("cfg.modo='oido';guardarYa();pintarTodo()"); js('Nativo.inyectar(btoa("\\0\\0"));activarPunterox()'); ok("queda esperando la orden", fase("ESPERANDO", 15), est()); time.sleep(3); foto("3-activo")
    # la cámara del sistema, grabando de verdad
    antes = adb("shell", "ls", "/sdcard/DCIM/Camera"); js("Nativo.abrirCamara()"); time.sleep(10); foto("4-camara"); print("arriba:", [l.strip() for l in adb("shell", "dumpsys", "activity", "activities").splitlines() if "topResumedActivity" in l][:1])
    adb("shell", "input", "tap", "270", "1071")
    time.sleep(6); foto("5-grabando"); g = grabaciones(); print("MICRÓFONO COMPARTIDO:\n" + g)
    ok("la cámara está grabando audio a la vez", "CAMCORDER" in g.upper() or g.count("silenced") >= 2)
    ok("Punterox NO queda sordo mientras la cámara graba", js(P + ".progreso.silenciado") is False, est())
    js(f'Nativo.inyectar("{INI}")'); ok("oye «Punterox, comenzar» con la cámara delante", espera(f"['CUENTA','DICTANDO'].includes({P}.progreso.fase)", 15), est())
    ok("dicta en segundo plano", fase("TURNO", 60), est()); foto("6-turno")
    js(f'Nativo.inyectar("{MAL}")'); ok("oye «va de nuevo» con la cámara delante", espera(P + ".progreso.retakes[0]==1", 20), est()); foto("7-regrabar"); t = time.time()
    ok("vuelve a dictar enseguida", fase("DICTANDO", 6), f"{time.time()-t:.1f}s"); ok("repite la misma frase", fase("TURNO", 60) and js(P + ".progreso.currentIndex") == 0, est())
    js(f'Nativo.inyectar("{BIEN}")'); ok("avanza si sale bien", espera(P + ".progreso.currentIndex==1", 30), est()); ok("sin falso disparo", js(P + ".progreso.retakes[0]") == 1)
    adb("shell", "input", "keyevent", "87"); time.sleep(.5); ok("botón siguiente del auricular", js(P + ".progreso.retakes[1]") == 1, est())
    ok("vuelve al turno", fase("TURNO", 60)); adb("shell", "input", "tap", "94", "231"); time.sleep(.6); ok("botón de la burbuja", js(P + ".progreso.retakes[1]") == 2, est())
    i0 = js(P + ".progreso.currentIndex"); fase("TURNO", 60); fase("DICTANDO", 30); ok("en silencio repite la misma frase", js(P + ".progreso.currentIndex") == i0, est())
    adb("shell", "input", "tap", "270", "1071")
    time.sleep(12); foto("7b-fin"); vs = [f for f in adb("shell", "find", "/sdcard", "-name", "*.mp4").split()]; print("video de la cámara:", vs)
    for f in vs: adb("pull", f, "capturas/" + os.path.basename(f))
    adb("shell", "am", "start", "-n", ACT); time.sleep(3); ok("el editor muestra los contadores", js("lineas[0].retakesForCurrentLine") == 1); foto("8-vuelta")
    js("Nativo.apagar()"); time.sleep(1); ok("se apaga", js(P + ".activo") is False)
    # ---- modo pantalla: franja sobre la cámara, que sigue la lectura
    adb("shell", "cmd overlay enable com.android.internal.display.cutout.emulation.hole"); time.sleep(5); adb("shell", "am", "start", "-W", "-n", ACT); time.sleep(5); ws = conectar(); ok("pantalla: app lista", espera(P + ".modelo&&" + P + ".accesible", 40), est())
    G = "Sabías que casi nadie termina de ver tus videos. La inflación del mes fue del 2,4 por ciento según el informe oficial. Hoy te muestro cómo grabo todo de corrido y sin olvidarme nada."
    js(f"cfg.modo='franja';guion={json.dumps(G)};lineas=segmentar(guion,12);currentIndex=0;guardarYa();pintarTodo()"); print("frases:", js("JSON.stringify(lineas.map(l=>l.text))"))
    js("activarPunterox()"); ok("pantalla: arranca leyendo, sin esperar orden", fase("LEYENDO", 15), est()); time.sleep(2)
    js("Nativo.abrirCamara()"); time.sleep(8); adb("shell", "input", "tap", "270", "1071"); time.sleep(5); foto("20-franja"); po = P + ".progreso.pos"; ix = P + ".progreso.currentIndex"
    ok("pantalla: oye con la cámara grabando", js(P + ".progreso.silenciado") is False, est()); time.sleep(2); ok("pantalla: quieto si no se habla", js(po) == 0, est())
    js(f'Nativo.inyectar("{L1}")'); ok("pantalla: avanza con la voz a la frase 2", espera(ix + "==1", 20), est()); foto("21-franja-avance"); time.sleep(3); ok("pantalla: no se adelanta", js(po) == 9, est())
    js(f'Nativo.inyectar("{L2M}")'); ok("pantalla: «va de nuevo» vuelve al inicio de la frase", espera(P + ".progreso.retakes[1]==1", 20) and js(po) == 9, est()); foto("22-franja-de-nuevo"); time.sleep(3); ok("pantalla: una sola vez", js(P + ".progreso.retakes[1]") == 1 and js(po) == 9, est())
    js(f'Nativo.inyectar("{L2}")'); ok("pantalla: sigue aunque haya un número", espera(ix + "==2", 25), est()); time.sleep(3)
    js(f'Nativo.inyectar("{L2}")'); ok("pantalla: releer vuelve atrás", espera(ix + "==1", 15), est()); espera(ix + "==2", 20); time.sleep(3)
    ok("pantalla: no suena nada", "state:started" not in "\n".join(l for l in adb("shell", "dumpsys", "audio").splitlines() if "AudioPlaybackConfiguration" in l and f"/{adb('shell','pidof',PKG)}" in l))
    js(f'Nativo.inyectar("{L3}")'); ok("pantalla: llega al final", fase("TERMINADO", 25), est()); foto("23-franja-fin"); adb("shell", "input", "tap", "270", "1071"); time.sleep(3)
    ok("pantalla: va de nuevo desde el final", js("Nativo.orden('nuevo'),1") == 1 and fase('LEYENDO', 5), est())
    adb("shell", "settings", "put", "system", "accelerometer_rotation", "0"); adb("shell", "settings", "put", "system", "user_rotation", "1"); time.sleep(4); foto("24-franja-horizontal"); print("horizontal", est())
    adb("shell", "settings", "put", "system", "user_rotation", "0"); time.sleep(3); js("Nativo.apagar()"); time.sleep(1); ok("pantalla: se apaga", js(P + ".progreso.cartel") == "", est())
    # pantalla completa, a velocidad fija y con ideas clave
    adb("shell", "am", "start", "-n", ACT); time.sleep(3); js("cfg.modo='completa';currentIndex=0;lineas.forEach(l=>{l.done=false;l.retakesForCurrentLine=0});guardarYa();pintarTodo()"); foto("25-inicio-completa"); js("activarPunterox()"); fase("LEYENDO", 15); time.sleep(2); foto("26-completa")
    js(f'Nativo.inyectar("{L1}")'); ok("completa: avanza con la voz", espera(ix + "==1", 20), est()); time.sleep(1); foto("27-completa-avance"); adb("emu", "rotate"); time.sleep(4); foto("27b-completa-horizontal"); print("horizontal", est()); [(adb("emu", "rotate"), time.sleep(2)) for _ in range(3)]; time.sleep(2); adb("shell", "input", "tap", "270", "300"); time.sleep(1); ok("completa: tocar pasa de frase", js(ix) == 2, est()); js("Nativo.apagar()"); time.sleep(1)
    js("cfg.avance='auto';cfg.ideas=true;cfg.ppm=200;currentIndex=0;guardarYa();pintarTodo();activarPunterox()"); fase("LEYENDO", 15); time.sleep(1); foto("28-completa-ideas"); ok("completa: a velocidad fija llega al final sola", fase("TERMINADO", 40), est()); js("Nativo.apagar()"); time.sleep(1)
    js("cfg.avance='voz';cfg.ideas=false;cfg.modo='oido';guion='Sabías que casi nadie termina de ver tus Reels? Hoy te cuento cómo lo resolví yo solo, con mi celular y sin equipo.';lineas=segmentar(guion,12);currentIndex=0;guardarYa();pintarTodo()")
    # voz argentina incluida, y avance apenas termina de hablar
    ok("la voz argentina no es la predeterminada", js("vozActual().voiceURI") != "punterox-ar"); js("cfg.vozURI='punterox-ar';cfg.pausa=10;currentIndex=0;lineas.forEach(l=>{l.done=false;l.retakesForCurrentLine=0});guardarYa()"); t = time.time()
    ok("prepara todas las frases", espera(f"(a=>a.error||a.total>0&&a.listas===a.total)({P}.vozAr)===true", 300), js(f"JSON.stringify({P}.vozAr)") + f" en {time.time()-t:.0f}s"); foto("11-voz-argentina")
    t = time.time(); ok("suena la voz argentina", js("decir(lineas[0].text,()=>true)") == "ok" and 1.5 < time.time() - t < 9, f"{time.time()-t:.1f}s")
    js("activarPunterox()"); fase("ESPERANDO", 15); js("Nativo.orden('comenzar')"); t = time.time(); ok("dicta con la voz argentina", fase("TURNO", 30), f"{time.time()-t:.1f}s " + est())
    js(f'Nativo.inyectar("{BIEN}")'); t = time.time(); ok("sigue apenas termina, sin esperar los 10 s", espera(P + ".progreso.currentIndex==1", 20) and time.time() - t < 8.5, f"{time.time()-t:.1f}s " + est())
    fase("TURNO", 30); js(f'Nativo.inyectar("{INI}")'); time.sleep(5); ok("no sigue si dijo otra cosa", js(P + ".progreso.currentIndex") == 1, est()); js("Nativo.apagar()"); time.sleep(1)
    ok("el dictado recibe la frase entonada", js("(l=>l.some(x=>x.endsWith(','))&&!l.some(x=>x.includes('$')))((guion='La obra costó $ 3.500.000 y se inaugura el 15 de marzo de 2027 en San Miguel de Tucumán con la presencia del gobernador.',lineas=segmentar(guion,12),lineas.map((l,i)=>textoVoz(lineas,i))))") is True, js("JSON.stringify(lineas.map((l,i)=>textoVoz(lineas,i)))"))
    js("guardarYa();pintarTodo()"); espera(f"{P}.vozAr.total===2&&{P}.vozAr.listas===2", 60); t = time.time(); js("activarPunterox()"); fase("ESPERANDO", 15); js("Nativo.orden('comenzar')"); ok("dicta un número con la voz argentina", fase("TURNO", 30), f"{time.time()-t:.1f}s"); js("Nativo.apagar()"); time.sleep(1)
    # guion compartido desde otra app
    adb("shell", "am start -a android.intent.action.SEND -t text/plain -n " + ACT + " --es android.intent.extra.TEXT 'Guion_compartido desde otra app con varias palabras.'"); ok("recibe un texto compartido", espera("guion.startsWith('Guion_compartido')", 10), js("guion"))
    open("g.txt", "wb").write("Guión del Bloc de notas: mañana sale el nuevo reel, ¿lo ves?".encode("cp1252")); adb("push", "g.txt", "/sdcard/Download/guion-prueba.txt"); time.sleep(2)
    q = adb("shell", "content query --uri content://media/external/file --projection _id --where \"_display_name='guion-prueba.txt'\""); print(q); i = re.search(r"_id=(\d+)", q)
    if i:
        print(adb("shell", f"am start -a android.intent.action.SEND -t text/plain -n {ACT} --grant-read-uri-permission --eu android.intent.extra.STREAM content://media/external/file/{i[1]}")); r1 = espera("guion.startsWith('Guión del Bloc')", 8)
        if not r1: adb("shell", f"am start -a android.intent.action.VIEW -t text/plain -n {ACT} --grant-read-uri-permission -d content://media/external/file/{i[1]}"); r1 = espera("guion.startsWith('Guión del Bloc')", 8)
        ok("recibe un archivo .txt con acentos", r1, js("guion+' / '+$('toast').textContent"))
    ok("los guiones anteriores siguen guardados", js("biblio.lista.length") >= 2, js("biblio.lista.map(tituloDe).join(' | ')")); foto("12-compartido")
    # versión simple: burbuja sin accesibilidad
    adb("shell", "am", "force-stop", PKG); PKG = S; adb("shell", "am", "start", "-W", "-n", S + "/ar.apuntador.oido.MainActivity"); time.sleep(8); ws = conectar()
    ok("simple: lista", espera(P + ".modelo&&" + P + ".accesible", 60), est()); foto("9-simple")
    js("cfg.modo='completa';guardarYa();pintarTodo();activarPunterox()"); ok("simple: guion a pantalla completa", fase("LEYENDO", 15) and "ancho" in est(), est()); time.sleep(2); foto("29-simple-completa"); js("Nativo.apagar();cfg.modo='oido';guardarYa();pintarTodo()"); time.sleep(1); js('Nativo.inyectar(btoa("\\0\\0"));activarPunterox()'); ok("simple: espera", fase("ESPERANDO", 15), est())
    js("Nativo.abrirCamara()"); time.sleep(10)
    for t in ("Wait", "NEXT", "Wait", "NEXT"): tocar(t) and time.sleep(3)
    adb("shell", "input", "tap", "270", "1071"); time.sleep(6); foto("10-simple-camara"); print("simple, con la cámara grabando:", est())
    adb("shell", "input", "tap", "94", "231"); ok("simple: comenzar con la burbuja", fase("TURNO", 60), est()); adb("shell", "input", "tap", "94", "231"); time.sleep(.6); ok("simple: va de nuevo con la burbuja", js(P + ".progreso.retakes[0]") == 1, est())
except Exception as x: fallas.append(repr(x)); print("EXCEPCIÓN", repr(x)); foto("error")
finally:
    l = adb("logcat", "-d"); print("\n".join([x for x in l.splitlines() if re.search(r"AndroidRuntime: (?!VM|Using|Calling|Leaving|Shut|>>>)|FATAL|Punterox|chromium.*CONSOLE", x)][-60:]))
print("FALLAS:", fallas); sys.exit(bool(fallas))
