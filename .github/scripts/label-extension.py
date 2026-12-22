#!/usr/bin/env python3
"""Labels one built extension for each Ghidra version it supports.

    label-extension.py <extension.zip> <GhidraKB version> <output folder> [Ghidra version...]

Ghidra's Install Extensions warns unless an extension's "version" is exactly
Ghidra's own. The build is the same for every Ghidra, so this writes a copy for
each version in .github/ghidra-versions.json (or just the ones given) that
differs only in that line of extension.properties.
"""

import json
import pathlib
import re
import sys
import zipfile

PROPERTIES = "GhidraKB/extension.properties"
SUPPORTED = pathlib.Path(__file__).parent.parent / "ghidra-versions.json"


def label(source, target, ghidra):
    with zipfile.ZipFile(source) as src, zipfile.ZipFile(target, "w", zipfile.ZIP_DEFLATED) as out:
        labelled = 0
        for entry in src.infolist():
            data = src.read(entry)
            if entry.filename == PROPERTIES:
                data, labelled = re.subn(rb"(?m)^version=[^\r\n]*", b"version=" + ghidra.encode(), data)
            out.writestr(entry, data)
    if labelled != 1:
        raise SystemExit(f"{source}: expected one version line in {PROPERTIES}, found {labelled}")


def main(source, version, folder, *only):
    versions = only or [v["ghidra"] for v in json.loads(SUPPORTED.read_text())["supported"]]
    folder = pathlib.Path(folder)
    folder.mkdir(parents=True, exist_ok=True)
    for ghidra in versions:
        if not re.fullmatch(r"\d+(\.\d+)+", ghidra):
            raise SystemExit(f"Not a Ghidra version: {ghidra}")
        target = folder / f"GhidraKB-{version}-ghidra_{ghidra}_PUBLIC.zip"
        label(source, target, ghidra)
        print(target)


if __name__ == "__main__":
    if len(sys.argv) < 4:
        raise SystemExit(__doc__)
    main(*sys.argv[1:])
