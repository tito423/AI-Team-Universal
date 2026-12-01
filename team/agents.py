"""Find the AI agents on this computer and the accounts they are signed in with.

Nothing here reads a password, token or e-mail. Sign-in is checked with each
program's own status command where it has one, else by whether its login file
exists. Found accounts are added to accounts.json; an account the user switched
off stays off, and one that disappears is kept but marked not ready.
"""
from __future__ import annotations

import glob
import json
import os
import re
import shutil
import subprocess
import threading
import time
import urllib.request
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path

HERE = Path(__file__).resolve().parent
CONFIG = HERE / "accounts.json"
DEFAULTS = HERE / "accounts.default.json"
ACCOUNTS_HOME = Path.home() / ".ai_team_accounts"
NO_WINDOW = subprocess.CREATE_NO_WINDOW if os.name == "nt" else 0
OLLAMA = "http://127.0.0.1:11434"
ID_RE = re.compile(r"[a-z0-9][a-z0-9-]{1,39}")
_lock = threading.RLock()

# name, what it is good at, dashboard colour, can edit files, can look at images, may coordinate
BUILTIN = {
    "claude": {"name": "Claude Code", "role": "planning, judgement, writing, code", "color": "#efaa80",
               "write": True, "vision": True, "coordinate": True},
    "codex": {"name": "Codex", "role": "writing, fixing and testing code", "color": "#70d5a7",
              "write": True, "vision": True, "coordinate": True},
    "antigravity": {"name": "Gemini (Antigravity)", "role": "images, screens, design, general work",
                    "color": "#adaaff", "write": True, "vision": True, "coordinate": True},
    "gemini": {"name": "Gemini CLI", "role": "images, long documents, general work", "color": "#7fb4ff",
               "write": True, "vision": True, "coordinate": True},
    "ollama": {"name": "Ollama (local)", "role": "private offline text work, simple tasks", "color": "#e58fc0",
               "write": False, "vision": False, "coordinate": True},
}
# Variable that points a CLI at a separate login folder (documented by each CLI).
HOME_VAR = {"claude": "CLAUDE_CONFIG_DIR", "codex": "CODEX_HOME"}
LOGIN_FILE = {"claude": ".credentials.json", "codex": "auth.json"}


def load_config() -> dict:
    cfg = json.loads(DEFAULTS.read_text(encoding="utf-8"))
    try:
        cfg.update(json.loads(CONFIG.read_text(encoding="utf-8-sig")))
    except FileNotFoundError:
        pass
    return cfg


def save_config(cfg: dict) -> None:
    tmp = CONFIG.with_suffix(f".{os.getpid()}.{threading.get_ident()}.tmp")
    tmp.write_text(json.dumps(cfg, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    tmp.replace(CONFIG)


def registry(cfg: dict | None = None) -> dict[str, dict]:
    """Built-in agents plus the user's own command-line agents (accounts.json "custom")."""
    out = {k: dict(v) for k, v in BUILTIN.items()}
    for c in (cfg or load_config()).get("custom", []):
        if ID_RE.fullmatch(c.get("id", "")) and c["id"] not in out and c.get("command"):
            out[c["id"]] = {"name": c.get("name") or c["id"], "role": c.get("role", "custom agent"),
                            "color": "#c0c8a0", "write": bool(c.get("write_args")), "vision": False,
                            "coordinate": bool(c.get("coordinate")), "custom": c}
    return out


def clean_env(extra: dict | None = None) -> dict:
    """Plain-terminal environment: a host session's CLAUDE_*/ANTHROPIC_BASE_URL variables
    would make a child agent use the host's channel instead of its own login."""
    env = {k: v for k, v in os.environ.items()
           if k == "CLAUDE_CONFIG_DIR" or not (k.startswith("CLAUDE") or k == "ANTHROPIC_BASE_URL")}
    env.update(PYTHONIOENCODING="utf-8", NO_COLOR="1")
    env.update({k: os.path.expandvars(v) for k, v in (extra or {}).items()})
    return env


def binary(agent: str) -> str | None:
    home = Path.home()
    if agent == "codex":
        # WindowsApps copies change path with every update, so they are globbed.
        return shutil.which("codex") or next(iter(sorted(
            glob.glob(r"C:\Program Files\WindowsApps\OpenAI.Codex_*\app\resources\codex.exe"), reverse=True)), None)
    if agent == "antigravity":
        return shutil.which("agy") or next((str(p) for p in (
            home / ".gemini/bin/agy.exe", home / ".local/bin/agy", home / ".gemini/bin/agy") if p.is_file()), None)
    if agent == "claude":
        return shutil.which("claude") or next((str(p) for p in (
            home / ".local/bin/claude.exe", home / ".local/bin/claude") if p.is_file()), None)
    custom = registry().get(agent, {}).get("custom")
    if custom:
        return shutil.which(custom["command"][0])
    return shutil.which(agent)


def _quiet(cmd: list[str], env: dict, timeout: int = 25) -> tuple[int, str]:
    try:
        p = subprocess.run(cmd, env=env, capture_output=True, text=True, encoding="utf-8", errors="replace",
                           timeout=timeout, stdin=subprocess.DEVNULL, creationflags=NO_WINDOW)
        return p.returncode, p.stdout
    except (OSError, subprocess.TimeoutExpired):
        return -1, ""


def ollama_models() -> list[str]:
    try:
        opener = urllib.request.build_opener(urllib.request.ProxyHandler({}))
        with opener.open(OLLAMA + "/api/tags", timeout=3) as r:
            return [m["name"] for m in json.load(r).get("models", []) if "embed" not in m["name"]]
    except (OSError, ValueError, KeyError):
        return []


def gemini_key_only() -> bool:
    return (not (Path.home() / ".gemini/oauth_creds.json").is_file()
            and any(os.environ.get(k) for k in ("GEMINI_API_KEY", "GOOGLE_API_KEY")))


def signed_in(agent: str, exe: str | None, env: dict | None = None) -> bool | None:
    """True / False, or None when this program offers no way to tell before a real call."""
    if agent == "ollama":
        return bool(ollama_models())
    if not exe:
        return False
    full = clean_env(env)
    if agent == "claude":
        rc, out = _quiet([exe, "auth", "status"], full)
        try:
            return bool(json.loads(out).get("loggedIn"))
        except (ValueError, AttributeError):
            return (Path(full.get("CLAUDE_CONFIG_DIR") or Path.home() / ".claude") / ".credentials.json").is_file() or None
    if agent == "codex":
        rc, _ = _quiet([exe, "login", "status"], full)
        return rc == 0 if rc in (0, 1) else None
    if agent == "gemini":
        return (Path.home() / ".gemini/oauth_creds.json").is_file() or gemini_key_only()
    if agent == "antigravity":  # listing its models is free
        rc, out = _quiet([exe, "models"], full)
        return True if rc == 0 and "	" in out else None
    return None  # custom agents: known after the first call


def _candidates(cfg: dict) -> list[dict]:
    """Every login folder worth checking: default, named extra folders, and known accounts."""
    found = [{"id": f"{a}-main", "agent": a, "env": {}} for a in registry(cfg)]
    for agent, var in HOME_VAR.items():
        folders = [p for p in Path.home().glob(f".{agent}-*") if (p / LOGIN_FILE[agent]).is_file()]
        if ACCOUNTS_HOME.is_dir():
            folders += [p for p in ACCOUNTS_HOME.glob(f"{agent}-*") if (p / LOGIN_FILE[agent]).is_file()]
        for p in folders:
            slug = re.sub(r"[^a-z0-9]+", "-", p.name.lower().lstrip(".")).strip("-")[:40]
            try:
                value = "%USERPROFILE%" if os.name == "nt" else "$HOME"
                env_path = value + os.sep + str(p.relative_to(Path.home()))
            except ValueError:
                env_path = str(p)
            if slug != f"{agent}-main":
                found.append({"id": slug, "agent": agent, "env": {var: env_path}})
    known = {a["id"] for a in found}
    return found + [a for a in cfg["accounts"] if a["id"] not in known]


def discover() -> list[dict]:
    """Look again, update accounts.json, return what was found."""
    with _lock:
        cfg = load_config()
        agents = registry(cfg)
        exes = {a: binary(a) for a in agents}
        cands = [c for c in _candidates(cfg) if c["agent"] in agents]
        with ThreadPoolExecutor(8) as pool:
            states = list(pool.map(lambda c: signed_in(c["agent"], exes[c["agent"]], c.get("env")), cands))
        # The check is slow: keep switches the user flipped while it ran.
        cfg = load_config()
        have = {a["id"]: a for a in cfg["accounts"]}
        report = []
        for c, state in zip(cands, states):
            installed = bool(exes[c["agent"]]) or (c["agent"] == "ollama" and state)
            acc = have.get(c["id"])
            # Added by itself when usable; a program that is absent or logged out is only reported.
            if acc is None and installed and state is not False:
                acc = {"id": c["id"], "agent": c["agent"], "label": agents[c["agent"]]["name"],
                       # An API key is billed per use: found, but the user switches it on.
                       "enabled": not (c["agent"] == "gemini" and gemini_key_only()), "env": c.get("env") or {}}
                cfg["accounts"].append(acc)
                have[c["id"]] = acc
                new = True
            else:
                new = False
            if acc is not None:
                acc["installed"], acc["signed_in"] = bool(installed), state
            report.append({"id": c["id"], "agent": c["agent"], "name": agents[c["agent"]]["name"],
                           "installed": bool(installed), "signed_in": state, "added": new})
        cfg["checked"] = round(time.time())
        save_config(cfg)
        return report


def set_enabled(acc_id: str, on: bool) -> None:
    with _lock:
        cfg = load_config()
        for a in cfg["accounts"]:
            if a["id"] == acc_id:
                a["enabled"] = on
        save_config(cfg)


def add(agent: str, acc_id: str, label: str) -> str:
    """A second login for an agent, in its own folder. Returns the sign-in instruction."""
    if agent not in HOME_VAR:
        raise ValueError("الحساب التاني مدعوم لـClaude وCodex بس.")
    if not ID_RE.fullmatch(acc_id):
        raise ValueError("الاسم: حروف إنجليزي صغيرة وأرقام وشرطة بس.")
    with _lock:
        cfg = load_config()
        if any(a["id"] == acc_id for a in cfg["accounts"]):
            raise ValueError("الاسم ده مستخدم قبل كده.")
        home = ACCOUNTS_HOME / acc_id
        home.mkdir(parents=True, exist_ok=True)
        base = "%USERPROFILE%" if os.name == "nt" else "$HOME"
        cfg["accounts"].append({"id": acc_id, "agent": agent, "label": label[:80] or acc_id, "enabled": True,
                                "installed": True, "signed_in": False,
                                "env": {HOME_VAR[agent]: os.sep.join((base, ".ai_team_accounts", acc_id))}})
        save_config(cfg)
    login = {"codex": "codex login", "claude": "claude auth login"}[agent]
    return (f"اتضاف {acc_id}. سجّل دخوله مرة واحدة من نافذة PowerShell جديدة:\n\n"
            f"`$env:{HOME_VAR[agent]}=\"$HOME\\.ai_team_accounts\\{acc_id}\"; {login}`\n\n"
            "وبعدها اضغط «ابحث عن الحسابات».")
