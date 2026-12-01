"""AI Team dashboard: a local page to run the AI agents found on this computer.

Listens on 127.0.0.1 only. Every job is a `team.py` subprocess, so the page and the
command line behave the same. A phone reaches it only through the user's own
Tailscale network (phone.py): the request must carry the configured *.ts.net name
and the configured Tailscale login, which Tailscale Serve sets itself.
"""
from __future__ import annotations

import json
import os
import re
import shutil
import signal
import subprocess
import sys
import threading
import time
import uuid
from collections import defaultdict
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from urllib.parse import parse_qs, unquote, urlparse

HERE = Path(__file__).resolve().parent
ROOT = HERE.parent / "workspace"
OUT = HERE / "out"
JOBS_FILE = OUT / "jobs.json"
DEBATES = ROOT / "docs" / "ai_team" / "debates"
SHOTS = OUT / "shots"
UPLOADS = OUT / "uploads"
APK = HERE.parent / "android" / "dist" / "Ai-team.apk"
FILE_LIMIT = 50 * 1024**2
TASK_LIMIT = 100 * 1024**2
IMAGE_SUFFIXES = {".png", ".jpg", ".jpeg", ".gif", ".webp", ".bmp", ".avif", ".heic", ".heif", ".tiff", ".svg", ".ico"}
sys.path.insert(0, str(HERE))
import agents  # noqa: E402
import phone  # noqa: E402
import task_push  # noqa: E402
import team  # noqa: E402

PORT = int(os.environ.get("AI_TEAM_PORT") or 8797)
ALLOWED_HOSTS = {f"127.0.0.1:{PORT}", f"localhost:{PORT}"}
_remote = phone.remote
_lock = threading.Lock()
_jobs: dict[str, dict] = {}
_processes: dict[str, subprocess.Popen] = {}
_cancelled: set[str] = set()


def _stop(jid: str) -> None:
    with _lock:
        if _jobs.get(jid, {}).get("status") != "running":
            return
        p = _processes.get(jid)
        if p is not None:
            if p.poll() is not None:
                return
            if os.name == "nt":
                result = subprocess.run(["taskkill", "/PID", str(p.pid), "/T", "/F"], capture_output=True)
                if result.returncode and p.poll() is None:
                    raise ValueError("تعذّر إيقاف المهمة.")
            else:
                os.killpg(p.pid, signal.SIGKILL)
        _cancelled.add(jid)


def _load_jobs() -> None:
    if JOBS_FILE.exists():
        try:
            for j in json.loads(JOBS_FILE.read_text(encoding="utf-8")):
                if j.get("status") == "running":
                    j["status"] = "stopped"  # the dashboard was closed mid-job
                    j["finished"] = time.time()
                _jobs[j["id"]] = j
        except (json.JSONDecodeError, KeyError):
            pass


def _save_jobs() -> None:
    OUT.mkdir(parents=True, exist_ok=True)
    recent = sorted(_jobs.values(), key=lambda j: j["started"])[-200:]
    tmp = JOBS_FILE.with_suffix(".tmp")
    tmp.write_text(json.dumps(recent, ensure_ascii=False, indent=1), encoding="utf-8")
    tmp.replace(JOBS_FILE)


def _finish(job):
    job["finished"] = time.time()
    _save_jobs()
    task_push.enqueue(job)


def _upload(stream, size, name):
    name = unquote(name).replace("\\", "/").split("/")[-1]
    name = re.sub(r"[^\w.() -]", "_", name)[:110].strip(" .") or "file"
    token = uuid.uuid4().hex
    folder = UPLOADS / token
    folder.mkdir(parents=True, exist_ok=False)
    # A prefix also neutralizes reserved Windows device names such as CON.txt.
    target = folder / ("upload_" + name)
    try:
        with target.open("xb") as out:
            while size:
                chunk = stream.read(min(size, 256 * 1024))
                if not chunk:
                    raise ValueError("الرفع انقطع قبل اكتمال الملف.")
                out.write(chunk)
                size -= len(chunk)
    except BaseException:
        target.unlink(missing_ok=True)
        folder.rmdir()
        raise
    return token


def _uploaded_paths(tokens):
    if not isinstance(tokens, list) or len(tokens) > 24:
        raise ValueError("الحد الأقصى ٢٤ مرفقًا.")
    total = 0
    for token in tokens:
        if not isinstance(token, str) or not re.fullmatch("[0-9a-f]{32}", token):
            raise ValueError("معرّف مرفق غير صالح.")
        folder = UPLOADS / token
        paths = list(folder.glob("upload_*"))
        if len(paths) != 1 or paths[0].resolve().parent != folder or not paths[0].is_file():
            raise ValueError("المرفق غير موجود.")
        total += paths[0].stat().st_size
        if total > TASK_LIMIT:
            raise ValueError("مجموع المرفقات يتجاوز ١٠٠ ميجابايت.")
        yield paths[0]


def _argv(req: dict) -> tuple[list[str], str, str]:
    """Build the team.py command line from a page request. Returns argv, agent label, title."""
    kind = req.get("kind")
    prompt = (req.get("prompt") or "").strip()
    images = [str(team.input_path(p)) for p in req.get("images", []) if p]
    files = [str(team.input_path(p)) for p in req.get("files", []) if p]
    base = [sys.executable, str(HERE / "team.py")]
    if req.get("workspace"):
        base += ["--workspace", str(team.workspace_path(req["workspace"]))]
    for path in _uploaded_paths(req.get("uploads", [])):
        (images if path.suffix.lower() in IMAGE_SUFFIXES else files).append(str(path))
    level = req.get("level") or "auto"
    if level not in ("auto", *team.LEVELS):
        raise ValueError("صعوبة غير معروفة.")
    extra = ["--level", level] + (["--write"] if req.get("write") else [])
    for i in images:
        extra += ["--image", i]
    for f in files:
        extra += ["--file", f]
    if kind in ("ask", "do", "delegate", "debate") and not prompt:
        raise ValueError("اكتب المهمة الأول.")
    known = agents.registry()
    agent = req.get("agent") or ""
    if agent and agent not in known:
        raise ValueError("وكيل غير معروف.")
    # "--": a prompt that starts with a dash is still a prompt.
    if kind in ("ask", "delegate"):
        agent = agent or team.first_ready("coordinators")
        if not agent:
            raise ValueError("مفيش وكيل جاهز على الجهاز.")
        if kind == "delegate" and req.get("reviewer") in known:
            extra += ["--reviewer", req["reviewer"]]
        return base + [kind, *extra, "--", agent, prompt], agent, prompt
    if kind == "do":
        if req.get("notby") in known:
            extra += ["--not-by", req["notby"]]
        return base + ["do", *extra, "--", prompt], "auto", prompt
    if kind == "debate":
        argv = base + ["debate", "--rounds", str(int(req.get("rounds") or 3))]
        for k in ("first", "second", "judge"):
            if req.get(k) in known:
                argv += [f"--{k}", req[k]]
        for f in files:
            argv += ["--file", f]
        return argv + ["--", prompt], "debate", prompt
    if kind == "review":
        argv = base + ["review"] + (["--by", agent] if agent else [])
        commit = str(req.get("commit") or "")
        if commit and not re.fullmatch(r"[A-Za-z0-9][\w./~^-]{0,99}", commit):
            raise ValueError("مرجع git غير صالح.")
        return argv + (["--commit", commit] if commit else []), agent or "auto", "مراجعة " + (commit or "التعديلات الحالية")
    if kind == "visual":
        if not images:
            raise ValueError("لازم صورة واحدة على الأقل")
        argv = base + ["visual", "--q=" + (prompt or "افحص الشاشة")] + (["--by", agent] if agent else [])
        return argv + ["--", *images], agent or "auto", prompt or "فحص بصري"
    if kind == "check":
        return base + ["check"], "all", "اختبار كل الوكلاء"
    raise ValueError(f"نوع غير معروف: {kind}")


def _start(req: dict) -> str:
    argv, agent, title = _argv(req)
    jid = uuid.uuid4().hex[:8]
    job = {"id": jid, "kind": req["kind"], "agent": agent, "title": title[:300],
           "workspace": req.get("workspace") or "",
           "status": "running", "started": time.time(), "secs": 0, "output": ""}
    with _lock:
        _jobs[jid] = job
        _save_jobs()

    def run() -> None:
        # Live: team.py prints one `@@ev {...}` line per agent event (AI_TEAM_EVENTS=1);
        # each line lands in job["output"] at once, so the page shows it on its next poll.
        t = time.time()
        errf = OUT / f"job_{jid}.err"
        with errf.open("w", encoding="utf-8") as ef:
            with _lock:
                if jid in _cancelled:
                    _cancelled.remove(jid)
                    job.update(status="stopped")
                    _finish(job)
                    return
                try:
                    p = subprocess.Popen(argv, cwd=ROOT, stdout=subprocess.PIPE, stderr=ef, text=True,
                                         encoding="utf-8", errors="replace", start_new_session=os.name != "nt",
                                         env={**os.environ, "AI_TEAM_EVENTS": "1", "PYTHONIOENCODING": "utf-8"})
                except OSError as exc:
                    job.update(status="failed", output=str(exc))
                    _finish(job)
                    return
                _processes[jid] = p
            last_save = 0.0
            for line in p.stdout:
                with _lock:
                    job["output"] += line
                    job["secs"] = round(time.time() - t)
                    if time.time() - last_save > 5:
                        _save_jobs()
                        last_save = time.time()
            p.wait()
        err = errf.read_text(encoding="utf-8", errors="replace").strip()
        errf.unlink(missing_ok=True)
        with _lock:
            out = job["output"].strip()
            if p.returncode != 0 and err:
                out += "\n" + err[-4000:]
            job.update(output=out or "(مفيش رد)", status="done" if p.returncode == 0 else "failed",
                       secs=round(time.time() - t))
            if jid in _cancelled:
                job["status"] = "stopped"
            _cancelled.discard(jid)
            _processes.pop(jid, None)
            _finish(job)

    threading.Thread(target=run, daemon=True).start()
    return jid


def _screenshot() -> str:
    """Grab the screen of the connected phone/emulator for a visual check."""
    adb = shutil.which("adb")
    if not adb:
        raise ValueError("adb غير موجود")
    SHOTS.mkdir(parents=True, exist_ok=True)
    path = SHOTS / f"shot_{time.strftime('%Y%m%d_%H%M%S')}.png"
    p = subprocess.run([adb, "exec-out", "screencap", "-p"], capture_output=True, timeout=30)
    if p.returncode != 0 or len(p.stdout) < 1000:
        raise ValueError("مفيش جهاز متوصل أو الشاشة مقفولة: " + p.stderr.decode(errors="replace")[:200])
    path.write_bytes(p.stdout)
    return str(path)


def _accounts_cmd(req: dict) -> str:
    act = req.get("act")
    if act == "add":
        return agents.add(req.get("agent", ""), str(req.get("id", "")).strip(), str(req.get("label", "")).strip())
    if act in ("enable", "disable"):
        agents.set_enabled(str(req["id"]), act == "enable")
        return "تمام"
    raise ValueError("act?")


def _usage() -> dict:
    """Calls and tokens per account today, measured from out/usage.jsonl."""
    today = time.strftime("%Y-%m-%d")
    agg = defaultdict(lambda: {"calls": 0, "fails": 0, "tokens": 0})
    log = OUT / "usage.jsonl"
    if log.exists():
        for line in log.read_text(encoding="utf-8").splitlines():
            try:
                r = json.loads(line)
            except json.JSONDecodeError:
                continue
            if not r["at"].startswith(today):
                continue
            a = agg[r.get("account") or f"{r['agent']}-main"]
            a["calls"] += 1
            a["fails"] += 0 if r["ok"] else 1
            u = r.get("usage") or {}
            # codex: "tokens"; agy: "total_tokens"; claude: input/output plus its
            # cache reads/writes, which are most of a claude -p turn.
            a["tokens"] += int(u.get("tokens") or u.get("total_tokens")
                               or sum(int(u.get(k) or 0) for k in (
                                   "input_tokens", "output_tokens",
                                   "cache_creation_input_tokens", "cache_read_input_tokens")))
    return dict(agg)


def _debates() -> list[dict]:
    """Saved debates, newest first, titled by their topic (file names of Arabic topics say nothing)."""
    out = []
    for p in DEBATES.glob("*.md") if DEBATES.exists() else []:
        with p.open(encoding="utf-8") as f:
            first = f.readline().strip()
        title = first.removeprefix("# Debate:").strip() or p.stem
        out.append({"name": p.name, "title": title[:160] + ("…" if len(title) > 160 else ""),
                    "when": time.strftime("%Y-%m-%d %H:%M", time.localtime(p.stat().st_mtime)),
                    "mtime": p.stat().st_mtime})
    return sorted(out, key=lambda d: -d["mtime"])


def _state_jobs(summary=False):
    with _lock:
        local = sorted(_jobs.values(), key=lambda job: -job["started"])[:60]
        jobs = [dict(job) for job in local]
    for job in jobs:
        if summary:
            job.pop("output", None)
            yield job
            continue
        output = job["output"]
        limit = 3000 if job["status"] == "running" else 450
        preview = output[-limit:]
        job.update(output=preview, more=len(output) > len(preview))
        yield job


def _account_rows():
    usage = _usage()
    try:
        accounts = team.account_status()
    except (OSError, ValueError):
        accounts = []
    return [{**a, **usage.get(a["id"], {"calls": 0, "fails": 0, "tokens": 0}), "env": None} for a in accounts]


def _shots():
    items = []
    for path in SHOTS.glob("shot_*.png"):
        try:
            if path.is_file() and not path.is_symlink():
                items.append({"name": path.name, "mtime": path.stat().st_mtime})
        except OSError:
            continue
    return sorted(items, key=lambda item: -item["mtime"])[:100]


class H(BaseHTTPRequestHandler):
    def log_message(self, *a):  # quiet console
        pass

    def _guard(self) -> bool:
        # Blocks DNS-rebinding and cross-site posts: only our own origin may talk to us.
        host = self.headers.get("Host", "")
        if host in ALLOWED_HOSTS:
            origins = {f"http://{h}" for h in ALLOWED_HOSTS}
        else:
            # Phone over the tailnet: exactly the configured *.ts.net name, and a
            # Tailscale identity that is the owner's (Serve strips spoofed copies).
            rem = _remote()
            login = (self.headers.get("Tailscale-User-Login") or "").lower()
            if not (rem.get("host") and host == rem["host"] and host.split(":")[0].endswith(".ts.net")
                    and login and login in [x.lower() for x in rem.get("logins", [])]):
                self.send_error(403)
                return False
            origins = {f"https://{host}"}
        if self.command == "POST" and self.headers.get("Origin") not in origins:
            self.send_error(403)
            return False
        return True

    def _send(self, code: int, body, ctype="application/json; charset=utf-8", attachment=None) -> None:
        data = body if isinstance(body, bytes) else (
            body.encode("utf-8") if isinstance(body, str) else
            json.dumps(body, ensure_ascii=False).encode("utf-8"))
        self.send_response(code)
        self.send_header("Content-Type", ctype)
        self.send_header("Content-Length", str(len(data)))
        self.send_header("Cache-Control", "no-store")
        self.send_header("Connection", "close")
        self.send_header("X-Content-Type-Options", "nosniff")
        if attachment:
            self.send_header("Content-Disposition", f'attachment; filename="{attachment}"')
        self.end_headers()
        if self.command != "HEAD":
            for offset in range(0, len(data), 16_384):
                self.wfile.write(data[offset:offset + 16_384])

    def _download_app(self):
        try:
            apk = APK.read_bytes()
        except OSError:
            self.send_error(404)
            return
        self._send(200, apk, "application/vnd.android.package-archive", "Ai-team.apk")

    def do_HEAD(self):
        if self._guard():
            if self.path == "/app/Ai-team.apk":
                self._download_app()
            else:
                self.send_error(404)

    def do_GET(self):
        if not self._guard():
            return
        u = urlparse(self.path)
        if u.path == "/":
            self._send(200, (HERE / "dashboard.html").read_bytes(), "text/html; charset=utf-8")
        elif u.path == "/app/Ai-team.apk":
            self._download_app()
        elif u.path == "/sw.js" or u.path.startswith("/static/"):
            # App shell for "Install app": manifest, icons, service worker (root scope).
            name = Path("sw.js" if u.path == "/sw.js" else u.path[len("/static/"):]).name
            f = HERE / "static" / name
            types = {".png": "image/png", ".ico": "image/x-icon", ".js": "text/javascript; charset=utf-8",
                     ".webmanifest": "application/manifest+json; charset=utf-8"}
            if f.is_file() and f.suffix in types:
                self._send(200, f.read_bytes(), types[f.suffix])
            else:
                self.send_error(404)
        elif u.path == "/api/push/key":
            self._send(200, {"key": task_push.public_key()})
        elif u.path == "/api/recent":
            with _lock:
                recent = sorted(_jobs.values(), key=lambda job: -job["started"])[:4]
                summaries = [{field: job[field] for field in ("id", "title", "status", "started")} for job in recent]
            self._send(200, {"jobs": summaries})
        elif u.path == "/api/state":
            summary = parse_qs(u.query).get("summary") == ["1"]
            state = {"jobs": list(_state_jobs(summary)), "now": round(time.time())}
            if not summary:
                state.update(debates=_debates(), accounts=_account_rows())
            self._send(200, state)
        elif u.path == "/api/accounts":
            self._send(200, {"accounts": _account_rows()})
        elif u.path == "/api/agents":
            ready = set(team.ready_agents())
            self._send(200, {"agents": [{"id": k, "ready": k in ready,
                                         **{x: v[x] for x in ("name", "role", "color", "write", "vision")}}
                                        for k, v in agents.registry().items()]})
        elif u.path == "/api/phone":
            self._send(200, phone.status(PORT, self.headers.get("Host") in ALLOWED_HOSTS))
        elif u.path == "/api/debates":
            self._send(200, {"debates": _debates()})
        elif u.path == "/api/shots":
            self._send(200, {"shots": _shots()})
        elif u.path == "/api/job":
            jid = parse_qs(u.query).get("id", [""])[0]
            with _lock:
                job = dict(_jobs.get(jid, {}))
            self._send(200, job)
        elif u.path == "/api/debate":
            name = Path(parse_qs(u.query).get("name", [""])[0]).name  # no path tricks
            f = DEBATES / name
            self._send(200, {"text": f.read_text(encoding="utf-8")} if f.is_file() else {"text": ""})
        elif u.path == "/api/shot":
            name = Path(parse_qs(u.query).get("name", [""])[0]).name
            f = SHOTS / name
            if f.is_file() and not f.is_symlink():
                self._send(200, f.read_bytes(), "image/png")
            else:
                self.send_error(404)
        else:
            self.send_error(404)

    def do_POST(self):
        if not self._guard():
            return
        try:
            n = int(self.headers.get("Content-Length", 0))
            if self.path == "/api/upload":
                if "Content-Length" not in self.headers or not 0 <= n <= FILE_LIMIT:
                    self._send(413, {"error": "حد الملف ٥٠ ميجابايت."})
                    return
                token = _upload(self.rfile, n, self.headers.get("X-Upload-Name", "file"))
                self._send(201, {"id": token})
                return
            if self.path == "/api/push/subscribe" and not 0 < n <= 8192:
                raise ValueError("بيانات اشتراك غير صالحة.")
            if not 0 < n <= 65_536:
                raise ValueError("حجم الطلب غير صالح.")
            req = json.loads(self.rfile.read(n) or b"{}")
            if self.path == "/api/run":
                self._send(200, {"id": _start(req)})
            elif self.path == "/api/push/subscribe":
                task_push.subscribe(req)
                self._send(200, {"ok": True})
            elif self.path == "/api/stop":
                _stop(req["id"])
                self._send(200, {"ok": True})
            elif self.path == "/api/discover":
                self._send(200, {"found": agents.discover()})
            elif self.path == "/api/phone":
                # Opening the phone door is decided at the computer itself, never from a phone.
                if self.headers.get("Host") not in ALLOWED_HOSTS or self.headers.get("Tailscale-User-Login"):
                    self._send(403, {"error": "من اللاب نفسه بس."})
                    return
                self._send(200, phone.connect(PORT) if req.get("on") else phone.disconnect(PORT))
            elif self.path == "/api/accounts":
                self._send(200, {"text": _accounts_cmd(req)})
            elif self.path == "/api/screenshot":
                p = _screenshot()
                self._send(200, {"path": p, "name": Path(p).name})
            else:
                self.send_error(404)
        except (ValueError, KeyError, TypeError, subprocess.TimeoutExpired) as e:
            self._send(400, {"error": str(e)})


def _discover_watch() -> None:
    """Agents installed or signed in later appear by themselves."""
    while True:
        try:
            agents.discover()
        except Exception as exc:  # noqa: BLE001  (the watcher must never die)
            print("discover:", exc, flush=True)
        time.sleep(10 * 60)


def main() -> None:
    ROOT.mkdir(parents=True, exist_ok=True)
    SHOTS.mkdir(parents=True, exist_ok=True)
    UPLOADS.mkdir(parents=True, exist_ok=True)
    srv = ThreadingHTTPServer(("127.0.0.1", PORT), H)
    task_push.initialize()
    _load_jobs()
    _save_jobs()
    for job in _jobs.values():
        if "finished" in job:
            task_push.enqueue(job)
    subject = "https://" + (_remote().get("host") or "localhost")
    threading.Thread(target=task_push.worker, args=(subject,), daemon=True).start()
    threading.Thread(target=_discover_watch, daemon=True).start()
    print(f"AI team dashboard: http://127.0.0.1:{PORT}  (Ctrl+C to stop)", flush=True)
    srv.serve_forever()


if __name__ == "__main__":
    main()
