# AI Chat (`mobile/apps/chat`)

The feature app for talking to AI models (`dev.pshell.chat`, launcher name "AI Chat"), native
Jetpack Compose after `docs/mockups/chat-app.html` (all six screens: Chats, Chat, Pick a model,
Models, Ask AI on selected text, Widget; English like the shell). Two tabs: Chats and Models.
Plan: `docs/mobile-apps.md` › "16. KI-Chat" and "Reihenfolge" step 9. On the PC: the launcher's
`>chat`, `>chats`, `>ollama` (`core/services/AiChat.qml`) and `>ai` (`core/services/AiActions.qml`).

- Build: `cd mobile && timeout 900 ./build.sh :apps:chat:assembleDebug --max-workers=2` →
  `mobile/apps/chat/build/outputs/apk/debug/chat-debug.apk`; tests
  `./build.sh :apps:chat:testDebugUnitTest --max-workers=2`. Checklist: `docs/testing/chat-app.md`.
- No sign-in of its own: the base app (`:lib:link` `CoreConnection`) says where core is, lends its
  device token, the palette and the links to the PCs. Signed like `:core`. Waking a PC: `:lib:stream`
  `Power` (pcore `/api/power`).

## Where the work is done

The models run on the PCs; the phone only talks. Every PC's phone daemon answers the topic `chat`
(`scripts/phone/pshell_phone/features/chat.py`, plugin `chat`): its Ollama models, and Claude Code
and Codex where they are installed. The chats are a sync collection (`chats`) shared by the phone,
every PC's launcher and every other device.

```
phone ── link call chat send {provider, model, messages} ──▶ PC phone daemon chat.py
          ◀── events delta / thinking / done ─────────────── Ollama /api/chat (stream)
                                                              claude -p --output-format stream-json (no tools)
                                                              codex exec --json (read-only, no shell tool)
PC launcher >chat ── curl Ollama, or scripts/ai_run.py ollama-chat for claude/… and codex/… models
chats:  phone Records ◀── sync `chats` (user scope) ──▶ scripts/sync adapter Chats ◀──▶ launcher-ai-state.json
default: phone (Models tab) ── record `default` in `chats` ──▶ adapter ──▶ ~/.local/state/pshell/ai-default.json
         ──▶ AiActions.qml (>ai, shelves, web menu), Todos classify.py (todo-ai), MailAssist assist.py (mail-ai)
         ──▶ other phone apps: content provider dev.pshell.chat.ai
```

## Phone daemon: topic `chat` (owner daemon, plugin `chat`)

Calls (kinds `phone`, `cli`); events go to the caller only.

- `models` → `{host, gpu, ollama, models, disk, tools, pulls}`
  - `host`: the PC's hostname (what `pc` means in the records below);
  - `gpu`: `"RTX 4090 · 24 GB"` (nvidia-smi, else `/sys/class/drm` vendor), `"CPU"` without one;
  - `ollama`: whether Ollama answered;
  - `models`: `[{name, size, parameters, family, vision, thinking, loaded, used}]` – Ollama's
    `/api/tags`, `vision`/`thinking` from `/api/show` capabilities (kept per digest), `loaded` from
    `/api/ps`, `used` the last time (ms) this PC answered with it (chat.py keeps
    `~/.local/state/pshell/ai-used.json`; the launcher's chats count too when it writes one);
  - `disk`: `{used, free}` bytes: the models' sizes and what is free where Ollama keeps them
    (`OLLAMA_MODELS`, `~/.ollama/models`, `/usr/share/ollama/.ollama/models`, `/var/lib/ollama`);
  - `tools`: `[{provider: "claude", label: "Claude Code", models: [{id, name}]}, {provider: "codex",
    label: "Codex", models: [{id, name, note}]}]`, only where the CLI is installed. Claude: the
    aliases `opus`, `sonnet`, `haiku`, named after the model the CLI last reported for them ("Opus
    5.5", kept in `ai-models.json`), else "Opus". Codex: `id ""` = "Default model" (`note`: "from
    Codex's config", the `model` of `~/.codex/config.toml` or Codex's own default), then the models of
    `$CODEX_HOME/models_cache.json` with `visibility: "list"` (slug, display name) – nothing hardcoded.
  - `pulls`: `[{model, status, completed, total, speed, eta}]` installs that run now.
- `send {id, provider: "ollama"|"claude"|"codex", model, messages: [{role, content, images?}], think,
  short}` → `{}` at once, then events `thinking {id, text}` and `delta {id, text}` as the answer
  comes, and `done {id}` / `done {id, stopped: true}` / `done {id, error}`. `images` are base64
  (JPEG/PNG), at most six per message. `short` puts the launcher's system message first ("Answer
  briefly and directly …"); `think` is Ollama's `think` (left out for a model that cannot), for
  Claude `--effort high` against `low`, for Codex `model_reasoning_effort` high against low.
- `stop {id}` ends a running answer (`done {id, stopped: true}`).
- `pull {model}` → `{}`, then events `pull {model, status, completed, total, speed (bytes/s), eta
  (s)}` about twice a second and `pulled {model}` / `pulled {model, error}`. One install per model.
- `cancel-pull {model}`, `remove {model}` (Ollama `DELETE /api/delete`).

### Claude Code and Codex: the runner and its safety

`scripts/ai_run.py` (standard library only) builds the command lines and reads the CLIs' output for
both the phone daemon and the PC's own features; it never gives a model a tool:

- **Claude**: `claude -p --output-format stream-json --verbose --include-partial-messages --model
  <alias> --tools "" --strict-mcp-config --mcp-config '{"mcpServers":{}}' --disable-slash-commands
  --no-session-persistence --safe-mode --permission-mode dontAsk --system-prompt <chat prompt>
  --effort low|high`, the conversation on stdin (`--input-format stream-json`: one user message with
  the transcript and the last message's pictures). `--tools ""` leaves no built-in tool (no Bash,
  no Edit, no Read, no WebFetch), the empty strict MCP config no MCP tool, `--safe-mode` no hooks,
  plugins, skills or CLAUDE.md, `dontAsk` denies whatever would still ask, nothing is kept as a
  session. Read: `stream_event` `content_block_delta` `text_delta` → `delta`, `thinking_delta` →
  `thinking`; `result` with `is_error` → error; the `system init` event's model names the alias.
- **Codex**: `codex exec --json --sandbox read-only --skip-git-repo-check --ephemeral
  --ignore-user-config --ignore-rules --disable shell_tool --disable hooks --disable plugins
  --disable apps --disable computer_use --disable browser_use -c approval_policy="never"
  -c model_reasoning_effort=low|high [-m <model>] [-i <picture>…] -C <empty folder> -`, the
  transcript on stdin. No shell tool, read-only sandbox anyway, no approvals (nothing can be
  approved), no MCP servers or hooks from the user's config (the config's `model` is read by
  ai_run.py and passed with `-m`), nothing kept. Read: `item.updated`/`item.completed` of an
  `agent_message` → `delta` (the new part), of a `reasoning` item → `thinking`; `error` and
  `turn.failed` → error.
- Both run in an empty folder of their own under `$XDG_RUNTIME_DIR/pshell/ai-run/`, removed after,
  with a 10-minute limit; `stop` kills the process group.

`ai_run.py` as a command (for the QML services and the scripts):

- `ai_run.py models` → `{host, claude, codex, tools}` (as `tools` above);
- `ai_run.py run` – stdin `{provider, model, messages, think, short}` → JSON lines `{"thinking"}`,
  `{"delta"}`, then `{"done": true}` or `{"error"}`;
- `ai_run.py ollama-chat` – stdin an Ollama `/api/chat` body whose `model` is `claude/<alias>` or
  `codex/<model or default>` → Ollama-shaped lines (`{"message": {"content", "thinking"}, "done"}`,
  `{"error"}`), so the launcher's chat reads them like Ollama's;
- `ai_run.py complete` – stdin `{provider, model, messages}` → `{"text"}` or `{"error"}`;
- `ai_run.py default [--installed a,b]` → `{provider, model, pc, fallback: bool}` or `{}`: what the
  shared default means on this PC (below).

## The sync collection `chats`

User scope, records only, the same on every device (`scripts/sync/adapters.py` `Chats`,
`data/Records.kt` on the phone):

| id | fields |
| --- | --- |
| `c:<chat id>` | `kind: "chat"`, `title`, `provider` (`ollama`, `claude`, `codex`), `model`, `pc` (host), `thinking`, `short` (bool), `created`, `updated` (ms) |
| `m:<chat id>:<message id>` | `kind: "msg"`, `chat`, `seq` (its place, 0…), `role` (`user`, `assistant`), `content`, `thinking`, `model`, `at` (ms), `provider`, `thought` (seconds it thought, optional), `attachments: [{name, kind: text\|pdf\|document\|image, content}]` |
| `default` | `kind: "default"`, `provider`, `model`, `pc`, `fbProvider`, `fbModel`, `fbPc`, `at` |

- Ids: the launcher's (`chat-<ms>-<n>`, `user-<ms>-<n>`, `assistant-<ms>-<n>`); the phone makes
  them the same way. A message without an id gets `i<seq>`.
- A message is at most 30 000 characters of content and 30 000 of attachment text (cut, marked
  "…"): a record stays below pcore's 64 KB. Pictures are not synced (the launcher does not keep
  them either): a picture attachment travels as `{name, kind: "image", content: ""}`; the phone that
  sent it keeps the picture itself.
- Editing message *n* deletes the records of the messages after it; deleting a chat deletes the
  `c:` and all its `m:` records. The newest 100 chats are kept.
- On a PC the launcher's `model` is `claude/<alias>` and `codex/<model>` (`codex/default`) for the
  CLIs, the plain Ollama name otherwise; `pc` is kept in the launcher's chat as `pc`.

## The default for other apps

One model plus a fallback, chosen in the app's Models tab, kept as the record `default` and on every
PC as `~/.local/state/pshell/ai-default.json`:

```json
{"default": {"provider": "ollama", "model": "qwen2.5-coder:14b", "pc": "iseeu"},
 "fallback": {"provider": "claude", "model": "sonnet", "pc": "cogi"}, "at": 1765300000000}
```

**On the phone** the default is used when its PC is linked (or, for Claude/Codex, any PC that has
the CLI), else the fallback when its PC is linked, else the default again (its PC is woken when
asked). **On a PC** a feature takes the first of default and fallback it can run here: an Ollama
model when `pc` is this host and it is installed, Claude/Codex when the CLI is installed here (the
same account everywhere); neither → what the feature did before (its own pick, the fastest model).

Who follows it, when nothing was picked for the feature itself:

| where | feature | own pick (wins) | with the default |
| --- | --- | --- | --- |
| phone | Ask AI on selected text (this app) | – | default/fallback as above |
| phone | widget, new chat | the chat's model | a new chat starts with it |
| PC | `>ai`, shelves "AI", web menu "Ask AI" (`AiActions.qml`) | `ai-actions.json` `model` | Ollama or Claude/Codex (through `ai_run.py ollama-chat`) |
| PC | Todos categories (`scripts/todos/classify.py`, plugin `todo-ai`) | `todo-ai.json` `model` | Ollama or Claude/Codex (`ai_run.complete`) |
| PC | Mail assistant (`scripts/messages/assist.py write`, plugin `mail-ai`) | `mail-ai.json` `model` | Ollama or Claude/Codex; the frame (greeting, thanks, closing) stays with the fastest local model |
| PC | launcher `>chat` | its own `selectedModel` | – (a chat keeps its model) |

**Other phone apps** read it from the content provider `content://dev.pshell.chat.ai` (exported,
read permission `dev.pshell.permission.CORE`, so only the pshell apps): `call("default", null,
null)` → a Bundle with `provider`, `model`, `pc` (the default), `fbProvider`, `fbModel`, `fbPc`, and
`useProvider`, `useModel`, `usePc`, `usePcId` (what to use now: the default or the fallback by which
PC is linked; `usePcId` is core's device id for `CoreConnection.call`), booleans `useFallback` and
`wake` (its PC is off and must be woken first). `query()` gives the same as one row. The permission
is checked in `call()` itself (Android applies `readPermission` only to `query()`). Null when AI Chat
is not installed or nothing was chosen. To ask: `core.call(usePcId, "chat", "send", {id, provider: useProvider,
model: useModel, messages})` and collect `core.events(usePcId, "chat")` (`delta`, `done` with that
id), as this app does.

## The app

- **Chats** (screen 1): "Search chats" (titles and message text), the chats of all devices newest
  first (icon by kind: picture, file, chat; "model · pc"; when). A long press deletes (everywhere).
  "+ Chat" opens a new chat with the default as resolved now, keyboard up. Text or a picture shared
  to the app starts a chat with it.
- **Chat** (screen 2): back, the model pill (green dot when it can run now, chevron → picker), menu
  "Delete chat"; "<pc> is off" with Wake when the chat's PC is off. Your messages with pictures and
  file chips and a pencil (edit: the later messages go, asked again); answers with "Thought for N s"
  (tap to read the thinking), simple Markdown, copy and ask again. Paperclip (pictures as 1280 px
  JPEG, text files up to 200 KB), thinking and short-answer switches (kept per chat), send or stop.
  The answer keeps coming while another screen is open.
- **Pick a model** (screen 3; for a chat, the default and the fallback): a card per PC with its kind,
  name and graphics, its models with size, "loaded", the Default tag and "sees images"; Claude Code
  and Codex cards with each model on each PC that has the CLI; PCs that are off dimmed with Wake.
- **Models** (screen 4): "Default for other apps" (star: the default, outlined star: the fallback,
  "· when <pc> is off"), PC chips, the models' space and what is free, "Install a model, e.g.
  gemma2:9b" (progress with size, speed and time left, cancel), the installed models with size and
  "used now" / "last used Nov 2", remove after asking. A PC that is off: Wake.
- **Ask AI** (screen 5): *Ask AI* over marked text in any app (`PROCESS_TEXT`, alias `.AskAi` of the
  translucent `PopupActivity`): "Ask AI · model · pc", copy, Explain / Summarize / Improve wording /
  Reply draft (the launcher's prompts from `AiActions.qml`, the text attached like the clipboard:
  `<attached_file name="Clipboard">`), "Ask something else about it" (the launcher's own-question
  prompt). The default or the fallback answers; a finished answer tapped becomes a saved chat.
  No default: "No default model" with Choose; its PC off: Wake.
- **Widget** (screen 6, Glance 4×1): "Ask AI" with the default's short name; opens a new chat with
  the default, keyboard up.
- Pictures stay on the phone (`files/images/<message>-<n>.jpg`); the newest 100 chats are kept.
- Tests (`src/test`): `StreamTest` (the events as Ollama, Claude and Codex answers come: thinking,
  inline `<think>`, whole messages, foreign ids, errors, stopped), `ChatsTest` (records ↔ chats, the
  launcher's `i<seq>` ids, edit and delete, size cuts with non-ASCII text, offline and back),
  `DefaultsTest` (default, fallback, wake, the CLIs on any PC, the record), `AskAiTest` (the exact
  prompts, model names, sizes and times, the models answer). On the PC: `scripts/test_ai_run.py`,
  `scripts/phone/test_daemon.py` `ChatPc` (stand-in Ollama, claude and codex, the safety flags),
  `scripts/sync/test_chats.py`.

## Not here

- Claude/Codex are not in the launcher's own model picker (`>chat` reaches them only through a
  synced chat or the default); the streams daemon's recaps still use Ollama only; pictures are not
  synced; the mail assistant's frame stays with the fastest local model.
- The old app `dev.pshell.app` keeps its AI chat (the models only, not the conversations).
