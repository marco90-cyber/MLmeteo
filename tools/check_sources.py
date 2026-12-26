"""Controlla che le fonti meteo gratuite usate dall'app rispondano (punto di prova: Sicilia)."""
import json, re, urllib.request, datetime as dt

UA = "MLMeteo/1.0 (+https://github.com/marco90-cyber/MLmeteo)"
LAT, LON = 37.8, 14.2
NOW = dt.datetime.now(dt.timezone.utc)
out = []

def get(url, rng=None, data=None):
    h = {"User-Agent": UA}
    if rng: h["Range"] = "bytes=%d-%d" % rng
    if data: h["Content-Type"] = "application/json"
    with urllib.request.urlopen(urllib.request.Request(url, data=data, headers=h), timeout=40) as r:
        return r.read(rng[1] - rng[0] + 1) if rng else r.read()

def check(name, fn):
    try: out.append("OK  %s: %s" % (name, fn()))
    except Exception as e:
        extra = ""
        if hasattr(e, "read"):
            extra = " | %s | %s" % (e.url, e.read()[:150].decode("utf-8", "replace").replace("\n", " "))
        out.append("NO  %s: %s%s" % (name, str(e)[:120], extra))

def openmeteo(model):
    u = ("https://api.open-meteo.com/v1/forecast?latitude=%s&longitude=%s&forecast_days=3&timezone=auto"
         "&hourly=temperature_2m,precipitation,precipitation_probability,weather_code,wind_gusts_10m,visibility,uv_index"
         "&daily=temperature_2m_max&models=%s") % (LAT, LON, model)
    h = json.loads(get(u))["hourly"]
    n = {k: sum(v is not None for v in h[k]) for k in h if k != "time"}
    if not n["temperature_2m"] or not n["precipitation"]: raise Exception("dati vuoti")
    empty = [k for k, v in n.items() if not v]
    return "%d ore" % n["temperature_2m"] + (" (mancano: %s)" % ",".join(empty) if empty else "")

src = open("shared/src/com/marco/mlmeteo/Sources.kt", encoding="utf-8").read()
for m in re.findall(r'SourceKind\.OPEN_METEO, "([^"]+)"', src):
    check(m, lambda: openmeteo(m))

check("YR.no", lambda: "%d passi" % len(json.loads(get("https://api.met.no/weatherapi/locationforecast/2.0/compact?lat=%s&lon=%s" % (LAT, LON)))["properties"]["timeseries"]))

def hub(folder):
    base = "https://meteohub.agenziaitaliameteo.it/nwp/" + folder
    def ls(u, pat): return re.findall(pat, get(u).decode())
    run = sorted(ls(base + "/", r'href="(\d{10})/"'))[-1]
    dirs = ls("%s/%s/" % (base, run), r'href="([^"./?][^"]*)/"')
    bad = []
    for d in dirs:
        try:
            f = ls("%s/%s/%s/" % (base, run, d), r'href="([^"]+\.grib)"')[0]
            if get("%s/%s/%s/%s" % (base, run, d, f), (0, 15))[:4] != b"GRIB": bad.append(d)
        except Exception: bad.append(d)
    if not dirs or bad: raise Exception("corsa %s, non leggibili: %s" % (run, ",".join(bad) or "nessuna cartella"))
    return "corsa %s, %d variabili" % (run, len(dirs))

check("mappa WRF", lambda: hub("WRF"))
check("mappa ICON-2I", lambda: hub("ICON_2I_RUC"))

def run_at(delay, every):
    t = NOW - dt.timedelta(hours=delay)
    return t.replace(hour=t.hour // every * every, minute=0, second=0, microsecond=0)

def dwd(model, area, name):
    r = run_at(6, 3)
    u = ("https://opendata.dwd.de/weather/nwp/%s/grib/%02d/tot_prec/%s_%s_regular-lat-lon_single-level_%s_006_%s.grib2.bz2"
         % (model, r.hour, model, area, r.strftime("%Y%m%d%H"), name))
    if get(u, (0, 2)) != b"BZh": raise Exception("file non valido")
    return "corsa " + r.strftime("%d/%m %H")

check("mappa ICON-EU", lambda: dwd("icon-eu", "europe", "TOT_PREC"))
check("mappa ICON-D2", lambda: dwd("icon-d2", "germany", "2d_tot_prec"))

def ecmwf():
    r = run_at(10, 12)
    miss, sizes = [], []
    for kind, want in (("sfc", "tp sf 2t 10u 10v 10fg tcc lcc mcc hcc msl mucape"), ("pl", "t")):
        base = "https://data.ecmwf.int/forecasts/%s/%02dz/ifs/0p1/oper/%s0000-24h-oper-fc-%s" % (r.strftime("%Y%m%d"), r.hour, r.strftime("%Y%m%d%H"), kind)
        idx = [json.loads(l) for l in get(base + ".index").decode().splitlines() if l.strip()]
        for p in want.split():
            e = next((x for x in idx if x["param"] == p and (x.get("levtype") == "sfc" if kind == "sfc" else x.get("levelist") == "850")), None)
            if not e: miss.append(p); continue
            if p in ("tp", "t"):
                o = int(e["_offset"])
                if get(base + ".grib2", (o, o + 3)) != b"GRIB": miss.append(p + " illeggibile")
                sizes.append("%s %.1f MB" % (p, int(e["_length"]) / 1e6))
    if miss: raise Exception("mancano: " + " ".join(miss))
    return "corsa %s, %s" % (r.strftime("%d/%m %H"), ", ".join(sizes))

check("mappa ECMWF 0,1", ecmwf)

def gfs():
    r = run_at(6, 6)
    u = ("https://nomads.ncep.noaa.gov/cgi-bin/filter_gfs_0p25_1hr.pl?dir=%%2Fgfs.%s%%2F%02d%%2Fatmos&file=gfs.t%02dz.pgrb2.0p25.f006"
         "&var_APCP=on&lev_surface=on&subregion=&toplat=48&leftlon=5&rightlon=20&bottomlat=35") % (r.strftime("%Y%m%d"), r.hour, r.hour)
    if get(u)[:4] != b"GRIB": raise Exception("file non valido")
    return "corsa " + r.strftime("%d/%m %H")

check("mappa GFS", gfs)

def dpc():
    o = json.loads(get("https://radar-api.protezionecivile.it/findLastProductByType?type=SRI"))
    t = o["lastProducts"][0]["time"]
    get("https://radar-api.protezionecivile.it/downloadProduct", data=json.dumps({"productType": "SRI", "productDate": t}).encode())
    age = (NOW.timestamp() - t / 1000) / 60
    return "ultimo dato %d min fa" % age

check("radar Protezione Civile", dpc)
check("RainViewer", lambda: "%d immagini" % len(json.loads(get("https://api.rainviewer.com/public/weather-maps.json"))["radar"]["past"]))

def ls_dwd(model):
    r = run_at(6, 3)
    html = get("https://opendata.dwd.de/weather/nwp/%s/grib/%02d/tot_prec/" % (model, r.hour)).decode()
    f = re.findall(r'href="([^"]+bz2)"', html)
    return "%d file, es. %s" % (len(f), " ".join([x for x in f if "_006_" in x][:3] or f[-2:]))

check("elenco ICON-EU", lambda: ls_dwd("icon-eu"))
check("elenco ICON-D2", lambda: ls_dwd("icon-d2"))
check("meteoswiss ch2", lambda: openmeteo("meteoswiss_icon_ch2"))
check("kma gdps", lambda: openmeteo("kma_gdps"))

def walk():
    base = "https://opendata.dwd.de/weather/nwp/v1/m/"
    ls = lambda u: [x for x in re.findall(r'href="([^"?]+)"', get(u).decode()) if x != "../"]
    for m in ("icon-eu", "icon-d2"):
        for v in ("CLAT", "CLON"):
            path = m + "/p/%s/" % v
            for _ in range(3):
                items = ls(base + path)
                print("LS %s -> %s (%d)" % (path, " ".join(items[-4:]), len(items)))
                if not items[-1].endswith("/"): break
                path += items[-1]
            b = get(base + path + ls(base + path)[0])
            pos, info = 16, []
            while b[pos:pos+4] != b"7777":
                n, k = int.from_bytes(b[pos:pos+4], "big"), b[pos+4]
                q = lambda a, l: int.from_bytes(b[pos+a-1:pos+a-1+l], "big")
                if k == 5:
                    import struct
                    info.append("n %d tmpl %d R %f E %d D %d bit %d" % (q(6,4), q(10,2), struct.unpack(">f", b[pos+11:pos+15])[0], q(16,2), q(18,2), b[pos+19]))
                if k == 6: info.append("bitmap %d" % b[pos+5])
                pos += n
            print("LS %s %s %d byte %s" % (m, v, len(b), "; ".join(info)))

check("esplora DWD", walk)

text = "\n".join(out)
print(text)
print("::notice title=fonti::" + text.replace("%", "%25").replace("\n", "%0A"))
