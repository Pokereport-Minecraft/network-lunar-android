"""Medición reproducible de una partida de Network Lunar en un teléfono por ADB.

Uso: python medir.py --serial SERIE --segundos 300 --etiqueta base-lite --salida resultados/

Toma, sin instrumentar el juego:
- intervalos entre fotogramas presentados (SurfaceFlinger --latency de la capa del juego, cada 2 s),
- PSS/RSS del proceso :game (dumpsys meminfo, cada 30 s),
- estado térmico, temperatura y nivel de batería (cada 30 s).
Escribe un JSON con los datos en bruto y el resumen (media, mediana, 1 % y 0,1 % low, p95/p99 de frame).
Solo lectura: no toca ajustes del teléfono ni del juego.
"""
import argparse, json, re, statistics, subprocess, sys, time
from pathlib import Path

PKG = "online.pokereport.lunar"


def adb(serial, *args, timeout=30):
    r = subprocess.run(["adb", "-s", serial, *args], capture_output=True, text=True, timeout=timeout, encoding="utf-8", errors="replace")
    return r.stdout


def game_layer(serial):
    """Capa con búfer del juego. Android ≤ 13 lista nombres sueltos; Android 14+ los envuelve en
    RequestedLayerState{nombre parentId=…}. El juego se dibuja en la ventana de VMActivity, no en un SurfaceView."""
    names = []
    for line in adb(serial, "shell", "dumpsys", "SurfaceFlinger", "--list").splitlines():
        line = line.strip()
        m = re.match(r"RequestedLayerState\{(.+?) (?:parentId|type)=", line)
        names.append(m.group(1) if m else line)
    cands = [n for n in names if n.startswith(PKG + "/") and "VMActivity#" in n] or \
            [n for n in names if PKG in n and "SurfaceView" in n]
    # La de más fotogramas registrados es la que recibe los búferes del juego.
    best, rows = None, 0
    for n in cands:
        c = len(adb(serial, "shell", "dumpsys", "SurfaceFlinger", "--latency", f"'{n}'").splitlines())
        if c > rows:
            best, rows = n, c
    return best if rows > 2 else None


def latency(serial, layer):
    """Devuelve los tiempos de presentación (ns) de los últimos ~128 fotogramas."""
    out = adb(serial, "shell", "dumpsys", "SurfaceFlinger", "--latency", f"'{layer}'").splitlines()
    pts = []
    for line in out[1:]:
        parts = line.split()
        if len(parts) == 3:
            actual = int(parts[1])
            if 0 < actual < 2**62:
                pts.append(actual)
    return pts


def game_pid(serial):
    return adb(serial, "shell", "pidof", f"{PKG}:game").strip() or None


def meminfo(serial, pid):
    out = adb(serial, "shell", "dumpsys", "meminfo", pid, timeout=60)
    def grab(rx):
        m = re.search(rx, out)
        return int(m.group(1)) if m else None
    return {"pss_kb": grab(r"TOTAL PSS:\s+(\d+)") or grab(r"TOTAL\s+(\d+)"),
            "rss_kb": grab(r"TOTAL RSS:\s+(\d+)"),
            "native_heap_kb": grab(r"Native Heap\s+(\d+)"),
            "graphics_kb": grab(r"Graphics:\s+(\d+)")}


def thermal(serial):
    t = adb(serial, "shell", "dumpsys", "thermalservice")
    b = adb(serial, "shell", "dumpsys", "battery")
    st = re.search(r"Thermal Status:\s*(\d+)", t)
    temp = re.search(r"temperature:\s*(\d+)", b)
    lvl = re.search(r"level:\s*(\d+)", b)
    return {"thermal_status": int(st.group(1)) if st else None,
            "battery_c": int(temp.group(1)) / 10 if temp else None,
            "battery_level": int(lvl.group(1)) if lvl else None}


def pct(sorted_vals, p):
    if not sorted_vals:
        return None
    k = min(len(sorted_vals) - 1, max(0, round(p / 100 * (len(sorted_vals) - 1))))
    return sorted_vals[k]


def summarize(present_ns):
    pts = sorted(set(present_ns))
    deltas = [(b - a) / 1e6 for a, b in zip(pts, pts[1:]) if 0 < (b - a) < 2e9]  # ms; descarta huecos > 2 s
    if len(deltas) < 30:
        return {"frames": len(deltas), "nota": "insuficientes fotogramas"}
    d = sorted(deltas)
    fps = [1000 / x for x in deltas]
    worst = sorted(deltas, reverse=True)
    low = lambda frac: 1000 / statistics.mean(worst[:max(1, int(len(worst) * frac))])
    return {"frames": len(deltas),
            "fps_medio": round(len(deltas) / (sum(deltas) / 1000), 2),
            "fps_mediana": round(statistics.median(fps), 2),
            "low_1pct_fps": round(low(0.01), 2),
            "low_01pct_fps": round(low(0.001), 2),
            "frame_p50_ms": round(pct(d, 50), 2), "frame_p95_ms": round(pct(d, 95), 2), "frame_p99_ms": round(pct(d, 99), 2),
            "frames_mas_50ms": sum(1 for x in deltas if x > 50)}


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--serial", required=True)
    ap.add_argument("--segundos", type=int, default=300)
    ap.add_argument("--etiqueta", required=True)
    ap.add_argument("--salida", default="resultados")
    a = ap.parse_args()
    layer = game_layer(a.serial)
    pid = game_pid(a.serial)
    if not layer or not pid:
        sys.exit(f"El juego no está en primer plano (capa={layer}, pid={pid}).")
    present, mem, therm = [], [], []
    t0 = time.time(); last_slow = -1e9
    while time.time() - t0 < a.segundos:
        present += latency(a.serial, layer)
        now = time.time() - t0
        if now - last_slow >= 30:
            last_slow = now
            mem.append({"t": round(now), **meminfo(a.serial, pid)})
            therm.append({"t": round(now), **thermal(a.serial)})
        time.sleep(2)
    # Resumen por minuto: revela calentamiento (JIT, mallas de chunks, modelos) y deriva del sistema.
    pts = sorted(set(present))
    por_minuto = []
    if pts:
        base = pts[0]
        for m in range(int((pts[-1] - base) / 60e9) + 1):
            win = [p for p in pts if base + m * 60e9 <= p < base + (m + 1) * 60e9]
            s = summarize(win)
            if "fps_medio" in s:
                por_minuto.append({"minuto": m, "fps_medio": s["fps_medio"], "frame_p95_ms": s["frame_p95_ms"]})
    result = {"etiqueta": a.etiqueta, "serial": a.serial, "inicio": time.strftime("%Y-%m-%dT%H:%M:%S", time.localtime(t0)),
              "segundos": a.segundos, "capa": layer, "resumen": summarize(present), "por_minuto": por_minuto,
              "memoria": mem, "termico": therm,
              "mismo_pid_al_final": game_pid(a.serial) == pid}
    out = Path(a.salida); out.mkdir(parents=True, exist_ok=True)
    f = out / f"{a.etiqueta}-{time.strftime('%Y%m%d-%H%M%S')}.json"
    f.write_text(json.dumps(result, indent=1, ensure_ascii=False), encoding="utf-8")
    print(json.dumps(result["resumen"], ensure_ascii=False)); print(f)


if __name__ == "__main__":
    main()
