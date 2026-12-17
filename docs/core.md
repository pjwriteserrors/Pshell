# pshell-core

The base every pshell service on netcore (Raspberry Pi 4, 192.168.178.22) stands
on: one login, one list of devices and tokens, the services and their state,
the Pi's health and a guard over its memory. The NAS (docs/nas.md) is the first
service on it; later ones (push, flows, ai, …) get login, devices, limits and
the portal from here instead of building their own.

Parts (`part` tags as in docs/nas.md):

| part | where | what |
|---|---|---|
| server | `pcore/server/pshell_core/` | aiohttp + sqlite, port **8097**, host network |
| client | `pcore/client/pshell_core_client.py` | the one file a service imports to ask core who is calling |
| web | `pcore/web/` | the portal: login, services, devices, sessions, security, health, settings |
| nas | `nas/server/pshell_nas/auth.py` … | the NAS asks core, its own tables only as fallback |
| pc | `scripts/nas/` | nas.py also relays core (ops `core*`, events `core:*`) |
| shell | `core/services/Netcore.qml`, `core/views/netcore/` | Server page in settings, notifications, launcher |

## Layout on the Pi

- code `~/pshell-core` (rsync of `pcore/`), deployed by `pcore/deploy.sh` like the NAS
- state `/mnt/storage/pshell-core/`: `core.db`, `settings.json`, `services.json`,
  `keys/<service>.key` (0600, one per service that uses core auth), `health.db`
  is not separate – samples live in `core.db`
- compose project `pshell-core`, container `pshell-core`, image `pshell-core:latest`,
  `network_mode: host`, `restart: unless-stopped`, `mem_limit: 256m`,
  `memswap_limit: 256m`, `oom_score_adj: -200` (the guard must outlive what it guards),
  `ulimits: data: 268435456`, `MALLOC_ARENA_MAX: "2"`, `TZ: Europe/Berlin`
- mounts: `/mnt/storage/pshell-core:/state`, `/proc:/host/proc:ro`, `/sys:/host/sys:ro`,
  `/var/run/docker.sock:/var/run/docker.sock`, `/mnt/storage:/storage:ro` (disk usage only),
  code read-only as the NAS does it
- the NAS container gets `/mnt/storage/pshell-core/keys/nas.key:/run/core.key:ro` and
  env `CORE_URL=http://127.0.0.1:8097`
- python deps: aiohttp only (no Pillow etc.); base image `python:3.12-slim`
- reachable: home `http://192.168.178.22:8097`, VPN `http://10.8.0.1:8097` (wg-easy DNAT
  as for 8096; ufw `8097/tcp on eth0` and `from 172.16.0.0/12`)

## Identity

- **Cookie** `pshell_session` (HttpOnly, SameSite=Lax, Path=/, no Domain): cookies belong
  to the host, not the port, so one sign-in at `http://192.168.178.22:8097` is the
  sign-in of every service on `192.168.178.22:*` (and separately for `10.8.0.1`).
  Session ids stored as sha256. Lifetime `session_days` (setting, default 30), sliding.
- **CSRF**: every cookie-authenticated request that changes something carries `X-Pshell: 1`
  (as the NAS). Services keep enforcing that themselves.
- **Users**: name, scrypt hash (same format as the NAS: `scrypt$n$r$p$salt$digest`),
  role `admin|user`, TOTP secret (RFC 6238, same code as nas auth.py), created.
- **Devices**: id (`dev_` + 10 chars), name, kind `pc|laptop|phone|other`, token hash
  (sha256 of the whole token), scopes `{"<service>": [caps]}` plus `"core": [caps]`,
  mac, created, by, last_seen, last_ip, last_service. Tokens look `psh_<43 chars>`;
  imported NAS tokens (`nas_…`) keep working, only their hash is known.
  Core caps: `read` (state, health, services), `home` (steer the smart home: plugs on/off and their schedule, LED strips' state, follows and presets, washer, vacuum, scenes; an admin has it too), `admin` (everything below that needs admin).
- **Basic auth** (WebDAV, restic, Windows): `user = device id or device name, password = token`,
  or `user name + password` when the user has no TOTP. Checked by core through verify.
- **Login throttling**: 5 failures per (ip, name) in 10 min → locked 15 min (as the NAS).
- **Recent confirmation** ("sudo"): critical actions need the password (and TOTP if set)
  given in the last 5 minutes in this session: `POST /api/auth/confirm {password, code?}`.
  Critical: deleting a user, revoking the device you use, container stop/restart/pause,
  changing memory-guard actions, disabling TOTP, settings marked critical below. A device
  token with core `admin` cap counts as confirmed only when the request carries
  `X-Pshell-Confirmed: 1` and the shell asked the user first (the shell shows its own dialog).

## HTTP API (server)

All JSON. Errors `{error, code}` with a fitting status. `GET` needs a signed-in
user or a device with core `read`; changes need `admin` unless said.

### Session
- `POST /api/auth/login {name, password, code?}` → `{user}` + cookie; `{need: "totp"}` (401) when a code is missing
- `POST /api/auth/logout`
- `GET /api/auth/me` → `{user, device?, confirmed_until, session}` (any signed-in)
- `POST /api/auth/confirm {password, code?}` → `{confirmed_until}`
- `POST /api/auth/password {old, new}` (self)
- `POST /api/auth/totp/start` → `{secret, uri, svg}`; `POST /api/auth/totp/finish {code}`; `POST /api/auth/totp/off` (confirmed)
- `GET /login?next=<url>` serves the portal's login page; after login it goes to `next`
  only when `next` is `http(s)://<same host>:<a port in services.json>/…`.

### Verify (for services, not for browsers)
- `POST /api/verify` with header `X-Service-Key: <key of the service>` and
  `{service, cookie?, bearer?, basic?, ip, agent?}` → `{ok: true, kind: "user"|"device",
  name, id, role, caps: [caps for this service], core_caps, session?}` or `{ok: false, reason}`.
  A user's caps for a service: admin → every cap the service declares, user → the
  service's `user_caps`. A device's caps: its `scopes[service]`.
  Updates last_seen/last_ip/last_service of devices (at most once a minute per device).
  Failed Basic/bearer counts toward throttling with the given ip.
- `GET /api/verify/revoked?since=<ts>` (service key) → `{ids: [device ids revoked since], sessions: [hashes]}`:
  services cache verify results 30 s and drop these early.

### Users, devices, sharing (`pshell_core/access.py`)
One registry in code says what belongs to whom: `access.AREAS` (each area's class and where it
lives) and `access.ROUTES` (every HTTP route filed under a class; `tests/test_access.py` fails on a
route that is not). The classes:

| class | what | who |
|---|---|---|
| user | reminders and their triggers; own calendars, events, contacts, birthdays, gift ideas; todos, notes, reader texts and progress, video/music progress; health (watch, sleep, headache, water, screen time, workouts), training (plan, sessions, food log, Claude requests); qtrack, Teamwork, agents; expenses, subscriptions, customers; parcels, watches; mail, messages, identities, vault; AI chats, dictionary/translate history, rhymes, music library, playlists; streams, games, shelves, file tags, looks; own settings, sessions, sign-in history | the member and their devices only |
| household | the smart home (lights/WLED, vacuum, washer, scenes, Home Assistant), weather, the food database (ingredients, dishes; sync scope `household`), AI requests to the AI worker on the Pi or a member's PC (sync `ai`, household: only Skin's product ratings, skinai.py, and Kitchen's recipe imports, kitchenai.py); the kitchen (sync `kitchen`: shop list, pantry, recipes, plan, receipts; `/api/kitchen`); the user list (names, roles), service status, health | every member |
| shared | shared calendars (Baikal), expense groups, device grants | only who it was shared with |
| device | PCs, laptops, phones (status, wake, lock, remote, canvas, pairing), NAS access per device | the device's owner, and members it was granted to |
| admin | users and roles, passwords, devices' tokens/scopes/owner, services, docker, server settings, the security log, smart plugs, admin reads | admins |

- **Members.** Users have core caps `read` + `home` (admin: `read` + `admin`). A device counts as
  its member: `owner`, else the user who added it, else the only admin. Give every device an
  explicit owner – one without would belong to the admin and get the admin's reminders and data.
- **User data** is keyed by member everywhere (sync `owner`, reminders, watches, browse, vault, …);
  its events go `to={member}`. Nothing of one member reaches another member's lists, events or sync,
  the admin's neither. An admin reads it only through `GET /api/admin/users/<name>/<area>` (signed in
  as admin; areas: `GET /api/admin/areas`; `sync?col=&since=` for a collection), each read logged
  as `admin_read`. An admin never writes another member's data (every write goes to the caller's own).
- **Smart home**: every member and every device with core `home` steers it (`POST
  /api/devices/self` gives a member's own phone `read` + `home`). Smart plugs (`…/devices/<id>/power`,
  `…/schedule`) stay with admins and their devices.
- **Devices**: a member sees and steers their own. The owner may grant one device to another member:
  `view` (listed, power and canvas state) or `control` (also wake, cancel, commands, Moonlight pairing,
  canvas commands). An admin manages every device but steers only their own (and granted) ones.
  - `GET /api/devices/<id>/grants`, `POST {user, level: view|control}` (replaces),
    `DELETE /api/devices/<id>/grants?user=` or `/grants/<user>`: the owner signed in, or an admin;
    → `{grants: [{user, level, by, created}]}`; event `grants {device, user, level|null}` to owner and
    grantee; log `device_granted`, `device_ungranted`. core.db `grants(device_id, user, level, by,
    created)`; removing the device or the user drops theirs.
  - a grant covers core's routes for that device only, not the phone link (peers) nor its sync scope.
- **Events** about devices are cut per socket (`Hub.views`): `device` to who may see it and admins;
  `power`/`canvas`/`canvas_history` only with owned and granted devices (`power` entries with that socket's `access`); `power_pair`,
  `power_command`, `canvas_command` only to the device's owner (the target listens there); `login`
  only to that user; `login_failed`/`locked` to that user and admins (and their devices).

- `GET /api/users`, `POST /api/users {name, password, role}`, `PATCH /api/users/<name> {role?, password?}`,
  `DELETE /api/users/<name>` (confirmed; never the last admin)
- `GET /api/devices` → own and granted ones, each with `access` (own|control|view), `member`, scopes,
  last_seen, last_ip, last_service, online (seen < 2 min, or an events socket of it open); an admin gets all, others' with access `admin`;
  own ones (an admin: all) carry `grants: [{user, level, by, created}]`, granted ones do not
- `POST /api/devices {name, kind, scopes, mac?}` → `{device, token}` (token shown once)
- `PATCH /api/devices/<id> {name?, scopes?, mac?}`, `DELETE /api/devices/<id>` (revoke)
- `POST /api/devices/<id>/rotate` → `{token}` (new token, old one dead)
- `GET /api/sessions` (own; a device: its member's; others' via the admin view), `DELETE /api/sessions/<id>`, `POST /api/sessions/others/end`
- `GET /api/log?kind=&limit=` → login/security log: `login`, `login_failed`, `locked`, `logout`,
  `device_added`, `device_revoked`, `token_rotated`, `password_changed`, `totp_on`, `totp_off`,
  `user_added`, `user_removed`, `confirm`, `container_action`, `pressure`, `service_down`, `service_up`
  (`{at, kind, who, ip, detail}`), kept 90 days

- `POST /api/devices/self {name, kind}`: a signed-in member with a confirmed session (the base
  app right after the password) makes a device of their own (owner: them, core `read` + `home`); the token
  is shown once. A device cannot make another. With `adopt: <id>` (one of their own devices of that
  kind, e.g. the phone an older app already holds) no device is made: the app gets a further token of
  its own for that one (`device_tokens`, one per app; removing the device ends them all).

### Services
`services.json` (seeded on first start, edited in the portal):
```json
{"nas": {"title": "NAS", "icon": "folder", "port": 8096, "health": "/api/health", "container": "pshell-nas",
         "auth": "core", "caps": ["files", "worker", "admin"], "user_caps": ["files"], "path": "/",
         "shed": "pressure", "description": "Files, photos, backups"},
 "pihole": {"title": "Pi-hole", "icon": "shield", "port": 80, "path": "/admin/", "container": "pihole", "auth": "own", "critical": true},
 "homeassistant": {"title": "Home Assistant", "icon": "home", "port": 8123, "container": "homeassistant", "auth": "own"},
 "baikal": {"title": "Baikal", "icon": "calendar", "port": 8082, "container": "baikal-baikal-1", "auth": "own"},
 "wg-easy": {"title": "WireGuard", "icon": "vpn", "port": 51821, "container": "wg-easy", "auth": "own", "critical": true, "home_only": true},
 "webserver": {"title": "Webserver", "icon": "globe", "port": 8083, "container": "webserver", "auth": "own"},
 "thedatabase": {"title": "thedatabase", "icon": "database", "port": 8090, "container": "thedatabase", "auth": "own"}}
```
- `auth: "core"` services get a key in `keys/<name>.key` (created when missing, 0600, 32 bytes urlsafe).
- `shed`: what the guard may do with it under memory pressure: `"pressure"` (tell it, it pauses its
  background work), `"stop"` (stop the container; e.g. `pshell-nas-ollama`), `"never"` (default for `critical`).
- `GET /api/services` → each with `state` (`up|down|degraded|stopped|unknown`), `http` (status, ms),
  `container` (`{state, health, started, restarts, mem, mem_limit, cpu}` from the docker socket),
  `url` (built from the asking host), last change
- `PUT /api/services/<name> {…}` / `DELETE` (admin), `POST /api/services/<name>/action {action: restart|stop|start|pause|unpause}`
  (confirmed; `critical` services also need `{really: true}`; core never stops itself)
- health probe every 30 s (`GET http://127.0.0.1:<port><health or path>`, 3 s timeout); a change of
  state is logged and sent as an event; 3 failed probes = `down`

### Health and the memory guard
- every 30 s a sample from `/host/proc` and `/host/sys`: `mem_total, mem_available, swap_used,
  psi_some10, psi_full10` (`/proc/pressure/memory`), `load1/5/15`, `cpu` (%), `temp`
  (`/sys/class/thermal/thermal_zone0/temp`), `throttled` (`/sys/devices/platform/soc/soc:firmware/get_throttled`
  when readable, else null), `disk` for `/storage` (`used, total`), `uptime`, `containers` mem by name
- `GET /api/health` (public, no details: `{ok, version}`), `GET /api/health/now` → the last sample,
  `GET /api/health/history?hours=24` → samples (kept 7 days, minute averages after 1 day)
- the guard also looks every 5 s on its own (`CORE_GUARD_TICK`): memory, PSI and the fault rate
- **guard** levels from the newest sample: `ok`, `tight` (`mem_available < tight_mb` or
  `psi_some10 > tight_psi`), `critical` (`mem_available < critical_mb` or `psi_full10 > critical_psi`).
  On entering `tight`: `POST http://127.0.0.1:<port>/api/core/pressure {level}` with `X-Service-Key`
  to every `shed: pressure` service (the NAS pauses Pi tasks, indexing, faces until `ok` again).
  On `critical`: also stop every `shed: stop` container (when `guard_stop` is on); never touches
  `critical`/`never` ones. Back to `ok` after 2 minutes below the limits: `pressure {level: "ok"}`;
  stopped containers stay stopped (logged, shown, started by hand).
- `GET /api/guard` → `{level, since, actions: [{at, what}]}`

### Events (WebSocket `GET /api/events`, any user or device)
`{type, at, …}`: `login {who, ip, address}`, `login_failed {name, ip}`, `locked {name, ip}`,
`device {action: added|revoked|rotated|changed, device}`, `service {name, state, was}`,
`pressure {level, was, available_mb}`, `health {sample}` (every 30 s), `confirm_needed` is not an event.
First message after connecting: `{type: "hello", services, guard, health}`.
An event may go `to` some members only (`Hub.emit(kind, to={…})`, which returns the members it
reached): the member of a socket is the user, for a device its owner as for the calendar
(`calendar.member_of`). The expenses' and the reminders' events go that way.
A device without `read` (the phone's NAS token) gets an empty hello and only the events `to` its
member.
`{"op":"ping"}` → `{type: "pong"}`; from a device it also writes last_seen (at most once a minute).
`?quiet=1`: a presence socket (netcore's LinkService, open for good) – empty hello, no events, no heartbeat
from core; dropped after 180 s without a message. A device counts online while any of its sockets is open.
A device may also connect with `?token=<its token>` instead of the header (a WebSocket from a
browser or an app library that cannot set one). The sync, vault and peers events are `sync`,
`vault` and `peers` (see there); `contacts` see Contacts; `calendar {calendar}` see Calendar.

### Settings (`settings.json`, `GET /api/settings`, `PATCH /api/settings` admin)
| key | default | what |
|---|---|---|
| `session_days` | 30 | |
| `totp_required` | false | critical: users without TOTP are asked to set it up after login |
| `tight_mb` | 900 | |
| `critical_mb` | 450 | |
| `tight_psi` | 20 | `some avg10` % |
| `critical_psi` | 10 | `full avg10` % |
| `tight_faults` | 50 | major page faults per second, avg 15 s (`/proc/vmstat`): the sign a kernel without PSI (the Pi's) still gives |
| `critical_faults` | 250 | |
| `guard_stop` | true | critical: stop `shed: stop` containers at `critical` |
| `alerts.login_new_ip` | true | event + log when a user signs in from an address not seen before |
| `alerts.failed` | 3 | failures within 10 min that raise an alert event |
| `history_days` | 7 | |

### Calendar (Baikal, `pshell_core/calendar.py`)
Baikal's sqlite is mounted read-write at `/baikal` (`/mnt/storage/baikal/data/db`), its
`baikal.yaml` read from `/storage` (realm). Core makes Baikal accounts the way Baikal's
admin page does (user with Digest hash, principal with an e-mail – `<name>@pshell` when
none –, a calendar `default` and an address book) and keeps each member's DAV password
sealed with `keys/dav.key` (table `dav`), so a member's devices get the calendar from
their token alone.
- `GET /api/calendar/account` (user, or a device: the member who added it) →
  `{user, url, made, password}` or `{need: "password"}` for an account core did not make
- `POST /api/calendar/account {password}` – checked against the Digest hash, then kept
- `GET /api/calendar/members` → `[{name, email, display}]`: every core user, each with an
  account; sharing itself is CalDAV (`CS:share`, sharees as `mailto:<email>`)
- `GET|POST /api/calendar/backups`, `GET /api/calendar/backups/<name>` (admins and the
  devices of an admin): a copy of Baikal's sqlite every night after 3:00 (and at start
  when the last is older than a day) in `<state>/baikal-backups/`, 14 kept; the PC pulls
  the newest into `~/.local/share/pshell/baikal-backups/` (nas.py op `corebaikal`, 7 kept)
- the portal's page `/calendar` (`web/js/views/calendar.js`, `pshell_core/caldav.py`, as the
  member through Baikal at `CORE_BAIKAL_URL`, default `http://127.0.0.1:8082/dav.php`):
  `GET /api/calendar/calendars` → `{user, calendars: [{href, name, color, access, sharees,
  owner}], members}` or `{need: "password", user}`; `POST` `{name, color}`, `PATCH` `{href,
  name?, color?}`, `DELETE ?href=` (own ones in the member's home only; a shared one is left),
  `POST /api/calendar/share {href, email, name, mode: ""|read|write}`
- events (`pshell_core/ics.py`, the iCalendar part of scripts/nas/baikal.py): `GET
  /api/calendar/events?from=&to=` (≤ 100 days, every calendar, repeating ones unrolled by
  Baikal; local wall times), `GET /api/calendar/event?href=` (the series for the editor),
  `POST /api/calendar/event {calendar | href+etag, title, allDay, start, end, location, notes,
  repeat, reminder, rrule?, exdates?}` (an existing one edited in place; `rrule` an RRULE value
  passed through as it is – `""` none – and then instead of `repeat`, `exdates` the left-out
  repetitions as wall times or days, replacing the EXDATEs; both for a phone's calendar storage),
  `DELETE /api/calendar/event?href=&etag=`; every event and the series also carry `attendees:
  [{name, email, status}]` (ATTENDEE's CN, mailto, PARTSTAT in lower case: `accepted`,
  `declined`, `tentative`, `needs-action`, …) and `organizer: {name, email} | null`;
  `GET /api/calendar/objects?calendar=<href>[&since=YYYY-MM-DD]` → `{zone, objects: [{href,
  etag, uid, title, start, end, allDay, location, notes, reminder, cancelled, attendees,
  organizer, rrule, exdates, overrides: [{recurrence, …same fields}]}]}`: one calendar's events
  not unrolled (own calendars and the ones shared with the member), for the phone app's sync
  adapter;
  the page shows the month with every event, the picked day, a line of text as an event
  (`web/js/when.js`, the shell's parseText) and the editor
- Baikal's admin page stores a calendar's time zone as a bare name, and Sabre then answers
  every expanded REPORT of it with a 500 ("This parser only supports VCARD and VCALENDAR
  files"); core makes such values a VCALENDAR (`Baikal.heal`, at every account lookup and
  nightly). Main had it until 2026-11-17.
- devices have an `owner` (`PATCH /api/devices/<id> {owner}`); a device's member is its owner,
  else the user named in `by`, else the only admin
- changes (`calendar.Changes`, `calendar.follow`): Baikal's sync tokens (`calendars.synctoken`
  for every instance in `calendarinstances`, `addressbooks.synctoken`) are read every 20 s and
  right after core's own writes (event saved or deleted, calendar made, changed, deleted or
  shared). A token that moved, a calendar that came or went is `calendar {calendar: <href>}` to
  every member who has it – the owner and each sharee with the href of their own instance
  (`/dav.php/calendars/<member>/<uri>/`) –, whoever wrote: core, DAVx5, the shell, any CalDAV
  client. An address book that moved: the member's contacts are read again when core keeps them
  (Contacts emits `contacts` if the list differs), else `contacts {}` at once. The first look
  after start only takes note.
- tests: `tests/test_calendar.py` (with `PSHELL_BAIKAL_TEST_DB/CONFIG/URL` against a
  throwaway Baikal), `tests/test_calendar_sync.py` (guests, series with RRULE/EXDATE/changed
  repetitions, `rrule`/`exdates` written, the `calendar` and `contacts` events; Baikal's sqlite
  and a small CalDAV server faked)

### Contacts (`pshell_core/contacts.py`)
The member's address books in Baikal (CardDAV as the member, the DAV password core keeps;
the phone fills them with DAVx5 or the Calendar app), every book merged, one entry per vCard UID, by name.
Kept in memory for 10 minutes per member.
- `GET /api/contacts[?fresh=1]` (user, or a device: its member) → `{contacts: [{uid, name,
  birthday, phones: [], emails: [], org, gift_count}]}`; `uid` the vCard UID (the one DAVx5
  keeps on the phone; the file name when a card has none), `birthday` `YYYY-MM-DD`, `--MM-DD`
  (no year, also Apple's 1604) or `""`, `gift_count` the member's gift ideas for it
  Also (additive) `given`, `family` (N; `given` with the middle names), `phone_types` beside
  `phones` (`mobile`, `home`, `work`, `fax`, `pager`, `main`, `other` or `""`), `address` (the
  first ADR as one line: street, postcode city, region, country), `note`, `etag` (the card's)
- `GET /api/contacts/<uid>[?fresh=1]` → one contact plus `gifts: [watch]` (product watches
  with `for.contact` = uid); an unknown uid reads again once, then 404 `missing`
- `POST /api/contacts {given, family | name, birthday, phones, emails, org, address, note}` → the
  new contact (with `etag`): a vCard 3.0 with a new UID, `PUT <book>/<uid>.vcf` with
  `If-None-Match: *` into the member's `default` address book (else the first; none: 409
  `no_book`). A name (given, family, name) or `org` is needed (400). `birthday` `YYYY-MM-DD`,
  `--MM-DD` or `""` (anything else 400); `phones` strings or `{number, type}` (type `mobile`,
  `home`, `work`, `fax`, `pager`; others keep/leave the type), `emails` strings.
- `PATCH /api/contacts/<uid> {any of those, etag?}` → the contact: the card is read (GET), only
  the fields sent are replaced and every other line stays as it was (PHOTO, X-…, item groups and
  labels, other TELs; a number that stays keeps its line, a removed one takes its group's
  `X-ABLabel` along; the address replaces the first ADR and Apple's `X-ABADR` of its group);
  N keeps prefix and suffix, FN follows; REV is set. A year-less birthday is
  `BDAY;X-APPLE-OMIT-YEAR=1604:1604-MM-DD` in 3.0 (what DAVx5/Android and Apple read), `--MMDD`
  in a 4.0 card. `PUT` with `If-Match`; an `etag` sent that is no longer the card's, or Baikal's
  412, is 409 `changed` (`{contact}` read again)
- `DELETE /api/contacts/<uid>[?etag=]` (`If-Match`; 412 → 409 `changed`)
- after every write the contacts are read again: `contacts {}` to the member, the gift ideas
  follow (`Watches.link`; a deleted contact's ideas are `missing`)
- no DAV password kept: 409 `no_account` (`{user, need: "password"}`, give it with `POST
  /api/calendar/account`); Baikal not mounted 503 `baikal_missing`, DAV errors 502 `dav`
- every read hands the list to the watches (`Watches.link`): gift ideas follow their contact's
  name and birthday, and a free-text `for.name` that is exactly one contact's (any case) gets
  its `contact`. The hourly gifts check reads the contacts of every member with gift ideas
  first (cached; no Baikal account is made for that)
- events to the member: `contacts {}` when the list changed since the last read, and when an
  address book's sync token in Baikal moved (see Calendar › changes)
- tests: `tests/test_contacts.py` (Baikal's sqlite and a small CardDAV server with etags,
  If-Match/If-None-Match faked: create, edit keeping unknown lines, year-less birthday both ways,
  vCard 4.0, folding, delete, conflicts)

### Smart home (`pshell_core/smarthome.py`, `pshell_core/hass.py`)
The plain way to the smart home instead of Home Assistant's own UI: readings and devices,
no rooms, no rules. Tasmota plugs core talks to itself over their HTTP API
(`/cm?cmnd=Status 0`, `user`/`password` in the query when the plug has a web password);
every other device through Home Assistant's API, not reverse engineered. Each plug is read
every 10 s; offline after 3 misses (at once when it wants a password).
`<state>/smarthome.json` (0600): `{"devices": [{id: "sh_…", kind: "tasmota", host, name,
mac, added, user?, password?, x?, y?}], "nodes": [{id: "hn_…", device | name + icon, socket,
x, y, added}], "ha": {url, token}, "provider": {name, monthly, price, base, x, y}}`; the
plug passwords and the token never leave core.
- `GET /api/smarthome` (read) → `{devices: [{id, kind, host, name, mac, added, locked,
  online, seen, error: null|"unreachable"|"password", on, energy, reading: {power, voltage,
  current, factor, apparent, today, yesterday, total}, info: {firmware, hardware, hostname,
  rssi, signal, ssid, uptime, since}, x, y}], nodes: [node], ha: {configured, connected,
  error, url, version}}`; the plugs go out as event `smarthome {devices}` after every
  round, nodes and `ha` as `smarthome {nodes, ha}` (at most once a second when a state of a
  device on the canvas changes), everything after a change of the canvas
- `POST /api/smarthome/scan {subnet?}` (admin) → `{subnet, found: [{host, name, mac, locked,
  hardware, known}]}`: the Pi's /24 (or a private one of at most /22), all at once, ~4 s (a plug needs ~2.5 s for Status 0, chunked);
  a known plug (by mac) found at another address gets that address
- `POST /api/smarthome/devices {host, name?, user?, password?}` (admin; host a private IPv4)
  → `{device}`; 404 `not_found` when no Tasmota answers, 403 `password` when it wants its
  web password (not 401: that would send the portal to its login), 409 `exists`
- `PATCH /api/smarthome/devices/<id> {name?, host?, user?, password?}` (`password: ""` drops
  it), `DELETE /api/smarthome/devices/<id>`; log kind `smarthome_changed`
- `POST /api/smarthome/devices/<id>/power {on: true|false|"toggle"}` (admin) → `{device}`:
  Tasmota's `Power On|Off|Toggle`, `live.on` at once, event `smarthome {devices, provider}`;
  502 `unreachable`, 403 `password`
- schedule, kept on the device: `PUT /api/smarthome/devices/<id>/schedule {off_after?:
  minutes 1–1440 | null, off_at?: "HH:MM" | null, alert_above?: W 1–4000 | null}` (admin) →
  `{device}`; a key left out stays, `null` clears it. The device view has `schedule:
  {off_after, off_at, alert_above}` (nulls when unset) and `on_since` (epoch s it was seen
  going on, kept in smarthome.json; the first reading that finds it on counts; null while
  off). Checked after every reading: `off_after` switches it off n minutes after
  `on_since`; `off_at` once a day at that local time, only when it was on through that
  time (switched on after it, it stays on); `alert_above`: two readings in a row above n W
  make one notice `plug_alert` until it drops below n again
- notices for the phone (core has no push to it; the app polls or listens):
  `<state>/smarthome-notices.json`, the last 7 days, at most 200.
  `GET /api/smarthome/notices?since=<epoch>` (read) → `{notices: [{id: "nt_…", at, kind,
  title, text, node?, device?}]}`, newest first, only those after `since`; event
  `smarthome_notice {notice}`.

  | kind | title | text | from |
  |---|---|---|---|
  | `washer_done` | Washing machine done | the program (else the device's name); `node` | washer.watch, the same hook as reminders' `washer_done` |
  | `vacuum_care` | the note's first line ("Clean the sensors") | the vacuum's name; `node`, `ha` (the notification's id) | a new notification of Home Assistant for a vacuum on the canvas (not "cleanup_completed"), once per text |
  | `vacuum_stuck` | `<name>` is stuck | the vacuum's `error` attribute, else its `sensor.*_error`, else "Needs help"; `node` | a `vacuum.*` of a node going to `error` |
  | `print_done`, `print_failed` | Print finished / Print failed / Print stopped | the print's title (stopped, failed: `· at 40 %`) | core's printer session (printer.py); while it is not connected the activity's print (Scenes, "Print done") |
  | `plug_alert` | `<plug>` draws 1.9 kW | Above 1.5 kW; `device` | the plug's schedule |

- no lights of Home Assistant (decision 2026-12-09): it only collects the smart devices and
  serves the API; scenes hold strips and PCs only, `ha` entries of older scenes are dropped on load.
- `POST /api/smarthome/devices/<id>/calibrate {voltage?, power?} | {reset: true}` (admin):
  Tasmota's `VoltageSet <V>`, and with `power` (a resistive load of known watts, plug on)
  `PowerSet <W>` + `CurrentSet <W/V·1000 mA>`; 409 `no_load` when nothing draws power. The
  plug's `VoltageCal/PowerCal/CurrentCal` before the first calibration are kept in the
  device (`before`), `reset` writes them back; `calibrated` is the time of the last one
- energy and the provider: all plugs feed one provider card. `<state>/energy.json`
  (`{plugs: {id: {total, days: {"2026-11-19": kWh}}}}`, saved every 5 min and on stop)
  keeps what each plug used per day in core's local time (Europe/Berlin): the growth of
  the plug's own Total between two readings goes to the day of the second (a little less
  after a plug was unplugged counts 0, a big drop is a reset and starts again; seen for the
  first time, the plug's Today and Yesterday start its days). `provider` in
  `GET /api/smarthome` and in every round's event: `{name, monthly (€ a month), price (ct
  per kWh), base (€ a month), x, y, now (W), today, yesterday, month, last_month (kWh),
  forecast (kWh this month: so far / days known × days of the month, known from the
  first day with numbers), since, cost (so far: kWh × price + base for the part of the
  month gone), forecast_cost (forecast × price + base), difference (monthly −
  forecast_cost), days: [{day, kwh}] × 30, plugs: [{id, kwh}] this month}`. Only the
  plugs core has now count. With meter readings (`meter.py`), `forecast`, `cost` and
  `forecast_cost` are the whole home's (from the meter, the plugs in between), `home` the
  month's kWh so far, `rest` home minus plugs, and `meter: {readings: [{id, at, kwh, old?,
  used, per_day}] newest first, last, now (estimated reading), rate (kWh a day, last 28
  days), rest (kWh a day not on a plug), year: {from, to, kwh, so_far, cost, payments, paid,
  back (> 0 back payment, < 0 credit)}, months: [{month, kwh, part: past|now|future}]}`;
  `year_from` ("MM-DD", else the first reading's day), `changes: [{from, price?, base?}]`.
  The estimate after the last reading: the plugs since plus the rest of the home a day
  (meter minus plugs between readings ≥ 28 days apart); ahead the recent rate, shaped like
  the same time a year back when the readings reach that far. Once a month (from 9:00, no
  reading this month yet) a notice `meter_due` asks for one.
  - `PATCH /api/smarthome/provider {name?, monthly?, price?, base?, year_from?, from?}` (`home`: every member;
    `null`/`""` clears one; with `from` (YYYY-MM-DD) price and base are a new tariff from
    that day, both empty take it back; without, they edit the tariff in effect today); its
    place goes through the layout as id `provider`
  - `POST /api/smarthome/provider/readings {kwh, day? | at?, old?}` (`home`; a day's second
    reading replaces the first; lower than the one before without `old`, the replaced
    meter's last number: 409 `below`), `DELETE /api/smarthome/provider/readings/<id>`
- Home Assistant (`hass.py`): one WebSocket (`/api/websocket`, a long-lived token of a
  Home Assistant user), registries (`config/device_registry/list`,
  `config/entity_registry/list`), `get_states`, subscribed to `state_changed` and registry
  updates; reconnects after 5/10/30/60 s. Core runs with the host's network, so the
  default address is `http://127.0.0.1:8123`.
  - `PUT /api/smarthome/ha {url?, token}` (admin): tried first, kept only when it works;
    403 `token` (refused), 502 `unreachable`; `token` left out keeps the old one.
    `DELETE /api/smarthome/ha` forgets it
  - `GET /api/smarthome/ha/devices` (read; 409 `ha_offline`) → `{devices: [{id, name,
    manufacturer, model, icon, entities, available, head, added}]}`: no services, nothing
    disabled, nothing without entities. `head` is the entity that speaks for the device
    (`{id, name, state, unit, class, category, changed}`): vacuum, climate, … first; a
    device known by its name (printer, washer) by its status sensor
- the canvas: every plug is a node; a device of Home Assistant becomes one (`node`:
  `{id, device, socket, x, y, added, kind: "ha", view: {id, known, name, manufacturer,
  model, icon, entities, available, head}}`), and so does a device of the user's own
  that Home Assistant does not know (`device: null, kind: "own", view: {name, icon}`;
  works without Home Assistant), `socket` the plug it hangs on (one per
  device, many devices per plug; a plug that goes takes its sockets along)
  - `POST /api/smarthome/nodes {device, at: [x, y], socket?}` (admin) → `{node}`; 404
    when Home Assistant has no such device, 409 `exists`; `{name, icon?, at, socket?}`
    for an own one (icon an icon name, `devices` when left out)
  - `GET /api/smarthome/nodes/<id>` (read) → the node with `view.list`: all entities a
    person cares about (not hidden, not disabled), the device's own first
  - `PATCH /api/smarthome/nodes/<id> {socket?: id|null, at?, name?, icon?}` (name and
    icon only for own ones), `DELETE …` (admin)
  - `PUT /api/smarthome/layout {positions: {id: [x, y]}}` (admin): plugs and nodes alike
- the portal's page `/smarthome` (`web/js/views/smarthome.js` and
  `smarthome-canvas.js`): a board that pans (drag, touchpad) and zooms (wheel, pinch);
  plugs as circles with their watts, devices as cards, a cable from a plug to each of its
  devices (moving dashes while the plug draws power). The provider is not a node: it sits
  in a notch cut into the top of the board (the outline is an SVG path, the nodes are
  clipped to it) and a cable runs from the notch into the top of every plug. In the
  notch: name and watts now, Forecast (the month's cost, big), So far, the payment and
  how far the forecast is above (+, red) or below it (−, green), 30 days as bars; on a
  phone only the forecast and the payment. A click opens it: the same plus last month,
  each plug's share of the month in kWh and €, and the fields Name / Monthly payment /
  Price (ct/kWh) / Base fee (€/month), saved on change. Without a price it counts in kWh. A node is dragged like a shelf card
  (`ShelfCard.qml`: Qt's SpringAnimation 4.2/0.52/0.7 in 16 ms steps, leaning up to 4°,
  700 ms to settle); around it the board is loose – nodes that overlap push apart, a taut
  cable pulls the device after its plug (a plug hardly gives way) – and where everything
  came to rest is saved. A click opens a node (a plug: now, today, yesterday, total,
  voltage, current, factor, Wi-Fi, firmware and its menu with Rename… / Address… / Web
  password… / Calibrate… / Undo calibration / Remove…; a device: its socket and
  entities). A device comes onto the board by a cable pulled out of a plug's socket and
  let go on empty space, a double click on the board, or Add → Device…; a dialog lists the
  devices of Home Assistant with "Own device" (name + one of 16 icons) on top; without
  Home Assistant it is that form, with a way to connect it. A cable let go on
  a device plugs it in; right click on a device or on a cable for Socket / Unplug / Take
  off (own ones also Rename… / Icon). Dialogs here move by their head the same way the nodes do
- a robot vacuum (a device of Home Assistant with a `vacuum.` entity; its node's view
  has `ui: "vacuum"`) has a page of its own, `/smarthome/<node>` (`pshell_core/vacuum.py`,
  `web/js/views/vacuum.js`, `web/css/vacuum.css`; built for the dreame_vacuum integration):
  - `GET /api/smarthome/nodes/<id>/vacuum` (read) → `{node, vacuum, slug, entities}`:
    every entity of the device and the helpers named after it
    (`input_boolean.<slug>_…`, automations with the slug in their id) by a short key
    (`select.connor_suction_level` → `select.suction_level`, the vacuum → `vacuum`), each
    `{id, s: state, a: attributes without pictures and tokens, c: category, t, off?}`;
    cameras without attributes
  - `GET …/vacuum/map` (read) → `{map}` from `camera.<slug>_map_data` (it must be enabled
    in Home Assistant): core fetches the PNG over `/api/camera_proxy` with the token and
    reads the ValetudoMap in its zTXt chunk; out go `walls`, `rooms` (`{id, name, runs,
    order, icon, label}`) as runs `[x, y, length, …]` of map pixels (`pixel` cm each),
    `bounds`, `robot`, `charger`, `path`, `obstacles` and no-go `zones` from the map
    camera's attributes (robot mm → map pixels). Kept until the camera's state moves on
    (while the vacuum is `cleaning`/`returning` at most `LIVE_AGE` 3 s; the app and the
    portal ask again every 3 s while the robot drives)
  - notes: Home Assistant's notifications (hass.py keeps them through
    `persistent_notification/subscribe`) whose id is `dreame_vacuum_<mac>_<kind>`, matched
    by the device's MAC (else its name as title, else the only vacuum): `notes` in the GET
    above (`[{id, kind, title, text, at}]`, markdown made plain), event `vacuum_notes {node,
    notes}`, the titles as `care` in the node's view (Home's card);
    `POST …/vacuum/dismiss {id}` (home) → `persistent_notification.dismiss`
  - `POST …/vacuum/call {service, entity?, data?}` (admin): `vacuum.*` and the
    dreame_vacuum services that clean (segment, zone, spot, go to, remote control step)
    go to the vacuum itself; `select`, `switch`, `number`, `button`, `time` and the
    helpers only to an entity of this device; data is plain JSON, small. The robot's
    services take its own mm: ((x·pixel − size/2)·10, (size/2 − y·pixel)·10)
  - live: hass.py sends the changed entities of nodes as event `hass` (`{states:
    {entity_id: …}}`, at most once a second); the page fetches the map again when
    `camera.<slug>_map_data` moves on (at most every 2.5 s)
  - the page: a head that hangs from the top (its top corners curve out like the shell's
    bar, Fillet.qml) with the robot (battery ring, state colour, brushes and lidar move
    while it cleans), what it does now, area, time, room, Wi-Fi, the progress, and buttons
    that grow and shrink with the state (Clean all / Clean n rooms / Clean zone / Go here,
    Pause, Resume, Stop, Station, Clear). The map (rooms drawn from their pixel runs and
    softened by an SVG filter, walls, the cleaned band and path drawing themselves in,
    robot, charger, obstacles; wheel zoom, drag, double click) with its tools in a notch
    cut into the card's top: Rooms (tap rooms or their labels; numbered, the order chips
    below drag), Zone (draw a box, ×1–3), Point, Drive (a joystick, one step every
    300 ms). Mode: All rooms / Per room (`switch.customized_cleaning`; per room each
    room's mode, suction, water and passes, a row lights its room on the map), CleanGenius.
    Station (tanks, bag, pads; washing, drying with its progress, emptying), Runs (the
    cleaning history as bars, blocked rooms in orange, the most blocked room, totals, the
    daily schedule helper), Care (hold a part 0.9 s to reset it). Below, small and folded:
    Cleaning, Station, Obstacles & camera, Quiet hours & charging, Voice, Map, Device
  - the sidebar lists such devices under Smart home (with a dot while they work: the
    node view's `busy`); a click on one on the board grows into the page (a view
    transition from the card to the head)
- a washing machine of the hOn integration (its device's identifiers are `["hon", mac,
  "WM"]`; `ui: "washer"`, icon `washing_machine`) has one too (`pshell_core/washer.py`,
  `web/js/views/washer.js`, `web/css/washer.css`):
  - `GET /api/smarthome/nodes/<id>/washer` (read) → `{node, slug, roles, entities,
    presets, runs}`: entities by short key as above (the slug is what all of the
    device's entity ids start with: `washing_machine`; its helpers, like
    `input_boolean.washing_machine_notifications`, come along and are followed live);
    `roles` says which select holds the programs, the spin and the temperature (hOn
    calls them `select`, `select_2`, `select_3`) and which sensors are phase, mode,
    remaining time, remote control. `runs`: the finished runs of the last 30 days from
    Home Assistant's history of the program phase (prPhase 1, 2, 9, 12–16, 25–27 wash,
    4–6, 17, 18 rinse, 3, 11 spin), `{start, end, program, phases: [wash, rinse, spin]
    minutes, temp, spin}`, newest first, at most 12, read again when the phase moves on
  - `POST …/washer/start {program, options}` (admin): `hon.start_program` on the
    program select with the program (one of its options) and options of a short list
    (`temp`, `spinSpeed`, `delayTime` ≤ 1440, `dirtyLevel`, `prewash`, `hygiene`,
    `anticrease`, `acquaplus`, `extraRinse1`–`3`, `goodNight`) as the Python literal hOn
    reads. The machine refuses it while its remote control is off
  - `POST …/washer/stop` (admin): `hon.turn_off` with the device; `POST …/washer/call
    {service, entity, data}` (admin): select, number, button, switch, input_boolean of
    this device only
  - `PUT …/washer/presets {presets}` (admin): at most 40 `{id, name, program, temp, spin,
    soil, prewash, rinse (0–3), hygiene, anticrease, acquaplus, goodnight}`, kept on the
    node in smarthome.json; the program must be one of the machine's. Event `washer`
    `{node, presets}` tells the other pages
  - the page: the same hanging head with a drum (water level, laundry tumbling, bubbles;
    spinning fast and blurred with the body rumbling; a check when done), what it does
    (Washing / Rinsing / Spinning, paused, starts at, done), left, ends, water and drum,
    the phases as bars, and one button: Start (a lock while the remote control is off or
    the machine is off), Hold to stop (0.9 s) while it works. Programs in a card with its
    categories in a notch (Recent, Presets, Everyday, Quick, Delicate, Hygiene, Stains,
    Sport, Home, Steps; a search); hOn's 142 keys fold into families with their steam and
    length variants (`iot_wash_rapid_14…59`, `…_steam`). The setup: variant, temperature,
    spin, soil, options (extra rinse counts to 3), steam, and when it should be done (the
    next 24 h, the run dragged in 30 min steps). How long it takes comes from its own runs,
    else from its name, else a rough guess (≈). Save (a star) names the settings as a
    preset; a preset's ⋮ renames it, takes the current settings or deletes it; they
    drag into order. Runs as bars per phase, the program count, the average, the
    favourite, the last 14 days; the device below (done alert, remote, night wash,
    fetch programs and settings)
- tests: `tests/test_smarthome.py` (a fake plug on 127.0.0.1, slow and chunked like a
  real one; switching, schedule, the alert and its notice), `tests/test_hass.py` (a fake
  Home Assistant WebSocket: tokens, devices, nodes, sockets, layout, a state change,
  reconnect; lights without strips, switching them, event `lights`, a stuck vacuum's notice), `tests/test_vacuum.py` (entities by
  short key, the map out of a PNG and its cache, allowed and refused services, event
  `hass`), `tests/test_washer.py` (roles, runs out of a history, start options, stop,
  settings, presets, busy and the helper live)

#### LED strips (`pshell_core/wled.py`)

WLED strips are nodes with `wled: {host, mac}`. Find and add them like plugs: the
search (`POST /api/smarthome/scan`) asks `/json/info` too. A strip's host follows DHCP
by its MAC. `node.socket` names the plug it hangs on (watts, kWh). Core keeps one
WebSocket per strip (`/ws`; it falls back to polling `/json/si`) and sends event `wled`
with `{node, state, info}`.

- API:

  | Method | Path | Does |
  |---|---|---|
  | POST | `/api/smarthome/wled` | add a strip: `{host, name, at?, socket?}` |
  | POST | `/api/smarthome/wled/identify` | blink a strip that is not added yet: `{host}` |
  | GET | `/api/smarthome/wled/shell` | the shell's list: `{strips: [{id, name, host, view, sources, socket}], sources}` |
  | POST | `/api/smarthome/signals` | a shell source's state: `{source, active?, state?, progress?, color?, colors?, ttl?}` (shell sources only) |
  | GET | `/api/smarthome/nodes/{id}/wled` | state, info, effects, palettes, presets, links, sources, layer, used |
  | POST | `…/wled/state` | partial WLED state; setting `fx`/`col`/`pal`/`ps` drops the base; a seg's `fx` is counted |
  | PUT | `…/wled/links` | `{base?, on?, opts?}` |
  | POST | `…/wled/presets` | `{save: {id?, name}}` or `{delete: id}` |
  | GET, PATCH | `…/wled/config` | settings by short key: count, maxpwr, ledma, type, order, pin, rev, boot_ps, boot_on, boot_bri, transition, gamma, name, send, recv |
  | POST | `…/wled/restart`, `…/wled/identify` | |
  | GET | `…/wled/live` | the LEDs' colours now |

- Presets of the shell and the server (`SOURCES`): a strip picks them. There are three
  kinds:
  - Base, one per strip: music, screen colours, games, wallpaper colours, power use.
  - Shows, which lie over the base, highest priority wins: notifications, calendar,
    reminders, server, microphone muted, remote PCs, printer (the Kobra S1 of
    Printer.qml), washing machine, vacuum, downloads.
  - Acts, which happen once: sunrise and evening (a time and days in `opts`), and off
    with the PC.

  Core takes a snapshot of the strip's own state before the first layer and puts it
  back after the last. When someone changes the strip by hand, the shown source is held
  until its signal goes away.
- By hand on the LAN: the phone talks to a strip itself at home (WLED's WebSocket and
  JSON API); core still hears every change on its `/ws`. A change of the main segment's
  `fx`, `col`, `pal` or a new preset (`ps` ≥ 1) that comes more than `OWN` (1.5 s) after
  core's own last send to that strip is by hand: the same as `…/wled/state` (the shown
  layer is held, the base ends). Brightness and on/off alone are no new look.
- Effect counts: every `fx` set through `…/wled/state` (the main segment's first) and
  every new `fx` by hand on the LAN counts; kept on the node as `fx_used: {fx: n}`
  (smarthome.json, saved 5 s later). `used: [{fx, n}]` in the page's data, most first,
  top 12.
- Signals: core's own come from the hub (reminders, services and guard,
  power, hass states of washer and vacuum, plug watts). The shell's come through
  `/api/smarthome/signals`. Music and screen are only a claim (`{"realtime": true}`):
  `scripts/wled/wled_live.py` draws them as WLED realtime UDP (DRGB/DNRGB, port 21324,
  2 s timeout). The shell renews them every minute with a ttl of 120 s.
- shell: `core/services/Wled.qml` (plugin `wled`) and the settings page "LED strips". It
  shows every strip core has, as soon as it is added, with on/off, brightness, the
  WLED presets and the presets of the shell and the server.
- portal: `/smarthome/leds` (all strips, one sidebar entry "LED strips" with lit/total)
  and `/smarthome/<node>` (`js/views/wled.js`, `wled-fx.js`, `css/wled.css`).
- tests: `tests/test_wled.py` (a fake WLED with HTTP, WebSocket and live colours:
  search, add, control, presets, config, layers and snapshot, holding by hand, the
  shell list, off with the PC, effect counts, a change pushed over the WebSocket as by hand)

#### 3D printer (`pshell_core/printer.py`)

The Kobra S1's state belongs to core, not to a PC: core keeps one MQTT session
with it all the time (LAN mode: `:18910/info`, signed `POST /ctrl`, AES-CBC
credentials, MQTT 3.1.1 over TLS on `:9883`, spoken by hand as
`scripts/printer/kobra.py` does; AES in pure Python, the image has aiohttp
only). The PC that slices and sends jobs keeps its own session; the broker
takes both with the same credentials (tried 2026-12-15).

- found by itself: the Pi's /24 is searched for `:18910/info` with
  `deviceType: fdm`; again after 5 failed connects (DHCP), at most every
  10 min. State `<state>/printer.json` `{address}`. `PCORE_PRINTER_FIND=0`
  switches the search off (the tests).
- `GET /api/smarthome/printer` (read) → `{configured, address, online, error,
  name, firmware, status, printing, paused, progress (0…1), layer, layers,
  secondsLeft, printingTitle, printingFile, nozzle, nozzleTarget, bed,
  bedTarget, speed, fan, light, cameraUrl, ace: {loaded, humidity, temp,
  drying, dryTarget, dryLeft, dryDuration} | null, slots: [{slot, index, type,
  color, percent, sku}], dryPresets}`: the PC's phone topic `printer` without
  jobs, camera and statistics. Also `printer` in `GET /api/smarthome`; event
  `printer` with the same, at most one a second.
- `GET /api/smarthome/printer/camera` (read): the printer's FLV (`cameraUrl`)
  passed through, so the phone has it at home and through the VPN alike. Core
  sends `video/startCapture` for the first viewer and `stopCapture` 10 s after
  the last (`camera` in the state: somebody watches); 409 while offline, 504
  when the camera does not answer within 10 s.
- `PUT /api/smarthome/printer {address}` (admin): a private IPv4, `""` searches again.
- `POST /api/smarthome/printer/<action>` (home): `pause`, `resume`, `stop`
  (400 while nothing prints), `light {on}`, `speed {mode: 1|2|3}`,
  `dry {preset: "PLA"…}` / `dry {on: false}`, `refresh`; 409 while offline.
- a print that ends: notice `print_done` / `print_failed` and event
  `printer_ended {result, name}`.
- the shell takes core's address while it has none or its own does not
  answer (`Printer.qml` `adoptAddress`); the phone's Smart Home app shows
  core's state, steers and watches the camera through core; only the jobs
  (files and the slicer live on the PC) come through the PC.
- tests: `tests/test_printer.py` (a fake printer: handshake, MQTT, actions,
  rights, the notice, the address).

#### Filament (`pshell_core/filament.py`)

The spools at home and what each print takes of them; beside the printer, so
the shell, the phone and the portal see one stock. One spool in the printer
at a time (no ACE). State `<state>/filament.json`; event `filament` with the
view, `filament_low {spool}`.

- `GET /api/smarthome/filament` (read) → `{spools, loaded, brands: {brand:
  tare}, settings, stock: {grams, value, count}, plan, prints}`. A spool:
  `{id, material ("PLA Matte"), base ("PLA"), colour "#rrggbb", name, brand,
  net, left (live while it prints), tare, price, profile, opened, dried
  (YYYY-MM-DD | null), note, created, weighed (ms), log: [{at, kind:
  print|weigh|edit, grams (−taken), name?}], percent (0…1), value (€ left),
  loaded, low, empty, dry (open longer than its material keeps), fits: [job
  names that fit]}`. `settings`: `{low (g, 100), buffer (g, 15), warn (min,
  10), pauseBy ("core" | "gcode"), kwh (€, .32), plug (smart home device id
  of the printer's plug, ""), dryDays}`. `prints` (last 60): `{name, started,
  ended, result, grams, spools: [{spool, grams, colour}], cost, kwh, power}`.
- `POST …/spools {material, colour, name, brand, net, left?, tare?, price,
  profile, opened, dried, note, count?}` → the view and `made: [ids]`;
  `PATCH …/spools/<id>` (any of these), `DELETE …/spools/<id>`;
  `POST …/spools/<id>/weigh {gross, tare?}`: left = gross − tare (the
  spool's, else its brand's; a tare given is kept for the brand).
- `POST …/load {id, resume?}`: the spool now in the printer ("" none); while
  a swap waits it is the spool the print goes on with (`resume` resumes).
- `PATCH …/settings`, `PUT …/jobs {jobs: [{name, grams, material}]}` (the
  PC's jobs, for `fits`).
- `POST …/forecast {layers: [g up to the end of each layer], seconds: [s],
  segments?: [{spool, from, then?: [spool…]}], buffer?}` → `{segments: [{spool,
  from, to, grams, kind: start|swap|change, missing?}], swaps: [{layer,
  seconds, spool, change?}], short (g nobody covers), grams, seconds, layers,
  cost}`. `segments` default to the loaded spool from layer 1; more entries
  are colour changes by height. A spool that runs out (minus `buffer`) is
  followed from the next layer by `then`, else the stock's spool of the same
  material and colour (the smallest that is enough).
- `POST …/plan {file, name, layers, seconds, segments?}` (home; the PC as it
  starts a print) keeps the forecast as the running plan (`plan`: `{file,
  name, layer, layers, grams, segments, swaps: [… secondsAhead, at (ms),
  done], waiting: {layer, spool, since} | null, started, pauseBy}`);
  `DELETE …/plan`. Core follows the printer's layer: notice `spool_swap_soon`
  `warn` minutes ahead; with pauseBy "core" it pauses the printer once the
  swap's layer begins and gives notice `spool_swap` ("Printer paused · load
  X"); with "gcode" the PC wrote `M600` into the G-code (`print` settings
  `pauses`) and core takes the printer's pause as the swap. `POST …/swap
  {spool?}`: pause now, go on with that spool from the next layer.
- the end takes off what was printed per spool (a stopped or failed print up
  to its layer), logs it and the cost (filament, and the plug's kWh × `kwh`);
  a spool that drops under `low` gives notice `filament_low` once.
- PC: `scripts/printer/gcode.py` `curve()` (Orca's `M73 R` for the time) and
  `add_pauses()`; daemon command `curve {id}` → event `curve {id, layers,
  seconds}` (kept as the job's `curve.json`).
- shell: `core/services/Filament.qml` and the printer panel's Filament page,
  the spool and forecast before a print, the swap while it prints, the
  notices as notifications, a task for a low spool, the swap and the end in
  the calendar, `>fil` (docs/printer.md "Filament").
- tests: `tests/test_filament.py` (the fake printer of test_printer.py).
- untested on the real printer: whether the Kobra S1 takes `M600`; pauseBy
  "core" is the default.

#### Scenes (`pshell_core/scenes.py`)

A named set of lights applied at once: WLED strips, lights of Home Assistant, the
OpenRGB lighting of a PC (its shell sets it). Household-wide; `<state>/scenes.json`
`{scenes, layers, auto, seen}`.

- scene: `{id: "sc_…", name (≤ 40), icon, lights: [light] (≤ 40, each light once), when:
  {time: {from: "HH:MM"|"sunset", to: "HH:MM", days: [0–6, Monday 0]} | null, series: null
  | "any" | [keys], games: null | "any" | [keys]}, back, created, changed}`; at most 60.
  `days` left out or empty: every day.
- light: `{kind: "wled", node, on, bri?, col?: [[r, g, b]] ≤ 3, fx?, sx?, ix?, pal?, ps?,
  follow: base source | null}` | `{kind:
  "pc", pc: core device id (kind pc/laptop), mode: "wallpaper"|"live"|"off"}`. Unknown
  nodes and PCs are 404 `missing`.
- API:

  | Method | Path | Does |
  |---|---|---|
  | GET | `/api/smarthome/scenes` | `{scenes, active: [ids], sunset: "HH:MM"\|null}` (read) |
  | POST | `/api/smarthome/scenes` | a new scene → `{scene}` (admin) |
  | PUT | `/api/smarthome/scenes/{id}` | change some keys → `{scene}` |
  | DELETE | `/api/smarthome/scenes/{id}` | ends it (going back) and deletes it |
  | PUT | `/api/smarthome/scenes/order` | `{ids}` |
  | POST | `/api/smarthome/scenes/{id}/apply` | `{}` applies, `{off: true}` ends it → `{ok}` |
  | GET | `/api/smarthome/scenes/capture` | `{lights}`: every online strip, available light and reported PC lighting as now (read) |
  | POST | `/api/smarthome/activity` | what this PC plays (read; below) |
  | GET | `/api/smarthome/activity` | `{series, game, print, lighting: {pc: mode}}` (read) |

  Event `scenes {scenes, active}` after every change and when one starts or ends; event
  `lighting {pc, mode}` for a PC's lighting.
- applying: a strip gets `on`, `bri` and seg 0's `col/fx/sx/ix/pal` (or `ps`) through
  `Strips.send`, as by hand (the shown layer held, the base ends); `follow` sets
  `links.base` like `PUT …/wled/links`; `on: false` only switches it off. A PC through
  event `lighting`.
- layers: every light keeps a stack of the scenes on it, oldest first, with what it was
  before each (`snap`, only with `back`: a strip's `snapshot_of` and base, a PC's last reported mode). Ending the top one puts
  its snapshot back; ending one further down hands its snapshot to the one above, which
  then goes back to what was there before both. Applied again, a scene keeps its first
  snapshot. A scene applied by hand stays active until it is ended or another one covers
  all its lights.
- triggers (a loop every 20 s and at once on activity): with neither series nor games a
  scene starts when its time window begins and ends when it closes; with series and/or
  games it starts when a matching episode or game begins to play (inside the window when
  `time` is set) and ends when it stops (or the window closes). Starts and ends are
  edges: a scene made or changed while its trigger holds waits for the next start; one
  ended by hand does not start again until its trigger began anew. Only scenes their
  trigger started end by it, going back with `back`. A window whose `to` is before its
  `from` runs past midnight and belongs to the day it starts on. Matching: `"any"` every
  series (live streams too) or game, a list its keys; the key `live` in `series` stands
  for any live stream.
- sunset: computed here (NOAA) for `zone.home`'s latitude/longitude of Home Assistant;
  until that is known the middle of Germany (51.16, 10.45).
- activity: `POST /api/smarthome/activity {series?: {key, name, title?, live?} | null, game?:
  {key, name} | null, print?: {state: "printing"|"done"|"failed"|null, title}, lighting?:
  {mode}}`, per PC (the device behind the request): a part given replaces that part,
  null drops it; series, game and print expire 150 s after their last post (the shell
  posts on every change and every minute while something plays), lighting stays. `GET`
  gives the newest part of any PC with `pc`, and `lighting` per PC. A print that reaches
  `done` or `failed` (not the same title and state as the last one told) makes a notice.
  Keys are the record ids the phone sees: a series `se:<series id>` of the `streams`
  collection (docs/streams-app.md; `live` for a live stream of no series), a game
  `g:<host>:<game id>` of the `games` collection (scripts/games.py `export_records`).
- shell: `core/services/HomeActivity.qml` posts the activity (Streams' player or mpv,
  Games.running, Printer and its end, Lighting's mode: the one most OpenRGB devices
  have) and sets every OpenRGB device to the mode of a `lighting` event for its own
  device id (`Netcore.me.device.id`).
- tests: `tests/test_scenes.py` (windows past midnight, days, sunset, matching, layers
  and their order, activity; and through core with a fake WLED, Home Assistant and PC:
  a scene with an episode and back, one by hand that follows a base, replacing, capture,
  order, delete, print notices)

### Remote power (`pshell_core/power.py`)

The PCs and laptops among the devices (`kind` pc/laptop), on or off, and waking one
all the way into a stream.

- looking: every 10 s (2 s while a wake runs) each device with a mac or a `last_ip`:
  address from the ARP table by mac (core runs in the host network), else `last_ip`;
  a TCP knock on 22, 9, 445, 3389 – an answer *or a refusal* means up, only silence
  is off – and on Sunshine's 47989 (`stream`). A fresh session report counts as on.
- `GET /api/power` (read) → the caller's own and granted PCs: `{devices: [{id, name, kind, mac, ip, online, since,
  last_seen, session, user, stream, host, waking, ticket, access}]}`; event `power {devices}`
  on every change (cut per member).
- `POST /api/power/{id}/wake {login, stream}` (`control` on the PC) → magic packet to
  255.255.255.255 and the device's /24 broadcast (ports 9, 7) plus a ticket in memory
  (15 min) with what the woken PC should do; `DELETE` forgets wake and ticket.
- the woken PC, as its own device: `GET /api/power/ticket` peeks, `POST
  /api/power/boot` takes it (signing in is used up, a stream wish stays for the
  session). Its root helper `scripts/remote/remote.py greeter`
  (`system/install-remote-login.sh`, unit `pshell-remote.service`) asks while nobody
  is signed in, writes `/etc/sddm.conf.d/zz-pshell-remote.conf` (Autologin, no
  relogin) and restarts the display manager; the drop-in goes as soon as the session
  is up, and at every start of the helper. The token is the PC's own from `nas.json`.
- `PUT /api/power/self {user, host, stream, stream_taken?, session?}` – the shell's
  report (every minute); its answer `{stream}` says a wake wants Sunshine started.
- relays to one device's shell: `POST /api/power/{id}/pair {pin, name}` → event
  `power_pair` (the shell hands the PIN to its Sunshine with the login it keeps in
  `~/.local/state/pshell/sunshine.json`), `POST /api/power/{id}/command {action:
  shutdown|reboot|lock|sunshine|game|game-stop}` → event `power_command` (`game`, `game-stop` with
  `game` – an id of that PC's library – plus `stream` and `to`, the asking device's name).
- the session report may carry `games` (what runs there, ≤ 8 ids; kept until the next report
  names them) and `game_error {id, error}` (a start that failed); the power look has both as
  `games` and `game_error` while the session is fresh (docs/games.md "Another PC's games").
- log kinds `device_woken`, `device_boot`, `device_command`.
- shell: plugin `remote-pcs`, `core/services/Remote.qml`, popup
  `core/views/remote/RemoteLauncher.qml` (`>pc`, ipc `remote open|wake <name>|list`). Entries keep
  their `access` (an event without it keeps the last); a PC shared with `view` shows its state only (no
  wake, connect, shutdown; `Remote.canControl`).
- tests: `tests/test_power.py` (a fake ARP table, knock ports on 127.0.0.1, wake,
  boot, report, relays).

### Canvas (`pshell_core/canvas.py`)

The monitors of PCs running the niri-canvas fork (docs/niri-canvas.md), seen and
steered from the phone, plus their history and the member's scenes.

- `PUT /api/canvas/self {host, outputs, bookmarks}` (the PC as its own device): its
  monitors while they change (the shell sends at most twice a second, else once a
  minute). A canvas output: `{output, mode: "canvas", zoom, camera, view, windows:
  [{id, app_id, title, pos, size, pinned, focused}], islands: [{name, windows}]}`; a
  tiling one: `{output, mode: "tiling", view, workspaces: [{id, idx, name, active,
  windows}]}`. Kept in memory (live for 2 min), event `canvas {device, outputs,
  bookmarks}` at most every 0.5 s per device, the last one always. `{session: false}`
  clears it.
- `PUT /api/canvas/self/history {entries}`: the shell's snapshots (it keeps them; core
  mirrors the newest 80 in `canvas.json`), event `canvas_history {device, count}`.
  `GET /api/canvas/{id}/history/{snap}` → `{snapshot}`.
- `GET /api/canvas` (read) → `{devices: [{id, name, host, at, online, outputs,
  bookmarks, history: [{id, at, windows}]}], scenes}` (the caller's member's scenes).
- scenes, per member in `canvas.json`: `POST /api/canvas/scenes {name, outputs, from}`,
  `PUT /api/canvas/scenes/{id}` (name and/or outputs), `DELETE`; a scene needs a canvas
  output; event `canvas_scenes {scenes}` to the member.
- `POST /api/canvas/{id}/command {action, …}` (`control` on the PC; `GET /api/canvas` lists own and granted ones only) → event `canvas_command {device,
  action, nonce, by, …}` only that PC's shell acts on: `focus {target}` (window id),
  `workspace {target}` (workspace id), `camera {output, x, y, zoom?}`, `toggle
  {output}`, `restore {snapshot}` (must be in the mirror), `scene {scene}` (the whole
  scene goes along).
- Shell: `core/services/CanvasStore.qml` (plugin `canvas`). Web: page Canvas
  (`web/js/views/canvas.js`, `css/canvas.css`): the PC's monitors as maps (tap a window:
  focus; tap free space: the camera goes there; "show all"), tiling monitors as
  workspace rows, bookmarks as chips, scenes (open on the chosen PC, delete), history
  slider with the picked snapshot as a map and Restore.

### Expenses (`pshell_core/expenses.py`)
Monthly costs in groups ("Flat", "Subscriptions"), each member their own, shareable. Any
signed-in member (a device counts as its owner). State `<state>/expenses.json` (0600):
`{groups: [{id: "eg_…", name, icon, color, owner, members: {user: read|write}, split: {user: %},
items: [{id: "ei_…", name, note, source, due, remind, term_end, notice_days, renew_months, paused,
split, prices: [{from, amount, interval}], created}]}], incomes: {user: €}, sent: {key: day}}`.
- access: the owner does everything; `write` members add, change and delete entries; `read`
  members look. A group nobody may see is a 404. Not in the security log (it is private).
- split: `{user: %}` of members; the owner carries the rest (100 − the sum, never below 0).
  An entry's own `split` replaces the group's (`{}`: the owner carries all; `null`: the group's)
- intervals `weekly` (× 52 / 12), `monthly`, `quarterly`, `halfyearly`, `yearly`, shown per month
- prices: a change of amount or interval starts a price from `since` (default today; the same
  day replaces it; before the entry began: from its start). The twelve months use the price of
  each month's 15th (this month: today)
- `source`: `power_monthly` / `power_forecast` takes the smart home provider's `monthly` /
  `forecast_cost` (when there is one; else the kept amount)
- `paused` (a day): counts 0 from then. `term_end` with `renew_months` (0: it ends, then
  counts 0) and `notice_days`: `cancel_by` = term − notice; `notice` is `soon` within 14 days
  before, `late` after it
- `due`: the first due day; the next ones every interval (a short month takes its last day)
- `GET /api/expenses` → `{me, groups: [group], part, total, yearly, income, left, months:
  [{month, total, part}] × 12, upcoming: [due] (35 days), notices: [{group, group_name, item,
  name, notice, cancel_by, term, color}], power: {monthly, forecast}|null, users}`; group:
  `{id, name, icon, color, owner, access: owner|write|read, members: [{user, access}], split,
  owner_share, items, total, part, yearly, active, months}`; item: `{id, name, note, amount,
  interval, monthly, part, share, source, due, next, remind, paused, ended, term_end, term,
  notice_days, renew_months, cancel_by, notice, split, prices, created}`
- `GET /api/expenses/due?from=&to=` (at most 400 days) → `{due: [{group, group_name, color,
  icon, item, name, date, amount, part}]}` (the calendar page shows them)
- `POST /api/expenses/groups {name, icon?, color?}`, `GET|PATCH|DELETE /api/expenses/groups/<id>`
  (PATCH and DELETE: the owner), `PUT …/<id>/members {members, split}` (the owner; names must
  be core users, split only of members, sum ≤ 100), `POST …/<id>/leave` (not the owner)
- `POST …/<id>/items {name, amount, interval?, since?, source?, due?, remind?, term_end?,
  notice_days?, renew_months?, split?, note?}`, `PATCH|DELETE …/<id>/items/<item>` (write;
  PATCH also `paused: true|null|day`)
- `PUT /api/expenses/income {amount|null}`: your net income a month
- events: `expenses {group}` to the group's members after every change (pages load again);
  every 15 min `expense_due {group, group_name, item, name, date, amount, part, days}` for an
  entry with `remind` (1, 3, 7 or 14 days) and `expense_notice {… cancel_by, term, days}`
  14 days before the last day to give notice, each once per member who carries a part and
  only marked as told when it reached them (`sent`, kept 90 days). The portal shows them as
  toasts, the shell as notifications (Netcore.qml, "Open" goes to the portal's page); the phone's
  Expenses app tells the same from its overview (docs/expenses-app.md), the Calendar app shows
  the due days, notice days and term ends as its calendar "Expenses" (docs/calendar-app.md)
- the portal's page `/expenses` (`web/js/views/expenses.js`, `web/css/expenses.css`): your
  part, the income and what is left, notice periods, where it goes, twelve months, the
  groups, what is due soon; `/expenses/<group>` its entries (edit, pause, price history,
  delete), its people and their shares, sharing (No / Read / Edit and %), name, colour, icon
- tests: `tests/test_expenses.py`

### Reminders (`pshell_core/reminders.py`)
One list for the shell, the phone and the portal. Any signed-in member or device (a device counts
as its owner; the phone's NAS token needs no core caps, as for the calendar). Kept in core.db:
`reminders (id, owner, state, data, updated)` (data: the reminder as JSON plus `due`, `snoozed`,
`fired`, `escalated`, `was_trigger`), `reminder_levels (user, source, level)`.
- reminder: `{id: "rm_<10 hex>", owner, title, note, at, all_day, repeat: null|{every: day|week|month|year,
  n, days?: [1..7], until?}, level: quiet|normal|important|fullscreen, escalate_min (10; 0 never),
  trigger: time|unlock|leave_home|arrive_home|washer_done|qtrack_stop|game_end, state: open|done,
  snoozed_until, next, pending: [occurrence], created, updated}`; times are epoch seconds, the clock is
  the core's zone (Europe/Berlin). An occurrence is the scheduled time (by a trigger: when it fired).
- series: the wall clock of `at` (a daily 8:00 stays 8:00 over a change of the clocks); a month or
  year counts from the first day (31st → the last day of a shorter month → the 31st again). `days`:
  those weekdays of every n-th week from the week of `at`. `all_day`: `at` is the day's 00:00, it
  fires at 9:00 (`next` says when). `next`: the sooner of `snoozed_until` and the next occurrence
  (null for a trigger, done, or snoozed to the PC) – what the phone schedules its alarm at
- with a trigger `at` is optional: armed from then. A trigger reminder fires once until it is
  acknowledged (repeating: armed again after the ack)
- firing: a loop every ≤ 15 s (sooner when something is due or changed). After core was down a
  series fires once, with the newest occurrence it missed; a one-off in the past fires at once.
  `important` not acknowledged after `escalate_min` → told again with `escalated: true` (clients
  treat it as fullscreen), once
- `GET /api/reminders` → `{reminders, levels, sources}`: open ones and those done in the last 30
  days (deleted after 90), now first, then by `next`. `sources`: `{source, key, title, at, level,
  url?, …}` of the next 7 days that core knows: Baikal alarms (`calendar`, with the member's kept
  DAV password, cached 60 s; `start`) and expenses with `remind` that the member carries a part of
  (`expenses`, at 9:00 of due − remind days; `body` the group, `due`); undelivered parcels (`parcels`, `url` the carrier's page, `state`) and
  birthdays of people with gift ideas (`gifts`) from the watches. `url` (http/https) opens with a
  reminder; `source` names whose it is (default `own`), `ref` the thing it came from
- shared: `members` (user names, at most 20) also see it in their list and `/active`, get its
  events and may `ack` (done for all), `snooze` (for all, `reminder_snooze` carries `by`) and `fire`
  it; `PATCH`/`DELETE` by a member is a 403. A member taken out gets `reminder_ack` (if it was
  pending) and `reminders`. `parse` reads `@name` into `members`. `GET /api/reminders` also has
  `people` (the other users, to share with) and `me`
- netcore's quiet presence socket (`/api/events?quiet=1`) gets these events too when they are `to`
  its member (events.py `QUIET_KINDS`); it wakes the Calendar app with them
- `GET /api/reminders/active` → `{active: [{reminder, occurrence, escalated}]}` (fired, not acknowledged)
- `POST /api/reminders {title, note?, at?, all_day?, repeat?, level?, escalate_min?, trigger?, url?, source?, ref?}` →
  reminder (level: the member's `own` level when missing). `PATCH /api/reminders/<id>` the same
  fields and `state: done|open` (open again: from the next time); a change of the time starts
  over from there. `DELETE …/<id>`. Another member's id is a 404; at most 2000 each
- `POST …/<id>/ack {occurrence?}` (default all pending and snoozed): a one-off is done, a repeating
  one goes on; with nothing fired yet a one-off is done and a repeating one skips its next
- `POST …/<id>/snooze {minutes?|until?|pc?}` (default 10 min): the pending ones (none fired: the
  next one) come back at `until` with the same occurrence; `pc: true` sets `trigger: unlock` until
  the PC fires it, then the old trigger again (the clock goes on meanwhile, its occurrences wait too)
- `POST …/<id>/fire` → `{reminder, fired: [occurrence]}`: a device saw its trigger (409 for a time
  reminder, before `at`, or done). `POST /api/reminders/trigger {trigger}` → `{fired: [{id,
  occurrence}]}`: every armed one of the member with that trigger (the shell on unlock, qtrack, game
  end; the phone on home Wi-Fi). Core fires `washer_done` itself for everyone: washer.py's `watch`
  (from hass.py's `state_changed`) when the washer's `…_mode` sensor leaves 2/3 (running, paused)
  for anything but 4, unknown or unavailable
- `POST /api/reminders/parse {text}` → `{title, at, all_day, repeat, level, trigger}` or 400 (no
  time and no trigger: "When?", no title). German and English: `20m …`, `in 2h …`, `in einer halben
  Stunde`, `1h30`, `morgen 9 …`, `tomorrow 9:30`, `übermorgen`, `heute abend`, `fr 14 …` (short weekday
  names only before a time or after am/on), `Montag`, `24.12. 18 Uhr` (passed: next year), `24.12.2027`,
  `dec 24`, `am 15.`, `um 9` (passed today: tomorrow), `5pm`, `jeden Montag 8`, `every day 7`,
  `alle 2 Wochen Freitag`, `werktags`, `montags`, `jeden 31.`, `… bis 31.12.`, the time first or
  last; `remind me …`/`erinnere mich …`; triggers `wenn ich zurück bin` / `when I'm back` (unlock),
  `wenn die Wäsche fertig ist` (washer_done), `wenn ich nach Hause komme`, `wenn ich das Haus
  verlasse`, `nach dem Spiel`, `nach dem Tracking`; `!` important, `!!` fullscreen, `?` quiet at the
  start or end (`level` null without one). No date but a time: today (passed: tomorrow); a day but
  no time: all day
- `GET|PUT /api/reminders/levels` → `{levels: {source: level}}` (PUT `{source: level|null}` or
  `{levels: …}`, merged, null forgets). Sources `own`, `calendar`, `ms-calendar`, `expenses`,
  `washer`, `breaks`, `updates`, `invoice`, `watch`, `server`, `pages`, `prices`, `parcels`, `gifts`
  (and any `[a-z0-9_-]`); missing = `normal`
- events to the owner: `reminder {reminder, occurrence, escalated}`, `reminder_ack {id, occurrence
  (null: all), by}`, `reminder_snooze {id, until (null: to the PC)}`, `reminders {}` after any change.
  The portal shows `reminder` as a toast (not quiet ones; important ones stay; gone on ack)
- the portal's page `/reminders` (`web/js/views/reminders.js`, `web/css/reminders.css`): the
  quick-add line (live through `/parse`, Enter adds, the pencil opens the full form), Now (done,
  snooze 10 min/1 h/3 h/tomorrow/at the PC), Coming, Calendar and expenses, Done; a reminder in full
  (when or which trigger, day, time, all day, repeat every n, weekdays, until, level, fullscreen
  after, note); Levels per source
- tests: `tests/test_reminders.py`

### Reading (`pshell_core/browse.py`)
Where a long page was left and text kept of pages, for every browser of a member (the Pshell
extension through the shell's `WebMemory`, docs/browser.md "Page memory"). Any signed-in member
or device (a device counts as its owner). core.db `browse (owner, kind, id, page, data, updated)`.
- a page's key: the address without fragment, scheme, `www.`, trailing slash and tracking
  parameters (`utm_*`, `fbclid`, `gclid`, …); the extension builds the same
- `GET /api/browse/reading?url=` → `{reading: {url, key, title, progress, anchor, done, device,
  mode, at} | null}`; without `url` the unfinished ones of 180 days (100, newest first)
- `PUT /api/browse/reading {url, title?, progress 0..1, anchor?, mode?: private|work}`: the newest
  wins; `device` is the caller's device name; progress ≥ 0.95 is `done`. 2000 a member.
  `DELETE /api/browse/reading?url=`
- `GET /api/browse/highlights?url=` → `{highlights: [{id: "hl_<12 hex>", url, key, title, text,
  note, device, mode, at}]}` (without `url` the newest 500); `POST /api/browse/highlights {url,
  text, title?, note?, mode?, id?}` (the same id replaces), `DELETE …/<id>`. 5000 a member
- events to the owner: `browse {what: reading|highlight, key}`
- tests: `tests/test_browse.py`

### Games (gamedeals.py)

- `GET /api/games/free` → `{free: [game], soon: [game], checked}`, a game `{id, store, title, url,
  image, from, until, now}`; Epic's `freeGamesPromotions` and Steam's search (100 %, price 0)
  every 3 hours (first 90 s after the start)
- `POST /api/games/check` → a check now (at most every 5 minutes)
- `GET /api/games/wishes` → `{wishes: [{id, store, key, title, url, image, added, price: {discount, final, initial, currency, text} | null}]}`
  of the member, also `target` (cents or null) and `low` (the lowest price seen); `POST /api/games/wishes
  {store, key, title, url, target?}`, `PATCH /api/games/wishes/<id> {target}`, `DELETE /api/games/wishes/<id>`.
  Prices: Steam `appdetails` (50 a call), GOG's catalog, Epic when it turns free
- events: `free_game {game}` to every member once per game and offer, `free_games {free}` after a
  check, `game_sale {wish}` to the member when a wish's discount grows (again after it was 0),
  `game_wishes {wishes}` after a change; a wish that reaches its target: `game_sale {wish, target: true}` once (again after
  it rose above)
- state `games.json` (0600): free, seen, wishes per member, checked
- tests: `tests/test_gamedeals.py` (fixture `tests/epic_free.json`)

### Kitchen (`pshell_core/kitchen.py`)
What the Kitchen app (docs/kitchen-app.md) asks of core while every PC may be off. Any signed-in member or device.
- `POST /api/kitchen/parse {url}` → `{name, servings, minutes, image, lines: [text], steps: [text], url}` from the page's
  schema.org/Recipe: JSON-LD (also in `@graph` and lists; `recipeInstructions` as text, HTML, HowToStep, HowToSection)
  or microdata. `minutes`: `totalTime`, else prep + cook (ISO-8601 durations); `servings` from `recipeYield`; 0 when
  unknown; `image` only https; `url` the address after redirects. Else `{error}`: `no_recipe`, `not_allowed` (not
  https on 443, or an address that is not public), `unreachable` (no answer, HTTP ≠ 200). Fetch rules: https, port 443,
  every address of the name public (checked in the connector's resolver, so the connection goes to a checked one),
  redirects by hand and each hop checked, 2 MB, 15 s, a browser's user agent
- `GET /api/kitchen/offers?zip=<plz>[&q=<term>,<term>]` → `{updated (ms, the oldest term's), offers: [{title, store,
  price, was, until, url}]}`. Terms: `q` (≤ 25), else from the household's `kitchen`: the shop list (`it:` not got),
  the pantry under ¼ pack, the parts of the next 7 days' plan, what three receipts in 60 days had; without `zip` the
  `settings` record's. marktguru's unofficial API as github.com/udondan/marktguru uses it
  (`https://api.marktguru.de/api/v1/offers/search?as=web&q=…&limit=10&offset=0&zipCode=…`, header `x-apikey`, the
  key read from www.marktguru.de's page and scripts, read again on 401/403). Each zip and term at most every 6 h; a
  failure answers `{error, updated, offers}` with the last good offers and keeps them. `was` only when higher than
  `price`, `until` the last day (`YYYY-MM-DD`), `url` the store's https page or ""
- state `kitchen/offers.json` (0600): the key, per zip the terms' offers (a term not asked for a day goes, 20 zips)
- sync: the household collection `kitchen` (`sync.HOUSEHOLD_COLS`); recipe imports through `ai` `kq:` records,
  answered on a member's PC by `scripts/sync/kitchenai.py`
- tests: `tests/test_kitchen.py`

### Streams (`pshell_core/streams.py`)
The light parts of streams the phone needs while every PC is off (docs/streams-app.md); what the user
follows comes from the PC through the sync collection `streams`. Any signed-in member or device.
- `GET /api/streams/play?video=<YouTube id>|twitch=<login>[&quality=360…2160]` → `{video, audio, hls,
  height, duration, title, live, expires, cached}`: a picture file and the original sound beside it, or
  HLS for live. yt-dlp in the container (`CORE_YTDLP`, else on the PATH), one at a time, answers kept while
  their addresses hold. 503 `bot_check` (YouTube rests 30 min, Twitch goes on), 503 `no_ytdlp`, 502
  `ytdlp`/`no_stream`
- `GET /api/streams/live?twitch=a,b` (≤ 100) → `{streams: {login: {title, category, viewers, started}}}`
  of those live, from Twitch's web GraphQL, kept a minute
- tests: `tests/test_streams.py`

### Words (`pshell_core/words.py`)
The dictionary of the launcher's `>d` and the Words app – one implementation: `scripts/dictionary.py`
imports this module from the repo (docs/words-app.md). Any signed-in member or device.
- `GET /api/words/lookup?word=<1–80 chars>&lang=auto|de|en[&refresh=1]` → `{type: "entry", word, lang,
  langs, pos, gender, syllables, ipa, audio, summary, description, senses: [{n, text, tags, sub}],
  example, synonyms, origin, url, wiki, english, pictures: [{index, url, caption, credit, width, height}],
  cached}` or `{type: "none", cached}`: de.wiktionary's wikitext, dictionaryapi.dev / en.wiktionary,
  Wikipedia, Commons and Openverse; the pictures as addresses (not fetched here), at most six. Kept in
  `<state>/words/` a month, a miss a day; one lookup at a time; 502 `upstream` when Wiktionary did not
  answer
- tests: `tests/test_words.py` (fixture `tests/words_fixtures.json`, recorded from the script)

### Watches (`pshell_core/watches.py`, `parcels.py`, `htmlsel.py`)
What core looks at for a member while the PC is off: a part of a page, a wish's price, a parcel.
`<state>/watches.json` (0600): `{watches, keys: {user: {track17}}, sent}`. A change is told as a
one-off reminder (at once, `url` the page, `ref` the watch) with the source `pages`, `prices`,
`parcels` or `gifts`, so it reaches the shell, the phone and the portal like any reminder.
- watch: `{id: "wa_<10 hex>", owner, kind: element|product|parcel, title, note, url, paused, every
  (min), created, updated, checked, due, status: new|ok|missing|blocked|error|manual, error, fails}`
  - element: `selector, attr` (empty: the text), `when: change|drop|rise|contains, match, value,
    history`; told on a change of the value (contains: once it holds `match`)
  - product: `selector?, attr?, price, currency, low, high, image, how: schema|microdata|meta|element,
    target?, prices: [{at, price}], for: null|{name, birthday}|{contact, name, birthday, missing?}`;
    told when the price falls (and is ≤ `target` when one is set). Gift ideas: told 14 and 3 days
    before the person's birthday (`birthday` kept as `MM-DD`). `for: {contact: <uid>}` links a
    contact (name and birthday optional, a fallback when the address book cannot be read; an
    unknown uid without one is a 404); its name and birthday follow the contact at every read of
    the contacts, `missing: true` once it is gone (last name and birthday kept)
    A gift idea needs no page: with `for` set, `url` may be `""` (status `idea`, never checked).
    `price` can be set by hand while the page is not watched (no url, or `paused`); an existing
    price watch becomes a gift idea by giving it a `for` (the app's *Price watch* choice).
  - parcel: `number, carrier: dhl|dpd|hermes|gls|ups|other, label, state:
    unknown|info|transit|pickup|out|delivered|problem|manual, stage: 0–5|null (announced, handed
    over, in transit, depot, out for delivery/pickup, delivered; a problem keeps its stage), text,
    events: [{at, text, place}] (newest first), last, expected, delivered, page, registered`; told on
    out, pickup, delivered and problem; checked until delivered
- fetching: plain HTTP GET (no JavaScript), redirects followed by hand, each hop checked: no
  loopback, link-local, multicast or reserved addresses, private ones only for admins; ≥ 8 s between
  two requests to one host, ≤ 3 MB, parsed off the loop. Pages that build the part with JavaScript
  read `missing` ("Not in the page's HTML"); 401/403/429/503 and bot walls `blocked`. Fails back off
- prices: the selected element when it reads as a price, else schema.org Product/Offer (JSON-LD,
  `@graph`, ProductGroup, priceSpecification, lowPrice), microdata `itemprop=price`, then
  `product:price:amount`/`og:price:amount`
- carriers: DHL from its public JSON (`int-verfolgen/data/search`), DPD from its tracking page's
  text; UPS, GLS, Hermes and others through 17TRACK with the member's key (`PUT
  /api/watches/keys`), else `manual` (only the carrier's page). Checked every 60 min, 20 min while
  out for delivery, 17TRACK ones at most every 4 h
- `GET /api/watches` → `{watches, keys: {track17: bool}}`. `POST /api/watches {kind, url?, selector?,
  attr?, when?, match?, title?, every?, number?, carrier?, label?, page?, target?, price?, currency?,
  image?, for?}` → the watch after its first check. `PATCH|DELETE /api/watches/<id>`, `POST
  …/<id>/check` (once per 30 s), `POST /api/watches/detect {number, hint?}` → `{carrier, name,
  page}`, `PUT /api/watches/keys {track17}` (empty forgets). Another member's id is a 404
- events to the owner: `watches {}` after any change
- tests: `tests/test_watches.py` (a local shop, DHL faked)

### Sync (`pshell_core/sync.py`)
Core holds every device's data; PCs, laptop, phone and portal keep a copy and send what changed
(docs/mobile-apps.md, Teil A). Any signed-in member or device (a device counts as its owner).
core.db `sync_records`, `sync_changes`, `sync_seq` (one counter for everything).
- collections are named by the clients (`^[a-z][a-z0-9_-]{0,39}$`); `vault` only through the vault API
- scope `user` (all devices of the member) or `device` (one device's own: without `device` the
  caller itself; any device of the member reads another's with `device=<id>`, only users write it)
  or `household` (one copy for all members, owner `@household`; every member and their devices
  read and write it; only the collections in `sync.HOUSEHOLD_COLS`, now `food`, `ai` and `kitchen`, else 403)
- **records**: `{id, fields, clocks}`, every field with a hybrid logical clock
  `"<ms 15 digits>-<counter 4 hex>-<node>"`; the higher clock wins each field, so changes merge in
  any order and nothing is refused. Deleting is the field `_deleted: true`. ≤ 64 KB of JSON a record
- **documents** (CRDT, Automerge on the devices): core keeps the binary changes in order and hands
  them on without reading them (≤ 256 KB each). `PUT …/docs/<id> {snapshot, upto}` replaces the
  changes up to `upto` with the whole document, which gets a new seq
- `GET /api/sync` → `{collections: [{col, scope, device, count, seq, size}], cursor}` (the
  household's collections included)
- `GET /api/sync/<col>?since=&limit=&scope=&device=` → `{records: [{id, seq, fields, clocks}],
  changes: [{id, seq, kind: change|snapshot, data}], cursor, more, reset}`, oldest first, ≤ 500 or
  2 MB a page
- `POST /api/sync/<col> {scope?, device?, records?, changes?}` → `{cursor, records: [merged], seqs}`
- `GET /api/sync/<col>/docs/<id>` → `{id, changes}` (snapshot and what came after)
- deleted records go after 30 days (housekeeping); a cursor older than that gets `reset: true` and
  everything from the start: the device drops what it holds that is not in it (not what it has
  yet to send). A removed device takes its own scope along. 256 MB a member (and the household)
- event `sync {col, scope, device, cursor, by}` to the owner, for `household` to every member
  (`by`: the device id, `user:<name>`)
- tests: `tests/test_sync.py`

### AI worker (`pshell_core/aiwork.py`, `pcore/worker/`)
The container `pshell-ai` on the Pi answers with Claude Code what the apps ask Claude for, so
nobody waits for a PC that is on: Health's food estimates (`aq:` of each member's `training`),
Skin's ratings (`sk:`) and Kitchen's imports (`kq:`, photos `kp:`, pictures `ki:`) of the
household's `ai`, and the mockups of every member's Ideas (`i:` of `ideas`, see "Ideas"). It runs the PCs' modules (`scripts/sync/foodai.py`, `skinai.py`,
`kitchenai.py`, `scripts/ai_run.py`: no tools); the PCs still answer while it is away, the claim
settles who takes a request. Kitchen videos wait 120 s for a PC first (whisper; the Pi has none).
- service `ai` (services.json, added once by `services.ADDED`; port 8098, `/api/health` on
  127.0.0.1, `shed: stop`), key `keys/ai.key`, mounted read-only; the worker reads it as root,
  then runs as uid 1000; memory 1 GB, 2 CPUs
- `GET /api/ai-worker/feed?since=&wait=` (long poll ≤ 25 s, woken by `sync` events of `training`
  and `ai`) → `{records: [{col, owner, id, seq, fields, clocks}], cursor, more}`, owner "" for the
  household; `POST /api/ai-worker/push {col, owner, records}`. Only with `X-Service-Key` of `ai`
  and from 127.0.0.1; in `training` only `aq:` records that exist and only their fields `state`,
  `pc`, `claimed`, `result`, `error`, `photo`; in `ai` only `sk:`, `kq:`, `kp:`, `ki:`
- Claude signs in with the subscription: `claude setup-token` on a PC, then
  `pcore/deploy.sh ai-token` (→ `/mnt/storage/pshell-ai/claude.token`, 0600); without it nothing
  is taken. `pcore/deploy.sh ai` builds and starts it (Claude Code from npm, no self-update: a
  rebuild updates it), `pcore/deploy.sh` refreshes it with core, `ai-status`
- tests: `pcore/server/tests/test_aiwork.py`, `pcore/worker/test_ai_worker.py` (core in-process,
  a fake `claude` through the real ai_run.py)

### Ideas (`pshell_core/ideas.py`, `scripts/sync/ideaai.py`)
netcore's Ideas: plain records of the member's sync collection `ideas`, only the mockups' pages
live here.
- records: `c:<id>` {kind: cat, name, color, order}; `i:<id>` {kind: idea, title, text, cat, link,
  at, done, todo, state, pc, claimed, error, note, mockups: [{v, at, note, by}]}. `state: waiting`
  asks for a mockup (`note`: what should change for a new version)
- builders: a PC with Claude Code (the sync daemon adds `ideas` when it serves `ai`) or the AI worker (`i:` records
  in its feed; push only `state`, `pc`, `claimed`, `error`, `note`, `mockups` of an idea that
  exists); FoodAi's claim decides. `ai_run.py complete` without tools, the redesign kit's CSS as
  design language, ≤ 30 a day per builder
- pages: `<state>/ideas/<owner>/<idea>/v<n>.html`, ≤ 600 KB, ≤ 50 versions; served with
  `Content-Security-Policy: sandbox allow-scripts …; default-src 'none'` (opaque origin: no
  cookies, no API, nothing loaded)
- `GET /api/ideas/{id}/v{n}.html` (the page) · `GET /api/ideas/{id}/v{n}` → {html} ·
  `POST /api/ideas/{id}/mockups {html, by}` → {v} · `DELETE /api/ideas/{id}/mockups`; the worker:
  `GET|POST /api/ai-worker/ideas/{owner}/{id}/…` with the key of `ai`
- event `idea {id, v, title, by}` to the owner (also on a quiet socket with `kinds=idea`: netcore's
  notification)
- tests: `scripts/sync/test_ideaai.py`

### Vault (`pshell_core/vault.py`)
Secrets end to end encrypted: core stores and hands on, reads nothing. Devices only (a signed-in
user sees the state). core.db `vault_devices`, meta `vault:<member>` `{epoch, recovery, rekey}`.
- one vault key per member (32 bytes, made on a device); each device holds it sealed to its own
  X25519 key (`wrapped`); the recovery blob is the key sealed to a recovery key pair whose public
  half (`recovery_pub`) core keeps, so any device can seal a new key for it; the private half is
  printed once
- secrets are records of the sync collection `vault`, every field an envelope
  `{v: 1, e: epoch, n, c}` (XChaCha20-Poly1305, base64); a plain value is refused, an old epoch is 409
- `GET /api/vault` → `{exists, epoch, rekey, recovery, recovery_pub, created, me: {state, epoch, wrapped} | null,
  devices: [{device, name, state: pending|active, epoch, pubkey, created, approved_by}]}`
- `POST /api/vault/create {pubkey, wrapped, recovery, recovery_pub}` (the first device, epoch 1) ·
  `POST /api/vault/register {pubkey}` (→ pending, event `request`) ·
  `POST /api/vault/approve {device, wrapped, epoch}` / `deny {device}` (a device in the vault) ·
  `GET /api/vault/recovery` and `POST /api/vault/recover {wrapped, epoch}` (a registered device lets
  itself in; core cannot check it, a wrong key only locks that device out) ·
  `POST /api/vault/items {records}` (write secrets) ·
  `POST /api/vault/rekey {epoch: n+1, keys: {device: wrapped} for every active device, recovery,
  records: every secret encrypted again}` – all or nothing
- a device removed in core leaves the vault and sets `rekey`: writing waits (409 `rekey`) until a
  device made the next key
- not in it: what core must use itself (17TRACK key, plug passwords, the Home Assistant token) and
  Bitwarden
- events `vault {what: request|approved|denied|created|rekey|rekeyed, epoch, device}` to the owner

### Peers (`pshell_core/peers.py`)
The devices of a member trust each other through core instead of a QR code each.
- `PUT /api/peers/self {cert: sha256 hex of its link certificate, pem: the certificate, port,
  addresses}` (devices only; the others check that `pem` has that fingerprint before trusting it,
  each its own; no loopback/multicast), `DELETE /api/peers/self`
- `GET /api/peers` → `{peers: [{device, name, kind, cert, pem, addresses, port, updated, last_seen}]}` of
  the member
- a device removed in core drops out (event `peers {device, removed}`); a change is `peers {device}`
- the phone daemon and the app pin these fingerprints for devices of the same member; strangers
  still pair by QR code

### Presence (`pshell_core/presence.py`)
Where a member is, so a notification rings where they are: on the PC while they sit at one, on the
phone while it is in hand, on the watch while neither.
- `PUT /api/presence/self {here, since (epoch ms), watch, mirror}` (devices only; each field may come
  alone and keeps the rest): `here` the user is at this device (PC: not locked, input within the
  minute or a player holding idle off for up to 3 h, `core/services/Presence.qml`; phone: screen on
  and unlocked, netcore's `phone/Quiet.kt`), `watch` the watch gets notifications through it (the
  PC's amazfit plugin, the phone's Health app), `mirror` a PC's mirror mode (`always`: the phone rings
  at the PC too). Said on change and every minute while `here` or `watch` holds; a word older than
  150 s counts for nothing. In memory only.
- `GET /api/presence` → `{atPc, atPhone, watch, quiet, where, devices}`; event `presence {atPc,
  atPhone, watch, quiet, where}` to the member on every change (also when a word runs out; a phone
  counts as in hand 30 s after it was put away). `quiet`: the phones keep quiet (not in hand, and the
  user at a PC or the watch has them).
- A quiet events socket may ask for kinds `to` its member: `/api/events?quiet=1&kinds=presence`
  (netcore's presence socket); netcore switches its do-not-disturb rule "PC or watch" by `quiet`
  (calls and alarms still ring). Without core the PCs' `notifications` topic over the link stands in.
- Power: a device's `last_ip` behind a container (wg-easy's NAT, 172.16.0.0/12, an address the ARP
  table has on a `br-…`/`docker…` bridge) is no address to knock at; a PC that is off and was last
  seen through the VPN showed as awake before.

## Import from the NAS (once, `python -m pshell_core.ctl import-nas /storage/pshell-nas/nas.db`)
Copies users (name, hash, role, totp) and devices (id, name, kind, token hash, mac, created, by,
last_seen) from `nas.db`. Device scopes: `{"nas": <its caps>, "core": ["read"] + (["admin"] if "admin" in caps)}`.
Sessions are not taken: everybody signs in once more. Idempotent (existing ids/names are skipped and listed).
Other `ctl` commands: `adduser NAME [--admin]` (prints a password), `passwd NAME`, `mint NAME KIND SCOPES_JSON`,
`key SERVICE` (prints/creates the service key), `users`, `devices`.

## The NAS on core
- env `CORE_URL` set and `/run/core.key` readable → core mode, else everything as before.
- core mode: the middleware sends the cookie `pshell_session`, a Bearer token or a Basic header to
  `/api/verify` (`service: "nas"`), caches the answer 30 s per sha256 of the credential (512 entries),
  polls `/api/verify/revoked` every 30 s. `Who` is built from the answer (kind user/device, caps).
- core unreachable (connect error/timeout 2 s): fall back to the NAS's own tables for devices and
  users (as before); log once; cookie sessions of core cannot be checked then (401 → the web shows
  "Sign-in server not reachable").
- the NAS web's login screen in core mode: a button "Sign in" to `http://<host>:8097/login?next=<this url>`
  (`/api/session` tells the web `{core: {url}}` so it knows); logout goes to `POST <core>/api/auth/logout`
  through a link to `<core>/logout?next=`. Users/devices/sessions sections of the NAS web and the shell
  point to the portal (core) instead of editing NAS tables. Minting (`mint`) in core mode calls core
  `POST /api/devices` with scopes `{"nas": caps, "core": ["read"]}` via the NAS (it holds a service key
  and adds `X-Service-Key`; core allows device creation through a service key only for `nas`-scoped
  devices requested by an admin-capable caller the NAS already verified, passed as `on_behalf`).
- `POST /api/core/pressure {level}` (service key): `tight`/`critical` pause the Pi local worker,
  the indexer, faces and thumbnails on the Pi; `ok` resumes. Tasks for the PC are not affected.

## PC (scripts/nas/nas.py)
Core is reached at the same host as the NAS address in use with port 8097 (`nas.json` may set
`core_url`). The device token of `nas.json` is the core token too (imported with core `read`/`admin`).
- ops: `core {method, path, body?, confirmed?}` → `{status, data}` (generic call; `confirmed` adds
  `X-Pshell-Confirmed: 1`), `corestate` → `{reachable, url, me, guard, health, services}` (cached)
- events to the shell: every core event as `core:<type>` (relay of the WebSocket, reconnecting
  with backoff while the NAS link is up)

## Shell
- `core/services/Netcore.qml` (singleton, plugin `netcore`, on when `nas` is on): state from
  `corestate` and `core:*` events; `call(method, path, body, cb, confirmed)`.
- Settings › **Server** page (`core/views/netcore/ServerPage.qml`): services as cards (state, memory
  bar against the limit, open, restart/stop with the shell's confirm dialog), Pi health (memory,
  temperature, load, disk, history sparkline 24 h, guard level and its actions), devices of all
  services (rename, scopes as chips, rotate, revoke – confirm), sessions (end), security log, users,
  settings above (critical ones with confirm). Opens the portal in the browser.
- notifications: `login` from a new address, `login_failed`/`locked`, `service` down/up, `pressure`
  tight/critical (with the containers stopped), device added/revoked.
- launcher `>server` (services with state; Enter opens one), a line in the NAS card when the guard
  is not `ok`, Control Center tile "netcore" (guard level, memory, temperature).

## Web (portal)
Same look as the NAS web (tokens, fonts, icons, motion copied from `nas/web/`), served by core at `/`.
Pages: sign-in (password, then TOTP), Home (service tiles with state and memory, open in a new tab;
Pi gauges), Services (detail, actions with confirm sheet, `services.json` editor for admins),
Devices (all, scopes editor, new device shows the token once with a QR code), Sessions,
Security (password, TOTP setup with QR, the log), Health (charts 24 h/7 d, guard), Settings.
Users and sharing after `docs/mockups/users-sharing.html`:
- Devices: a table (Device, Owner, Access badge Own/Control/View/Admin, Shared with); a device whose owner
  is neither set nor its adder gets an amber "No owner"; an admin filters by owner. A row opens a panel
  (`/devices/<id>`, also a deep link): owner, "Shared with" rows (View/Control, ×) and "Share with…" (a user
  of `/api/users`, level view) for own devices and, for an admin, every one; "Shared with you" with the level
  otherwise; scopes for admins. The menu adds "Owner…" (`PATCH {owner}`). `grants` events reload.
- Security › Users: Name, Role, Two-factor, Devices ("1 · 1 shared"), "Read data" and a menu (role,
  password, two-step off, remove). "Read data" opens the member's data read only: an amber bar, chips from
  `/api/admin/areas` (reminders, each of their sync collections with its count, expenses, sessions, devices,
  "More…" for the rest), each list rendered generically (title, time and a few short fields). Each chip is
  one logged `admin_read`.
- Security › Log: filters All, Sign-ins, Devices (with grants), Admin reads, Accounts, System; `admin_read`,
  `device_granted`, `device_ungranted` read as sentences ("lu read EV's reminders", "lu shared windows with
  EV · control").
Critical actions open a confirm sheet; when the session is not confirmed it asks for the password first.

Phones (≤ 760 px, `web/css/mobile.css` after the other sheets): the sidebar is a drawer (☰, a swipe from
the left edge, a swipe back closes it), the bottom bar holds Home, Reminders, Calendar, Smart home and
More; menus and dialogs come up as sheets. On touch screens (`pointer: coarse`) buttons, segmented
controls, fields and menu rows grow to finger size and fields use 16 px text. Check a change with a
headless Chromium at 360 and 412 px: no element wider than the page, no grid pushed out by ellipsised text
(grids without their own columns get `minmax(0, 1fr)`).

## App (`mobile/core`, netcore)
The base app of the ecosystem (`dev.pshell.core`, launcher name netcore), native Jetpack Compose after
`docs/mockups/pcore-app.html` (layout, colours, radii and texts; English like the shell). A module of
the phone app's Gradle project, its own code under `dev.pshell.core.*`.
- Build: `mobile/build.sh :core:assembleDebug --max-workers=2` → `mobile/core/build/outputs/apk/debug/core-debug.apk`;
  tests `mobile/build.sh :core:testDebugUnitTest --max-workers=2` (crypto against PyNaCl vectors, word list,
  recovery key, address choice, parsing of the API's answers).
- Where (`net/Addresses.kt`, `net/Core.kt`): `http://192.168.178.22:8097` (home), then `http://10.8.0.1:8097`
  (VPN), on an emulator also `http://10.0.2.2:8097`; the one that answered last goes first, `GET /api/health`
  decides (1.5 s). When none answers: an address field (`host[:port]`, 8097 by default; kept until "Search again").
- Sign-in: `POST /api/auth/login` (a second step for the TOTP code on 401 `totp`); the session cookie is kept in
  the preferences and sent to whichever address answers (one sign-in for home and VPN). Right after it the app
  mints its own device (`POST /api/devices/self {name: the phone's device name, kind: "phone"}`, with `adopt`
  when the member already has a phone of that name) unless its token still works (then it takes its device
  id from `/api/auth/me`); the token sits in the preferences, AES-GCM-encrypted with an Android Keystore key (`net/Secrets.kt`).
  Session cookie for everything a user does; `Authorization: Bearer` for the vault, the sync feed and the
  widgets. A 403 `confirm` asks for the password (and code) and runs the action again (`POST /api/auth/confirm`).
- **Home**: name, where (Home/VPN) and whether the event socket is up; search (filters the apps); a waiting
  vault request; the PCs and laptops of `GET /api/power` (wake with `{login: true}`; clipboard, send and lock
  over the PC link, lock via core's `command` without one; "Awake · locked/unlocked" from the link's `session`);
  the launcher apps on the phone whose package starts `dev.pshell.`.
- **Devices**: `GET /api/devices` merged with power, link and vault state; a tap opens the row's actions
  (a PC: Clipboard, Send, Find – long press: Find or Pointer when `session.canFindPointer` – Lock or Wake), a long press
  Rename (`PATCH`) / Remove (`DELETE`, confirm dialog); sessions (`GET /api/sessions`, a tap ends one); the menu
  signs out; "Pair" scans a QR code (zxing) and only shows the text for now. Below the own devices
  "Shared with you" (level badge, "from <owner>"); own devices have "Share" (long press or the quick
  tile): a sheet with "Shared with" (View/Control, remove) and "Share with…" through the signed-in session
  (`ui/ShareSheet.kt`). A PC shared with `view` shows its state only (no wake/lock on Home, the widget, Remote).
- **Vault** (`vault/VaultOps.kt`, `crypto/Box.kt`): state, entries (live records of `GET /api/sync/vault`, paged),
  create (shows the recovery key once), join (shows this device's six words), requests, the devices in it, the
  recovery key screen (`GET /api/vault/recovery`, register if needed, `POST /api/vault/recover`). The approval
  sheet shows the newcomer's six words; Allow asks for the fingerprint or screen lock (BiometricPrompt), opens the
  vault key with this device's X25519 key and seals it to the newcomer. Crypto is libsodium's sealed box on
  BouncyCastle (X25519, HSalsa20, XSalsa20-Poly1305, BLAKE2b nonce), byte for byte as PyNaCl; the device key's
  private half is kept like the token. `scripts/sync/words.txt` is copied into the assets at build time. Secrets
  are read for feature apps through ICore `secret` (version 3, see Feature apps); writing them and `rekey` are not done in the app yet.
- **Server**: guard level (`GET /api/guard`), the last sample (memory, SSD, temperature, load), memory over 24 h
  (`/api/health/history`), services with memory against the limit, the last sign-in and the security log.
- Presence: the LinkService keeps a quiet socket (`/api/events?quiet=1`, device token) open, `{"op":"ping"}`
  every 50 s (no pong in 15 s: reconnect), backoff 2 s → 5 min, at once on a new network (`phone/Presence.kt`).
- Live: the event socket (`GET /api/events`, cookie) while the app is in front; `power`, `vault`, `device`,
  `health`, `service`, `pressure` and `login` refresh what they concern. In the background a WorkManager job
  (15 min) turns a new vault request into a notification (channel "Vault") that opens the approval sheet, and
  refreshes the widgets.
- Widgets (Glance): PCs (2×2, wake or lock per row) and netcore (2×1, RAM, temperature, SSD), from the app's last
  numbers and a fresh look with the device token on every update.
- **PC link** (`link/`): the app's own link to the phone daemon of each PC, paired through core ("Peers")
  instead of a QR code. A P-256 key in the Android Keystore (alias `netcore-link`, apart from the phone app's)
  with a self-signed certificate; after sign-in (and when the certificate is new) `PUT /api/peers/self {cert,
  pem, port: 1, addresses: []}` with the device token – the phone does not listen. `GET /api/peers` (device
  token, again on the event `peers`) gives the PCs and laptops; one whose PEM does not have the fingerprint it
  claims is ignored; the list is kept for widgets and offline starts. Each PC: `wss://<address>:<port>/link`
  on all its addresses at once, the first that opens wins, only its pinned certificate trusted (no name
  check), the app's presented; while the daemon refuses (it takes the app from core within a minute,
  `features/peers.py`) or the PC is off, again after 2 s doubling up to 60 s. `hello`, then `sub` to
  `session`, `theme`, `plugins`, `clipboard`, `media` and `sound`; WebSocket pings every 30 s; calls answered by
  the PC with a timeout. Links are open while held – the foreground service `phone/LinkService` (always, while
  the app knows PCs or has its device token; back after a reboot or an update, `BootReceiver`), the app in
  front, a widget's or a share's action – and close 20 s after the last lets go.
  - **The phone's side** (`phone/`, moved from the old app `dev.pshell.app`, docs/mobile.md): calls of the PC go
    to handlers (`Links.handle`; they may wait and are cancelled by the PC's `cancel`; a `LinkError` keeps its
    code, no handler is `unknown-action`), the phone's own topics are `Links.publish`ed (sent again on every
    link) and its events `Links.emit`ted to every linked PC whose plugin is on. `phone.unlock prove/settle`
    (key `pshell-unlock` in the Keystore, `UnlockActivity` with BiometricPrompt over the lock screen, a
    full-screen notification for sudo, "PC locked" while the PC in front is; a PC that does not know the key
    yet gets it with `unlock enroll` from the Unlock tile or that notification), `phone.ask` (buttons or one
    reply field in the notification; a question with fields opens `AskActivity` from it: text, choice, toggle,
    the first action filled), `phone.find ring/stop`,
    `phone.notifications` (NotificationListenerService `posted`/`removed`, `act`/`reply`/`dismiss`/`sync`;
    needs the notification access), the PCs' `notifications` events as notifications with actions and reply,
    `phone.telephony call` and `silence`, `phone.files browse/thumbs/upload` and `receive` into Downloads when
    the Files app is not installed, the PC's clipboard into the phone's, `phone.handoff open` and the state
    `phone.handoff` ("Continue on PC" share alias), `phone.status` (battery, charging, network, `inUse`: screen on and unlocked, `since`: epoch ms of its last
    change – the PC shows no toast for a phone notification while the phone is in use or for 30 s after), the PC's
    player as a media session with remote volume (next to the Music app's own session), headphones that
    follow the music, quick settings tiles Clipboard, Lock, Unlock, Play; "Send to PC" over marked text.
  - **Devices › this phone** (a tap on the own row, `ui/PhonePage.kt`, docs/mockups/netcore-phone-pc.html):
    permission chips (notification access, full screen intents, over other apps, battery unrestricted; a tap
    opens that system page) and the settings in `phone/PhoneSettings` (SharedPreferences `phone-settings`,
    defaults as before): Notifications on the PC, PC → phone clipboard, PC player on the phone, volume key
    step 2/5/10 %, links open at once, videos in (an installed app for youtu.be links, or "Ask"). Fingerprint:
    per PC Set up (`unlock enroll`) / Remove (`unlock forget`; the key goes when no PC holds it), the state
    from `unlock status` (enrolled with this key), kept per PC for offline.
  - **Muted apps** (`phone/MutedApps`): the one list for the PCs and the watch, kept on the phone. Muted
    apps are dropped before anything is sent (what was sent goes `removed`); every notification is counted
    per app for the list (`PhoneSettings.apps`). Topic `phone.apps {muted, names}` (plugin
    `phone-notifications`), calls `phone.apps mute {package, on}` and `adopt {muted}` (a PC's list from
    before, added once). The PC (`core/services/PhoneApps.qml`) follows the topic, changes it with `mute`
    (kept in `mutePending` until the phone agrees) and keeps its settings page; the Health app reads it
    through ICore 6.
  - **Clipboard history** (`phone/ClipHistory`, `files/clipboard-history.json`, 200): what came from a PC
    (its name; only while PC → phone is on) and what this phone sent; shown with the linked PCs' own
    `clipboard history` (now with `time`), tap copies (a PC's entry fetched whole with `clipboard entry`),
    long press removes (a PC's entry is only hidden here), clear all.
  - While the old app is installed (`phone/Legacy`) the base app is a second device on the PCs: it answers
    no call that is not addressed to it (the PC then asks the old app), emits and publishes nothing and shows
    no media session, PC notification or PC clipboard; unlock (called by device), tiles and shares work. It
    notices the old app's removal at once.
  - Clipboard `clipboard set {text}` (plugin `phone-clipboard`), Send `PUT /upload/<name>` into the PC's
    downloads (`phone-files`, system file picker), Find `session find` (`phone-find`) and `session pointer`,
    Lock `session lock` when `session.canLock`; an action whose plugin is off is disabled.
  - Widgets "Clipboard to PC" and "Send to PC" (1×1) open `ToPcActivity` (transparent): it reads the
    clipboard once it has the focus (Android lets only the focused app read it) or opens the file picker,
    hands it to the link and closes. Share target "Send to PC" (`ShareActivity`, ACTION_SEND/SEND_MULTIPLE):
    a link opens on the PC (`handoff open`), text to its clipboard, files to its downloads. Both go to the preferred PC: a linked one, the
    most recently seen first.
  - Tests: `link/Peers`, `Protocol`, the palette (`LinkLogicTest`), and `LinkTest` against the real daemon
    (started like `scripts/phone/test_daemon.py`, the test certificate in its `devices.json`; skipped
    without python3, aiohttp and cryptography).
- Modules: the app's code under `dev.pshell.core.*` uses three libraries of the same Gradle project that
  the feature apps share (docs/mobile-apps.md › pcore): `:lib:ui` (`mobile/lib/ui`, `dev.pshell.lib.ui`:
  palette, theme, fonts, icons and the mockup's pieces – `Glyph`, `Dot`, `Card`, `Btn`, `ListRow`, `Field`,
  `Ask`, …), `:lib:core` (`mobile/lib/core`, `dev.pshell.lib.core`: `Core`, `Addresses`, `Secrets`, the
  API's models and `ApiError`, `DeviceApi`) and `:lib:link` (`mobile/lib/link`, `dev.pshell.lib.link`: the
  bound service's AIDL, `CoreConnection`, `Wire`, `Topics`, `LinkError`). The link itself (`link/`), the
  vault's crypto and the screens stay in the app. Tests per module: `mobile/build.sh
  :lib:ui:testDebugUnitTest :lib:core:testDebugUnitTest :lib:link:testDebugUnitTest --max-workers=2`.
- Theme (`:lib:ui`): Adwaita Sans, the Symbols font with `icons.json` generated from `style/theme/Icons.qml`
  and `mobile/app/icons-md.json` (the lib's `iconAssets`, merged into every app that uses it); the palette
  is the wallpaper's (`theme` topic of the preferred linked PC, derived like the shell, `Palette.fromTheme`),
  kept in the preferences so the app and its widgets start in it; the mockup's "Standard" before any PC was
  linked.
- **Feature apps** (`CoreService`, exported, action `dev.pshell.core.BIND`): bound only with the
  `signature` permission `dev.pshell.permission.CORE`, which `:lib:link`'s manifest declares and requests
  in every app (so the order of installing does not matter), every call checked again. AIDL
  (`ICore`, `ICoreListener`, `ICoreResult`; structured values as JSON text, `Wire`):
  `version()`, `account()` (`{name, role, totp}`), `where()` (`{base, vpn}`), `deviceToken()` (the app's own
  device token: a feature app calls core as the same device, one sign-in), `palette()` (`Palette.encode()`,
  `{argb: [16], dark}`), `pcs()` (`[{id, name, kind, linked, locked, plugins, last_seen}]`),
  `listen`/`forget` (account, where, palette and PCs pushed on change), `subscribe`/`unsubscribe(listener,
  pc, topics)` (snapshots and events of further link topics, counted per PC so each is `sub`bed once and
  `unsub`bed when the last app lets go; the base topics stay) and `call(pc, topic, action, args, timeout,
  result)` (`pc` "" = the preferred PC; the answer or a `LinkError` code). A bound app holds the links open
  like the app in front. Client: `CoreConnection(context)` binds (again after the base app restarts or is
  updated), `status` (Connecting, Connected, Missing, Denied), `account`, `where`, `palette`, `pcs` as
  StateFlows, `api` (`DeviceApi` with the lent token), `call(...)`, `topic(pc, name)` and `events(pc, topic)`
  as Flows that subscribe while collected; `openOrInstall(context)` opens the base app or its store page.
  Version 2 (`CoreConnection.VERSION`, `coreVersion`) adds, at the end of `ICore`: oneway `send(pc, topic,
  action, args)` (a call nobody waits for: keys, the laser), oneway `sendBytes(pc, frame)` (the daemon's
  binary touchpad frames, at most 4 KiB) and `blob(pc, path)` (a `/blob/…` file of a snapshot as a pipe);
  `send`/`sendBytes` go to the link as it is now (not linked: dropped).
  Version 3 adds `secret(id, result)`: one record of the vault, its fields decrypted by the base app
  (`vault/VaultRead.kt`: the vault key opened with this device's key, XChaCha20-Poly1305 with
  `"<id>|<field>|<epoch>"`, `crypto/XChaCha.kt`), only for the packages and ids of
  `VaultRead.SECRETS` (today `dev.pshell.work` → `teamwork`, `dev.pshell.messages` → `identities`); failures `denied`, `missing`, `vault`,
  `offline`. Client: `CoreConnection.secret(id)` (null when the base app is older).
  Version 6 adds `muted()` / `setMuted(pkg, on)` and `ICoreListener.muted(json)`: the muted apps
  (a JSON array of packages, see Muted apps). Client: `CoreConnection.muted` (StateFlow, null before 6),
  `setMuted(pkg, on)`; the Health app mirrors it into its own preferences for the watch and handed its
  old watch-only list over once.
  Version 4 adds `upload(pc, name, query, data, size, type, result)`: a file into a PC through its phone
  daemon's `PUT /upload/<name>` (`query` only `ticket=…` – a folder the PC handed out, `library upload` –
  and `shelf=…`; nothing: the downloads folder), read from the pipe `data`; answer `{path, name}`.
  Client: `CoreConnection.upload(pc, name, input, size, type, query) { bytes -> }` (`old-core` before 4).
  Files the other way: the base app now takes the PC's `phone.files receive {name, size, url}` on its
  link when the Files app is installed and hands it over as the broadcast `dev.pshell.files.RECEIVE`
  (`lib/link Receive`: pc, pcName, name, size, the `/blob/…`; only apps with the signature
  permission send it); without the Files app the base app fetches it into Downloads itself (`phone/Received`),
  or – while the old app is installed – answers `unknown-action`, so the old app takes it.
- **Feature apps built on it**: Calendar & Weather (`mobile/apps/calendar`, `dev.pshell.calendar`,
  `:apps:calendar`) – Baikal, Microsoft 365 through the PC's `calendar` topic, birthdays, reminders,
  parcels/watches/gift ideas, weather and six widgets, all through `CoreConnection` (no sign-in of its
  own); see `docs/calendar-app.md`. `CoreConnection.deviceToken()` is public for its event socket.
  NAS (`mobile/apps/nas`, `dev.pshell.nas`, `:apps:nas`) – files, share to NAS with a background
  resumable upload, photos, activity, storage, four widgets; the viewers in `:lib:viewer`; calls the NAS
  with the base app's device token (a NAS token from a linked PC when that device has no `nas` scope) and
  keeps video/PDF progress in the sync collection `progress`; see `docs/nas-app.md`.
  Remote (`mobile/apps/remote`, `dev.pshell.remote`, `:apps:remote`) – the PC in front, streaming it
  through Moonlight (Sunshine started and paired through `/api/power`), a touchpad read on the phone
  (relative frames `0x04`, air mouse), keyboard, media, command tiles and windows, the canvas map with
  scenes and history (`/api/canvas`), presenting with the shell's laser, four widgets; needs ICore
  version 2; see `docs/remote-app.md`.
  Streams (`mobile/apps/streams`, `dev.pshell.streams`, `:apps:streams`) – tonight, the week, explore,
  series and the workshop, channels, its own player (Media3, progress both ways), three widgets; reads
  the sync collection `streams` the PC's streams daemon fills, plays from `/api/streams/play` or the PC,
  and asks the PC (`streams-pc`) for what needs it; see `docs/streams-app.md`.
  Games (`mobile/apps/games`, `dev.pshell.games`, `:apps:games`) – the library of every PC from the sync
  collection `games` (games.py's export), play here (wake through `/api/power` with `stream`, the game
  started through the link's topic `games`, Sunshine, Moonlight with the desktop – `:lib:stream`, shared
  with Remote) or on the PC, stats from the sessions, free games and the wish list (`/api/games/…`, targets),
  the party lobby, four widgets; see `docs/games-app.md`.
  Expenses (`mobile/apps/expenses`, `dev.pshell.expenses`, `:apps:expenses`) – your part against the income,
  groups and entries, shares and members, due days and notice periods, price history, a new entry from a
  shared mail, two widgets; everything from `/api/expenses`; see `docs/expenses-app.md`.
  Rhymes (`mobile/apps/rhymes`, `dev.pshell.rhymes`, `:apps:rhymes`) – songs, the sheet with rhymes over the
  keyboard (dictionary in the app), beat, takes, rap along, daily beats, three widgets; the sync collection
  `rhymes` with the words as Automerge documents (automerge-java, the PCs' genesis), sound files on the NAS,
  the daily beat streamed through `/api/streams/play`, the PC (`rhymes-pc`) for timing and mixdown; see
  `docs/rhymes-app.md`.
  Work (`mobile/apps/work`, `dev.pshell.work`, `:apps:work`) – the qtrack timer and its days through the
  sync collection `qtrack` (started on the phone, stopped on a PC and back), checking and sending days
  to Teamwork straight from the phone with the access from the vault (`secret("teamwork")`) and a
  per-day lock on pcore against double bookings, todos (`todo`), waiting agents answered from a
  notification, focus sessions, screen time of all devices (`screentime`), five widgets; see
  `docs/work-app.md`.
  Words (`mobile/apps/words`, `dev.pshell.words`, `:apps:words`) – the dictionary from
  `/api/words/lookup` (kept on the phone a month) and translation straight from Google/MyMemory with the
  launcher's rules, the history of both in the sync collection `words` (with the launcher's `>d`/`>t`),
  *Look up* and *Translate* over marked text in any app, two widgets; see `docs/words-app.md`.
  AI Chat (`mobile/apps/chat`, `dev.pshell.chat`, `:apps:chat`) – every PC's Ollama models and, where
  installed, Claude Code and Codex in one picker (the link's topic `chat`, run on the PC without tools),
  waking a PC that is off, installing and removing models, the chats in the sync collection `chats`
  (with the launcher's `>chats`), *Ask AI* over marked text, a widget; the default model for other apps
  as the record `default` in `chats`, read by the PCs' AI features and by other phone apps through the
  provider `dev.pshell.chat.ai`; see `docs/chat-app.md`.
## Additions made while building

### nas
- Key: the NAS mounts the whole folder `/mnt/storage/pshell-core/keys:/run/core-keys:ro` and reads
  `CORE_KEY=/run/core-keys/nas.key` (then `/run/core.key`, `/storage/pshell-core/keys/nas.key`), so a
  missing key never becomes a directory docker made. The key is read at start: restart the NAS after
  core created it. No key, no `CORE_URL` or no client file → the NAS as before (one log line says why).
- Client: `deploy.sh` copies `pcore/client/pshell_core_client.py` to `~/pshell-nas/core-client/`,
  mounted read-only at `/app/core-client` (`CORE_CLIENT` overrides; the repo's `pcore/client` in dev).
  The NAS polls revoked itself through the client's `poll_revoked()` (not `start()`), so one poll drops
  both caches and tells the ids; `CORE_POLL` (seconds) shortens it in tests.
- `/api/hello` (what the web reads at start) carries `core: {url, reachable}`; `/api/session` answers
  the same, in core mode only. `url` is `<scheme>://<host of the request>:8097`.
- `/api/login` in core mode: 409 `{code: "core", url}` while core answers; while it is away the old login
  works and sets `nas_session`. `nas_session` is accepted only while core is away (learned within 15 s,
  else a 2 s look at `<core>/api/health`). `/api/logout` → `{ok, logout: "<core>/logout"}`.
  A cookie that cannot be checked because core is away → 401 `{code: "core_down"}`.
- A verify answer with a non-200 status (wrong key, core error) counts as "away": the own tables decide
  (logged), so a broken key never locks everyone out.
- Fallback hardening: device ids from `revoked` and tokens core said no to (when nas.db has them) are
  kept in nas.db meta (`core_revoked`, `core_refused`) and refused in the fallback too.
- `/api/health` without a login in core mode → `{ok, version, pressure, pressure_since}` (core's probe
  gets a 200); signed in, the full health plus `pressure`. `/api/status` adds `pressure`,
  `pressure_since` in core mode; event `pressure {level, was, since}`.
- Devices in core mode: `GET /api/devices` is core's list seen with the caller's own credential, devices
  with a `nas` scope only, in the NAS's shape (`caps` = `scopes.nas`, `last_address` = `last_ip`,
  `core: true`); nas.db's list when core cannot answer. `POST /api/devices` mints through
  `Core.create_device(name, kind, caps, service="nas", mac, ip, <caller's cookie|bearer|basic>)`
  (core checks the caller is nas admin) and answers in the old shape (`id, token, server_id, addresses,
  name, kind, caps, …` plus `device`), so `nas.py mint`, the shell and the phone are unchanged.
  `PATCH /api/devices/<own id> {mac|name}` by the device itself goes to core with its own token (core
  wants admin: works for the PC) and to the nas.db row; other PATCH/DELETE and all `/api/users…` → 409
  `{error, code: "core", url}`.
- Pressure: `tight` → the Pi starts no task (queued ones wait, the PC worker still gets everything),
  the feeders add nothing while no worker is connected, a full index walk waits, snapshots and freshclam
  wait. `critical` → also the tasks running on the Pi stop and go back to the queue
  (text "Paused: Pi memory tight"). `ok` → everything resumes.
- Web: sign-in card with one "Sign in" (same card and motion), the old form while core is away;
  logout through `<core>/logout?next=<nas>/`; You/Users in settings and the Devices page show a card
  with "Open the portal" (devices stay listed read-only, Wake stays); `totp_required`/`session_days`
  hidden (core's settings now); the Tasks page's Pi tile says "Paused – Pi memory tight".
- `nasctl` still edits nas.db: in core mode those are only the fallback tables.

### server
- Run it locally: `cd pcore/server && CORE_STATE=/tmp/core HOST_PROC=/proc HOST_SYS=/sys CORE_STORAGE=$HOME
  python -m pshell_core --dev --port 8097` (`--dev`: user `lu` / `devdevdev` when there is no user; the
  portal from `pcore/web`). Env: `CORE_STATE` (default `/state`), `CORE_PORT` 8097, `CORE_HOST` 0.0.0.0,
  `CORE_WEB`, `HOST_PROC`, `HOST_SYS`, `CORE_STORAGE` (disk usage, default `/storage`), `DOCKER_SOCK`,
  `CORE_CONTAINER` (own container, default `pshell-core`), `CORE_TICK` (probe/sample seconds, 30),
  `CORE_GUARD_HOLD` (seconds below the limits before stepping down, 120), `CORE_PROBE_HOST` (127.0.0.1).
  In the container `corectl …` is `python -m pshell_core.ctl …`; `pcore/deploy.sh import-nas` runs the import.
- Lists come wrapped: `GET /api/services` → `{services: [...]}`, `/api/devices` → `{devices}`,
  `/api/users` → `{users}`, `/api/sessions` → `{sessions}` (each with `current`), `/api/log` → `{log}`,
  `/api/settings` → `{settings, critical: [keys]}`, `/api/health/now` → `{sample}`,
  `/api/health/history` → `{samples, step}`. Errors are `{error, code}`; codes worth knowing: `auth` (401),
  `confirm` (403: confirm first), `csrf`, `forbidden`, `locked` (429, with `retry` seconds), `critical`
  (409: send `really: true`), `self` (409: core does not stop itself), `last_admin`, `exists`, `missing`.
- Units: memory values in samples are **MB** (`mem_total`, `mem_available`, `swap_used`, `containers`
  by name); `disk` is bytes `{used, total}`; `temp` °C; `throttled` the firmware's bit field as an int.
  Container `mem`/`mem_limit` in `/api/services` are bytes (`mem_limit` null when unlimited); `cpu` % of
  one core (needs two rounds).
- `/api/health/history?hours=&step=`: `step` (seconds, ≥ 30) averages into buckets; default raw up to
  24 h, 300 s above, so 7 days are ~2000 points instead of ~10000. Thinned/averaged samples carry
  `mem_available_min`.
- Each service in `GET /api/services` also has `config` (its `services.json` entry, for the editor),
  `container_name`, `since`, `was`, the computed `shed` (`never` for critical ones without a shed);
  `container` is the docker state object (null when docker does not know it). `PUT` accepts what GET
  answered (the computed fields are ignored). `PUT` that changes `shed` or `critical` needs a
  confirmation ("changing memory-guard actions"); `DELETE` also removes the service's key.
- States: a stopped/paused container → `stopped`; HTTP ≥ 500 or docker health `unhealthy` → `degraded`;
  any HTTP answer below 500 (also 302/401) → `up`; a container docker does not know and no port → `down`.
  The first state after core starts (from `unknown`) is neither logged nor sent as an event.
- Login: `POST /api/auth/login` takes an optional `next` and answers `{user, confirmed_until, next,
  setup_totp}` (`next` only when allowed, else null); a sign-in counts as a confirmation for 5 min.
  `GET /api/auth/next?url=` (public) → `{ok, url}` for the portal. `GET /login?next=` redirects at once
  (302) when the browser is signed in and `next` is allowed. Allowed `next`: a path (`/x`, not `//`) or
  `http(s)://<the Host the request came to>:<port of a service or 8097>/…` without user info.
  `/api/auth/login` itself is exempt from the CSRF header (as the NAS's).
- `login` event: `{who, ip, address, new}`; `new` is true only for a first sign-in from that ip while
  `alerts.login_new_ip` is on (the shell notifies on `new`). `login_failed` events come once the
  failures for that name within 10 min reach `alerts.failed` (`{name, ip, count, via}`); every failure is
  logged. Repeated failures while locked are not logged again.
- Verify answers also carry `via` (`cookie|bearer|basic`). For users `id` is the user name; `revoked.ids`
  therefore also lists user names (role, password or TOTP changed, user removed) next to device ids.
  A device without an entry for the service in its scopes → `{ok: false, reason: "this device has no
  access to <service>"}`. `revoked` answers `now` too (the client polls from that). Revocations are kept
  a day. Bearer failures are counted and logged (key `#token`) but a correct token is never refused
  because of them (an old token retried by a PC would else lock out the whole address); Basic with
  user + password is locked like the login.
- `on_behalf` (service-key mint): `{name, kind, scopes, mac?, on_behalf: {cookie|bearer|basic, ip}}` –
  the caller's own credential, which core verifies itself; it needs `<service>` `admin`; scopes only
  `<service>` and `core: ["read"]`. `by` becomes `"<who> via <service>"`.
- `POST /api/auth/totp/off {name?}`: an admin (confirmed) may turn off someone else's TOTP;
  `svg` in `totp/start` is empty unless segno is installed (the portal draws the QR itself).
- Non-admin users get their own lines of `/api/log` and their own sessions only; a device without
  core admin sees no sessions.
- `GET /api/guard` also has `stopped` (containers the guard stopped, until they are seen running
  again after being stopped). Pressure events/log carry `told` (services that took the POST) and
  `stopped`. Going down from `critical` waits the same 2 min and then goes straight to the level the
  sample has (`ok` or `tight`), sending that level.
- More log kinds than the contract lists: `device_changed`, `user_changed`, `settings_changed`,
  `service_changed`.
- ctl extras: `passwd NAME --clear-totp` (rescue), `adduser/passwd --password P`, `mint … --mac`,
  `settings get|set`. `import-nas` copies nas.db (and its WAL) to a temp folder first, since `/storage`
  is mounted read-only; NAS device kinds other than pc/laptop/phone become `other`; NAS device ids are kept
  (they do not start with `dev_`; `imported: true` in the device list).
- `pressure_route(app, key, callback)` in the client: `key` is the key, a path to it, or a `Core`;
  the route answers 403 for a wrong key, 400 for an unknown level. The NAS's auth middleware must let
  `/api/core/pressure` through (it checks the key itself).

### pc and shell
- `nas.py`: `scripts/nas/core.py` (where core is, `Core.call` → `(status, data)` that never raises; status 0 =
  unreachable). Op `core` refuses paths not under `/api/` and sends `X-Pshell: 1` always (Bearer is exempt
  from CSRF anyway). Op `corestate` takes `{fresh?}`, answers `{reachable, linked, url, me, guard, health,
  services, error, at}` (`linked`: the event stream is up), cached 15 s; it unwraps core's `{services}` and
  `{sample}`. Extra event `core:link {reachable, linked, url}` when the stream comes or goes. Relayed events
  keep core's fields and `type`, plus `event: "core:<type>"`. The relay runs only while the NAS is connected
  (backoff 2 → 60 s); with `core_url` set the ops also work while the NAS is not connected.
- Tests: `scripts/nas/tests/test_core.py` against `tests/fake_core.py` (a fake core in core's shapes and units
  plus a bare fake NAS; `python3 fake_core.py --core-port P --nas-port Q --live` serves both for a nested
  shell; `POST /fake/emit {event}` sends an event, `POST /fake/drop` breaks the streams).
- Shell: `Netcore` turns samples from MB into bytes (it takes `mem_total < 1e7` as MB), reads `throttled` as
  the firmware bit field, `admin` from `me.user.role` or `me.device.scopes.core`. Toasts use icon-theme names
  (`network-server`, `dialog-warning`, …), as `Notifs.post` wants. A `login` toast only when `new` is true
  (also `new_ip`/`first`); `login_failed` at most one toast per name+ip in 10 min; `pressure` critical names
  `stopped` from the event (else asks `/api/guard` 4 s later). Plugin `netcore` (category NAS, requires
  `nas`, on by default). IPC `netcore status|open|portal|refresh`.
- Server page anchors `server-core|services|health|devices|sessions|log|users|settings` (`ipc settings open
  server#server-devices`). Confirm dialogs are the page's own inline `Ask` strips (as the NAS page's risky
  switches ask), for: restart/stop/start/pause of a service (`really: true` added for critical ones),
  rotate and revoke of a device, removing a user, the critical settings `totp_required` and `guard_stop`
  (both directions). Only a yes sends `confirmed` (→ `X-Pshell-Confirmed: 1`). Ending a session uses the
  shell's two-click button. Service actions show only when docker knows the container (`container` not
  null) and never for `pshell-core`. Adding devices stays on the NAS page (minting through the NAS).
- Devices card, sharing: own devices (and, for an admin, all) list `grants` as "Shared with" rows. With
  core `admin` on this PC (`Netcore.admin`) they are managed inline (View/Control, ×, "Share with…" from
  `/api/users`, level view; `Netcore.grant/ungrant`); a read-only token cannot manage grants (owner signed
  in or admin, access.py), so there the rows are read only and "Share…" opens the portal at
  `/devices/<id>`. Devices shared with this PC's member show their level and "from <owner>", without
  rename/token/revoke/scopes. A `grants` event reloads the list.
- The control centre tile shows only once core answered (so nothing is there before core is deployed);
  `>server` replaces the `server` alias of `>nas` (aliases `core`, `pi`, `services`).
- NAS page in core mode (`Netcore.online`): the Devices card gets a line to the Server page (the list and
  Wake stay), and `totp_required`/`session_days` give way to a line to the Server page. With the plugin
  off or core away it is as before. The NAS card shows a line while the guard is not `ok`.

### web
- Files: `pcore/web/index.html`, `css/{base,app,views}.css` (copied from `nas/web`, file-manager parts
  dropped) + `css/portal.css` (the portal's own), `js/` (`util`, `ui`, `motion`, `icons`, `theme` copied
  and trimmed from `nas/web/js`; `api`, `store`, `app`, `main`, `confirm`, `charts`, `views/*`),
  `vendor/fonts/*`, `vendor/qrcode.js` (the NAS's MIT QR encoder). No build, no CDN.
- Routes are real paths: `/`, `/services`, `/services/<name>`, `/devices`, `/sessions`, `/security`
  (`?log=1` scrolls to the log, `?totp=1` opens the setup), `/health` (`?hours=168` for 7 days),
  `/settings`, `/login`, `/logout`. All assets are referenced absolutely (`/css/…`, `/js/…`), so the
  index served for any non-API path works at any depth.
- Sign-in sends `next` along. After success: a portal path (same origin) is followed after the web's
  own check; another origin only when the server's answer has it in `next` *and* it is http(s) on the
  same hostname. A portal page opened while signed out comes back after the sign-in
  (`/login?next=/devices`). Lock: 429 / code `locked`, minutes from `retry` (also `retry_after`,
  `until`), counting down; the TOTP step on `{need: "totp"}`. `me.setup_totp` (or `totp_required` and
  no TOTP) → a toast leading to `/security?totp=1`. `/logout` is handled by the server; the web's own
  `/logout` (POST logout, then `next`) is only the fallback.
- Confirm sheet (`js/confirm.js`): re-reads `/api/auth/me` first; when `confirmed_until` is less than
  8 s ahead it asks the password (and the code when `me.user.totp`) inside the same sheet and posts
  `/api/auth/confirm` before the call; a 403 whose code contains `confirm` opens the password again.
  Used for: service restart/stop/start/pause/unpause (critical services add a "Yes, really" switch and
  send `really: true`), TOTP off (own; and for another user with `{name}`), removing a user, the
  settings in the server's `critical` list (switches and numbers), revoking the device the caller is,
  and a `PUT /api/services/<name>` answered with 403 `confirm` (shed/critical changed). Plain confirm
  sheets (no password): revoke another device, rotate a token, end sessions, make someone admin,
  give a device an `admin` cap.
- New device / rotated token: the token is shown once with a copy button and a QR code drawn in the
  browser; the QR holds `{"core": "<origin of the portal>", "id": "<device id>", "name", "token"}`
  (assumption – the phone app would read this to pair; nothing reads it yet).
- Shapes read: bare lists and wrapped ones (`{services|devices|users|sessions|log|samples}`) both work;
  `/api/settings` `{settings, critical}` or the bare object; samples in MB, kB or bytes (told apart by
  size); `container` object or null, `container_name`, `config` (the editor edits `config` when present),
  `since`, `http {status, ms}`; guard `actions` sorted by `at` here, `stopped` shown with links.
- Live: `/api/events` with backoff 1.2 s → ~38 s (+ jitter), reconnect on `online`/visible; while the
  socket is down the pages poll every 30 s. Toasts: `service` changes, `pressure` (with
  `available_mb`, `stopped`), `login` of others (own only when `new`), `login_failed`, `locked`,
  `device` added/revoked (not on the Devices page, which says it itself).
- Look: `GET /api/theme` is tried (404 now) for wal's `colors.json` like the NAS web; without it the
  default palette follows the system's light/dark, and the top bar has a Light/Dark/System menu
  (per browser, localStorage `core.scheme`).
- Would be nice from the server (the web shows them when present, works without): `GET /api/theme`
  (the palette the PC pushes to the NAS – push it to core too, or proxy the NAS's), `last_login` per user
  in `/api/users`, `http.at` (when the probe ran) per service, `expires`/`address` per session (expires
  is there), a `logout` event (the Sessions page listens for it).
- Tested: with a mock core (scratchpad) in Chromium and Firefox, 1440×900 and 390×844, dark and light,
  every page clicked through (sign-in, lock, TOTP, next, actions with and without a fresh confirmation,
  editor, add service, new device + QR, scopes, revoke, sessions, TOTP on/off, users, log filters,
  charts by pointer and keys, critical settings, events, keyboard), and against `pshell_core --dev`
  (no docker) for every page's reads.
