"""
Builds the Studio's font catalogue: the 34 Arabic families the app offers, each pinned to one commit of google/fonts,
with the size and SHA-256 of the file that commit serves, the roles it suits, the scripts it draws measured from its own
character map, and one preview subset per role the family serves. Tajawal and Lalezar are the two the app ships, so they
keep their files in assets/fonts/ and carry `bundled: true`; every other family is downloaded on demand.

A preview is a picker sample, not a font the app letters with: a subset carrying one sample sentence, so a row for a
family that is not on the phone can draw in its own face before the full file arrives. The app's lettering path refuses
anything under assets/fonts/preview/ by name, and nothing here may write a preview path into `files`.

    python tools/fonts/build_catalogue.py            # check what is on disk, fetch what is missing, rewrite the catalogue and the previews
    python tools/fonts/build_catalogue.py --verify   # only check the shipped files and the previews against the catalogue

Needs fontTools (pip install fonttools) and the network, because the pinned files are what the hashes are taken from.
Every family is OFL 1.1; see NOTICE.

The previews the app ships were made with python 3.10, fontTools 4.65.0, uharfbuzz 0.56.4 and lxml 6.2.1, and
`--verify` compares the bytes this machine makes with the bytes in the catalogue, so it wants that toolchain. The same
fontTools on python 3.12 makes the same shapes and different bytes (the sizes are identical; the hashes are not), which
is a difference in the file, not in what the picker draws: check_previews.py is the check that holds across versions,
because it compares the shaping rather than the bytes.
"""
import hashlib
import importlib.metadata
import json
import os
import re
import subprocess
import sys
import tempfile
import urllib.parse
import urllib.request

from fontTools.ttLib import TTFont

ROOT = os.path.abspath(os.path.join(os.path.dirname(__file__), "..", ".."))
ASSETS = os.path.join(ROOT, "core", "render", "src", "main", "assets", "fonts")
CACHE = os.path.join(ROOT, "build", "font-downloads")
PREVIEW_DIR = "preview"

# The commit every download is pinned to. A file that changes upstream does not change under us, and the size and hash
# below are the ones this commit serves; the served Content-Length is asserted against them when the app downloads.
PIN = "214da10a99e5a6d390cb7465c4bd217f4d3f41ce"
GF = "https://raw.githubusercontent.com/google/fonts/" + PIN + "/ofl/"

# One sample line per script: a font "draws" a script when its cmap has every character of the line.
SAMPLES = {
    "latin": "The quick brown fox éàüñçßõ",
    "arabic": "العربية مانغا مرحبا",
}

# One sample line per role, and the sentence each preview subset carries. A preview holds its own role's sentence and
# nothing else, which is why a row must ask for the sample of the role it is showing: drawing another role's sentence in
# it would fall through to the system font glyph by glyph, silently.
ROLE_SAMPLES = {
    "dialogue": "مهلاً! ما هذا؟",
    "sfx": "بام! طاخ!",
    "caption": "بعد ساعات…",
}

# IBM Plex Sans Arabic reserves the font name "Plex", and a subset is a modification of the font, so its previews are
# renamed. The full file the app downloads keeps its own name: it is not modified here.
RESERVED_NAMES = {"ibm_plex_sans_arabic": ("IBM Sans Arabic", "IBMSansArabic")}

# What the previews may cost together, and what one of them may cost: the picker draws a few hundred bytes of sentence
# per family, so a preview that reaches tens of kilobytes is a subset that kept too much.
PREVIEW_BUDGET = 520_000
PREVIEW_MAX = 65_000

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


def download_url(rel):
    """The URL of the pinned file. Brackets are part of a variable font's file name and are already encoded in [rel];
    encoding the percent sign again asks the server for a file whose name starts with "%5B", which does not exist."""
    return GF + urllib.parse.quote(rel, safe="/%")


def downloaded(rel, size):
    """The pinned file, from the cache if it is already there. Its size is what proves it is the right one."""
    os.makedirs(CACHE, exist_ok=True)
    path = os.path.join(CACHE, rel.replace("/", "__"))
    if os.path.isfile(path) and os.path.getsize(path) == size:
        return path
    url = download_url(rel)
    data = fetch(url)
    if len(data) != size:
        raise SystemExit(f"{rel}: the pinned commit serves {len(data)} bytes, the catalogue expects {size}")
    open(path, "wb").write(data)
    return path


def preview_name(fid, role):
    return f"{PREVIEW_DIR}/{fid}.{role}.ttf"


def licence_name(fid):
    return f"{PREVIEW_DIR}/{fid}.OFL.txt"


def rename_reserved(path, fid):
    """Drops the reserved name a family's copyright forbids in a modification. Nothing else in the shortlist reserves one."""
    if fid not in RESERVED_NAMES:
        return
    family, postscript = RESERVED_NAMES[fid]
    font = TTFont(path)
    version = next((str(n) for n in font["name"].names if n.nameID == 5), "")
    for rec in font["name"].names:
        if rec.nameID in (1, 16):
            rec.string = family
        elif rec.nameID == 4:
            rec.string = family + " Regular"
        elif rec.nameID == 6:
            rec.string = postscript + "-Regular"
        elif rec.nameID == 3:
            rec.string = f"{version.strip()};IBM;{postscript}-Regular"
        elif rec.nameID in (2, 17):
            rec.string = "Regular"
    # The save must not stamp the clock into the file: fontTools recalculates head.modified on save, and a preview's
    # hash is part of the catalogue, so the same input has to make the same bytes on every machine and every day. The
    # subset's own timestamp is what ships. (This is what made the fonts job fail on the runner while passing here:
    # the same family, the same size, a different hash on every run.)
    font.recalcTimestamp = False
    font.save(path)
    for rec in TTFont(path)["name"].names:
        if "Plex" in str(rec):
            raise SystemExit(f"{fid}: the preview still names the reserved name: {str(rec)!r}")


def make_preview(src, fid, role, out):
    """One subset: the role's sentence and everything the retained layout features reach from it, which is why a
    fourteen-letter sentence lands at a few kilobytes - four positional forms of every letter, the lam-alef ligature,
    the tanween mark and the contextual alternates all have to be there or the joins do not survive."""
    subprocess.run(
        [sys.executable, "-m", "fontTools.subset", src,
         f"--text={ROLE_SAMPLES[role]}", "--layout-features=*", f"--output-file={out}"],
        check=True,
    )
    rename_reserved(out, fid)
    return out


def licence_for(fid, rel):
    """The licence the pinned commit ships beside this file, so a preview carries the same terms as the font it came from."""
    return fetch(GF + urllib.parse.quote(os.path.dirname(rel) + "/OFL.txt", safe="/%"))


def build_entry(fid, name, roles, tags, rel, size):
    bundled = fid in BUNDLED
    entry = {
        "id": fid,
        "name": name,
        "roles": roles,
        "tags": tags,
        "licence": "OFL-1.1",
        "download": {"url": download_url(rel), "size": size},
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
        source = path
    else:
        path = downloaded(rel, size)
        entry["download"]["sha256"] = sha256_file(path)
        source = path
    entry["scripts"] = scripts_of(source)
    return entry, source


def previews_for(entry, source, out_dir):
    """Writes one preview per role and returns the paths and hashes the catalogue records."""
    preview, hashes = {}, {}
    for role in entry["roles"]:
        out = os.path.join(out_dir, f"{entry['id']}.{role}.ttf")
        make_preview(source, entry["id"], role, out)
        preview[role] = preview_name(entry["id"], role)
        hashes[role] = sha256_file(out)
    return preview, hashes


def check_licence_count(families):
    """The number LICENSES.md states, held to the catalogue. A count written in prose drifts, and this is the page a
    reader opens to check a font, so the two have to agree or the run stops naming both."""
    path = os.path.join(ROOT, "LICENSES.md")
    text = open(path, encoding="utf-8").read()
    m = re.search(r"All (\d+) families are under the SIL Open Font License 1\.1", text)
    if not m:
        raise SystemExit(
            "LICENSES.md no longer says 'All N families are under the SIL Open Font License 1.1', "
            "so the count it gives cannot be checked against the catalogue"
        )
    if int(m.group(1)) != families:
        raise SystemExit(
            f"LICENSES.md says {m.group(1)} families under the SIL Open Font License 1.1, "
            f"the catalogue has {families}"
        )


def check_budget(sizes):
    total = sum(sizes.values())
    if total > PREVIEW_BUDGET:
        raise SystemExit(f"the previews cost {total} bytes together, over the {PREVIEW_BUDGET} the plan allows")
    over = {k: v for k, v in sizes.items() if v > PREVIEW_MAX}
    if over:
        raise SystemExit(f"previews over {PREVIEW_MAX} bytes: {over}")
    return total


def main():
    verify = "--verify" in sys.argv
    out = []
    sizes = {}
    with tempfile.TemporaryDirectory() as tmp:
        for fid, name, roles, tags, rel, size in FAMILIES:
            entry, source = build_entry(fid, name, roles, tags, rel, size)
            if verify:
                preview, hashes = previews_for(entry, source, tmp)
                entry["preview"], entry["previewSha256"] = preview, hashes
                for role in entry["roles"]:
                    sizes[f"{fid}.{role}"] = os.path.getsize(os.path.join(tmp, f"{fid}.{role}.ttf"))
                out.append(entry)
                continue
            preview_dir = os.path.join(ASSETS, PREVIEW_DIR)
            os.makedirs(preview_dir, exist_ok=True)
            preview, hashes = previews_for(entry, source, preview_dir)
            entry["preview"], entry["previewSha256"] = preview, hashes
            for role in entry["roles"]:
                sizes[f"{fid}.{role}"] = os.path.getsize(os.path.join(ASSETS, preview[role]))
            licence = os.path.join(ASSETS, licence_name(fid))
            open(licence, "wb").write(licence_for(fid, rel))
            out.append(entry)
    total = check_budget(sizes)
    if verify:
        shipped_catalogue = json.load(open(os.path.join(ASSETS, "catalogue.json"), encoding="utf-8"))
        # The file in the repository, before the regenerated one: a preview someone edited, truncated or replaced on
        # disk is what the app ships, and comparing only the regenerated bytes against the catalogue would pass it.
        for old in shipped_catalogue["fonts"]:
            for role, path in old.get("preview", {}).items():
                kept = os.path.join(ASSETS, path)
                kept_sha = sha256_file(kept) if os.path.isfile(kept) else None
                if kept_sha != old.get("previewSha256", {}).get(role):
                    raise SystemExit(
                        f"{old['id']}/{role}: the shipped preview is not the file the catalogue records "
                        f"({path}: {kept_sha}, catalogue {old.get('previewSha256', {}).get(role)})"
                    )
        for old, new in zip(shipped_catalogue["fonts"], out):
            if old.get("previewSha256") != new["previewSha256"]:
                # Which role, and both hashes: "not what this generator makes" alone sent a run to look at the fonts
                # when the difference was in this machine's toolchain, and the hash is what says which.
                for role in sorted(set(old.get("previewSha256", {})) | set(new["previewSha256"])):
                    was, made = old.get("previewSha256", {}).get(role), new["previewSha256"].get(role)
                    if was != made:
                        kept = os.path.join(ASSETS, old.get("preview", {}).get(role, ""))
                        kept_size = os.path.getsize(kept) if os.path.isfile(kept) else -1
                        print(f"{old['id']}/{role}: shipped {was} ({kept_size} bytes), "
                              f"made {made} ({sizes.get(old['id'] + '.' + role, -1)} bytes)")
                raise SystemExit(
                    f"{old['id']}: the shipped previews are not what this generator makes "
                    f"(fontTools {importlib.metadata.version('fontTools')}, python {sys.version.split()[0]})"
                )
        check_licence_count(len(out))
        print(f"verify: {len(out)} families, {len(sizes)} previews reproduced byte for byte, {total} bytes")
        return
    # A preview file the catalogue no longer names is dead weight in the APK.
    keep = {os.path.basename(p) for e in out for p in e["preview"].values()}
    keep |= {os.path.basename(licence_name(e["id"])) for e in out}
    for stale in os.listdir(os.path.join(ASSETS, PREVIEW_DIR)):
        if stale not in keep:
            os.remove(os.path.join(ASSETS, PREVIEW_DIR, stale))
    cat = {"version": 2, "fonts": out}
    with open(os.path.join(ASSETS, "catalogue.json"), "w", encoding="utf-8") as f:
        json.dump(cat, f, indent=1, ensure_ascii=False)
        f.write("\n")
    full = sum(e["download"]["size"] for e in out)
    print(f"{len(out)} families, {len(sizes)} previews {total} bytes, {full} bytes downloaded in full, catalogue written")


if __name__ == "__main__":
    main()
