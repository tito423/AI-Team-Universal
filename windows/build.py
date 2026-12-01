"""Build the portable Windows ZIP. Run with the Python 3.12 that should be bundled:

    python windows/build.py [version]

Needs that Python to have team/requirements-push.txt installed. Nothing is
downloaded. Only listed files are copied: never team/out, accounts.json or .signing.
"""
import importlib.metadata as md
import os
import re
import shutil
import subprocess
import sys
import zipfile
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
VERSION = sys.argv[1] if len(sys.argv) > 1 else "2.0.0"
BUILD = ROOT / "windows" / "build"
APP = BUILD / "AI Team"
DIST = ROOT / "windows" / "dist"
HOME = Path(sys.base_prefix)
SKIP_LIB = {"site-packages", "__pycache__", "test", "tests", "idlelib", "tkinter", "turtledemo", "ensurepip", "lib2to3"}
TEAM = ["app.py", "agents.py", "team.py", "phone.py", "task_push.py", "dashboard.html",
        "accounts.default.json", "requirements-push.txt"]


def packages(name, seen):
    key = re.sub(r"[-_.]+", "-", name).lower()
    if key in seen:
        return
    try:
        dist = md.distribution(name)
    except md.PackageNotFoundError:
        return
    seen[key] = dist
    for req in dist.requires or []:
        if "extra ==" not in req:
            packages(re.match(r"[A-Za-z0-9_.-]+", req)[0], seen)


def main():
    shutil.rmtree(BUILD, ignore_errors=True)
    DIST.mkdir(parents=True, exist_ok=True)
    py = APP / "python"
    py.mkdir(parents=True)
    for name in ("python.exe", "python3.dll", "python312.dll", "vcruntime140.dll", "vcruntime140_1.dll", "LICENSE.txt"):
        shutil.copy2(HOME / name, py / name)
    shutil.copytree(HOME / "Lib", py / "Lib",
                    ignore=lambda d, names: [n for n in names if n in SKIP_LIB or n.endswith((".pyc", ".pth"))])
    shutil.copytree(HOME / "DLLs", py / "DLLs", ignore=shutil.ignore_patterns(
        "_tkinter*", "tcl*", "tk*", "_test*", "_ctypes_test*", "__pycache__", "*.pdb"))
    site = py / "Lib" / "site-packages"
    site.mkdir()
    found = {}
    packages("pywebpush", found)
    for dist in found.values():
        for f in dist.files or []:
            parts = f.parts
            # RECORD, direct_url and INSTALLER can hold paths of the build machine.
            if ".." in parts or "__pycache__" in parts or f.suffix == ".pyc" or f.name in (
                    "RECORD", "INSTALLER", "REQUESTED", "direct_url.json"):
                continue
            target = site / f
            target.parent.mkdir(parents=True, exist_ok=True)
            shutil.copy2(dist.locate_file(f), target)
    team = APP / "team"
    team.mkdir()
    for name in TEAM:
        shutil.copy2(ROOT / "team" / name, team / name)
    shutil.copytree(ROOT / "team" / "static", team / "static")
    (APP / "workspace").mkdir()
    (APP / "workspace" / "PUT-YOUR-PROJECTS-HERE.txt").write_text(
        "Agents read and write only inside this folder.\n", encoding="utf-8")
    shutil.copy2(ROOT / "windows" / "README.txt", APP / "README.txt")

    info = BUILD / "BuildInfo.cs"
    info.write_text(f'static class BuildInfo {{ public const string Version = "{VERSION}.0"; }}\n', encoding="utf-8")
    csc = Path(os.environ["WINDIR"]) / "Microsoft.NET/Framework64/v4.0.30319/csc.exe"
    subprocess.run([str(csc), "/nologo", "/codepage:65001", "/optimize+", "/debug-", "/target:winexe", "/platform:anycpu",
                    "/r:System.Windows.Forms.dll", "/r:System.Drawing.dll",
                    f"/win32icon:{ROOT / 'team/static/icon.ico'}", f"/out:{APP / 'AI Team.exe'}",
                    str(ROOT / "windows" / "Launcher.cs"), str(info)], check=True)
    out = DIST / f"AI-Team-{VERSION}-windows-x64.zip"
    out.unlink(missing_ok=True)
    with zipfile.ZipFile(out, "w", zipfile.ZIP_DEFLATED, compresslevel=9) as z:
        for f in sorted(APP.rglob("*")):
            if f.is_file() and "__pycache__" not in f.parts:
                z.write(f, f.relative_to(BUILD))
    print(out, out.stat().st_size, sorted(found))


main()
