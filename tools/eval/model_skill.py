"""Compara a previsão de 1 dia de antecedência de cada modelo gratuito da Open-Meteo com o ERA5
(reanálise que assimila observações) em um ponto, num período passado.
Métricas: MAE da temperatura horária, MAE de máx/mín diárias e acerto de chuva horária (>=0,2 mm):
POD (chuvas detectadas), FAR (alarmes falsos) e CSI (índice de acerto crítico).
Uso: python3 model_skill.py LAT LON INICIO FIM"""
import json, sys, time, urllib.request, urllib.parse
lat, lon, start, end = sys.argv[1], sys.argv[2], sys.argv[3], sys.argv[4]
MODELS = ["best_match", "ecmwf_ifs025", "ecmwf_aifs025", "gfs_seamless", "icon_seamless",
          "gem_seamless", "ukmo_seamless", "jma_seamless", "meteofrance_seamless", "kma_seamless", "cma_grapes_global"]

def get(url):
    for n in range(4):
        try:
            with urllib.request.urlopen(urllib.request.Request(url, headers={"User-Agent": "TempoWidget/1.0"}), timeout=60) as r:
                return json.load(r)
        except Exception as e:
            if n == 3: raise
            time.sleep(5)

base = dict(latitude=lat, longitude=lon, start_date=start, end_date=end, timezone="America/Sao_Paulo")
truth = get("https://archive-api.open-meteo.com/v1/archive?" + urllib.parse.urlencode(
    dict(base, hourly="temperature_2m,precipitation", models="era5")))["hourly"]
T, P = truth["temperature_2m"], truth["precipitation"]

def daily(vals):
    out = []
    for d in range(0, len(vals) - 23, 24):
        day = [v for v in vals[d:d + 24] if v is not None]
        out.append((max(day), min(day)) if len(day) == 24 else None)
    return out
td = daily(T)
rows = []
cache = {}
for m in MODELS:
    try:
        h = get("https://previous-runs-api.open-meteo.com/v1/forecast?" + urllib.parse.urlencode(
            dict(base, hourly="temperature_2m_previous_day1,precipitation_previous_day1", models=m)))["hourly"]
    except Exception as e:
        rows.append((m, None)); continue
    ft, fp = h.get("temperature_2m_previous_day1") or [], h.get("precipitation_previous_day1") or []
    cache[m] = (ft, fp)
    pairs = [(a, b) for a, b in zip(ft, T) if a is not None and b is not None]
    if len(pairs) < 200:
        rows.append((m, None)); continue
    mae = sum(abs(a - b) for a, b in pairs) / len(pairs)
    md = [(f, t) for f, t in zip(daily(ft), td) if f and t]
    maemax = sum(abs(f[0] - t[0]) for f, t in md) / len(md)
    maemin = sum(abs(f[1] - t[1]) for f, t in md) / len(md)
    hit = miss = fa = 0
    for a, b in zip(fp, P):
        if a is None or b is None: continue
        fr, tr = a >= 0.2, b >= 0.2
        hit += fr and tr; miss += (not fr) and tr; fa += fr and (not tr)
    pod = hit / (hit + miss) if hit + miss else 0
    far = fa / (hit + fa) if hit + fa else 0
    csi = hit / (hit + miss + fa) if hit + miss + fa else 0
    rows.append((m, dict(n=len(pairs), temp=mae, tmax=maemax, tmin=maemin, pod=pod, far=far, csi=csi)))
    time.sleep(1)
def blend(names):
    sets = [cache[n] for n in names if n in cache]
    n = min(len(x[0]) for x in sets)
    def avg(i, k):
        v = [x[k][i] for x in sets if i < len(x[k]) and x[k][i] is not None]
        return sum(v) / len(v) if len(v) == len(sets) else None
    return [avg(i, 0) for i in range(n)], [avg(i, 1) for i in range(n)]

def score(name, ft, fp):
    pairs = [(a, b) for a, b in zip(ft, T) if a is not None and b is not None]
    mae = sum(abs(a - b) for a, b in pairs) / len(pairs)
    md = [(f, t) for f, t in zip(daily(ft), td) if f and t]
    hit = miss = fa = 0
    for a, b in zip(fp, P):
        if a is None or b is None: continue
        fr, tr = a >= 0.2, b >= 0.2
        hit += fr and tr; miss += (not fr) and tr; fa += fr and (not tr)
    rows.append((name, dict(n=len(pairs), temp=mae, tmax=sum(abs(f[0]-t[0]) for f,t in md)/len(md),
        tmin=sum(abs(f[1]-t[1]) for f,t in md)/len(md), pod=hit/max(1,hit+miss), far=fa/max(1,hit+fa), csi=hit/max(1,hit+miss+fa))))

for combo in (["ecmwf_ifs025", "ukmo_seamless", "icon_seamless", "gfs_seamless"],
              ["ecmwf_ifs025", "ukmo_seamless", "icon_seamless"],
              ["ecmwf_ifs025", "ukmo_seamless"],
              ["ecmwf_ifs025", "gfs_seamless", "icon_seamless"]):
    score("MÉDIA " + "+".join(c.split("_")[0] for c in combo), *blend(combo))

print(f"{'modelo':30}{'horas':>6}{'T°':>7}{'Máx':>7}{'Mín':>7}{'POD':>7}{'FAR':>7}{'CSI':>7}")
for m, r in sorted(rows, key=lambda x: (x[1] is None, -(x[1] or {}).get('csi', 0))):
    if r is None: print(f"{m:24} sem dados"); continue
    print(f"{m[:30]:30}{r['n']:>6}{r['temp']:>7.2f}{r['tmax']:>7.2f}{r['tmin']:>7.2f}{r['pod']:>7.2f}{r['far']:>7.2f}{r['csi']:>7.2f}")
