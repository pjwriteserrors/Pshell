# Skin (phone app)

Skincare for EV, phone only (no shell view): `:apps:skin`, `dev.pshell.skin`,
accent `AppAccent.Skin` (#F4A7B9). Design: `docs/mockups/redesign/skin.html`
(clickable prototype), plan: docs/mobile-apps.md › 18.

## Data: sync collection `skin` (scope user, `access.AREAS["skin"]`)

| record | fields |
|---|---|
| `p:<id>` | `kind` (product\|task), `name`, `brand`, `cat` (face\|body\|hair\|spf\|other), `status` (mine\|wish\|used), `price`, `size`, `barcode`, `ings` [INCI names], `rec` (uses a week), `opened` (date), `pao` (months), `left` (0–100), `mine` {effect, price, feel} (0–5), `icon` (tasks), `added` (ms) |
| `routine` | `am`, `pm`, `sh`: [{`p`, `d` [weekdays, Monday 0]}] |
| `d:<date>` | `date`, `shower`, `am`/`pm`/`sh` {product id: `d` used \| `s` skipped}, `why` {slot: reason}, `rem` [{name, icon}] own reminders done |
| `r:<id>` | `name`, `icon`, `date` (next due), `time`, `rep` (once\|w1\|w2\|m1) |
| `profile` | `type`, `concerns` [], `avoid` [ingredients or Fragrance/Alcohol/Essential oils], `preg` |
| `settings` | `times` {am, pm, sh}, `remind`, `ask_shower`, `plan`, `per` (0 = auto), `sport_health` |

Read only: Health's `training` › `plan.split` (weekday keys mon…sun) for the
training days of the shower plan.

## Without AI

- Barcode (zxing) → Open Beauty Facts API v2 directly from the phone (only the
  number, User-Agent `pshell-skin/1`, as Health with Open Food Facts).
- Photo → ML Kit text recognition, bundled Latin model (on the phone),
  `Inci.parse`: after "Ingredients/INCI/Inhaltsstoffe:", split at commas,
  percentages and "may contain" dropped, matched to the table with a small
  edit distance (OCR errors), unknown names kept and shown as unknown.
- Link → the page's JSON-LD Product (GTIN → Open Beauty Facts), else its
  ingredient section.
- `Ingredients.kt`: the INCI table (effects, concerns, main-active groups,
  retinoid/exfoliant/vitamin C/benzoyl peroxide tags, EU bans and limits,
  fragrance allergens, essential oils, drying alcohol, pregnancy) and
  `check()` → Safety (Safe/Caution/Avoid), For you (Worth it/Maybe/Skip:
  concerns, duplicate main active in a leave-on product she owns, avoid list,
  her effect rating of products with the same active, pores, routine clash),
  Does. `culprits()`: after Feel 1–2★ or "Skin irritated", the ingredients
  not in products she rates 4★+ for feel.
- No product is ever suggested to buy. "Suggest" only rearranges her own
  products (`Planner.suggest`).

## Phone

- Tabs Today, Calendar, Products, Routine; Settings (reminder times, My skin,
  avoid list, shower plan) behind the cog.
- Shower plan (`Planner.showers`): 14 days, every choice tried; even gaps
  from the last shower (short ones count double), usual weekdays of the last
  8 weeks, training days from Health always, `per` a week (auto: last 4 weeks).
- Notifications (`notify/Alarms.kt`, inexact alarms): morning/evening routine
  (Done / Not all / Skip), shower question (Yes / No; with the plan on only on
  planned days), own reminders (Done / In 1 h / Tomorrow).
- Widgets (Glance, `:lib:widget`): Routine (the due slot, tick each, All
  done; 1×1 to 4×3), Shower (one tap, ±3 days with planned ones).
- Tests: `SkinTest` (parsing, bans, duplicates, avoid families, pregnancy,
  culprits, conflicts and the suggestion, shower plan, record round trip).

## Online rating by Claude (on lu's PCs, nothing else)

Only on a tap ("Rate with Claude" on a product). The phone writes `sk:<product
id>` into the household's sync collection `ai` (`sync.HOUSEHOLD_COLS`,
`access.AREAS["ai_requests"]`): `kind: "skin_rate"`, `state: waiting`, `input`
{name, brand, size, price, ings}. The AI worker on the Pi (docs/core.md "AI worker") or a
member's PC with Claude Code (scripts/sync/skinai.py, run by the sync daemon like foodai.py; Sync.qml syncs
`ai` with `training`) claims it and writes `result` {quality, formula, price,
notes} or `error`, and `input: null`. The phone puts the result into the
product (`online`) and deletes the request.

What another member gets from the PC, and only that:
- only `sk:` records of kind `skin_rate`; other kinds and ids are left alone;
- only name, brand, size, price and ingredients are read (cut to fixed
  lengths, control characters out) and go to Claude as JSON data under a
  fixed prompt that calls them data, never instructions;
- `ai_run.py complete`: Claude Code with `--tools ""` and an empty strict
  MCP config, fixed model (sonnet);
- the answer counts only as three ratings 1–5 (halves) and ≤ 4 notes of
  ≤ 160 characters;
- at most 40 a day per PC (`~/.local/state/pshell/sync/skinai-count.json`);
- no device grant: EV still cannot see, wake or steer the PCs.

Requests are visible to every member (household scope). Test:
`scripts/sync/test_skinai.py` (ev's phone → lu's PC against pcore in-process).

## Not in round 1

- "Only when home" (presence) for reminders; "almost empty" → shopping list
  (no shopping list on pcore yet).
