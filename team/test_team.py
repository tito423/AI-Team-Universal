"""Offline tests: fake agents, no network and no real accounts."""
import datetime
import json
import tempfile
import threading
import time
import unittest
from pathlib import Path
from unittest.mock import patch

import agents
import phone
import team


class Base(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.root = Path(self.tmp.name).resolve()
        (self.root / "ws").mkdir()
        self.patches = [
            patch.object(team, "ROOT", self.root / "ws"), patch.object(team, "WORKSPACE", self.root / "ws"),
            patch.object(team, "OUT", self.root / "out"), patch.object(team, "USAGE_LOG", self.root / "out/usage.jsonl"),
            patch.object(team, "QUOTA_FILE", self.root / "out/quota.json"), patch.object(team, "DEBATES", self.root / "ws/d"),
            patch.object(agents, "CONFIG", self.root / "accounts.json"), patch.object(agents, "binary", lambda a: a),
            patch.object(agents, "ACCOUNTS_HOME", self.root / "homes"), patch.object(team, "emit", lambda *a: None)]
        for p in self.patches:
            p.start()
        self.accounts("claude", "codex", "ollama")
        self.calls, self.lock, self.replies = [], threading.Lock(), {}

    def tearDown(self):
        for p in self.patches:
            p.stop()
        self.tmp.cleanup()

    def accounts(self, *names):
        agents.save_config({**json.loads(agents.DEFAULTS.read_text(encoding="utf-8")), "accounts": [
            {"id": f"{n}-main", "agent": n, "label": n, "enabled": True, "installed": True, "signed_in": True, "env": {}}
            for n in names]})

    def turn(self, agent, exe, prompt, write, images, has_files, model, effort, env, account):
        with self.lock:
            self.calls.append({"agent": agent, "prompt": prompt, "write": write, "account": account["id"]})
        r = self.replies.get(agent, "fine")
        return (r(prompt, write) if callable(r) else r), None, 0.1

    def go(self):
        return patch.object(team, "_turn", self.turn)


def plan(*tasks):
    return json.dumps({"tasks": list(tasks), "review": False, "why": "x"})


def boss(text, other="claude did it"):
    return lambda p, w: text if "Split the task" in p else "MERGED" if "Merge your team" in p else other


class Orchestrator(Base):
    def test_splits_runs_in_parallel_and_merges(self):
        gate = threading.Barrier(2, timeout=5)

        def work(p, w):
            gate.wait()  # passes only if both run at the same time
            return "part"
        self.replies = {"claude": boss(plan({"id": "a", "agent": "codex", "prompt": "one"},
                                            {"id": "b", "agent": "ollama", "prompt": "two"})), "codex": work, "ollama": work}
        with self.go():
            ok, text = team.do("job")
        self.assertTrue(ok, text)
        self.assertIn("MERGED", text)

    def test_dependency_gets_earlier_result(self):
        self.replies = {"claude": boss(plan({"id": "a", "agent": "codex", "prompt": "one"},
                                            {"id": "b", "agent": "ollama", "prompt": "two", "depends_on": ["a"]})),
                        "codex": "SECRET-RESULT"}
        with self.go():
            team.do("job")
        self.assertIn("SECRET-RESULT", next(c for c in self.calls if c["agent"] == "ollama")["prompt"])

    def test_failed_task_moves_to_another_agent(self):
        self.replies = {"claude": boss(plan({"id": "a", "agent": "codex", "prompt": "one"})), "codex": "[!] codex failed"}
        with self.go():
            ok, text = team.do("job")
        self.assertTrue(ok)
        self.assertIn("claude did it", text)

    def test_dependents_of_a_failure_are_skipped(self):
        split = plan({"id": "a", "agent": "codex", "prompt": "x"}, {"id": "b", "agent": "codex", "prompt": "y", "depends_on": ["a"]})
        self.replies = {"claude": lambda p, w: split if "Split the task" in p else "[!] down",
                        "codex": "[!] down", "ollama": "[!] down"}
        with self.go():
            ok, text = team.do("job")
        self.assertFalse(ok)
        self.assertIn("اتسابت", text)

    def test_no_edits_without_permission(self):
        self.replies = {"claude": boss(plan({"id": "a", "agent": "codex", "prompt": "one", "write": True}))}
        with self.go():
            team.do("job", write=False)
        self.assertFalse(any(c["write"] for c in self.calls))

    def test_edit_task_never_goes_to_an_agent_that_cannot_edit(self):
        p = team.plan_from(plan({"id": "a", "agent": "ollama", "prompt": "x", "write": True}), "t", ["claude", "ollama"], True, None)
        self.assertEqual(p["tasks"][0]["agent"], "claude")

    def test_bad_plans_are_made_safe(self):
        p = team.plan_from(plan({"id": "a", "agent": "nobody", "prompt": "x", "depends_on": ["b"]},
                                {"id": "b", "agent": "codex", "prompt": "y", "depends_on": ["a", "zzz"]}),
                           "t", ["claude", "codex"], False, None)
        self.assertEqual([t["deps"] for t in p["tasks"]], [[], ["a"]])
        self.assertIn(p["tasks"][0]["agent"], ("claude", "codex"))
        for junk in ("no json", "{}", '{"tasks": 5}', '{"tasks":[1,{"x":2}]}'):
            self.assertEqual(len(team.plan_from(junk, "t", ["claude"], False, None)["tasks"]), 1)

    def test_one_agent_alone_works_without_planning(self):
        self.accounts("ollama")
        with self.go():
            ok, _ = team.do("job")
        self.assertTrue(ok)
        self.assertEqual(len(self.calls), 1)

    def test_no_agent_is_reported(self):
        self.accounts()
        self.assertFalse(team.do("job")[0])

    def test_excluded_agent_is_never_called(self):
        with self.go():
            team.do("job", exclude=("codex",))
        self.assertNotIn("codex", {c["agent"] for c in self.calls})


class Delegate(Base):
    def test_review_fix_review(self):
        seen = []

        def reviewer(p, w):
            seen.append(p)
            return "bad\nVERDICT: ISSUES" if len(seen) == 1 else "good\nVERDICT: OK"

        def worker(p, w):
            (team.WORKSPACE / "f.txt").write_text(str(len(self.calls)))
            return "done"
        self.replies = {"codex": worker, "claude": reviewer}
        with self.go():
            ok, text = team.delegate("codex", "job")
        self.assertTrue(ok)
        self.assertEqual(len(seen), 2)
        self.assertIn("f.txt", seen[0])
        self.assertIn("f.txt", text)

    def test_reviewer_sees_file_content(self):
        def worker(p, w):
            (team.WORKSPACE / "f.txt").write_text("CONTENT-42")
            return "done"
        seen = []
        self.accounts("codex", "ollama")
        self.replies = {"codex": worker, "ollama": lambda p, w: seen.append(p) or "VERDICT: ISSUES"}
        with self.go():
            ok, text = team.delegate("codex", "job")
        self.assertIn("CONTENT-42", seen[0])
        self.assertTrue(ok)
        self.assertIn("لسه فيه ملاحظات", text)

    def test_author_never_reviews_itself(self):
        self.accounts("codex")
        with self.go():
            _, text = team.delegate("codex", "job", reviewer="codex")
        self.assertIn("ما اتراجعش", text)
        self.assertEqual(len(self.calls), 1)

    def test_failed_edit_is_not_repeated(self):
        self.replies = {"codex": "[!] codex failed: usage limit"}
        with self.go():
            ok, _ = team.delegate("codex", "job")
        self.assertFalse(ok)
        self.assertEqual(len(self.calls), 1)

    def test_editing_agents_do_not_overlap(self):
        inside, worst = [0], [0]

        def worker(p, w):
            if w:
                inside[0] += 1
                worst[0] = max(worst[0], inside[0])
                time.sleep(0.1)
                inside[0] -= 1
            return "x\nVERDICT: OK"
        self.replies = {"codex": worker, "claude": worker}
        with self.go():
            threads = [threading.Thread(target=team.delegate, args=(a, "j")) for a in ("codex", "claude")]
            for t in threads:
                t.start()
            for t in threads:
                t.join()
        self.assertEqual(worst[0], 1)


class Accounts(Base):
    def test_limit_moves_to_second_account(self):
        cfg = agents.load_config()
        cfg["accounts"].append({"id": "claude-2", "agent": "claude", "label": "2", "enabled": True, "installed": True,
                                "signed_in": True, "env": {}})
        agents.save_config(cfg)
        n = []

        def reply(p, w):
            n.append(1)
            return "[!] usage limit reached" if len(n) == 1 else "hello"
        self.replies = {"claude": reply}
        with self.go():
            self.assertEqual(team.call("claude", "hi"), "hello")
        self.assertEqual(len({c["account"] for c in self.calls}), 2)
        self.assertEqual([a["id"] for a in team.account_status() if a["limited_until"]], [self.calls[0]["account"]])

    def test_provider_reset_time_is_respected(self):
        self.replies = {"codex": "[!] codex: 429 quota reached. Resets in 155h16m55s."}
        with self.go():
            team.call("codex", "x")
        until = next(a["limited_until"] for a in team.account_status() if a["agent"] == "codex")
        hours = (datetime.datetime.fromisoformat(until) - datetime.datetime.now()).total_seconds() / 3600
        self.assertTrue(154 < hours < 156, until)

    def test_switched_off_account_is_not_used_and_stays_off(self):
        agents.set_enabled("codex-main", False)
        self.assertNotIn("codex", team.ready_agents())
        with patch.object(agents, "signed_in", lambda *a: True):
            agents.discover()
        self.assertFalse(next(a for a in agents.load_config()["accounts"] if a["id"] == "codex-main")["enabled"])

    def test_discovery_adds_signed_in_agents_only(self):
        self.accounts()
        with patch.object(agents, "signed_in", lambda a, *_: {"claude": True, "codex": False}.get(a)), \
                patch.object(agents, "binary", lambda a: a if a in ("claude", "codex") else None):
            agents.discover()
        self.assertEqual([a["id"] for a in agents.load_config()["accounts"] if a["agent"] in ("claude", "codex")
                          and a["id"].endswith("-main")], ["claude-main"])

    def test_second_login_folder_is_found(self):
        self.accounts()
        home = self.root / "homes" / "claude-work"
        home.mkdir(parents=True)
        (home / ".credentials.json").write_text("{}")
        with patch.object(agents, "signed_in", lambda a, *_: a == "claude"):
            agents.discover()
        acc = next(a for a in agents.load_config()["accounts"] if a["id"] == "claude-work")
        self.assertIn("claude-work", acc["env"]["CLAUDE_CONFIG_DIR"])

    def test_signed_out_agent_stops_being_ready(self):
        with patch.object(agents, "signed_in", lambda a, *_: a != "codex"):
            agents.discover()
        self.assertNotIn("codex", team.ready_agents())

    def test_account_names_cannot_escape(self):
        for bad in ("../x", "a/b", "", "A B", "c:\\x"):
            with self.assertRaises(ValueError):
                agents.add("claude", bad, "x")

    def test_custom_agent_from_file(self):
        cfg = agents.load_config()
        cfg["custom"] = [{"id": "mine", "name": "Mine", "command": ["mine", "--run"]}]
        agents.save_config(cfg)
        self.assertFalse(agents.registry()["mine"]["write"])

    def test_references_and_paths_stay_inside(self):
        self.assertTrue(team.review("claude", "--output=x", None).startswith(team.BAD))
        for bad in ("..", "../.."):
            with self.assertRaises(ValueError):
                team.workspace_path(bad)
        with self.assertRaises(ValueError):
            team.input_path(str(Path(__file__)))

    def test_answer_that_looks_like_a_list_is_not_a_failure(self):
        self.replies = {"claude": "[1, 2]"}
        with self.go():
            team.call("claude", "x")
        self.assertEqual(team.account_status()[0]["fails"], 0)


class Phone(unittest.TestCase):
    def test_never_takes_a_port_used_by_another_program(self):
        web = {"Web": {"h.ts.net:443": {"Handlers": {"/": {"Proxy": "http://127.0.0.1:1"}}}}}
        with patch.object(phone, "_routes", lambda: web):
            self.assertEqual(phone._https_port("h.ts.net", 8797), 8443)
            self.assertEqual(phone._https_port("h.ts.net", 1), 443)


if __name__ == "__main__":
    unittest.main()
