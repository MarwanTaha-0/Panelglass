"""
Checks the shipped previews against the fonts they were cut from, with HarfBuzz.

A preview is only useful if it draws exactly what the full font would draw for its own sentence: the same glyph sequence
in the same order, at the same advances and the same offsets. Anything less and the picker row would be showing a
different sentence from the one the family letters with - and a preview that lost a glyph falls back to the system font
silently, which is the failure the lettering guard exists to prevent.

For every family and every role it serves, the role's sentence is shaped twice - with the full pinned file and with the
preview the app ships - and the two results are compared. Glyph ids are renumbered by subsetting, so the comparison is on
clusters, advances and offsets; glyph names are compared too when the subset keeps them.

    python tools/fonts/check_previews.py     # every preview the catalogue names
    python tools/fonts/check_previews.py -q  # only the verdict

Needs uharfbuzz (pip install uharfbuzz), fontTools, and the network for a family the app does not ship.
"""
import json
import os
import sys

import uharfbuzz as hb

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import build_catalogue as bc  # noqa: E402  (the family table and the pinned download, so the two never drift)
from fontTools.ttLib import TTFont  # noqa: E402

ASSETS = bc.ASSETS
FEATURES = {"kern": True, "liga": True, "calt": True, "rlig": True, "mark": True, "mkmk": True, "ccmp": True}


def shape(path, text):
    face = hb.Face(hb.Blob.from_file_path(path))
    font = hb.Font(face)
    buf = hb.Buffer()
    buf.add_str(text)
    buf.guess_segment_properties()
    hb.shape(font, buf, FEATURES)
    return [(i.cluster, font.glyph_to_string(i.codepoint), p.x_advance, p.x_offset, p.y_offset)
            for i, p in zip(buf.glyph_infos, buf.glyph_positions)]


def positions(result):
    """What must be identical: where each cluster starts and how much room it takes. A subset renumbers glyphs."""
    return [(cluster, advance, x, y) for cluster, _, advance, x, y in result]


def names(result):
    return [name for _, name, _, _, _ in result]


def reserved_names(path):
    """Every string in the font's name table, so a reserved name is found where it actually is."""
    return " ".join(str(rec) for rec in TTFont(path)['name'].names)


def main():
    quiet = "-q" in sys.argv or "--quiet" in sys.argv
    catalogue = json.load(open(os.path.join(ASSETS, "catalogue.json"), encoding="utf-8"))
    sources = {fid: (rel, size) for fid, _, _, _, rel, size in bc.FAMILIES}
    checked = 0
    failures = []
    for entry in catalogue["fonts"]:
        fid = entry["id"]
        rel, size = sources[fid]
        full = bc.shipped(fid, rel) if entry.get("bundled") else bc.downloaded(rel, size)
        for role, preview in entry["preview"].items():
            text = bc.ROLE_SAMPLES[role]
            preview_path = os.path.join(ASSETS, preview)
            if not os.path.isfile(preview_path):
                failures.append(f"{fid}/{role}: missing {preview}")
                continue
            want, got = shape(full, text), shape(preview_path, text)
            checked += 1
            if positions(want) != positions(got):
                failures.append(f"{fid}/{role}: shaping differs\n  full {want}\n  preview {got}")
            elif names(want) != names(got) and not all(n.startswith("gid") for n in names(got)):
                failures.append(f"{fid}/{role}: glyph names differ\n  full {names(want)}\n  preview {names(got)}")
            elif names(want) == names(got) and not quiet:
                print(f"{fid}/{role}: same glyphs, same advances, same offsets")
            if "Plex" in reserved_names(preview_path):
                failures.append(f"{fid}/{role}: the preview still carries the reserved name Plex")
    if failures:
        print("\n".join(failures))
        print(f"FAILED: {len(failures)} of {checked} previews")
        return 1
    print(f"ok: {checked} previews shape exactly like the fonts they were cut from")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
