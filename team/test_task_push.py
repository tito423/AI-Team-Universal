import base64
import json
import os
from contextlib import closing
from pathlib import Path
import tempfile
import time
import unittest
from unittest.mock import patch

from requests import Response

import task_push as push


class TaskPushTest(unittest.TestCase):
    def setUp(self):
        directory = self.enterContext(tempfile.TemporaryDirectory())
        self.enterContext(patch.object(push, "OUT", Path(directory)))
        self.enterContext(patch.object(push, "KEY", Path(directory) / "key.pem"))
        push.initialize()
        self.sub = {"endpoint": "https://fcm.googleapis.com/fcm/send/" + "x" * 24,
                    "keys": {"p256dh": push.public_key(),
                             "auth": base64.urlsafe_b64encode(os.urandom(16)).decode().strip("=")}}

    def test_only_one_encrypted_delivery_per_device_and_final_status(self):
        push.subscribe(self.sub)
        push.subscribe(self.sub)
        for status in ("done", "failed"):
            job = dict(id=status, title="اختبار", status=status, finished=time.time())
            push.enqueue(job)
            push.enqueue(job)
        accepted = Response()
        accepted.status_code = 201
        with patch("requests.post", return_value=accepted) as post:
            push.deliver("https://localhost")
            push.deliver("https://localhost")
        self.assertEqual(post.call_count, 2)
        for call in post.call_args_list:
            self.assertEqual(call.kwargs["headers"]["content-encoding"], "aes128gcm")
        with closing(push.connect()) as db:
            rows = db.execute("SELECT payload,sent FROM deliveries").fetchall()
        self.assertEqual({json.loads(payload)["status"] for payload, _ in rows}, {"خلص", "فشل"})
        self.assertTrue(all(sent for _, sent in rows))

    def test_private_or_foreign_destinations_rejected(self):
        for host in ("localhost", "127.0.0.1", "fcm.googleapis.com.example.org"):
            with self.assertRaises(ValueError):
                push.subscribe({**self.sub, "endpoint": f"https://{host}/fcm/send/" + "x" * 24})

    def test_retry_is_persisted_and_gone_subscription_removed(self):
        push.subscribe(self.sub)
        push.enqueue(dict(id="job", title="Example", status="failed", finished=time.time()))
        response = Response()
        response.status_code = 503
        with patch("requests.post", return_value=response) as post:
            push.deliver("https://localhost")
            push.deliver("https://localhost")
            self.assertEqual(post.call_count, 1)
            with closing(push.connect()) as db, db:
                self.assertGreater(db.execute("SELECT retry FROM deliveries").fetchone()[0], time.time())
                db.execute("UPDATE deliveries SET retry=0")
            response.status_code = 410
            push.deliver("https://localhost")
        with closing(push.connect()) as db:
            self.assertEqual(db.execute("SELECT COUNT(*) FROM devices").fetchone()[0], 0)
            self.assertEqual(db.execute("SELECT COUNT(*) FROM deliveries").fetchone()[0], 0)
