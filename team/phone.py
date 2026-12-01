"""Phone access through the user's own Tailscale network, set up with one click.

Nothing is opened to the internet (Serve, never Funnel) and only the Tailscale
login of this computer's owner is let in. The choice is saved in out/remote.json.
"""
from __future__ import annotations

import json
import shutil
import subprocess
from pathlib import Path

import agents

REMOTE = Path(__file__).resolve().parent / "out" / "remote.json"


def remote() -> dict:
    try:
        return json.loads(REMOTE.read_text(encoding="utf-8-sig"))
    except (OSError, json.JSONDecodeError):
        return {}


def _tailscale(*args: str) -> tuple[int, str]:
    exe = shutil.which("tailscale") or next((str(p) for p in (
        Path(r"C:\Program Files\Tailscale\tailscale.exe"),) if p.is_file()), None)
    if not exe:
        raise ValueError("ثبّت Tailscale على اللاب والموبايل بنفس الحساب، وبعدها جرّب تاني.")
    try:
        p = subprocess.run([exe, *args], capture_output=True, text=True, encoding="utf-8", errors="replace",
                           timeout=30, stdin=subprocess.DEVNULL, creationflags=agents.NO_WINDOW)
    except subprocess.TimeoutExpired:
        raise ValueError("Tailscale ما ردّش. ممكن يكون محتاج تفعيل HTTPS وServe من صفحة الإدارة.") from None
    return p.returncode, p.stdout + ("\n" + p.stderr if p.returncode else "")


def _identity() -> tuple[str, str]:
    rc, out = _tailscale("status", "--json")
    try:
        st = json.loads(out)
        me = st["Self"]
        login = st["User"][str(me["UserID"])]["LoginName"]
        host = me["DNSName"].rstrip(".").lower()
    except (ValueError, KeyError, TypeError):
        raise ValueError("Tailscale مش متصل. سجّل الدخول فيه الأول.") from None
    if st.get("BackendState") != "Running" or not host.endswith(".ts.net"):
        raise ValueError("Tailscale مش متصل. سجّل الدخول فيه الأول.")
    return host, login


def _routes() -> dict:
    rc, out = _tailscale("serve", "status", "--json")
    try:
        return json.loads(out) or {} if rc == 0 else {}
    except ValueError:
        return {}


def status(port: int, local: bool) -> dict:
    r = remote()
    # A phone that is already inside learns only its own address.
    return {"connected": bool(r.get("host")), "address": f"https://{r['host']}" if r.get("host") else "", "local": local}


def _https_port(host: str, port: int) -> int:
    """443 unless another program already serves there; never take over someone else's route."""
    web = _routes().get("Web") or {}
    mine = f"http://127.0.0.1:{port}"
    for p in (443, 8443, 10000):
        h = (web.get(f"{host}:{p}") or {}).get("Handlers") or {}
        if not h or (h.get("/") or {}).get("Proxy") == mine:
            return p
    raise ValueError("كل منافذ Tailscale Serve مستخدمة.")


def connect(port: int) -> dict:
    host, login = _identity()
    https = _https_port(host, port)
    rc, out = _tailscale("serve", "--bg", f"--https={https}", f"http://127.0.0.1:{port}")
    if rc:
        raise ValueError("Tailscale Serve رفض: " + out.strip()[-300:])
    name = host if https == 443 else f"{host}:{https}"
    REMOTE.parent.mkdir(parents=True, exist_ok=True)
    REMOTE.write_text(json.dumps({"host": name, "logins": [login], "https": https}), encoding="utf-8")
    return {"connected": True, "address": f"https://{name}"}


def disconnect(port: int) -> dict:
    r = remote()
    if r.get("host"):
        host = r["host"].split(":")[0]
        h = ((_routes().get("Web") or {}).get(f"{host}:{r.get('https', 443)}") or {}).get("Handlers") or {}
        if (h.get("/") or {}).get("Proxy") == f"http://127.0.0.1:{port}":
            _tailscale("serve", f"--https={r.get('https', 443)}", "off")
    REMOTE.unlink(missing_ok=True)
    return {"connected": False, "address": ""}
