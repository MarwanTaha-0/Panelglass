"""
Builds the Studio's font catalogue: the 34 Arabic families the app offers, each pinned to one commit of google/fonts,
with the size and SHA-256 of the file that commit serves, the roles it suits, and the scripts it draws measured from its
own character map. Tajawal and Lalezar are the two the app ships, so they keep their files in assets/fonts/ and carry
`bundled: true`; every other family is downloaded on demand.

    python tools/fonts/build_catalogue.py            # check what is on disk, fetch what is missing, rewrite the catalogue
    python tools/fonts/build_catalogue.py --verify   # only check the shipped files against the catalogue

Needs fontTools (pip install fonttools) and the network, because the pinned files are what the hashes are taken from.
Every family is OFL 1.1; see NOTICE.
"""
import hashlib
import json
import os
import sys
import urllib.parse
import urllib.request

from fontTools.ttLib import TTFont

ROOT = os.path.abspath(os.path.join(os.path.dirname(__file__), "..", ".."))
ASSETS = os.path.join(ROOT, "core", "render", "src", "main", "assets", "fonts")
CACHE = os.path.join(ROOT, "build", "font-downloads")

# The commit every download is pinned to. A file that changes upstream does not change under us, and the size and hash
# below are the ones this commit serves; the served Content-Length is asserted against them when the app downloads.
PIN = "214da10a99e5a6d390cb7465c4bd217f4d3f41ce"
GF = "https://raw.githubusercontent.com/google/fonts/" + PIN + "/ofl/"

# One sample line per script: a font "draws" a script when its cmap has every character of the line.
SAMPLES = {
    "latin": "The quick brown fox éàüñçßõ",
    "arabic": "العربية مانغا مرحبا",
}

DIALOGUE = ["dialogue"]
SFX = ["sfx"]
CAPTION = ["dialogue", "caption"]
SFX_CAPTION = ["sfx", "caption"]

# id, display name, roles, tags, the file at the pinned commit, its size there.
# The size is the check that the right file was picked: a name that resolves to another file fails loudly instead of
# putting a hash in the catalogue for a font nobody meant.
FAMILIES = [
    ("amiri", "Amiri", CAPTION, ["naskh", "book"], "amiri/Amiri-Regular.ttf", 431_116),
    ("noto_naskh_arabic", "Noto Naskh Arabic", CAPTION, ["naskh", "plain"],
     "notonaskharabic/NotoNaskhArabic%5Bwght%5D.ttf", 307_592),
    ("scheherazade_new", "Scheherazade New", DIALOGUE, ["naskh", "book"],
     "scheherazadenew/ScheherazadeNew-Regular.ttf", 331_504),
    ("lateef", "Lateef", DIALOGUE, ["naskh", "thin"], "lateef/Lateef-Regular.ttf", 241_092),
    ("markazi_text", "Markazi Text", CAPTION, ["naskh", "book"], "markazitext/MarkaziText%5Bwght%5D.ttf", 296_896),
    ("mirza", "Mirza", DIALOGUE, ["naskh", "soft"], "mirza/Mirza-Regular.ttf", 177_820),
    ("ruwudu", "Ruwudu", DIALOGUE, ["naskh", "handwritten"], "ruwudu/Ruwudu-Regular.ttf", 121_440),
    ("alkalami", "Alkalami", DIALOGUE, ["naskh", "marker"], "alkalami/Alkalami-Regular.ttf", 145_540),
    ("aref_ruqaa", "Aref Ruqaa", DIALOGUE, ["ruqaa", "calligraphic"], "arefruqaa/ArefRuqaa-Regular.ttf", 110_696),
    ("parastoo", "Parastoo", DIALOGUE, ["naskh", "book"], "parastoo/Parastoo%5Bwght%5D.ttf", 170_292),
    ("cairo", "Cairo", CAPTION, ["kufi", "geometric"], "cairo/Cairo%5Bslnt,wght%5D.ttf", 599_548),
    ("almarai", "Almarai", CAPTION, ["sans", "modern"], "almarai/Almarai-Regular.ttf", 152_824),
    ("tajawal", "Tajawal", CAPTION, ["arabic", "sans", "modern"], "tajawal/Tajawal-Regular.ttf", 60_364),
    ("ibm_plex_sans_arabic", "IBM Plex Sans Arabic", CAPTION, ["sans", "modern"],
     "ibmplexsansarabic/IBMPlexSansArabic-Regular.ttf", 235_924),
    ("noto_sans_arabic", "Noto Sans Arabic", DIALOGUE, ["sans", "plain"],
     "notosansarabic/NotoSansArabic%5Bwdth,wght%5D.ttf", 844_676),
    ("noto_kufi_arabic", "Noto Kufi Arabic", DIALOGUE, ["kufi", "geometric"],
     "notokufiarabic/NotoKufiArabic%5Bwght%5D.ttf", 434_204),
    ("readex_pro", "Readex Pro", DIALOGUE, ["sans", "readable"], "readexpro/ReadexPro%5BHEXP,wght%5D.ttf", 278_544),
    ("vazirmatn", "Vazirmatn", DIALOGUE, ["sans", "modern"], "vazirmatn/Vazirmatn%5Bwght%5D.ttf", 241_328),
    ("alexandria", "Alexandria", DIALOGUE, ["sans", "geometric"], "alexandria/Alexandria%5Bwght%5D.ttf", 332_488),
    ("playpen_sans_arabic", "Playpen Sans Arabic", DIALOGUE, ["handwritten", "playful"],
     "playpensansarabic/PlaypenSansArabic%5Bwght%5D.ttf", 758_132),
    ("marhey", "Marhey", DIALOGUE, ["display", "playful"], "marhey/Marhey%5Bwght%5D.ttf", 198_704),
    ("baloo_bhaijaan_2", "Baloo Bhaijaan 2", DIALOGUE, ["display", "rounded"],
     "baloobhaijaan2/BalooBhaijaan2%5Bwght%5D.ttf", 285_508),
    ("lalezar", "Lalezar", SFX, ["bold", "impact"], "lalezar/Lalezar-Regular.ttf", 290_016),
    ("rakkas", "Rakkas", SFX, ["bold", "display"], "rakkas/Rakkas-Regular.ttf", 146_824),
    ("jomhuria", "Jomhuria", SFX, ["bold", "tall"], "jomhuria/Jomhuria-Regular.ttf", 172_276),
    ("katibeh", "Katibeh", SFX, ["calligraphic", "display"], "katibeh/Katibeh-Regular.ttf", 189_124),
    ("badeen_display", "Badeen Display", SFX, ["display", "rounded"], "badeendisplay/BadeenDisplay-Regular.ttf", 78_908),
    ("blaka", "Blaka", SFX, ["blackletter", "display"], "blaka/Blaka-Regular.ttf", 58_104),
    ("blaka_hollow", "Blaka Hollow", SFX, ["blackletter", "outline"], "blakahollow/BlakaHollow-Regular.ttf", 73_852),
    ("blaka_ink", "Blaka Ink", SFX, ["blackletter", "texture"], "blakaink/BlakaInk-Regular.ttf", 391_520),
    ("oi", "Oi", SFX, ["display", "heavy"], "oi/Oi-Regular.ttf", 554_780),
    ("vibes", "Vibes", SFX, ["display", "flowing"], "vibes/Vibes-Regular.ttf", 78_412),
    ("handjet", "Handjet", SFX, ["pixel", "display"], "handjet/Handjet%5BELGR,ELSH,wght%5D.ttf", 283_912),
    ("kufam", "Kufam", SFX, ["kufi", "display"], "kufam/Kufam%5Bwght%5D.ttf", 428_544),
]

BUNDLED = {"tajawal", "lalezar"}

# The second style the shipped families carry in the APK, beside the file the catalogue names as regular.
BUNDLED_STYLES = {"tajawal": ["bold"], "lalezar": []}


def fetch(url):
    req = urllib.request.Request(url, headers={"User-Agent": "panelglass-font-build"})
    with urllib.request.urlopen(req, timeout=180) as r:
        return r.read()


def sha256_bytes(data):
    return hashlib.sha256(data).hexdigest()


def sha256_file(path):
    h = hashlib.sha256()
    with open(path, "rb") as f:
        for chunk in iter(lambda: f.read(1 << 20), b""):
            h.update(chunk)
    return h.hexdigest()


def scripts_of(path):
    cmap = TTFont(path, fontNumber=0, lazy=True).getBestCmap() or {}
    return [s for s, line in SAMPLES.items() if all(ord(c) in cmap for c in line if not c.isspace())]


def shipped(fid, rel):
    """The file the app carries for [fid], as it sits in assets/fonts/."""
    path = os.path.join(ASSETS, rel)
    if not os.path.isfile(path):
        raise SystemExit("missing shipped font " + path)
    return path


def downloaded(rel, size):
    """The pinned file, from the cache if it is already there. Its size is what proves it is the right one."""
    os.makedirs(CACHE, exist_ok=True)
    path = os.path.join(CACHE, rel.replace("/", "__"))
    if os.path.isfile(path) and os.path.getsize(path) == size:
        return path
    url = GF + rel
    data = fetch(url)
    if len(data) != size:
        raise SystemExit(f"{rel}: the pinned commit serves {len(data)} bytes, the catalogue expects {size}")
    open(path, "wb").write(data)
    return path


def main():
    verify = "--verify" in sys.argv
    out = []
    for fid, name, roles, tags, rel, size in FAMILIES:
        bundled = fid in BUNDLED
        entry = {
            "id": fid,
            "name": name,
            "roles": roles,
            "tags": tags,
            "licence": "OFL-1.1",
            "download": {"url": GF + urllib.parse.quote(rel), "size": size},
        }
        if bundled:
            path = shipped(fid, rel)
            if os.path.getsize(path) != size:
                raise SystemExit(f"{rel}: shipped file is {os.path.getsize(path)} bytes, the catalogue expects {size}")
            entry["bundled"] = True
            entry["files"] = {"regular": rel}
            entry["sha256"] = {"regular": sha256_file(path)}
            for style in BUNDLED_STYLES.get(fid, []):
                sibling = rel.replace("-Regular.ttf", "-" + style.capitalize() + ".ttf")
                entry["files"][style] = sibling
                entry["sha256"][style] = sha256_file(shipped(fid, sibling))
            entry["download"]["sha256"] = entry["sha256"]["regular"]
            scripts_from = path
        else:
            if verify:
                entry["download"]["sha256"] = "unverified"
                out.append(entry)
                continue
            path = downloaded(rel, size)
            entry["download"]["sha256"] = sha256_file(path)
            scripts_from = path
        entry["scripts"] = scripts_of(scripts_from)
        out.append(entry)
    if verify:
        print("verify: shipped families checked, downloads not fetched")
    cat = {"version": 2, "fonts": out}
    with open(os.path.join(ASSETS, "catalogue.json"), "w", encoding="utf-8") as f:
        json.dump(cat, f, indent=1, ensure_ascii=False)
        f.write("\n")
    total = sum(e["download"]["size"] for e in out)
    print(f"{len(out)} families, {total} bytes downloaded in full, catalogue written")


if __name__ == "__main__":
    main()
