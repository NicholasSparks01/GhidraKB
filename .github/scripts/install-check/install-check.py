#!/usr/bin/env python3
"""Installs a finished GhidraKB zip in Ghidra, and uses it.

    install-check.py <extension zip> <version it should say> [Ghidra folder]

Three separate runs of Ghidra: install the zip, write a page and save, then
open the program again, read the page and run the scripts that come with it. Ghidra gets a settings folder of its
own, so nothing is installed in yours. The Ghidra folder defaults to
$GHIDRA_INSTALL_DIR.
"""

import os
import subprocess
import sys
import tempfile
from pathlib import Path

HERE = Path(__file__).resolve().parent


def main():
    archive = Path(sys.argv[1]).resolve()
    version = sys.argv[2]
    ghidra = Path(sys.argv[3] if len(sys.argv) > 3 else os.environ["GHIDRA_INSTALL_DIR"])
    headless = ghidra / "support" / ("analyzeHeadless.bat" if os.name == "nt" else "analyzeHeadless")

    with tempfile.TemporaryDirectory(prefix="kb-install-", ignore_cleanup_errors=True) as tmp:
        tmp = Path(tmp).resolve()
        for name in ("project", "settings", "cache", "temp"):
            (tmp / name).mkdir()
        blob = tmp / "blob.bin"
        blob.write_bytes(bytes(256))
        env = dict(os.environ)
        env["XDG_CONFIG_HOME"] = str(tmp / "settings")
        env["XDG_CACHE_HOME"] = str(tmp / "cache")
        env["JAVA_TOOL_OPTIONS"] = " ".join(
            f'"-Dapplication.{key}={tmp / folder}"'
            for key, folder in (("settingsdir", "settings"), ("cachedir", "cache"), ("tempdir", "temp")))

        def run(step, *args, program, then=()):
            command = [str(headless), str(tmp / "project"), "Check", *program, "-noanalysis",
                       "-scriptPath", str(HERE), "-postScript", "KbInstallCheck.java", step, *args, *then]
            done = subprocess.run(command, env=env, stdout=subprocess.PIPE, stderr=subprocess.STDOUT,
                                  text=True, encoding="utf-8", errors="replace", timeout=300)
            # Ghidra's exit code doesn't say whether a script failed.
            if f"KB-CHECK {step} ok" not in done.stdout or "ERROR" in done.stdout:
                print(done.stdout)
                sys.exit(f"{archive.name}: \"{step}\" failed (exit code {done.returncode})")
            print(f"{archive.name}: {step} ok", flush=True)
            return done.stdout

        run("install", str(archive), program=[
            "-import", str(blob), "-loader", "BinaryLoader", "-processor", "x86:LE:32:default"])
        run("write", version, program=["-process", "blob.bin"])
        report = tmp / "report.md"
        said = run("read", program=["-process", "blob.bin", "-readOnly"], then=[
            "-postScript", "KnowledgeBaseExportScript.java", str(report),
            "-postScript", "KnowledgeBaseFunctionPageScript.java"])
        # The scripts are compiled where they run, against kb.api.
        if (not report.exists() or "Install check" not in report.read_text(encoding="utf-8")
                or "Put the cursor in a function first." not in said):
            print(said)
            sys.exit(f"{archive.name}: its scripts don't work")
        print(f"{archive.name}: scripts ok")


if __name__ == "__main__":
    main()
