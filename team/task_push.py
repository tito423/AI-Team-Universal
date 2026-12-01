"""Encrypted Web Push for Android browsers, with a persistent delivery queue."""
import base64
import json
import logging
import re
import sqlite3
import threading
import time
from contextlib import closing
from pathlib import Path

from cryptography.hazmat.primitives import serialization
from cryptography.hazmat.primitives.asymmetric import ec
from pywebpush import WebPushException, webpush

OUT = Path(__file__).resolve().parent / "out"
KEY = OUT / "push-private.pem"
wake = threading.Event()


def connect():
    db = sqlite3.connect(OUT / "push.sqlite")
    db.execute("PRAGMA foreign_keys=ON")
    return db


def initialize():
    OUT.mkdir(exist_ok=True)
    if not KEY.exists():
        key = ec.generate_private_key(ec.SECP256R1())
        with KEY.open("xb") as f:
            f.write(key.private_bytes(serialization.Encoding.PEM, serialization.PrivateFormat.PKCS8,
                                      serialization.NoEncryption()))
    with closing(connect()) as db:
        db.executescript("""
            CREATE TABLE IF NOT EXISTS devices(endpoint TEXT PRIMARY KEY, subscription TEXT, since REAL);
            CREATE TABLE IF NOT EXISTS deliveries(endpoint TEXT REFERENCES devices ON DELETE CASCADE,
                job TEXT, payload TEXT, sent INTEGER DEFAULT 0, retry REAL DEFAULT 0,
                PRIMARY KEY(endpoint, job));
        """)


def public_key():
    key = serialization.load_pem_private_key(KEY.read_bytes(), None).public_key()
    raw = key.public_bytes(serialization.Encoding.X962, serialization.PublicFormat.UncompressedPoint)
    return base64.urlsafe_b64encode(raw).rstrip(b"=").decode()


def subscribe(sub):
    if not isinstance(sub, dict):
        raise ValueError("بيانات الاشتراك ناقصة.")
    endpoint = sub.get("endpoint", "")
    if not isinstance(endpoint, str) or not re.fullmatch(r"https://(?:fcm\.googleapis\.com/(?:fcm/send|wp)|updates\.push\.services\.mozilla\.com/wpush/v[12])/[A-Za-z0-9_:\-]{12,2048}", endpoint):
        raise ValueError("خدمة الإشعارات غير مدعومة. افتح الصفحة في Chrome على أندرويد.")
    keys = sub.get("keys")
    if not isinstance(keys, dict):
        raise ValueError("بيانات الاشتراك ناقصة.")
    for name, length in (("auth", 16), ("p256dh", 65)):
        value = keys.get(name, "")
        if not isinstance(value, str) or not re.fullmatch(r"[A-Za-z0-9_-]{20,90}", value):
            raise ValueError("مفتاح اشتراك غير صالح.")
        raw = base64.urlsafe_b64decode(value + "===")
        if len(raw) != length:
            raise ValueError("مفتاح اشتراك غير صالح.")
        if name == "p256dh":
            ec.EllipticCurvePublicKey.from_encoded_point(ec.SECP256R1(), raw)
    with closing(connect()) as db, db:
        db.execute("""INSERT INTO devices VALUES(?,?,?) ON CONFLICT(endpoint)
                      DO UPDATE SET subscription=excluded.subscription""",
                   (endpoint, json.dumps({"endpoint": endpoint, "keys": {k: keys[k] for k in ("auth", "p256dh")}}), time.time()))


def enqueue(job):
    payload = json.dumps({"id": job["id"], "title": job["title"],
                          "status": {"done": "خلص", "failed": "فشل", "stopped": "اتوقف"}[job["status"]]}, ensure_ascii=False)
    with closing(connect()) as db, db:
        db.execute("""INSERT OR IGNORE INTO deliveries(endpoint,job,payload)
                      SELECT endpoint,?,? FROM devices WHERE since <= ?""",
                   (job["id"], payload, job["finished"]))
    wake.set()


def deliver(subject):
    with closing(connect()) as db:
        rows = db.execute("""SELECT endpoint,job,payload,subscription FROM deliveries
                             JOIN devices USING(endpoint) WHERE sent=0 AND retry<=?""", (time.time(),)).fetchall()
        for endpoint, job, payload, sub in rows:
            with db:
                try:
                    webpush(json.loads(sub), payload, vapid_private_key=str(KEY),
                            vapid_claims={"sub": subject}, headers={"Topic": job}, ttl=86400, timeout=12)
                except Exception as exc:
                    if isinstance(exc, WebPushException) and exc.status_code in (404, 410):
                        db.execute("DELETE FROM devices WHERE endpoint=?", (endpoint,))
                    elif isinstance(exc, WebPushException) and exc.status_code in (400, 401, 403, 413):
                        logging.warning("Task notification rejected for job %s (HTTP %s)", job, exc.status_code)
                        db.execute("UPDATE deliveries SET sent=-1 WHERE endpoint=? AND job=?", (endpoint, job))
                    else:
                        logging.warning("Task notification deferred for job %s (%s)", job, type(exc).__name__)
                        db.execute("UPDATE deliveries SET retry=? WHERE endpoint=? AND job=?",
                                   (time.time() + 60, endpoint, job))
                else:
                    db.execute("UPDATE deliveries SET sent=1 WHERE endpoint=? AND job=?", (endpoint, job))


def worker(subject):
    while True:
        wake.clear()
        try:
            deliver(subject)
        except (OSError, sqlite3.Error) as exc:
            logging.warning("Task notification queue unavailable (%s)", type(exc).__name__)
        wake.wait(60)
