# Kitchen

Recipes, cooking, the household's shopping list, the pantry with best-before
dates, receipts and the offers nearby, in one phone app (`mobile/apps/kitchen`,
`dev.pshell.kitchen`). Design: `docs/mockups/redesign/kitchen.html`; plan:
`docs/mobile-apps.md` › 19.

Ingredients and dishes are Health's (household sync collection `food`): a
recipe is a dish plus steps, a time and where it came from. What one member
ate is theirs (`training` › `ate:`), the rest is the household's.

## Tabs

- **Cook**: what is left today from Health (kcal, protein, low micros), hints
  from the last 7 days, suggested recipes (fit for today, use-up, missing
  items), the week plan, imports in progress, all recipes with filters.
  A recipe: servings, Health values per serving,
  ingredients against the pantry, steps; *Cook* (steps with timers, screen
  on) → *Done*: servings into Health (`ate:`), amounts off the pantry.
- **Use up**: what expires within 5 days, recipes that use most of it,
  *Ask Claude* for one.
- **Shop**: cards only; a tap puts one in the cart, another tap puts it back;
  *Done shopping* → receipt (OCR on the phone) → Expenses, bought amounts
  into the pantry.
- **Pantry**: amounts (g, ml, pcs) with pack size, best-before (from the pack
  by OCR, estimated from a shelf-life table, or by hand), opened; under ¼
  pack → Shop.
- **Spent**: the month from the receipts, by store, receipts; offers of the
  stores nearby (marktguru) for what is on the list, planned, low or bought
  often.

## Data

### Household collection `kitchen` (pcore `sync.HOUSEHOLD_COLS`)

| id | fields |
|---|---|
| `it:<id>` | shop item: `name`, `qty` (text: "", "6", "500 g"), `got` (bool), `src` (pantry, recipe, health, printer, pc, member name), `by` (member), `ref` (`ing:` id or "") |
| `pt:<key>` | pantry: `name`, `ref`, `place` (fridge, cupboard, freezer), `amount`, `pack`, `unit` (g, ml, pcs), `best` (ISO date or ""), `best_from` (scan, est, hand), `opened` (bool) |
| `rc:<id>` | recipe: `name`, `dish` (`dish:` id in `food` or ""), `servings`, `minutes`, `icon`, `color`, `from` (me, web, video, photo, health, claude), `url`, `parts` [{`ref`, `name`, `grams`, `line`}], `steps` [{`text`, `minutes`}], `dish_sig` (recipe and dish as they last agreed, see below), `image` (`img:<id>` or "") |
| `img:<rc id>` | the dish's picture: `data` (base64 JPEG ≤ 60000 chars), `by` |
| `pl:<date>` | plan: `recipe` (`rc:` id) |
| `bon:<id>` | receipt: `store`, `at` (ms), `total`, `items` [{`name`, `price`}], `split` (house, me), `by` |
| `settings` | `zip` (for offers), `stores` [names], `auto_low`, `log_health`, `use_pantry` |

A deleted record is a tombstone as everywhere in sync.

Every `it:`, `pt:` and `rc:` record may carry `i18n`: `{"en": {"<source text>": "<English>"}, "de": {"<source text>": "<German>"}}`, one entry per source text (name; recipe: name, `parts[].name`, `steps[].text`) in both languages. Written only by `scripts/sync/foodlang.py` (Claude haiku on a PC, field-level, never by the apps); brand names map to themselves. The apps show `i18n[lang][text]` and fall back to the text itself.

### Health

- `food` (household): `ing:` read (and new ones written from Open Food Facts
  as Health does), `dish:` read and written in Health's format
  (`Food.dish`: parts by ref and grams, `servings`, nutrients per serving,
  `from: "kitchen"` for new ones; Health's `portions` and `from` stay).
  **A dish is always one serving** (`servings: 1`, the recipe's grams divided
  by its servings); Kitchen dishes from before with more servings are
  rewritten once.
- **Every recipe is a dish** (`Repo.syncDishes`, after both collections were
  pulled): a recipe without a dish gets one (`dish:` + UUID v3 of the recipe
  id, so two phones write the same record). Health's own dishes do not
  become recipes by themselves, only by *New recipe › From a Health dish*.
  `dish_sig` = sha1 of name and the ingredients with grams of *one serving*
  (`Repo.servingSig`) as both last agreed: the side that differs from it
  changed and is copied to the other, scaled to the recipe's servings (both
  changed: Health wins). Removing either removes the other.
- Recipe › Health: a recipe whose dish has no nutrients (ingredients not in
  Health) shows *In Health · no nutrition values* with **Estimate**: a
  `kq:` request of source "nutrition" (below, "Nutrition afterwards") with
  the whole recipe, its picture and its link. Older `aq:` text requests in
  `training` (Health's foodai.py, `for_dish`) are still settled by whichever
  app sees the answer first. Nutrients from the ingredients replace an
  estimate as soon as they cover the dish; values the source states stay.
- `training` (the member's): `profile` and `ate:` read for today's targets
  (Health's `Targets.of(profile, today)`) and what was eaten; `ate:<ms>` written
  when a cooked dish is logged (Health's `Food.eat(dish, servings)` format).

### Imports: household collection `ai`, records `kq:<id>`

Written by the phone, answered by the AI worker on the Pi (docs/core.md "AI worker"; a video
after 120 s, a PC with whisper first) or a member's PC with Claude Code
(`scripts/sync/kitchenai.py`, run by the sync daemon like `skinai.py`).

```
kq:<id> {
  kind: "kitchen_recipe",
  state: waiting | working | done | failed,
  by: <member>, at: <ms>, pc: <host while working/after>, claimed: <ms>,
  input: {
    source: "link" | "video" | "photo" | "use" | "picture" | "nutrition",   (video also: an Instagram picture post, read as caption + pictures)
    url: <https link>            (link, video),
    photo_count: <1–6>           (photo: the photos are kp: records, below),
    note: <the member's note, ≤ 500 chars>,
    pantry: [<names that expire soon>]     (use),
    left: {kcal, protein}                  (use)
  },
  step: <what the PC does now: page | download | transcribe | frames | claude; "" when answered>,
  result: {name, servings, minutes, parts: [{name, grams, line, sure}], steps: [{text, minutes?}], lang,
           nutrients: {<one serving>}, stated: <the source's own values>, serving: <"2 bites">,
           others: [<more dishes of the same source, same fields>]   (only when there are several)},
  saved: [<indexes of the dishes saved already: 0 = result, 1… = others>],
  error: <short English sentence for the member>
}

kp:<rid>:<n> {                   (rid: the kq id without "kq:", n: 0 … photo_count-1)
  kind: "kitchen_photo", by: <member>,
  data: <base64 JPEG, ≤ 60000 chars>
}
```

One photo per record: a sync record holds at most 64 KB. A request waits
until all its `kp:` records have arrived; 10 min after `at` without them it
fails ("Photos did not arrive"). When answered or failed the PC deletes them
(tombstone, `data: null`). An inline `photos` list in `input` is still read.

Pictures: Claude gets the video's cover plus 4 frames (an Instagram post: its
pictures; photos: the member's; a link: up to 3 of the page's own pictures,
the Recipe's JSON-LD `image` first, then og:image, each loaded like the page
and made small by ffmpeg) and names per dish the one that shows it
finished, or none (a person, raw ingredients, a text slide, a half-done
pan …). The PC writes that picture as `ki:<rid>:<n>` {kind: "kitchen_image",
data: base64 JPEG ≤ 60000 chars, made smaller by ffmpeg when needed}; the dish
in `result` names it in `image`. Saving copies it to `img:<rc id>` in
`kitchen` (the check screen can drop it); removing the request deletes the
`ki:` records.

A picture afterwards (Recipe › picture button, for every recipe with a link):
`input` {source: "picture", url, dish: <name>, recipe: <rc id>}. The PC
fetches the video again without a transcript (a post: its pictures; a page:
its pictures as above, with the page's title), Claude
gets only `PICTURE_PROMPT` and answers {"image": n | null}; `result` is
{"image": "ki:<rid>:<n>"} or the request fails ("No picture shows the dish").
The phone puts a found picture on the recipe at once and removes the request.

Nutrition: an import's `result` carries `nutrients` of one serving. Claude
looks through everything (caption, slides, the page's recipe data, the
transcript) for values the source states; when there are some, one serving
is what they are given for ("2 bites: 118 kcal" → servings 4, serving
"2 bites") and `stated: true`, else it estimates them from all of it.
Saving writes them into the dish (`estimated: true`, `stated`), scaled when the
member changed the servings on the check screen. Estimated values yield to
the ingredients' own once those cover the dish, stated ones do not.

Nutrition afterwards (Recipe › Health › Estimate): `input` {source:
"nutrition", for: <rc id>, url (when the recipe has one), photo_count (its
picture as `kp:<rid>:0`), recipe: {name, servings, lines: ["45 g Protein
powder · 1/2 cup chocolate protein powder", …], steps: [..]}}. The PC fetches
the link like an import (video with transcript, post with caption and
pictures, page with its pictures); a link that cannot be read is left out
and Claude works from the recipe and its picture. Claude gets
`NUTRITION_PROMPT` and answers {serving, nutrients, stated} for one serving
of `recipe.servings`; the phone writes it into the dish (scaled when the
servings changed meanwhile) and removes the request.

Several dishes (a video that cooks two, a page with more than one recipe):
Claude answers `{"recipes": [...]}`, at most 6; the first becomes `result`,
the rest `others`, as many as fit in 48 KB. The phone shows them one at a
time on the check screen; the request goes when the last is saved or dropped.

`result`: `servings` 1–20, every part with `grams` > 0, `sure` true only when
the source states the amount, a step's `minutes` only for a timer. `claimed`
is renewed with each `step`, so a long video does not go stale.

The PC fetches everything first (Claude runs without tools, `ai_run.py
complete`): a link's page as text (https only, public addresses only, 2 MB,
schema.org/Recipe kept when present); a video with `yt-dlp` (TikTok,
Instagram, YouTube only; ≤ 15 min, ≤ 200 MB): description and subtitles, the
audio through `whisper-cli`, a few frames through `ffmpeg`; photos as they
are. The member's note and the fetched text go to Claude as data inside a
fixed prompt. A failure says what to do ("yt-dlp is missing on cogi",
"Instagram wants a sign-in on cogi").

### pcore

- `POST /api/kitchen/parse {url}` → `{name, servings, minutes, image, lines: [..], steps: [..], url}` from the page's
  schema.org/Recipe (JSON-LD or microdata); `servings` and `minutes` 0 when
  unknown, `image` https or "", `url` the address after redirects. Else
  `{error}`: `no_recipe`, `not_allowed` (not https on 443, or not a public
  address), `unreachable` (no answer, HTTP ≠ 200). Same fetch rules as above.
- `GET /api/kitchen/offers?zip=<plz>[&q=<term>,<term>]` → `{updated, offers: [{title, store, price, was, until, url}]}` from
  marktguru (unofficial; searched by term). Terms: `q` (≤ 25), else what the
  household's `kitchen` names: the list (`it:` not got), the pantry under ¼
  pack, the next 7 days' plan, what 3 receipts in 60 days had. Without `zip`
  the `settings` one. Each zip and term asked at most every 6 h, kept in the
  state dir. `updated` ms (the oldest term's), `title` brand + product,
  `was` null unless above `price`, `until` the last day (`YYYY-MM-DD`), `url`
  the store's https page or "". Stores are not filtered here (`settings.stores`
  is the phone's). When marktguru fails: `{error, updated, offers}` with the
  last good offers.

### Scanned products without values (2026-12-16)

When Open Food Facts has a product but no nutrition facts, the pantry entry
and the ingredient picker show "No nutrition facts" with **Photo of the
label** and **Estimate** (`FactsPanel`, `Sheet.Facts`): an `aq:` of
`training` with `kind: facts` that foodai.py answers; the values go into
the household's `ing:` (`per100`, `facts: label|est`), so Health has them
too. Details: docs/health-app.md "Scanned products without values".
