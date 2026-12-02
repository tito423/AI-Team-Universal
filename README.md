# AI Team

Run the AI agents you already have as one team, on any Windows PC.

AI Team looks for the agents installed and signed in on the computer, adds their
accounts by itself, and puts a coordinator on top: it splits a task, delegates the
parts to different agents, runs independent parts at the same time, has another agent
review the work, and merges one answer. An Android app follows it from the phone.

Support the app / دعم التطبيق — [PayPal](https://paypal.me/Tito320).

## What it finds

| Agent | Found by | Edits files | Tested here |
|---|---|---|---|
| Claude Code | `claude auth status` | yes | yes, real calls |
| Codex CLI | `codex login status` | yes | sign-in check only |
| Gemini (Antigravity CLI) | `agy models` | yes | found, plan limit detected |
| Gemini CLI | its login file | yes | sign-in check only |
| Ollama (local models) | its local API | no | yes, real calls |
| Your own command-line agent | `custom` in `team/accounts.json` | optional | no |

- It looks at start, every 10 minutes, and when you press **ابحث عن الحسابات**.
- Extra logins are found in `~/.claude-*`, `~/.codex-*` and `~/.ai_team_accounts`.
- It never reads passwords, tokens or e-mail addresses. Each agent uses its own login.
- An account that reaches its plan limit is skipped until the limit ends, and another
  account or agent continues.
- A Gemini API key (billed per use) is found but left off until you switch it on.

## How work runs

- **Auto**: coordinator → plan → delegated tasks in parallel → review → merged answer.
- **Delegate**: one agent does it, a different one reviews, the first fixes once, then a
  last look. The author never reviews its own work; with nobody else ready the answer is
  marked as not reviewed.
- **Ask, debate, code review, visual check** with any agent.
- Agents edit only when you tick "allow edits", one editing agent at a time, inside
  `workspace`. AI Team itself never commits or pushes. A coordinator alone on the computer
  simply does the task.
- With edits allowed, agents keep their own safety prompts. Claude Code, for example, may
  write files but not run commands.

## Install on Windows

1. Download `AI-Team-<version>-windows-x64.zip` from Releases and extract all of it.
2. Run `AI Team.exe`. The dashboard opens at <http://127.0.0.1:8797>; the icon near the
   clock opens it again or exits. Python is included.
3. Install and sign in to at least one agent, then press **ابحث عن الحسابات**.

The program is not code-signed, so Windows may show a warning.

## Phone

Install Tailscale on the computer and phone with the same account. On the dashboard press
**ربط الموبايل** and copy the address into the app's settings. Only your own Tailscale login
is let in, and nothing is opened to the internet.

## Your own agent

Add it to `team/accounts.json` (only this file can add commands, never the web page):

```json
"custom": [{"id": "my-agent", "name": "My agent", "command": ["my-agent", "--print"]}]
```

The prompt goes to its standard input.

## Build and test

```
cd team && python -m unittest test_team test_task_push
python windows/build.py 2.0.0          # Windows ZIP, needs Python 3.12 with team/requirements-push.txt
powershell -File android/build.ps1     # APK, needs the Android SDK, a JDK and your own signing key
```
