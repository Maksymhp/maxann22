# -*- coding: utf-8 -*-
"""
Рушій завантаження: той самий yt-dlp, що й у боті, але прямо в застосунку (Python 3.12 через Chaquopy).
Усе, що пов'язане з закачуванням, повторює логіку bot.py:
  * пошук ytsearch (YouTube) і scsearch (SoundCloud — запасний);
  * завантаження найкращого аудіо-потоку й перетворення в mp3 (музика 256 кбіт/с, мова 64 кбіт/с моно);
  * якщо YouTube віддав відео-формат замість аудіо — повторна спроба іншими клієнтами.
Kotlin викликає лише функції цього файлу; усі відповіді — рядки (JSON) або шлях до файлу.
"""
import importlib
import json
import os
import random
import re
import sys
import threading
import time
import urllib.request
import zipfile

_cfg = {"ffmpeg": "", "ld": "", "dir": ""}
_lock = threading.RLock()
_yt = None

# None = стандартний вибір клієнта самим yt-dlp (так працює бот); решта — запасні, як у боті («tv», «web_safari», «mweb»)
_CLIENTS = [None, "tv", "web_safari", "mweb", "android_vr", "ios"]

_ANSI = re.compile(r"\x1b\[[0-9;]*[A-Za-z]")


def _clean(e):
    return _ANSI.sub("", str(e)).strip()


def _hard(msg):
    """Відео справді недоступне — інші клієнти YouTube не допоможуть."""
    m = (msg or "").lower()
    if "sign in" in m or "not a bot" in m or "confirm you" in m:
        return False
    return any(x in m for x in (
        # «video unavailable» сюди не входить: один клієнт може так відповісти, а інший — скачати
        "private video", "has been removed", "account associated", "live event", "members-only", "premieres in",
    ))


# ---------------------------------------------------------------------------------------------
# yt-dlp: вшита версія + оновлення з GitHub (zip-файл, який підключається до sys.path)
# ---------------------------------------------------------------------------------------------

def _marker():
    return os.path.join(_cfg["dir"], "current.txt")


def _current_zip():
    try:
        with open(_marker(), "r", encoding="utf-8") as f:
            name = f.read().strip()
        path = os.path.join(_cfg["dir"], name)
        if name and os.path.isfile(path) and zipfile.is_zipfile(path):
            return path
    except Exception:
        pass
    return None


def _purge():
    for m in [m for m in sys.modules if m == "yt_dlp" or m.startswith("yt_dlp.") or m.startswith("yt_dlp_plugins")]:
        del sys.modules[m]
    importlib.invalidate_caches()


def _drop_update_paths():
    d = _cfg["dir"]
    for p in list(sys.path):
        if d and p.startswith(d):
            try:
                sys.path.remove(p)
            except ValueError:
                pass


def _import(use_update=True):
    """Підключає yt-dlp: спершу оновлену копію (якщо вона є й працює), інакше вшиту."""
    global _yt
    with _lock:
        _purge()
        _drop_update_paths()
        z = _current_zip() if use_update else None
        if z:
            sys.path.insert(0, z)
        try:
            import yt_dlp  # noqa
            from yt_dlp.version import __version__  # noqa
            _yt = yt_dlp
            return __version__
        except Exception:
            _purge()
            _drop_update_paths()
            if z:
                try:
                    os.remove(_marker())   # оновлена копія зіпсована — повертаємось до вшитої
                except OSError:
                    pass
                import yt_dlp  # noqa
                from yt_dlp.version import __version__  # noqa
                _yt = yt_dlp
                return __version__
            raise


def init(ffmpeg_path, ld_path, work_dir):
    _cfg["ffmpeg"] = ffmpeg_path or ""
    _cfg["ld"] = ld_path or ""
    _cfg["dir"] = work_dir or ""
    if work_dir:
        os.makedirs(work_dir, exist_ok=True)
    if ld_path:
        old = os.environ.get("LD_LIBRARY_PATH", "")
        os.environ["LD_LIBRARY_PATH"] = ld_path + (":" + old if old else "")
    return _import(True)


def version():
    try:
        return _yt.version.__version__
    except Exception:
        try:
            from yt_dlp.version import __version__
            return __version__
        except Exception:
            return ""


def _vkey(v):
    out = []
    for p in re.findall(r"\d+", v or ""):
        out.append(int(p))
    return tuple(out)


def _http_json(url):
    req = urllib.request.Request(url, headers={"User-Agent": "Maxann", "Accept": "application/vnd.github+json"})
    with urllib.request.urlopen(req, timeout=30) as r:
        return json.loads(r.read().decode("utf-8"))


def update(work_dir=None):
    """Тягне найсвіжіший yt-dlp (спершу nightly, потім stable) і підключає його без перезапуску застосунку."""
    d = work_dir or _cfg["dir"]
    if not d:
        raise RuntimeError("update dir is not set")
    os.makedirs(d, exist_ok=True)
    tag, url, last = None, None, None
    for repo in ("yt-dlp/yt-dlp-nightly-builds", "yt-dlp/yt-dlp"):
        try:
            info = _http_json("https://api.github.com/repos/%s/releases/latest" % repo)
            for a in info.get("assets", []):
                if a.get("name") == "yt-dlp":
                    tag, url = info["tag_name"], a["browser_download_url"]
                    break
            if tag:
                break
        except Exception as e:
            last = e
    if not tag:
        raise RuntimeError("update: " + _clean(last or "no release found"))

    cur = version()
    if cur and _vkey(tag) <= _vkey(cur):
        return "ALREADY_UP_TO_DATE"

    tmp = os.path.join(d, "yt-dlp-%s.zip.tmp" % tag)
    final = os.path.join(d, "yt-dlp-%s.zip" % tag)
    req = urllib.request.Request(url, headers={"User-Agent": "Maxann"})
    with urllib.request.urlopen(req, timeout=60) as r, open(tmp, "wb") as f:
        while True:
            chunk = r.read(65536)
            if not chunk:
                break
            f.write(chunk)
    ok = False
    try:
        with zipfile.ZipFile(tmp) as z:
            ok = "yt_dlp/__init__.py" in z.namelist() and z.testzip() is None
    except Exception:
        ok = False
    if not ok:
        try:
            os.remove(tmp)
        except OSError:
            pass
        raise RuntimeError("update: bad archive")
    os.replace(tmp, final)

    prev_marker = None
    try:
        with open(_marker(), "r", encoding="utf-8") as f:
            prev_marker = f.read()
    except Exception:
        pass
    with open(_marker(), "w", encoding="utf-8") as f:
        f.write(os.path.basename(final))
    try:
        new_version = _import(True)
    except Exception as e:
        # нова версія не запустилась — повертаємо те, що працювало
        try:
            if prev_marker:
                with open(_marker(), "w", encoding="utf-8") as f:
                    f.write(prev_marker)
            else:
                os.remove(_marker())
        except OSError:
            pass
        try:
            os.remove(final)
        except OSError:
            pass
        _import(True)
        raise RuntimeError("update: " + _clean(e))
    # лишаємо поточну й одну попередню копію
    zips = sorted(
        (os.path.join(d, n) for n in os.listdir(d) if n.startswith("yt-dlp-") and n.endswith(".zip")),
        key=os.path.getmtime, reverse=True,
    )
    for old in zips[2:]:
        try:
            os.remove(old)
        except OSError:
            pass
    return "DONE " + new_version


# ---------------------------------------------------------------------------------------------
# Параметри yt-dlp
# ---------------------------------------------------------------------------------------------

def _base(client=None):
    o = {
        "quiet": True,
        "no_warnings": True,
        "noplaylist": True,
        "noprogress": True,
        "color": "never",
        "retries": 3,
        "fragment_retries": 3,
        "socket_timeout": 30,
    }
    if _cfg["dir"]:
        o["cachedir"] = os.path.join(_cfg["dir"], "cache")
    if _cfg["ffmpeg"] and os.path.exists(_cfg["ffmpeg"]):
        o["ffmpeg_location"] = _cfg["ffmpeg"]
    if client:
        o["extractor_args"] = {"youtube": {"player_client": [client]}}
    return o


def _entry(e):
    if not isinstance(e, dict):
        return None
    out = {
        "id": e.get("id"),
        "title": e.get("title"),
        "channel": e.get("channel"),
        "uploader": e.get("uploader"),
        "duration": e.get("duration"),
        "url": e.get("url") or e.get("webpage_url"),
    }
    return {k: v for k, v in out.items() if v is not None}   # без null: для org.json порожнє поле — це «відсутнє», а не рядок "null"


_good = {}   # клієнт, що спрацював: за відео й загалом ("*")


def _order(url):
    for key in (url.split("v=")[-1], "*"):
        if key in _good:
            return [_good[key]] + [c for c in _CLIENTS if c != _good[key]]
    return list(_CLIENTS)


def _remember(url, client):
    _good[url.split("v=")[-1]] = _good["*"] = client


def _codes(errors):
    known = (("403", "HTTP 403"), ("429", "429"), ("format is not available", "format not available"), ("timed out", "timed out"))
    return ", ".join(sorted({name for e in errors for key, name in known if key in e.lower()}))


def _with_clients(fn, url=""):
    """Виконує fn(client) з різними клієнтами YouTube, доки не вдасться (як у боті)."""
    last = None
    for c in _order(url):
        try:
            result = fn(c)
            _remember(url, c)
            return result
        except Exception as e:  # noqa
            last = e
            if _hard(_clean(e)):
                raise RuntimeError(_clean(e))
    raise RuntimeError(_clean(last) if last else "Error")


def _flat(spec, playlist=False, end=None, start=None):
    opts = _base()
    opts.update({"extract_flat": True, "skip_download": True})
    if playlist:
        opts["noplaylist"] = False
    if start:
        opts["playliststart"] = int(start)
    if end:
        opts["playlistend"] = int(end)
    last = None
    for _ in range(2):
        try:
            with _yt.YoutubeDL(opts) as ydl:
                info = ydl.extract_info(spec, download=False)
            if info is None:
                raise RuntimeError("empty result")
            entries = []
            for e in (info.get("entries") or []):
                x = _entry(e)
                if x:
                    entries.append(x)
            head = {
                "title": info.get("title"),
                "uploader": info.get("uploader"),
                "channel": info.get("channel"),
            }
            head = {k: v for k, v in head.items() if v is not None}
            head["entries"] = entries
            return json.dumps(head, default=str)
        except Exception as e:  # noqa
            last = e
            time.sleep(0.7)
    raise RuntimeError(_clean(last))


def search(spec):
    """spec — «ytsearch8:назва», «ytsearch10:…» чи «scsearch5:…»; повертає JSON зі списком entries."""
    return _flat(spec)


def playlist(list_id, end):
    return _flat("https://www.youtube.com/playlist?list=" + list_id, playlist=True, end=end)


# ---------------------------------------------------------------------------------------------
# «Чарти»: усе джерело — тут. Щоб змінити, що показується, редагуйте лише ці константи.
# ---------------------------------------------------------------------------------------------

# Основне джерело стрічки: офіційні тижневі чарти YouTube («Top 100 Songs …»), лише ID плейлиста
CHART_PLAYLISTS = [
    "PL4fGSI1pDJn4E_HoW5HB-w5vFPkYfo3dB",   # Top 100 Songs Ukraine
    "PL4fGSI1pDJn6puJdseH2Rt9sMvt9E2M4i",   # Top 100 Songs Global
]
# Далі при прокрутці (і запасний варіант, якщо плейлисти нічого не дали). {year} — поточний рік.
CHART_QUERIES = [
    "хіти України {year}", "top songs {year}", "популярна музика {year}",
    "українські пісні новинки {year}", "new pop hits {year}", "українські хіти",
    "viral songs {year}", "популярні пісні {year}", "best music {year}",
]
CHART_MIN_SEC = 90            # коротше — це Shorts, тизери
CHART_MAX_SEC = 10 * 60       # довше — мікси та збірки
CHART_STEP = 30               # скільки результатів брати з одного запиту за раз
CHART_QUERIES_PER_PAGE = 3    # скільки запитів зі списку на одну порцію стрічки
CHART_ROUNDS = 4              # скільки разів можна пройти весь список запитів
CHART_SEARCH_PAGES = 10       # межа пошуку користувача: CHART_SEARCH_PAGES * CHART_STEP відео


def _chart_entries(spec, playlist=False, start=None, end=None):
    return json.loads(_flat(spec, playlist=playlist, start=start, end=end)).get("entries") or []


def _chart_ok(e):
    dur = e.get("duration")
    title = (e.get("title") or "").strip()
    if not e.get("id") or len(e["id"]) != 11 or not title or not dur:
        return False
    if title.lower() in ("[private video]", "[deleted video]"):
        return False
    if "/shorts/" in (e.get("url") or "") or "#shorts" in title.lower():
        return False
    return CHART_MIN_SEC <= dur <= CHART_MAX_SEC


def _chart_mix(groups):
    """Чергує списки між собою й трохи перемішує: верх чарту лишається вгорі."""
    out = []
    for i in range(max([len(g) for g in groups] or [0])):
        for g in groups:
            if i < len(g):
                out.append(g[i])
    order = sorted(range(len(out)), key=lambda i: i + random.random() * 8)
    return [out[i] for i in order]


def charts(query, page):
    """
    Одна порція для екрана «Чарти»: JSON {"entries": [...], "more": чи є ще}.
    Порожній query — стрічка популярного, інакше звичайний пошук YouTube. Повтори прибирає Kotlin.
    """
    query = (query or "").strip()
    page = int(page)
    groups = []
    errors = []

    def take(spec, **kw):
        try:
            got = _chart_entries(spec, **kw)
        except Exception as e:  # noqa — одне джерело не вдалося: пробуємо решту
            errors.append(_clean(e))
            return 0
        groups.append([x for x in got if _chart_ok(x)])
        return len(got)

    def from_queries(first):
        total = len(CHART_QUERIES)
        year = str(time.localtime().tm_year)
        for i in range(first, min(first + CHART_QUERIES_PER_PAGE, total * CHART_ROUNDS)):
            rnd = i // total
            end = (rnd + 1) * CHART_STEP
            q = CHART_QUERIES[i % total].replace("{year}", year)
            take("ytsearch%d:%s" % (end, q), start=rnd * CHART_STEP + 1, end=end)

    if query:
        end = (page + 1) * CHART_STEP
        raw = take("ytsearch%d:%s" % (end, query), start=page * CHART_STEP + 1, end=end)
        more = raw > 0 and page + 1 < CHART_SEARCH_PAGES
        entries = [x for g in groups for x in g]   # порядок YouTube, без перемішування
    else:
        if page == 0:
            for list_id in CHART_PLAYLISTS:
                take("https://www.youtube.com/playlist?list=" + list_id, playlist=True)
            if not any(groups):
                from_queries(0)   # запасний варіант
        else:
            from_queries((page - 1) * CHART_QUERIES_PER_PAGE)
        more = page * CHART_QUERIES_PER_PAGE < len(CHART_QUERIES) * CHART_ROUNDS
        entries = _chart_mix(groups)

    if errors and not any(groups):
        raise RuntimeError(errors[-1])
    return json.dumps({"entries": entries, "more": more}, default=str)


def stream(url):
    """Пряме посилання на аудіопотік (без завантаження) та HTTP-заголовки для нього."""
    def run(client):
        opts = _base(client)
        opts.update({"format": "bestaudio[ext=m4a]/bestaudio/best", "skip_download": True, "socket_timeout": 15, "retries": 1})
        with _yt.YoutubeDL(opts) as ydl:
            info = ydl.extract_info(url, download=False)
        if not info or not info.get("url"):
            raise RuntimeError("no stream")
        headers = info.get("http_headers") or {}
        # перевіряємо, що посилання справді відкривається; якщо ні — пробуємо наступного клієнта
        probe = urllib.request.Request(info["url"], headers=dict(headers, Range="bytes=0-1"))
        with urllib.request.urlopen(probe, timeout=8) as r:
            r.read(2)
        return json.dumps({"url": info["url"], "headers": headers})
    return _with_clients(run, url)


def meta(url):
    """Дані про відео без завантаження: назва, виконавець, категорія, тривалість."""
    def run(client):
        opts = _base(client)
        opts.update({"skip_download": True, "ignore_no_formats_error": True})
        with _yt.YoutubeDL(opts) as ydl:
            info = ydl.extract_info(url, download=False)
        if not info:
            raise RuntimeError("empty result")
        keys = ("id", "title", "track", "artist", "artists", "channel", "uploader", "categories",
                "duration", "is_live", "live_status")
        return json.dumps({k: info.get(k) for k in keys if info.get(k) is not None}, default=str)
    return _with_clients(run)


def _clean_track(out_dir, vid):
    try:
        for n in os.listdir(out_dir):
            if n.startswith(vid + "."):
                try:
                    os.remove(os.path.join(out_dir, n))
                except OSError:
                    pass
    except OSError:
        pass


def _find_track(out_dir, vid):
    exp = os.path.join(out_dir, vid + ".mp3")
    if os.path.isfile(exp) and os.path.getsize(exp) > 0:
        return exp
    try:
        for n in sorted(os.listdir(out_dir)):
            if n.startswith(vid + ".") and n.endswith(".mp3") and os.path.getsize(os.path.join(out_dir, n)) > 0:
                return os.path.join(out_dir, n)
    except OSError:
        pass
    return None


def _is_muxed(info):
    return ((info or {}).get("vcodec") or "none") != "none"


class _Cancelled(Exception):
    pass


def _cancel_types():
    """Виняток, яким переривається завантаження після «Скасувати» (власний + стандартний yt-dlp, якщо він є)."""
    dc = getattr(getattr(_yt, "utils", None), "DownloadCancelled", None)
    return (_Cancelled, dc) if dc is not None else (_Cancelled,)


def download(url, vid, music, out_dir, cb):
    """Качає звук і конвертує в mp3; повертає шлях до <vid>.mp3 (як у боті)."""
    os.makedirs(out_dir, exist_ok=True)
    try:
        os.remove(os.path.join(out_dir, vid + "_lowq.mp3"))
    except OSError:
        pass

    def hook(d):
        if cb is not None:
            try:
                stop = bool(cb.cancelled())
            except Exception:
                stop = False
            if stop:
                raise _cancel_types()[-1]("cancelled")
        try:
            if cb is not None and d.get("status") == "downloading":
                tot = d.get("total_bytes") or d.get("total_bytes_estimate")
                done = d.get("downloaded_bytes") or 0
                if tot:
                    pct = int(done * 100 / tot)
                elif d.get("fragment_count"):
                    pct = int((d.get("fragment_index") or 0) * 100 / d["fragment_count"])
                else:
                    return
                cb.onProgress(max(0, min(99, pct)))
        except Exception:
            pass

    def opts_for(client):
        o = _base(client)
        o.update({
            "outtmpl": os.path.join(out_dir, vid + ".%(ext)s"),
            "concurrent_fragment_downloads": 4,
            "progress_hooks": [hook],
            "format": "bestaudio/best",
        })
        pps = [{
            "key": "FFmpegExtractAudio",
            "preferredcodec": "mp3",
            "preferredquality": "256" if music else "64",
        }]
        if music:
            o["format_sort"] = ["abr", "asr"]   # музика: аудіо-потік з найвищим бітрейтом, як у боті
            pps.append({"key": "FFmpegMetadata", "add_metadata": True})
        else:
            o["postprocessor_args"] = {"ffmpeg": ["-ac", "1"]}
        o["postprocessors"] = pps
        return o

    last = None
    fallback = None
    extra_tries = 2   # скільки разів ще пробувати, якщо YouTube віддав відео замість аудіо
    errors = []
    for client in _order(url):
        _clean_track(out_dir, vid)
        try:
            with _yt.YoutubeDL(opts_for(client)) as ydl:
                info = ydl.extract_info(url, download=True)
        except Exception as e:  # noqa
            if isinstance(e, _cancel_types()):
                raise RuntimeError("cancelled")
            last = e
            errors.append(_clean(e))
            if _hard(_clean(e)):
                raise RuntimeError(_clean(e))
            continue
        path = _find_track(out_dir, vid)
        if not path:
            last = RuntimeError("mp3 not created")
            continue
        if music and _is_muxed(info) and extra_tries > 0:
            extra_tries -= 1
            keep = os.path.join(out_dir, vid + "_lowq.mp3")
            try:
                os.replace(path, keep)
                fallback = keep
            except OSError:
                return path
            continue
        _remember(url, client)
        if fallback and os.path.exists(fallback):
            try:
                os.remove(fallback)
            except OSError:
                pass
        return path
    if fallback and os.path.exists(fallback):
        final = os.path.join(out_dir, vid + ".mp3")
        os.replace(fallback, final)
        return final
    _good.clear()   # наступна спроба почне з чистого вибору клієнта
    raise RuntimeError((_codes(errors) + ": " if _codes(errors) else "") + (_clean(last) if last else "Error"))
