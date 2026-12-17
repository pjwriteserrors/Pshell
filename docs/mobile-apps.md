# Planung: eigene Apps pro Bereich, alles über pcore synchron

Stand 2026-12-08. Planungsdokument, nichts davon ist gebaut. Offene
Entscheidungen stehen am Ende; getroffene unter „Entschieden“.

## Ziel

1. Die eine Handy-App (`dev.pshell.app`, ~70 Features in 6 Gruppen) **und**
   das pcore-Portal (`pcore/web`, eine Seite für alles) werden in **eigene Apps
   pro Bereich** aufgeteilt: native Android-Apps mit eigenen Widgets und
   gleich geschnittene Web-Apps für die Bereiche, die heute schon im Portal
   sind.
2. **Alle Nutzerdaten liegen auf pcore** (netcore, `:8097`). PC, Laptop und
   Handy sind Clients mit lokalem Cache. Was auf einem Gerät geändert wird,
   ist auf allen anderen da – ohne dass der PC laufen muss.
3. **pcore ist die Basis-App**: Anmeldung, Geräte, Sync, Schlüssel und die
   Verbindung zu den PCs stecken in einer App, auf die alle anderen bauen.
4. **Rechenarbeit** (KI, Whisper, Fingerprints, Schnitt, Upscale, Mixdown)
   läuft nie auf dem Handy, sondern auf dem PC (oder dem Pi, wo es leicht ist).
5. **Geheimnisse sind Ende-zu-Ende verschlüsselt**; pcore sieht sie nie im
   Klartext.

## Entschieden

- Basis-App ist **pcore** (heute `mobile/core`, WebView „netcore“), sie
  übernimmt auch die Aufgaben der bisherigen Link-Verbindung zu den PCs.
- **NAS** bekommt eine eigene App.
- **Lyrics-Editor (Rhymes)** bekommt eine eigene App.
- **Licht** (WLED, OpenRGB, Lampen, Szenen) gehört in die **Smart-Home**-App,
  neben Steckdosen und Geräte (entschieden 2026-12-09; vorher zwei Apps).
- Das **pcore-Portal** wird ebenso in Apps aufgeteilt.
- **Geheimnisse Ende-zu-Ende verschlüsselt.**
- **Pakete** (Sendungsverfolgung), Erinnerungen, Kontakte, Orte und
  Meetings gehören in die **Kalender-App**.
- Eigene Apps auch für **Spiele**, **Wörterbuch & Übersetzung** und
  **KI-Chat**.
- Bildschirm und Spiele über **Sunshine/Moonlight**; die Apps leiten an die
  **Moonlight-App** weiter (kein eingebautes `moonlight-common-c`).
- **Gratis-Spiele und Wunschliste** in die Spiele-App.
- **Streams-Daemon auf netcore** (ohne KI, Analyse, Player-Proxy).
- **Freitext über CRDT** (Automerge).
- **Kopplung über pcore-Zertifikate**, QR-Code nur noch für fremde Geräte.
- **Ausgaben** eigene App, mit der Kalender-App verbunden.
- **Preis- und Seiten-Watches** in der Kalender-App.
- **Look je Gerät** (übernehmbar von einem anderen Gerät).
- **Sprache Englisch/Deutsch** (2026-12-17): netcore wählt sie für alle Apps
  (Apps › Einstellungen, reist mit der Palette), jede App kann sie in ihren
  Einstellungen bzw. im Zahnrad-Blatt überschreiben. Texte bleiben englisch im
  Code und laufen über `tr()` (`lib/ui/Lang.kt`), Deutsch je App in
  `German.kt`, die Libs in `LangShared.kt`; `mobile/check-lang.py` findet
  fehlende Einträge. Mockup: `docs/mockups/redesign/language.html`.
- **Web-Apps nur für das, was schon im Portal ist** (Basis, Kalender,
  Smart Home mit Licht, Remote/Canvas, Ausgaben, NAS, Spiele-Seite). Neue Bereiche
  (Streams, Musik, Rhymes, Arbeit, KI-Chat, …) nur nativ; Web später bei
  Bedarf, die Logik liegt ohnehin in pcore.
- **Spotify und Smart Shuffle** bleiben Randnotiz, erst wenn alles andere
  fertig ist.
- Video, Bildbetrachter und PDF kommen in **NAS** und **Dateien**.
- **Kunden** in Nachrichten.
- Raus: Bitwarden (auch nicht in pcore), WhatsApp, Unnützes Wissen, RPG
  (auch aus der Shell), Browser-App.

## Ausgangslage

- Handy ↔ PC: TLS-WebSocket zum Phone-Daemon (`scripts/phone/pshell_phone`),
  der fragt die Shell (`core/phone/*Topic.qml`). Daten leben fast alle **lokal
  auf dem PC** in `~/.local/state/pshell/*.json` und einigen DBs.
- Handy ↔ pcore direkt: nur NAS, Kalender (Baikal), Erinnerungen. Der Rest
  von pcore (Smart Home, Saugroboter, Waschmaschine, WLED, Canvas, Ausgaben,
  Pakete/Watches, Spiele, Lesen) ist nur im Portal oder in der Shell.
- Laptop und PC haben **getrennte** Zustände (eigene `notes.json`,
  `streams.db`, `shelf.json`, …). Ausnahmen über die NAS-`kv`
  (`streams` Fortschritt, `shelf`, `backup`, `saves`) – das geht in den
  pcore-Sync über.
- Portal (`pcore/web`): eine SPA mit Home, Services, Devices, Sessions,
  Calendar, Expenses, Reminders, Smart home (Vacuum, Washer, LED strips),
  Canvas, Health, Security, Settings. NAS-Web (`nas/web`) ist eine eigene SPA
  (Dateien, Fotos, Freigaben, Aufgaben, Speicher, Duplikate, Papierkorb,
  Aktivität, Geräte, Einstellungen).

---

## Teil A: pcore als einzige Datenquelle

### Prinzip

```
 PC (Shell)  ─┐                        ┌─ Rechenaufträge ─► PC-Worker (KI, ffmpeg, Whisper)
 Laptop      ─┼─ HTTPS/WS ─► pcore ────┤
 Handy-Apps  ─┤   (Cache + Outbox)     └─ Daten: core.db (+ Dateien auf der NAS)
 Web-Apps    ─┘
```

- **pcore ist die Wahrheit.** Jeder Client hält einen lokalen Cache, liest
  daraus (schnell, offline) und schreibt Änderungen in eine **Outbox**, die an
  pcore geht, sobald es erreichbar ist (zuhause direkt, unterwegs über VPN).
- **Änderungen kommen als Events** über `/api/events` an alle anderen Geräte.
- **Offline geht alles weiter**: pcore nicht erreichbar → lokal arbeiten,
  später abgleichen. Kein Feature darf ohne pcore kaputt sein.
- Der PC-Daemon (`pshell_phone`) bleibt für das, was **wirklich am PC** ist:
  Eingabe (Touchpad, Tastatur), Fenster, Bildschirm, Ton, Player, Prozesse,
  Hardware. Er ist kein Datenspeicher mehr.

### Generischer Sync-Dienst (`pshell_core/sync.py`)

Ein gemeinsamer Mechanismus für alles ohne eigene Logik; Domänen mit eigener
Logik (Kalender, Erinnerungen, Watches, Streams, Ausgaben) behalten eigene
Endpunkte, melden Änderungen aber genauso.

- **Sammlungen** (`notes`, `todos`, `shelves`, …) aus **Datensätzen**
  `{id, rev, hlc, updated_by, deleted, data}`.
- `GET /api/sync/<collection>?since=<cursor>` → Änderungen seit dem Cursor.
- `POST /api/sync/<collection>` mit `{id, base_rev, data | deleted}` →
  angenommen oder Konflikt.
- Event `sync {collection, cursor}` über `/api/events`.
- **Konflikte**: pro Feld zusammenführen, bei gleichem Feld gewinnt die
  spätere Änderung (Hybrid Logical Clock, nicht die Gerätezeit).
- **Freitext als CRDT** (Notizen, Todos, Lyrics, Mail-Entwürfe): Automerge
  (ein Rust-Kern mit Bindungen für JVM/Android, Python und JS, also für App,
  Shell-Helfer, pcore und Web gleich). Gleichzeitige Änderungen auf mehreren
  Geräten werden Zeichen für Zeichen zusammengeführt, nichts geht verloren.
  pcore speichert das Dokument und reicht Änderungen weiter; Verlauf wird
  regelmäßig verdichtet (Pi-Speicher).
- **Geltungsbereich** je Sammlung: `user` (folgt dem Nutzer über alle
  Geräte) oder `device` (je Gerät, aber auf pcore gesichert; „Einstellungen
  vom PC übernehmen“ liest die eines anderen Geräts).
- **Rechte** über die Geräte-Scopes von pcore (`sync:notes:rw`, …).
- **Dateien** liegen auf der NAS, der Datensatz verweist darauf.
- **Pi-Grenzen**: SQLite, keine großen Blobs in der DB, Memory-Guard gilt,
  Tombstones nach 30 Tagen weg.

### Ende-zu-Ende-verschlüsselte Geheimnisse (`vault`)

- Eine Sync-Sammlung `vault`, deren `data` nur Chiffretext ist
  (XChaCha20-Poly1305, libsodium).
- **Ein Tresorschlüssel pro Nutzer.** Er liegt auf jedem Gerät, verpackt
  mit dessen eigenem Schlüsselpaar (X25519): Android Keystore auf dem
  Handy, Keyring/TPM auf PC und Laptop. pcore speichert nur die verpackten
  Kopien.
- **Neues Gerät**: bekommt den Schlüssel nur, wenn ein vorhandenes Gerät es
  bestätigt (Push in der Basis-App mit Fingerabdruck, oder QR-Code am PC).
  Dazu ein **Wiederherstellungsschlüssel** zum Ausdrucken, falls alle
  Geräte weg sind.
- **Gerät entfernen** in pcore → neuer Tresorschlüssel, alles neu
  verschlüsselt, verpackt nur für die übrigen Geräte.
- **Was hinein gehört**: Identitäten, Mail- und Konto-Passwörter, API-Keys
  der Clients (YouTube, Twitch), Microsoft-Token, Wiederherstellungs- und
  Backup-Schlüssel (`nas-restic.key`), Teamwork-Zugang.
- **Was nicht hinein kann**: Schlüssel, die pcore selbst benutzt, um für
  einen zu arbeiten (17TRACK-Key der Watches, Baikal-Passwort, Tokens für
  Smart Home). Die bleiben serverseitig, verschlüsselt im Ruhezustand, und
  sind als solche gekennzeichnet.
- **Bitwarden** kommt nicht in pcore und nicht in den Tresor.
- Web-Apps: entsperren mit Passphrase oder WebAuthn (PRF), Schlüssel nur im
  Speicher des Tabs.

### Clients

- **Shell (PC/Laptop)**: Dienst `Sync.qml` plus Helfer `scripts/sync/` (Cache
  als SQLite unter `~/.local/state/pshell/sync/`, Outbox, Event-Abo,
  Tresor). Die Dienste (`Notes.qml`, `Todos.qml`, …) lesen und schreiben
  über ihn statt in ihre JSON-Dateien.
- **Handy**: `:lib:sync` (Room-Cache, WorkManager-Outbox) und `:lib:vault`,
  bereitgestellt von der Basis-App.
- **Web**: `pcore/web/lib/sync.js` (IndexedDB-Cache, Outbox).
- **Migration** je Domäne: der PC lädt seinen Stand hoch, der Laptop führt
  seinen danach zusammen (Freitext über CRDT, sonst pro Feld). Alte JSON-Datei
  bleibt eine Weile als Backup; die NAS-`kv` (`streams`, `shelf`) zieht um.

### Was wohin gehört

`user` = über alle Geräte gleich, `device` = je Gerät (auf pcore gesichert),
`lokal` = bleibt auf dem Gerät, `vault` = Ende-zu-Ende verschlüsselt.

| Daten (heute) | Bereich | Wohin |
|---|---|---|
| `notes.json`, Todos (`~/todo`, `todo-*.json`) | user | sync `notes`, `todos` |
| `shelf.json` + `shelf/`, NAS-kv `shelf` | user | sync `shelves`, Dateien auf NAS |
| `reminders.json` | user | gibt es auf pcore, Rest umstellen |
| Kalender (Baikal, Microsoft) | user | Baikal über pcore (gibt es); Microsoft-Token in den vault bzw. pcore |
| Pakete, Preis- und Seiten-Watches | user | gibt es auf pcore (`watches.py`) |
| `streams/streams.db`, NAS-kv `streams` | user | Domäne `streams` auf pcore (Teil C) |
| `video-progress.json`, `music-session.json`, `reader.json`, `pdf-files.json` | user | sync `progress` |
| `lyrics.json`, `song.json`, Playlists | user | sync `music` |
| `~/Music/Lyrics` (Rhymes-Bibliothek) | user | Dateien auf der NAS, `song.json`/`lyrics.txt`/`ideas.json` als sync `rhymes` |
| `messages/`, `mail-kept.json`, `newsletters.json`, `mail-ai.json` | user | Mail bleibt IMAP; Snooze, gemerkt, Entwürfe, Outbox als sync `mail` |
| `identities.json` | vault | |
| `whatsapp/session.db` | lokal | bleibt am PC |
| qtrack, `timer-guard.json` | user | sync `tracking` (Timer läuft geräteübergreifend) |
| `breaks.json`, Wasser, Kopfschmerz | user | sync `health` (erledigt 2026-12-10, Adapter `Health`) |
| `rpg-state.json` | – | entfällt mit dem RPG |
| `world-*.json` (die gewachsene Welt) | user | sync `world` |
| `screentime.json`, `launcher-usage.json`, `downloads-stats.json` | device | sync, Auswertung über alle Geräte |
| `games.json`, `game-sessions.json`, `party.json`, NAS-kv `saves` | user | sync `games` (Deals/Wünsche gibt es) |
| `places.json`, Kontakte | user | sync `contacts`, `places` (Kalender-App) |
| `dictionary.json`, Übersetzungsverlauf | user | sync `dictionary` |
| `customers.json`, Snippets | user | sync `customers`, `snippets` (Nachrichten) |
| KI-Chat-Verläufe, `launcher-ai-state.json` | user | sync `chats` |
| `browser-*.json` | user | sync `browser` (Lesen/Highlights gibt es) |
| `palette.json`, Stile, Studio-Kombinationen, `sounds.json` | device | sync `look` je Gerät; „Look von Gerät X übernehmen“ |
| `plugins.json` | device | sync je Gerät |
| `bar.json`, `corners.json`, `app-tray.json`, `display-profiles`, `mouse.json`, `keyboard.json`, `touchpad.json`, `headset.json`, `apex*`, `hpcamera*` | device | sync je Gerät |
| `commands.json` (Handy-Befehle) | user | sync `commands` |
| `printer.json`, `lighting.json`, `vms.json` | device | an dem Gerät mit der Hardware |
| `nas.json`, `keyring.cred`, `nas-restic.key`, `microsoft.json` | vault / Token je Gerät | |
| `bitwarden.json` | lokal | nicht in pcore |
| Caches (Thumbnails, Floorp-CSS, `.xpi`) | lokal | |

---

## Teil B: Die Apps

### Übersicht

| # | App | Kern | Widgets |
|---|---|---|---|
| 0 | pcore (Basis) | Konto, Sync, Tresor, PC-Verbindung, Verwaltung | Pi-Gesundheit, PC-Status, Zwischenablage |
| 1 | Remote | PC steuern, Bildschirm über Sunshine/Moonlight | Media, Befehle, PC wecken/sperren, Canvas-Szenen |
| 2 | Streams | alles wie am Desktop, eigener Player | Live, Nächste Folge, Wochenplan |
| 3 | Kalender & Wetter | Kalender, Erinnerungen, Pakete, Kontakte, Orte, Meetings, Wetter | großer Kalender, Heute, Agenda, Monat, Wetter, Erinnerung, Pakete |
| 4 | Musik | Bibliothek, Player, Lyrics, Erkennung | Player, Lyrics-Zeile, Erkennen |
| 5 | Rhymes | Lyrics-Editor, Beat, Takes, Daily Beats | Wort/Beat des Tages, letzter Song, Schnell-Idee |
| 6 | NAS | Dateien, Fotos, Viewer, Teilen an NAS, Backups | Upload, Speicher, „vor einem Jahr“, letzte Dateien |
| 7 | Dateien (PC) | PC-Dateien, Regale, Downloads mit Download-Watcher, Torrents, Viewer | Regal, Downloads, Übertragungen |
| 8 | Nachrichten | Mail, Newsletter, Identitäten, Kunden | Ungelesen, letzte Chats |
| 9 | Arbeit | Zeiterfassung mit Teamwork, Todos, Lesen (Notizen → Mind, Agenten → System) | Timer, Todos, Agenten (öffnet System), Augenpause |
| 10 | Smart Home | Licht (WLED, OpenRGB, HA-Lampen, Szenen), Steckdosen, Energie, HA-Geräte, Roboter, Waschmaschine, Drucker | Szenen, Streifen, alles aus, Steckdosen, Strom/Kosten, Geräte |
| 11 | Ausgaben | Gruppen, Anteile, Fälligkeiten | Monat, nächste Fälligkeit |
| 12 | System | Monitor, Task-Manager, Updates, SSH, VMs, Studio, VPN | CPU/RAM/Temperatur, Updates |
| 13 | Uhr & Gesundheit | Amazfit, Gesundheit, Kopfschmerz, Wasser | Schritte/Schlaf, Wasser |
| 14 | Spiele | Bibliothek wie am PC, Start über Sunshine/Moonlight, Gratis-Spiele, Wunschliste | Spielstatistik, Gratis-Spiele, Angebote |
| 15 | Wörterbuch & Übersetzung | Wörterbuch und Übersetzer wie am PC | Suchleiste Wörterbuch, Suchleiste Übersetzung |
| 16 | KI-Chat | lokale Modelle aller PCs, Modelle installieren | Schnellfrage |
| 17 | Mind | Stimmung, Tagebuch, Zusammenhänge, Ende-zu-Ende-verschlüsselt | neutraler Check-in (ohne Inhalt) |
| 18 | Skin | Hautpflege-Routine, Produkte mit Bewertung, Kalender, Duschtage | nächste Routine zum Abhaken, Heute, Duschtag |

### 0. pcore (Basis-App)

Aus `mobile/core` (heute WebView) wird die native **Basis-App „pcore“**. Sie ist
die einzige App, die man einrichten muss; alle anderen setzen sie voraus.

- **Konto**: Anmeldung bei pcore (Passwort, TOTP), Geräte-Token, Wechsel
  zuhause/VPN (wie heute im WebView).
- **Sync-Dienst** und **Tresor** für alle Apps (Cache, Outbox, Events,
  Schlüssel im Keystore, Bestätigen neuer Geräte per Fingerabdruck).
  Der Bitwarden-Tresor gehört **nicht** dazu.
- **PC-Verbindung** (bisher Link in `dev.pshell.app`): Verbindung zu allen
  PCs, Theme, Benachrichtigungen beider Richtungen, Zwischenablage, Teilen
  („An PC“, „Weiter am PC“), Anrufe, Finden, Entsperren/sudo per
  Fingerabdruck, Anwesenheit.
- **Kopplung über pcore** (entschieden): PCs und Handy desselben Nutzers
  kennen sich aus der Geräteliste von pcore; pcore stellt die Zertifikate
  aus (eigene CA, Gerät entfernen = Zertifikat zurückgezogen), der QR-Code
  am PC ist nur noch für fremde Geräte nötig. Der Datenweg
  Handy ↔ PC bleibt direkt (Latenz).
- **Verwaltung** (bisher Portal): Dienste, Geräte, Sitzungen, Sicherheit,
  Pi-Gesundheit, Benutzer, Einstellungen.
- **Suche über alle Apps** inkl. Umrechnen (`5 kg in lb`).
- **App-Start**: Übersicht der installierten Pshell-Apps, Benachrichtigungen
  und Events aus pcore.
- Textauswahl- und Teilen-Einträge bringt jede App selbst mit („Übersetzen“
  → Wörterbuch & Übersetzung, „KI fragen“ → KI-Chat, „Schnell lesen“ →
  Arbeit, „Auf NAS speichern“ → NAS).
- Feature-Apps binden sich über einen Bound Service (`signature`-Permission)
  an pcore: eine Anmeldung, eine Verbindung pro PC, ein Akkuverbrauch. Ohne
  Basis-App: Hinweis zum Installieren.
- Gradle: `:lib:core` (pcore-Client, Konto), `:lib:link` (PC-Protokoll),
  `:lib:sync`, `:lib:vault`, `:lib:ui` (Theme, Icons, Glance-Bausteine),
  `:lib:viewer` (Bild/Video/PDF für NAS und Dateien), `:lib:stream`
  (Sunshine starten, koppeln, an Moonlight weiterleiten – für Remote und Spiele) und `:apps:core`,
  `:apps:remote`, …; alle mit demselben Schlüssel signiert.

Widgets: Pi-Gesundheit, Status der PCs (wach, gesperrt), Zwischenablage an PC.

Geräte teilen (2026-12-10, docs/core.md „Users, devices, sharing“): Devices
zeigt die eigenen Geräte und darunter „Shared with you“ (geteilte mit
Control/View-Badge und „from <Besitzer>“). Eigene Geräte haben „Share“
(langer Druck oder Schnellaktion): Sheet mit „Shared with“ (View/Control,
entfernen) und „Share with…“ (Nutzer aus `/api/users`, Stufe view), über die
angemeldete Sitzung. View = nur Status: kein Wecken/Sperren auf Home, im
PC-Widget und in Remote (Power-Knopf, Widget), `access` aus `/api/power`.

- **App Store** (Tab „Apps“, Entwurf `docs/mockups/netcore-apps.html`): alle
  APKs liegen auf pcore (die letzten 3 Builds je App), jeder Build an einem PC
  lädt sich selbst hoch; netcore installiert per Klick (PackageInstaller) und
  aktualisiert automatisch (Standard an, nur im WLAN, eine Benachrichtigung
  danach). Ab dem ersten Update über netcore ist netcore der Installer der
  Apps, dann fragt Android nicht mehr nach. Die Build-Nummer kommt aus git
  (Anzahl der Commits), „What’s new“ aus den Commits der App.
  Gebaut 2026-12-14: pcore `pshell_core/appstore.py` (`/api/apps`, Event `apps`),
  `scripts/apps/publish.py` (läuft nach jedem `mobile/build.sh … assemble…`,
  `PSHELL_NO_PUBLISH=1` lässt es; Zertifikat per apksigner, ein anders
  signierter Build wird mit 409 abgelehnt), versionCode = Minute des Builds
  seit 2026-01-01 und versionName = Anzahl der Commits (`mobile/build.gradle.kts`),
  netcore `apps/AppStore.kt` + `ui/AppsScreen.kt` (stündlich im WLAN und nach dem
  Event, PackageInstaller mit `USER_ACTION_NOT_REQUIRED` und Update-Ownership).
  Korrigiert 2026-12-14: eine Warteschlange für alles (ein zweiter Klick,
  „Update all“ oder der Hintergrund-Check reihen eine App, die schon wartet
  oder lädt, nicht noch einmal ein), vor jeder Installation wird geprüft, ob
  der Build schon drauf ist, eine fertig geladene APK bleibt bis zur
  erfolgreichen Installation liegen (ein neuer Versuch lädt nicht neu), und
  neue Veröffentlichungen brechen einen laufenden Check nicht mehr ab
  (`APPEND_OR_REPLACE` statt `REPLACE`).
  Signatur: Jeder PC, der Apps baut und veröffentlicht, braucht dieselbe
  `~/.android/debug.keystore` (die von cogi, sha256 `2a286dae…87b9`), sonst
  lehnt der Store den Build ab (409) und Android könnte nicht updaten.
  2026-12-14 an iseeu geschickt (`phonectl send iseeu …`).

Stand 2026-12-14: Redesign umgesetzt (`docs/mockups/redesign/netcore.html`,
`netcore-widgets.html`): Akzent `AppAccent.Netcore`, schwebendes Dock mit
Update-Zähler am Apps-Tab, große Titel, PC-Karten färben sich nach Zustand
(grün offen, amber gesperrt/weckend, flach schlafend), Server als Hero mit
Ring (RAM/SSD) und Temperatur; die vier Widgets (PCs, netcore, Zwischenablage,
Senden) mit eigenem Layout je Größe über `:lib:widget`. Offen: Suche als
Launcher mit Treffern aus den anderen Apps (braucht Such-Provider der Apps),
ein Benachrichtigungs-Eingang für pcore-Ereignisse aller Apps (Glocke),
24-h-Lastkurve im netcore-Widget (pcore hält keine Historie für Geräte).

Stand 2026-12-17: **Struktur** nach `docs/mockups/redesign/structure-kit-netcore.html`
(Kit aus `:lib:ui`). Tabs vorher Home · Devices · Vault · Server · Apps, jetzt
**Home · Network · Vault · Apps**. Home: Kit-Kopf „Home“ mit Suche und Zahnrad
(Gruß, Avatar, Glocke und Suchfeld weg), Statuszeile, Tresor-Anfrage nur solange es
eine gibt, PC-Karten als Aktionskarten (Tippen öffnet das Geräte-Sheet), Ideas-Karte,
Apps mit Link „Store“. Network = Server + Devices: Server-Hero, Dienste, Security,
Geräte mit **This phone** als erster Zeile (statt drei Ebenen tief), geteilte Geräte,
Sitzungen; Pair ist Icon im Kopf (kein FAB). Ein Geräte-Sheet für Home, Network und
Suche (Zwischenablage, Senden, Finden/Zeiger, Sperren/Wecken; Share, Rename, Remove).
Apps ist der einzige Store (App-Store-Zusammenfassung vom Server weg), „Check now“ ist
das Icon im Kopf. Eine **Settings**-Seite vom Zahnrad auf Home: App store (Auto-update,
Wi-Fi, Benachrichtigung), Widgets (Hintergrund), Account (Server-Adresse, Sign out –
vorher im Devices-Menü), Language als letzte Zeile. Suche (Lupe auf Home): zuerst
**Umrechnen** (Einheiten, Zahlensysteme, Zeiten offline, Geld zu den Kursen eines
verbundenen PCs; `convert/Convert.kt`, aus Words hierher verschoben, Words hat keinen
Umrechner mehr), dann Geräte, Apps, ein Wort → Eintrag in Words, Einstellungen (springt
auf die Seite). Das Dock verschwindet auf Seiten unter einem Tab; Vault trägt einen
Punkt, solange ein Gerät wartet. netcore selbst hat keine Kopien von Drucker, Agents,
Sounds, Media, Commands, Touchpad, Updates oder VMs (nur Dienste für die
Besitzer-Apps: Druckerkamera-Proxy, Touchpad-Frames, PC-Player als Medien-Sitzung
unter This phone, Schnelleinstellungs-Kachel Play/Pause).

Stand 2026-12-17: **Ideas** in netcore (Entwurf `docs/mockups/redesign/netcore-ideas.html`,
freigegeben, Build 503489). Bleibt in netcore statt eigener App, weil es klein ist und
vor allem schnelles Festhalten braucht: Karte auf Home (Eingabe, Mikrofon, die zwei
neuesten), Liste mit Open/Done, Kategorien (eigene, mit Farbe) und Suche, Idee mit
Kategorie, Link, „Add to Todos“ (PC-Link `todos add`, mit Mockup-Link) und „Mark done“.
„Create mockup“ schickt die Idee an Claude: ein PC mit Claude Code (Sync-Daemon) oder
der AI-Worker auf dem Pi schreibt ein interaktives HTML-Mockup im Redesign-Kit, pcore
legt es ab (`/api/ideas/<id>/v<n>.html`, sandboxed) und schickt `idea`; netcore zeigt
„Mockup ready“ mit Open und Revise (Antwort direkt in der Benachrichtigung → neue
Version). Mockups öffnen in netcore (WebView) oder auf dem PC; Versionen v1, v2, …
mit der Änderungsnotiz. Teilen → „Idea“ (Text/Link) und Schnelleinstellungs-Kachel
„New idea“. Daten: Sync-Sammlung `ideas` (docs/core.md „Ideas“). Offen: Shell-Ansicht
(Launcher `idea:`, Liste) – braucht erst ein Mockup; Foto/Skizze an einer Idee.

Stand 2026-12-15: Benachrichtigungen dort, wo der Nutzer ist. Am PC nur PC,
am Handy nur Handy, sonst nur Uhr. Gehört in netcore (keine eigene App), weil
netcore die Handy-Benachrichtigungen und die Spiegelung der PCs schon trägt.
Entschieden wird auf pcore (`docs/core.md` › Presence): PC, netcore und
Health melden dorthin, netcore hört `presence` über seinen stillen Socket.
Rückfall ohne pcore: Der PC sagt im Topic `notifications`, ob jemand am PC sitzt (`away`, aus
`core/services/Presence.qml`: Eingabe in der letzten Minute oder ein
Player hält Idle bis 3 h) und ob die Uhr gerade Benachrichtigungen bekommt
(`watch`). netcore schaltet daraus eine eigene Nicht-stören-Regel
„PC or watch“ (`phone/Quiet.kt`): Handy nicht in der Hand (30 s Nachlauf)
und am PC oder Uhr zuständig, dann still. Anrufe und Wecker klingeln
weiter, die Benachrichtigungen bleiben in der Leiste.

### 1. Remote

Heute: Touchpad, Tastatur, Befehle, Terminal, Fenster, Launcher, Radialmenü,
Bildschirm (JPEG-Bilder), Schnelleinstellungen, Displays, Aufnahme, Sitzung,
Media-Player; Canvas im Portal.

Neu/besser:
- **Bildschirm performant über Sunshine/Moonlight** statt JPEG-Bildern:
  Hardware-Encoding am PC, Hardware-Decoding am Handy, niedrige Latenz, Ton,
  Touch, Tastatur. Die Grundlagen gibt es schon: pcore `/api/power` startet
  Sunshine beim Wecken (`stream`), koppelt mit PIN (`power_pair`,
  `sunshine.json`), `Remote.qml`/`scripts/remote/remote.py`. Die App startet
  Sunshine, koppelt automatisch und **leitet an die Moonlight-App weiter**
  (Shortcut-Intent mit Host und App), die sofort verbindet. Ist Moonlight
  nicht installiert, bietet die App die Installation an. Die JPEG-Ansicht
  bleibt als Vorschau/Notlösung.
- Medien-Fernbedienung als Vollbild (Player, Lautstärke pro App, Ausgabe).
- Air-Mouse per Gyro, Präsentationsmodus (Laserpointer = `Laser.qml`),
  Gamepad-Modus.
- PC wecken/ausschalten über pcore `/api/power`, schneller PC-Wechsel.
- Bluetooth, Helligkeit/DDC, Energieprofil, Nicht stören.

Widgets: Mediensteuerung, Befehls-Kacheln, PC wecken/sperren.

Stand 2026-12-08: native App `:apps:remote` (`dev.pshell.remote`) nach dem
freigegebenen Entwurf gebaut (docs/remote-app.md, Testliste
docs/testing/remote-app.md): PC-Start, Stream-Sheet (Sunshine starten/wecken,
Koppeln per PIN aus Moonlight über `power_pair`, Übergabe an Moonlights
`ShortcutTrampoline`), Touchpad ohne Scroll-Leiste (Gesten auf dem Handy,
neuer Binär-Frame `0x04` im Phone-Daemon, Air-Mouse per Gyro), Tastatur,
Medien, Befehle & Fenster, Präsentieren (Laser über neue
`session`-Aktion `laser`), vier Widgets. ICore Version 2 (`send`,
`sendBytes`, `blob`) in der Basis-App. Offen: Gamepad-Modus,
Auflösung/FPS an Moonlight (nimmt es nur aus den eigenen Einstellungen),
Terminal und Radialmenü aus der alten App.

Stand 2026-12-14: Canvas und das Szenen-Widget entfernt (Wunsch des Users).
Touchpad wie ein echtes Trackpad: ein Finger auf dem Handy wie bisher, ab dem
zweiten Finger gehen alle Finger roh an das virtuelle Clickpad am PC, libinput
und niri machen daraus Scrollen mit Schwung, Pinch, Zwei-/Drei-Finger-Taps und
niris Drei-/Vier-Finger-Wischgesten. Redesign-Entwürfe für alle Apps:
`docs/mockups/redesign/index.html` – Design, Widgets und die
Verbesserungsideen aller Apps am 2026-12-14 vom User freigegeben.

Stand 2026-12-14: Redesign umgesetzt (`docs/mockups/redesign/remote.html`,
`remote-widgets.html`): Akzent `AppAccent.Remote`, schwebendes Dock; PC-Tab mit
dem Bild des PC-Bildschirms als Hero (alle 20 s über `capture screen`, nur mit
Screenshot-Plugin) und „Stream“ darauf, Kacheln in ihren Farben; Trackpad als
eine Glasfläche mit Klickleiste und Gesten-Sheet; Lautstärke/Helligkeit als
große Füllbalken; Widgets Media, Commands, PC und neu Trackpad mit eigenem
Layout je Größe. Offen: Qualitäts-Chips an Moonlight (nimmt sie nur aus den
eigenen Einstellungen), Anzeige „Workspace 2“ bei Gesten (bräuchte Rückmeldung
von niri über den Daemon), Spielmodus-Befehl gemeinsam mit Games.

Stand 2026-12-16: Trackpad mit Vorschau (`ui/ScreenPreview.kt`): der Bildschirm des PCs
als 16:9-Karte über dem Pad (alle ~1,8 s, `capture screen`), Chips pro Monitor
(Standard der mittlere nach x), Auge in der Leiste schaltet sie ab.

Stand 2026-12-17: Struktur nach `docs/mockups/redesign/structure-home-pc.html`:
Tabs PC · Trackpad · Media · Commands. PC: PC-Name als Titel (Auswahl-Sheet),
Power-Icon → Neustart/Herunterfahren mit Bestätigung, Zahnrad → Einstellungen
(Bildschirmvorschau, Sprache zuletzt); schlafender PC als Leerzustand mit
„Wake“; vier Kacheln Trackpad, Keyboard, Present, Windows. Sperren/Schlafen nur
noch in Commands; die Fensterliste ist aus Commands auf die Seite „Windows“
gezogen (nach Workspace). Trackpad-Kopf: Tastatur + Gesten (Air mouse in der
Leiste unten). Media: „Nothing plays“ als kompakter Leerzustand, Lautstärken,
eine Link-Zeile zur Musik-App. Links von netcore: `dev.pshell.remote/.MainActivity`
mit Extra `open` = `pc` | `trackpad` (`touchpad`) | `keyboard` | `media` |
`commands` | `stream` | `windows` | `present`.

### 2. Streams

Heute: nur Weiterschauen und Live, Wiedergabe auf dem PC.

Ziel: alles wie auf dem Desktop.
- Plan/Woche (inkl. „Verpasst“, Ankündigungen, feste Zeiten), Heute Abend,
  Entdecken (Vorschläge, Teile, Kanäle zusammenlegen), Abos, Kanäle,
  Serien-Werkstatt (Regeln, „vielleicht“-Treffer entscheiden).
- Eigener Player auf dem Handy: Fortschritt über pcore in beide Richtungen,
  Intro/Outro/Stille überspringen (Marken aus `analysis.py`), SponsorBlock,
  Ton/Untertitel/Qualität pro Serie, Recap-Clip vor der nächsten Folge.
- Story/Recaps, Fragen (Q), Wer ist das (W), Charakterbögen, „Was gesagt
  wurde“, Highlights (H), Clips (X).
- Twitch-Chat, Together (auch über VPN).
- Offline: was nachts geladen wurde, aufs Handy holen.
- Benachrichtigungen: neue Folge einer Serie, Lieblingskanal live.

Rechnen: KI (`ai.py`, `sheets.py`), `analysis.py`, `recapcut.py`, Nachtladen
auf dem PC, über die pcore-Queue (Teil D).

Widgets: Wer ist live, Nächste Folge, Wochenplan.

Stand 2026-12-09 (docs/streams-app.md, Testliste docs/testing/streams-app.md):
native App `:apps:streams` (`dev.pshell.streams`) mit allen acht Screens des
Entwurfs. Die Daten kommen als Sync-Sammlung `streams` (Benutzer-Scope) auf
pcore: der Streams-Daemon am PC exportiert (`scripts/streams/phone.py`,
`phone.json`), `scripts/sync` (Adapter `Streams`) schickt es; Fortschritt
(`w:<video>`, neueres `at` gewinnt) geht in beide Richtungen, Entscheidungen
vom Handy (`do:<id>`: folgen, verwerfen, gehört dazu/nicht, gesehen,
Glocke, Regeln, Kanal hinzufügen) führt der PC einmal aus. Abspielen: Adressen
vom PC (verbunden, Topic `streams-pc`) oder von pcore (`/api/streams/play`,
yt-dlp im Container), Bild und Originalton getrennt (Media3 führt zusammen),
Twitch/live als HLS; SponsorBlock direkt vom Handy, Intro/Outro/Stille aus den
Marken des PCs, Recap vom PC vor der Folge. Wer/Frage/Highlights/Clip/„Am PC“
und Story/Wer ist wer/Gesagt nur mit verbundenem PC. Benachrichtigungen (neue
Folge, Lieblingskanal live, notfalls pcores Blick auf Twitch) und drei
Glance-Widgets. Offen: der Daemon selbst auf dem Pi (Feeds, Regeln, Entdecken
laufen noch am PC; PC aus = letzter Stand + Abspielen + Fortschritt), yt-dlp
auf dem Pi braucht für YouTube evtl. eine JS-Runtime/Anmeldung, Twitch-Chat,
Together, Offline/Nachtladen, Ton/Untertitel/Qualität pro Serie, Teile und
Kanäle zusammenlegen in Entdecken.

Stand 2026-12-14: Redesign umgesetzt (docs/mockups/redesign/streams.html): Akzent
Rot, schwebendes Dock, große Titel, „Continue“ als großes Bild oben bei Tonight.
Echtes Pausenmenü im Player (hoch und quer): abgedunkeltes Bild, Titel/Folge,
dicke Suchleiste mit Intro/Outro (grün), Sponsor (gelb) und Highlights,
Zeit-Blase beim Ziehen, ±10 s, vorige/nächste Folge, Stop, Play on PC,
Audio/Untertitel/Qualität (Tracks des Players), Tempo, Sleep-Timer (15/30/60 min,
Ende der Folge). Widgets neu mit `:lib:widget` (Live 1×1–4×4 mit Avataren,
Nächste Folge im Poster, Diese Woche). Offen: Vorschaubilder in der
Suchleiste (Storyboards müsste der PC exportieren), Recaps über das
Standardmodell (KI-Chat), Widgets ausblenden wenn leer.

Stand 2026-12-17: Struktur nach docs/mockups/redesign/structure-media.html.
3 Tabs Tonight, Explore, Library (vorher 5: Tonight, Plan, Explore, Series,
Channels). Plan ist das Segment „Week“ in Tonight; Series und Channels sind
Chips in Library (+ für Kanal hinzufügen dort). Die „maybe“-Folgen aller
Serien als eine Zeile „Inbox“ mit Zahl in Tonight → eigene Seite (Workshop
einer Serie zeigt weiter ihre eigenen). Kein Eintrag doppelt: was auf der
Liste für heute Abend steht, fehlt bei Continue/Also begun. Explore: Chips All ·
Channels · Series · No playlists (statt Filter-Icon). Zahnrad → Einstellungen
(Skip sponsors, Next episode automatically, Trim silence – die Einstellungen
des PCs, geändert über `do:`-Op `settings`), Language zuletzt. Kit-Teile
(PageHeader, BackHeader, EmptyState, ConfirmSheet statt Dialoge).

### 3. Kalender & Wetter

Heute: Baikal, Microsoft 365, Erinnerungen, Wetter, Asteroiden; Pakete,
Watches, Kontakte, Orte und Meetings nur in pcore/Shell.

Neu/besser:
- **Hauptkalender auf Baikal direkt**: in beide Richtungen synchron, offline
  im Cache, immer mit angezeigt. Zusätzlich in Androids Kalenderspeicher
  (CalendarProvider bzw. Sync-Adapter), damit ihn auch der Samsung-Kalender
  und andere Apps sehen.
- **Großer Kalender**: Monatsansicht wie der Samsung-Kalender mit den
  Terminen als Balken in den Tagen, Woche, Tag, Agenda; Wischen zwischen
  Monaten, Tippen öffnet den Tag.
- **Heute**: Termine, Wetter, Erinnerungen und Pakete auf einer Seite.
- **Pakete**: Sendungsnummer eintippen, aus der Zwischenablage, per Teilen
  (Versandmail, Link) oder Barcode scannen; Zusteller wird erkannt
  (`/api/watches/detect`). Liste mit Stufe (angekündigt → zugestellt),
  Verlauf, erwartetem Tag. Der erwartete Liefertag steht als Eintrag im
  Kalender; „in Zustellung“, „Abholung“, „zugestellt“ und „Problem“ kommen
  als Erinnerung (gibt es in pcore). Abholort mit Karte und Öffnungszeiten.
  In Mails erkannte Sendungen werden vorgeschlagen.
- **Beobachten**: Preis- und Seiten-Watches, Geschenkideen mit Erinnerung
  14 und 3 Tage vor dem Geburtstag (gibt es in pcore).
- **Erinnerungen** (gibt es): Satz → Erinnerung, Stufen bis Vollbild-Alarm,
  „wenn zuhause/weg“, „am PC“. Offline-Alarme der alten App sind in die
  Kalender-App umgezogen (2026-12-10, `alarm/`, docs/calendar-app.md „Alarms“):
  exakte Alarme aus dem Cache, Vollbild über dem Sperrbildschirm, Done/Snooze
  in der Warteschlange, zuhause/weg über das Heimnetz.
- **Kontakte** (`Contacts.qml`): Liste, Geburtstage im Kalender, Gäste und
  Orte von Terminen.
  pcore liefert sie jetzt selbst (`GET /api/contacts`, `/api/contacts/<uid>` mit
  den Geschenkideen); Geschenkideen hängen per `for.contact` am Kontakt.
- **Orte** (`Places.qml`): gespeicherte Orte für Termine, Fahrzeit,
  Erinnerungen beim Ankommen/Gehen.
- **Meetings** (`Meetings.qml`): beitreten hier oder am PC, Teilnehmer,
  Notizen zum Meeting.
- **Wetter**: zum Termin (Ort und Uhrzeit), Unwetterwarnungen,
  Regenradar, Stunden/Woche; Asteroiden.
- Termin aus einem Satz (gibt es), Fahrzeit zu Terminen mit Ort.

Stand 2026-12-08: nativ gebaut (`mobile/apps/calendar`, docs/calendar-app.md).
Dazu jetzt:
- pcore meldet jede Änderung an einem Baikal-Kalender als Ereignis `calendar
  {calendar}` an Besitzer und Geteilte – egal ob core, DAVx5 oder die Shell
  geschrieben hat (Sync-Token in Baikals sqlite, alle 20 s und sofort nach
  eigenen Schreibzugriffen); geänderte Adressbücher ebenso als `contacts`.
  Die App lädt darauf neu statt alle 5 Minuten.
- Gäste eines Termins (`attendees`, `organizer` in den Terminen von core):
  Zeile „3 guests“ mit Initialen, Antippen zeigt die Liste mit Zusage.
- Sync-Adapter: Schalter „Show in phone calendar“ im ☰-Menü (aus, fragt erst
  dann nach Kalender-Rechten). Konto „Baikal“ (`dev.pshell.calendar`), ein
  Android-Kalender pro sichtbarem Baikal-Kalender, in beide Richtungen
  (`GET /api/calendar/objects` als Serien mit RRULE/EXDATE, zurück über
  `POST|DELETE /api/calendar/event` mit `rrule`/`exdates`). Was DAVx5 schon
  aufs Handy bringt, wird nicht doppelt angelegt.
- Personen (Stand 2026-12-08): fünfter Reiter „People“ nach dem Entwurf
  `docs/mockups/calendar-people.html` – Suche, nächste Geburtstage, A–Z,
  Kontaktseite mit Anrufen/Nachricht/Mail, Geburtstag, Geschenkideen und
  gemeinsamen Terminen, Anlegen/Bearbeiten/Löschen mit Geburtstags-Rädern
  („Year unknown“). pcore schreibt dafür in Baikal (`POST|PATCH|DELETE
  /api/contacts`): neue Karten als vCard 3.0, beim Bearbeiten nur die
  geänderten Felder, alles Unbekannte der Karte (Foto, X-…) bleibt; Geburtstag
  ohne Jahr wie DAVx5/Apple (`X-APPLE-OMIT-YEAR=1604`).
- Ohne DAVx5: Schalter „Sync contacts to phone“ im ☰-Menü bringt die Kontakte
  in Androids Kontaktspeicher (zweiter Sync-Adapter am Konto „Baikal“, in beide
  Richtungen, Konflikt: Baikal gewinnt). Solange DAVx5 dasselbe Adressbuch oder
  dieselben Kalender hat, legt die App nichts doppelt an; ist DAVx5 weg, kommt
  beim nächsten Sync (sofort nach der Deinstallation) alles. „Move phone
  contacts to Baikal“ kopiert die Kontakte des Handys einmalig nach Baikal.
Offen davon: einzeln geänderte Termine einer Serie aus dem Samsung-Kalender
(core kennt nur Serien), Kontaktfotos zwischen Handy und Baikal, Orte-Seite, Gäste einladen, Notizen
zu Meetings, Regenradar als Animation, Öffnungszeiten der Abholstelle, in
Mails erkannte Sendungen.

Widgets:
- **Voller Kalender** wie der Samsung-Standard-Kalender: Monatsraster mit
  Terminen in den Tagen, frei skalierbar bis über den ganzen Bildschirm,
  Monate blättern, Tag antippen, + für neuen Termin.
- Heute, Agenda (gibt es), kleiner Monat, Wetter jetzt + Stunden, nächste
  Erinnerung, Pakete (was heute kommt, Stufe als Balken), nächstes Meeting.

Stand 2026-12-14: Redesign umgesetzt (`docs/mockups/redesign/calendar.html`,
Build 499150): Akzentfarbe, schwebendes Dock, große Titel, „Up next“-Hero mit
Countdown und Join, Tages-Zeitleiste mit Jetzt-Linie, Wetter mit großer Zahl;
alle sieben Widgets mit eigenem Layout je Größe (`:lib:widget`): Monat
(1×1 Datum, 2×1 Datum + nächster Termin, 2×2 Mini-Monat, groß wie bisher),
Heute (1×1 Anzahl, 2×2 nächster Termin), Wetter (1×1, 2×2, 4×2 Stundenkurve,
4×3/4×4 Wochen-Spannweiten), Pakete, Erinnerung (Cookie, 2×2), Schnell-Erinnerung
(Cookie, Pille mit Mikro), Meeting (Countdown-Ring). Offen: Wetter am Ort jedes
Termins im Zeitstrahl-Widget, „Add to calendar“-Karte aus Mails (braucht
Messages/pcore), Abfahrtszeit-Hinweis über pcore.

**Struktur (2026-12-17, `docs/mockups/redesign/structure-daily.html`)**: vier
Tabs Today, Calendar, People, Tracking. Wetter ist kein Tab mehr: die Karte
oben auf Today öffnet ein Sheet mit Stunden, Warnungen und 7 Tagen (ohne
Radarkarte); der Ort ist eine Zeile in den Einstellungen. Ein Zahnrad auf
Today öffnet die eine Einstellungsseite (Accounts: Baikal-Passwort als Zeile
mit Warnpunkt statt Karte auf Today, Handykalender, Kontakte aufs Handy,
Kontakte nach Baikal; Weather: Ort; Reminders from: Work, Mind, Skin;
Language zuletzt). „Debited this week“ ist weg (gehört Ausgaben › Due).
Erinnerungen anderer Apps (pcore-`source` work/mind/skin) tragen auf Today
eine Herkunftsmarke, das Sheet hat eine Zeile zurück in die App. Kein
„System alarm“ (gehört zu Systems Task-Manager-Alarmen).

### 4. Musik

Heute: NAS-Musik, PC-Player, Lyrics, „Was läuft?“, Ton, Sounds.

Neu/besser:
- Bibliothek wie die Desktop-Musik-App (Alben, Künstler, Playlists über pcore).
- Offline-Musik, mitlaufende Lyrics auf dem Handy.
- Übergabe Handy ↔ PC an der gleichen Stelle.
- Songerkennung mit dem Handy-Mikro, Erkennung auf PC/pcore.
- Eigene Songs aus Rhymes (Mixdown mit `.lrc`) erscheinen mit Text.

Randnotiz – erst wenn alles andere fertig ist:
- **Spotify verbinden**: Bibliothek, Playlists und Wiedergabe (Spotify
  Connect) neben der NAS-Musik.
- **Eigenes Smart Shuffle**: ein eigener Algorithmus über NAS und Spotify
  zusammen – Hörverlauf, Übersprungenes, Tageszeit, Stimmung/Tempo (aus
  eigener Analyse der Songs auf dem PC), ähnliche Songs zwischendurch.

Widgets: Player, Lyrics-Zeile, Erkennen-Knopf.

Entwurf: `docs/mockups/music-app.html` (freigegeben 2026-12-09).

Stand 2026-12-09: Native App `:apps:music` (`dev.pshell.music`) gebaut
(docs/music-app.md, Testliste docs/testing/music-app.md). Bibliothek aus einem
Tag-Index der NAS (`music.py`, Task `music` mit ffprobe, versteckte Ordner
ausgenommen), Cover (eingebettet oder `cover.jpg` daneben), Wellenform und
Lyrics (`.lrc` daneben, sonst LRCLIB über `scripts/lyrics.py` auf der NAS);
Playlists und erkannte Songs als Sync-Sammlung `music`, am PC als
`~/Music/Playlists/*.m3u8` (der Desktop-Player öffnet sie) und `song.json`;
eigene Songs aus der Sammlung `rhymes` (Mixdown + `timed`). Abspielen mit
Media3 (`MediaLibraryService`: Sperrbildschirm, Bluetooth, Android Auto),
offline mit „hält sich aktuell“ für Playlists, Übergabe Handy ↔ PC über das
`media`-Topic (`playNas`, `handoff` mit NAS-Pfad), PC wecken über pcore,
Erkennen mit dem Handy-Mikro auf der NAS (`song_detect.py identify`; pcore
hat kein numpy/ffmpeg und soll klein bleiben, die NAS läuft auf demselben Pi
auch ohne PC und kennt die Bibliothek), drei Widgets. Offen: Wiedergabe-Stand
(`music-session.json`) über `progress`, Playlist-Ansicht im Desktop-Player,
Erkennen über den PC, wenn die NAS weg ist.

Stand 2026-12-14: Redesign umgesetzt (docs/mockups/redesign/music.html,
music-widgets.html; Build 499142): Akzent Music, schwebendes Dock mit neuem
Tab „Listen“ (Weiter-Karte in der Cover-Farbe mit „Resume here“/„On PC“,
Neu auf der NAS, eigene Songs, Playlists), Mini-Player über dem Dock (hoch
wischen = Now playing, seitlich = Song vor/zurück), Now playing und Album in
der Cover-Farbe (androidx.palette), eckiger Play-Knopf, Zeilen wischen
(rechts = als Nächstes, links = zur Playlist), Lyrics-Zeile lang drücken =
teilen, Sleep-Timer (15/30/60 min, Ende des Songs) im ⋮-Menü; drei Widgets
mit eigenem Layout je Größe (Player 1×1–4×4 in Cover-Farbe, Lyrics 4×1/2×2/4×2
mit Zeilen davor/danach, Erkennen 1×1-Cookie/2×1/2×2 mit zuletzt gefunden).
Offen: Lyrics-Zeile als Bild teilen (jetzt Text); „Licht folgt dem Cover“
(Smart Home); Workout-Playlist zum Training (Health); nicht vorhandene
erkannte Songs als „Wanted“-Liste zum Holen am PC; Shared-Element-Übergang
Cover → Now playing.

Stand 2026-12-17: Struktur nach docs/mockups/redesign/structure-media.html
(Build 503626): 2 Tabs Listen, Library. Erkennen ist das Ohr im Kopf von
Listen und Library (Seite, hört sofort zu; Widget öffnet dieselbe Seite),
kein Tab mehr. Offline ist der Library-Chip „On phone“ (Speicherzeile oben).
Eigene Songs einmal: Library-Chip „Own“; Listen zeigt nur den neuesten als
Zeile „My songs“, die ihn in Rhymes öffnet. Zahnrad → Einstellungen
(Offline-Speicher, Play on, Sprache zuletzt). Kit-Teile (PageHeader,
BackHeader, KitSheet, ConfirmSheet, EmptyState, SettingsPage) statt eigener.

### 5. Rhymes (Lyrics-Editor)

Heute: nur am Desktop (`Rhymes.qml`, `scripts/rhymes/`, `docs/rhymes.md`).
Kein Studio in der App.

- **Blatt**: Zeilen mit Abschnitten (`[Verse]`, `[Hook]`), Reimschema in
  Farben, Silben und Betonungen, wiederholte Hooks, Versionen (behalten,
  automatisch, wiederherstellen), Ideen-Sammlung.
- **Reime und Wörter**: Reime zur Zeile, Synonyme (Thesaurus), viel
  benutzte Wörter – Wörterbücher auf pcore oder mit der App geladen, damit
  es offline geht.
- **Beat**: Wellenform mit Takten, Zeilen-Marken, Loop, Tempo tippen,
  Metronom, Geschwindigkeit.
- **Aufnehmen**: Takes mit dem Handy-Mikro (Einzählen, Kopfhörer-Monitor,
  Latenz-Ausgleich), Zeilen beim Mitsingen timen („Zeile beginnt jetzt“),
  „Mitrappen“ (große Zeile, füllt sich).
- **Daily Beats**: Beat des Tages und Wort des Tages, Verlauf, behalten.
- Bibliothek liegt auf der NAS, also am Handy, PC und Laptop dieselben Songs.

Widgets: Wort/Beat des Tages, letzter Song (weiterschreiben), Schnell-Idee
(eine Zeile in die Ideen).

Stand 2026-12-09: gebaut nach dem freigegebenen Entwurf (docs/rhymes-app.md).
Bibliothek als Sync-Sammlung `rhymes` (Text als CRDT, damit Handy und PC
denselben Song bearbeiten), Tondateien auf der NAS, Versionen als Datensätze
(jedes Gerät macht weiter seine automatischen), Wörterbuch in der App,
Thesaurus (19 MB) wird beim ersten Öffnen von „Words“ geladen. Zeichnen des
Tagesbeats und „Behalten“ macht ein PC; ohne PC zeigt die App den letzten Tag.

Stand 2026-12-17: Struktur nach docs/mockups/redesign/structure-media.html
(Build 503627): 2 Tabs Songs, Daily (Ideas kein Tab mehr, sondern Chip
All · Songs · Ideas in Songs; Idee antippen → Sheet „Write“ macht daraus
einen Song). Neu (Song oder Idee) über das + im Kopf. Ein Song-Screen mit
Tabs Sheet, Takes, Rap, Versions; der Beat-Player (Play/Pause, Welle,
Takt, Loop) steht auf Sheet über dem Text, kein Beat-Tab. Die Timing-Werkzeuge
(Tap-BPM, Klick, Speed, „Line starts now“) sind die Seite „Timing“ aus dem
Song-Menü bzw. beim Antippen einer Zeilenzeit. Zahnrad → Einstellungen
(Mithören beim Aufnehmen, Latenz, Sprache zuletzt). Daily-Karte nicht mehr
in Songs (Daily ist der Tab).

Stand 2026-12-14: Redesign umgesetzt (docs/mockups/redesign/rhymes.html,
rhymes-widgets.html; Build 499145): Akzent Rhymes, Dock, große Titel, FAB,
Reimschema als Textmarker (weicher Farbstreifen hinter dem Wort plus
Unterstrich), Songkarten mit Abschnitts-Streifen (Verse/Hook/Bridge in
Farben); Widgets je Größe (Heute 1×1–4×2 mit Cookie-Play und Serie, letzter
Song 2×1–4×2 mit Abschnitten und letzten Zeilen, Idee 1×1-Mikro/2×1/4×1).
Offen: Take mit Stern → Mixdown nur aus Stern-Takes; „immer wieder benutzt“
als Balkenliste; Rap-along mit Karaoke-Füllung und 4-Schlag-Takt; Words-
Definition beim langen Druck auf einen Reim (Words-App); Beat-Packs aus Files
importieren; Link aus Music zurück in den Sheet.

### 6. NAS

Heute: Tab NAS in `dev.pshell.app` (Dateien, Offline, Foto-Upload, Musik)
plus die NAS-Web-Oberfläche.

Neu/besser:
- Dateien wie heute (Ordner, Suche, Video-Streaming, Offline, Hochladen,
  Papierkorb) plus **Freigaben** (Download-/Upload-Links), **Speicher**,
  **Duplikate**, **Aktivität**.
- **Teilen an NAS**: In der Galerie, in Dateien oder jeder anderen App auf
  Teilen → „NAS“. Ein Blatt fragt, wohin: zuletzt benutzte Ordner,
  Favoriten, durchsuchen, neuer Ordner; optional umbenennen, nach Datum
  einsortieren (`/Jahr/Monat`), Original danach löschen. Hochladen läuft im
  Hintergrund weiter (fortsetzbar, wie der Foto-Upload).
- **Viewer** (`:lib:viewer`, wie am Desktop):
  - **Video**: Streaming, Untertitel (Whisper auf dem PC), Intro
    überspringen, Bild-in-Bild, Fortschritt über Sync.
  - **Bild**: Zoom, Wischen durch den Ordner, Bewertungen, einfache
    Bearbeitung; Upscale und „Beschreiben“ über PC.
  - **PDF**: lesen, suchen, markieren, unterschreiben, Fragen/Zusammenfassen
    (Ollama auf dem PC), Vorlesen.
- **Fotos**: Zeitleiste, Gesichter und Inhaltssuche (NAS-Tasks `faces`,
  `embed`), Orte auf der Karte, Alben; automatischer Upload (gibt es).
- **Aufgaben**: Bilder/PDF/Video an PC/NAS zum Bearbeiten (Upscale,
  Untertitel, Zusammenfassen, Konvertieren, Beschreiben) mit Fortschritt.
- **Backups und Sync**: Status je Gerät (Restic, Ordner-Sync, Spielstände),
  „jetzt sichern“.
- PC wecken (gibt es).

Widgets: Foto-Upload-Status, Speicher, Foto des Tages / „vor einem Jahr“,
letzte Dateien.

Stand 2026-12-08: native App `:apps:nas` gebaut (docs/nas-app.md). Kein eigenes
Anmelden: Aufrufe mit dem Geräte-Token der Basis-App, ohne `nas`-Scope holt sie
sich wie die alte App einen NAS-Token vom PC. Drin: Dateien (Suche, Offline,
Freigabe-Links, Umbenennen, Löschen, Am PC öffnen, Hochladen), Teilen an NAS
(zuletzt benutzt, Favoriten, Durchsuchen, nach Datum, Umbenennen, Originale
löschen, neuer Ordner; WorkManager, fortsetzbar), Fotos (Zeitleiste, „vor einem
Jahr“, Personen, Orte, Alben, Videos, Suche nach Bedeutung), Viewer in
`:lib:viewer` (Video mit Untertiteln, Bild-in-Bild, Fortschritt über Sync
`progress`, Am PC; Bild; PDF mit Suche, Markieren, Vorlesen, Fragen/
Zusammenfassen über den NAS-Task `describe`, Unterschreiben über den
`pdf`-Task), Aktivität (Uploads, Kamera-Backup, NAS-Aufgaben, Backups je
Gerät), Speicher (Arten, Duplikate, Links, Offline, Papierkorb, größte Ordner),
vier Widgets. Offen: „Jetzt sichern“ braucht `nas backup` im Phone-Daemon,
Intro-Marken auf dem NAS, Bewertungen/Bearbeiten/Upscale für Bilder,
Upload-Links aus der App, Karte für Orte, PC wecken, Musik, Web-Teil.

Stand 2026-12-14: Redesign umgesetzt (docs/mockups/redesign/nas.html,
nas-widgets.html; Build 499152): Akzent NAS, Photos ist der erste Tab, Dock,
große Titel, „Vor einem Jahr“ als großer Hero, Personen als Cookie-Formen und
Orte als Kachel über der Zeitleiste, Speicher mit Duplikaten und Papierkorb
als zwei Bento-Kacheln; Teilen wählt das Ziel schon vor (zuletzt benutzt /
nach Datum, gab es schon). Widgets je Größe (Vor einem Jahr 1×1 rund bis 4×4
Foto vollflächig, Upload mit Ring/Balken, Speicher mit Ring, Zuletzt mit
Video-Fortschrittsring).
Offen: Titel von „Vor einem Jahr“ aus den Kalender-Ereignissen des Tages
(Calendar-App/pcore); Backups pro Gerät als Statuskarte mit OK/Alt-Pills und
Warn-Widget (braucht `nas backup` im Phone-Daemon); Filme/Musik der NAS in
Streams/Music verlinken; NAS-Transfers in Files.

Stand 2026-12-17 (Struktur, docs/mockups/redesign/structure-files-talk.html):
Dock Photos, Activity, Storage. Der Datei-Browser der NAS-App ist weg, Files
ist der eine Browser (Ort „NAS“); größte Ordner und „Browse files“ im
Speicher öffnen Files an diesem NAS-Ordner (Extras `location=nas`, `path`).
„Offline auf diesem Handy“ ist nach Files umgezogen (Ort NAS und Phone);
bereits behaltene Kopien öffnet der Viewer der NAS-App weiter. Kamera-Backup
schaltet man in den Einstellungen (Zahnrad auf Photos, Sprache zuletzt),
Activity zeigt nur den Stand. Der Viewer bleibt für Fotos, Videos und PDFs
aus Photos, Duplikate und das Zuletzt-Widget.

### 7. Dateien (PC)

Heute: PC-Dateien, Dateimanager (Tags, Favoriten, Sammlungen), Regale,
Downloads, Übertragungen, andere PCs.

Neu/besser:
- **Download-Watcher**: wie das Popup des Download-Managers am PC – laufende
  Downloads des PCs als fortlaufende Benachrichtigung bzw. schwebende Karte
  mit Fortschritt, Geschwindigkeit, Restzeit; Pause, Fortsetzen, Abbrechen;
  fertig → am PC öffnen, im Ordner zeigen oder aufs Handy holen. Auf Wunsch
  auch die eigenen Downloads des Handys.
- **Viewer** für Video, Bild und PDF (`:lib:viewer`, wie bei NAS).
- Regale als gemeinsame Ablage aller Geräte (über Sync).
- Torrents (Liste, Magnet/Teilen).
- Dateien zwischen allen PCs und dem Handy; am PC bearbeiten lassen.

Widgets: Ein Regal, Downloads (live), letzte Übertragungen.

Entwurf: `docs/mockups/files-app.html` (freigegeben 2026-12-10). Tabs Files
(PC-Wahl, Orte, Favoriten, Tags, Sammlungen, Zuletzt; Ordner mit
Vorschaubildern und Mehrfachauswahl; Datei-Sheet: ansehen, aufs Handy, am PC
öffnen, zeigen, ins Regal, senden an, teilen, umbenennen, Tags), Downloads
(Browser, Torrents, Handy), Shelves (über Sync), Transfers (beide PCs, NAS,
Handy). Fehlt dafür noch: Vorschaubilder und Datei-Lesen über den
Phone-Daemon (Files-Daemon `thumbs`/`read`), Topic `torrents` und `pcs` für
Handys, Hochladen und `phone.files receive` in `:lib:link`/ICore, Tags und
Sammlungen (`files.json`) in den Sync.

Gebaut 2026-12-10 als `:apps:files` (`dev.pshell.files`, docs/files-app.md,
Testliste docs/testing/files-app.md), alle neun Screens des Entwurfs. Eigene
App, weil Dateien, Downloads, Torrents, Regale und Übertragungen zusammen zu
groß für netcore sind und die NAS-App die NAS bleibt (die Transfers-Seite
verweist dorthin). Alles kommt vom PC über netcores Link: `library` mit
Vorschaubildern (`thumb`), Datei als Blob (`read`), `info`, `rename`,
Sammlungen, neue Tags, Upload-Ticket für einen Ordner; `downloads` mit
`source`; neues Topic `torrents` (auch Magnet hinzufügen ohne Sheet am PC);
`pcs` für Handys sichtbar mit `recent` und `send`/`cancel`. Tags, Favoriten
und Sammlungen über Sync (Sammlung `files`, Adapter `FileLibraryShared`),
Ansicht und Zuletzt bleiben am PC. ICore Version 4: `upload` (Datei in die
Downloads, einen Ordner per Ticket oder ein Regal); netcore nimmt `phone.files
receive` an und gibt es an die Files-App (`Receive`), ohne Files-App wie
bisher an die alte App. Download-Watcher als Vordergrund-Dienst, drei Widgets,
Teilen-Ziel (Dateien an einen Ort, Magnet an den PC, Link am PC öffnen).
Offen: eigene Downloads des Handys, Tags ohne PC (von pcore lesen),
NAS-Status, Video-Streaming statt ganz laden.

Stand 2026-12-14: Redesign umgesetzt (docs/mockups/redesign/files.html,
files-widgets.html; Build 499152): Akzent Files, Dock, große Titel, Orte als
Bento (Downloads voll in der Akzentfarbe), laufender Download als Hero mit
Live-Geschwindigkeitskurve, Ordner zeigen sich von selbst als Raster (Bilder,
Videos) oder Liste (Dokumente), pro Ordner umschaltbar und gemerkt; Datei-
Sheet mit 8 Knöpfen und „View“ farbig (gab es schon). Widgets je Größe
(Regal 1×1-Cookie/2×2-Raster/4×1/4×2, Downloads mit Ring und Geschwindigkeit,
Transfers Gerät → Gerät).
Offen: „Add to Expenses“ für PDFs mit Tag Rechnungen (Expenses-App, Betrag
vom PC); „Retry“/„Wecken und wiederholen“ bei fehlgeschlagenen Transfers
(pcore weckt); Videos streamen statt ganz laden; „Move to NAS“ und NAS-Knoten
in Transfers; Watcher-Benachrichtigung mit Pause/Abbrechen/„To phone“;
Auswahl-Aktionen im Dock statt eigener Leiste.

Stand 2026-12-17 (Struktur, docs/mockups/redesign/structure-files-talk.html):
Dock Files, Transfers, Shelves. Files hat die Orte als Chips: die PCs, NAS,
Phone. NAS wird direkt über pshell-nas gelesen (derselbe Client wie in der
NAS-App, Geräte-Token von netcore bzw. NAS-Token vom PC): Ordner, Suche,
Vorschaubilder, Viewer, aufs Handy, offline behalten, Freigabe-Link, teilen,
am PC öffnen, umbenennen, löschen; ein Link „Photos & backups“ öffnet die
NAS-App. „Offline on this phone“ unter NAS und Phone. Downloads und
Transfers sind zu **Transfers** zusammengelegt (Chips All, Downloads,
Torrents, Devices; + fügt einen Torrent hinzu). Das Zahnrad öffnet echte
Einstellungen (Torrents auf PC …, Sprache zuletzt) statt nur der Sprache.
Datei- und Auswahl-Sheets sind das Kit-Sheet.

### 8. Nachrichten

Heute: Mail als Chats, Newsletter, Identitäten.

Neu/besser: Mail-Assistent (Entwürfe, Zusammenfassen – auf dem PC),
Ordner/Konten, Benachrichtigung nur für Wichtiges, Snooze/Entwürfe über
Sync, Identitäten aus dem Tresor, **Kunden** (`Customers.qml`: Kunde zu
Mails, Verlauf je Kunde), erkannte Sendungsnummern → Kalender-App.

Widgets: Ungelesen, letzte Chats.

Entwurf: `docs/mockups/messages-app.html` (freigegeben 2026-12-09).

Gebaut 2026-12-09 als `:apps:messages` (`dev.pshell.messages`, docs/messages-app.md,
Testliste docs/testing/messages-app.md), alle neun Screens des Entwurfs. Mail
kommt weiter vom Mail-Daemon des PCs (Topic `messages`, erweitert um Ordner,
Wichtig, Kunde, Snooze-Zeit, Archiv, Aliasse, Assistent und Anhang als Blob);
ohne PC zeigt die App den zuletzt gesehenen Stand (Chats und die letzten 40
geöffneten Verläufe auf dem Handy, nicht auf pcore: die Postfächer sind das
Zuhause der Mails). Über pcore-Sync: Snooze, Entwürfe und
Benachrichtigungsstufe je Postfach (Sammlung `mail`, Adapter `MailShared`,
`mail-shared.json`), Kunden (`customers`, `customers.json`). „Wichtig“
entscheidet `scripts/messages/importance.py` (Kunde, hohe Wichtigkeit oder
direkt an mich, nicht automatisch, kein Newsletter, nicht Outlooks „Sonstige“);
die Stufe gilt auch für die Toasts am PC. Mail-Assistent auf dem PC: ganze Mail
oder nur Anrede/Schluss, Zusammenfassen, Fast (kleinstes Ollama-Modell) / Good
(KI-Standard), Modell wird angezeigt. Identitäten aus dem Tresor (Datensatz
`identities`, einmalige Migration und Abgleich `identities_vault.py` im
Sync-Daemon, netcore darf `dev.pshell.messages` → `identities`), Codes und
„neu“ über den PC. Sendungsnummern → `POST /api/watches` → Kalender-App.
Anhänge vom Handy (2026-12-11, Entwurf `docs/mockups/messages-attachments.html`):
Büroklammer → Sheet mit Fotos, Kamera, Dateien, NAS und den letzten Fotos zum
Anhaken; Chips mit Vorschau/Name/Größe/×; über 18 MB Mail-Anteil (Gmail/Outlook
nehmen ~25 MB inkl. Kodierung) geht der Rest als NAS-Link (Handy lädt nach
`/Shared/Mail/<Tag>/` hoch, `POST /api/shares`, 30 Tage). Nach Senden sofort die
Blase mit „Sending · x of y MB“; die Dateien gehen über die Upload-Strecke der
Basis-App (`uploadTicket` → Ticket des files-Features → `PUT /upload`) auf den
PC, NAS-Dateien hängt der PC aus seinem Mount `~/NAS` an. Ohne PC wartet die
Mail im Ausgang der App (`outbox.json`) und geht, sobald ein PC da ist
(auch aus dem 15-Minuten-Worker). Gewählte, noch nicht gesendete Anhänge
bleiben auf dem Handy (der Text-Entwurf weiter auf allen Geräten). Bleibt in
der Nachrichten-App: Anhänge gehören zur Mail, keine eigene App.
Offen: eigene Ordner außer Posteingang/Gesendet/Archiv, Outlook-Aliasse als
Absender, Anhänge in neuen Mails (nur im Chat).

Stand 2026-12-14: Redesign umgesetzt (`docs/mockups/redesign/messages.html`,
Build 499146): Akzentfarbe, Dock, große Titel mit Ungelesen-Zahl, Wischen nach
rechts archiviert, nach links öffnet Snooze, „Write“-FAB; Widgets Unread
(1×1, 2×1, 4×1, 2×2 je Identität) und Recent (2×1 Avatare, 2×2, 4×2, 4×4 mit
Schreiben). Offen: Termine aus Mails als „Add to calendar“-Karte mit
Frei/Belegt (braucht Kalenderdaten in Messages), Kundenseite mit
Teamwork-Stunden (braucht Work/pcore), Antwortfeld direkt im Widget.

Stand 2026-12-17: Struktur nach `docs/mockups/redesign/structure-files-talk.html`
(Build 503627). Dock 4 → 2: **Inbox, Contacts**. Newsletter, Kunden und
Zurückgestellte sind Filter-Chips der Inbox (All/Unread/Customers/Letters/
Snoozed); das Postfach ist ein Chip mit Sheet (Postfächer + Ordner), die
Mailboxes-Seite ist weg. Contacts: Segment Customers / Identities. Zahnrad →
Settings: Benachrichtigung je Postfach (Anmeldefehler als Warnpunkt, auch am
Zahnrad), „Model“ öffnet den Assistant (`dev.pshell.chat`), Language zuletzt.
Der Mail-Assistent wählt kein eigenes Modell mehr (Fast/Good weg), er nimmt
den Standard des Assistant.

### 9. Arbeit

Heute: Timer, Tage (qtrack), Todos, Notizen, Agenten, Pausen,
Bildschirmzeit, Reader.

Neu/besser:
- **Nach Teamwork tracken vom Handy**: Timer starten/stoppen auf Projekt
  und Ticket (Tickets suchen), Einträge bearbeiten, Tag prüfen und an
  Teamwork senden – auch bei ausgeschaltetem PC (Zeiterfassung über Sync,
  Teamwork-Zugang im Tresor, das sendende Gerät spricht Teamwork direkt an).
- Timer geräteübergreifend (am Handy starten, am PC stoppen).
- Fokus-Sitzungen, Todos mit KI-Kategorien, Agenten aus der Benachrichtigung
  beantworten (per Push vom PC über die Basis-App, Sekunden statt 15 Minuten,
  auch bei geschlossener App), Tagesrückblick, Bildschirmzeit aller Geräte zusammen.

Widgets: Timer (Start/Stopp, aktuelles Ticket), Todos, wartende Agenten,
Wasser/Pause.

Entwurf: `docs/mockups/work-app.html` (freigegeben 2026-12-09).

Gebaut 2026-12-09 (docs/work-app.md, Testliste docs/testing/work-app.md):
- **Zeiterfassung über Sync**: Sammlung `qtrack` (Nutzer-Scope), Adapter
  `Qtrack` im Sync-Daemon (`scripts/sync/qtrack_sync.py`): Sitzungen `s:<uid>`
  (Lauf-Zustand und Segmente in einem Feld `run`), Tage `d:<Tag>` mit Haken,
  Verschiebungen und Teamwork-Buchungen, Fokus-Sitzungen `f:<id>`. qtrack-local
  und `tracker.db` bleiben die Quelle am PC; der Adapter gibt den Sitzungen
  eine `uid` (alte `l<created_ts>`, gleich auf PCs mit gemergter Geschichte).
  Am Handy gestartet → läuft am PC (QtrackTimer sieht die Datei), dort
  gestoppt → am Handy gestoppt. Zwei Timer aus der Offline-Zeit: der zuletzt
  gestartete läuft weiter, überall gleich.
- **Nie doppelt an Teamwork**: wer einen Tag sendet (qtrack-local
  `sync-teamwork`, solange der Daemon `qtrack` hat, und die App), nimmt zuerst
  das Feld `lock` des Tages auf pcore, wartet 3 s, prüft, und bekommt dabei
  die Buchungen des Tages frisch von pcore; danach Buchungen zurück, Lock weg.
- **Rundung** wie qtrack-local, Zeile für Zeile nach Kotlin portiert, getestet
  gegen qtrack-local selbst (60 zufällige Tage, 300 Rundungsfälle).
- **Teamwork-Zugang im Tresor** (Eintrag `teamwork`): einmal am PC
  `scripts/qtrack/qtrack-local vault-put`; netcore gibt ihn nur der Work-App
  (ICore Version 3 `secret`, neue netcore-APK). Das Handy spricht Teamwork
  direkt an (Tickets suchen, Zeiten anlegen/ändern).
- „Looks like“: TimerGuards Vermutung im Topic `timer` (`guess`), sonst die
  passendste letzte Sitzung zur Suche.
- Todos aus der Sammlung `todo` (Tasks.md als Automerge, Regeln von
  Todos.qml portiert und gegen sie getestet); KI-Kategorien gibt es schon in
  der Shell (`todo-ai`, Ollama): neue Todos gehen bei verbundenem PC über
  `todos add`, ohne PC landen sie ohne Kategorie.
- Agenten: wartende mit ihrer letzten Frage (Hook `agent_hook.py waiting`,
  Topic `agents` mit `question`), Antwort aus der Benachrichtigung (Antwortfeld,
  Yes/No), alle 15 Minuten geprüft (noch kein Push).
- Fokus: Ring, DND am PC (`focus.json` → Notifs) und am Handy (Prioritäts-
  modus), Pause danach. Bildschirmzeit aller Geräte: Sammlung `screentime`
  (PCs aus screentime.json, Handy aus UsageStats). Wasser und Augenpause aus
  `breaks`. Fünf Widgets (Timer, Todos, Agenten, Wasser, Augenpause).
- Notizen des PCs (Sammlung `notes`) als Kacheln, bearbeiten, anpinnen
  (= Desktop des PCs), löschen; Reader (Regeln von Reader.qml portiert):
  Teilen/Markieren „Read“, weiterlesen über Sammlung `progress` (reader.json
  `texts`), am PC weiterlesen über Topic `reader` (`read` mit `index`).
- Offen: Push für wartende Agenten, KI-Kategorie ohne PC.

Stand 2026-12-14: Redesign umgesetzt (`docs/mockups/redesign/work.html`,
Build 499141): Akzentfarbe, Dock, laufender Timer als Hero mit großer Zeit,
Kacheln Heute/Wasser/Augenpause mit großen Zahlen, Tag als Farbstreifen je
Projekt, Woche als Hero mit Tagesbalken, Fokus-Ring; Widgets Timer (2×1 Pille,
2×2, 4×1, 4×2 mit Projektstreifen), Todos (auf dem Widget abhaken), Agents
(„Yes“ direkt auf dem Widget), Wasser (Glas-Ring, +1 per Tipp, 2×2 mit
Augenpause), Augenpause (Ring, Pille). Offen: gerundete neben echter Zeit im
Tagesrückblick vor dem Senden an Teamwork, Pausen/Bildschirmzeit in Health
(braucht Health).

Stand 2026-12-17: Struktur nach `docs/mockups/redesign/structure-files-talk.html`
(Build 503631): Dock **Track, Days, Todos** (Agents-Tab weg). Notizen gehören
**Mind** (Journal, Chip „Notes“): Todos hat nur noch eine Zeile „Notes → Mind“,
die eigene Notizen-Ansicht und ihr Sync sind weg (noch nicht gesendete
Änderungen gehen beim nächsten Abgleich raus). Agenten gehören **System**
(Tasks, Chip „Agents“): Track hat eine Zeile „Agents · n waiting → System“,
Agenten-Liste und Transkript sind weg; Benachrichtigung (Antworten, Ja/Nein)
und Agents-Widget bleiben, öffnen aber System (Extras `tab=tasks`,
`view=agents`; Mind: `tab=journal`, `view=notes`). Wasser nur noch in Health:
Wasser-Kachel und Wasser-Widget entfernt. Fokus bleibt das Ziel-Icon; das
Zahnrad öffnet Einstellungen (Teamwork-Zugang mit Warnpunkt, Fokus: Pause
nach / Nicht stören, Bildschirmzeit-Zugriff, Sprache zuletzt). Kit-Kopfzeilen,
-Sheet, -Dock.

### 10. Smart Home (mit Licht)

Eine App für das Zuhause: Licht und die übrigen Smart-Home-Geräte
(entschieden 2026-12-09, Licht war vorher als eigene App geplant). Entwurf:
`docs/mockups/smarthome-app.html` (Tabs Home, Light, Energy, Sockets; freigegeben
2026-12-09), Einzelheiten zum Licht (Effekt, PC-Beleuchtung,
Szenen-Editor) in `docs/mockups/light-app.html`.

Heute (Licht): Lighting (OpenRGB) in `dev.pshell.app`, LED-Streifen (WLED,
Effekte) im Portal unter Smart home.

Licht (eigener Tab „Lights“, dazu „Scenes“):
- **WLED-Streifen**: an/aus, Helligkeit, Farbe, Effekte und Paletten
  (`wled.py`, `wled-fx`), Segmente, Presets.
- **OpenRGB am PC**: je Gerät Wallpaper-Farben, live (gespiegelter Monitor,
  FPS, Glättung) oder aus; Geräte neu suchen.
- **Keine Lichter aus Home Assistant** (Entscheidung 2026-12-09): Home
  Assistant sammelt nur die Smart-Geräte und stellt die API für pshell
  bereit; Lichter gibt es nur auf ausdrücklichen Wunsch.
- **Szenen über alles**: Streifen und PC-RGB zusammen
  („Abend“, „Film“, „Aus“), auf Wunsch zur Uhrzeit oder wenn ein Stream
  startet.
- Farben aus dem Wallpaper/Look des jeweiligen PCs.
- **Bedienung** (Entwurf 2): Lichter als Kacheln in ihren echten Farben
  (Tippen an/aus, Wischen = Helligkeit), kein Schalter; Effekte nach
  Häufigkeit (pcore zählt je Streifen, welche Effekte gesetzt werden), die
  übrigen unter „All effects“.
- **Farben stimmen**: Farbtest beim Einrichten (Streifen zeigt R, G, B, man
  tippt, was man sieht → Farbreihenfolge). Im Portal war das Farbrad
  gespiegelt (Rad zeigte Blau, gesendet wurde Grün; `wled.css` korrigiert
  2026-12-09); der Streifen Kitchen steht auf Reihenfolge RGB, prüfen.
- **Schnell**: zuhause spricht die App die Streifen direkt im LAN an (offene
  WLED-WebSocket je Streifen, beim Wischen nur der letzte Wert, ~30 ms
  Takt, Oberfläche sofort), unterwegs über pcore; pcore erfährt den Zustand
  über seine eigene WebSocket zum Streifen.
- **Szenen** anlegen, bearbeiten, löschen; „Take lights as they are now“;
  Auslöser Zeitraum von–bis (Tage, auch „ab Sonnenuntergang“), bestimmte
  Serien/Streams (aus Streams) oder Spiele (aus Spiele) bzw. jede; „Back
  afterwards“ am Ende des Zeitraums bzw. wenn die Folge/das Spiel endet. Gespeichert auf pcore (neu).
- Übersicht bleibt schlicht: Wichtiges groß und oben, alle übrigen
  Einstellungen kompakt in Listen am Ende (Setup, Follows „15 more“).

Heute (Geräte): im Portal (`smarthome.py`, `hass.py`): Tasmota-Steckdosen mit
Messwerten und Energie, Stromanbieter-Karte, Home-Assistant-Geräte, die
Geräte-Karte (`smarthome-canvas`), Saugroboter mit Karte, Waschmaschine;
3D-Drucker in `dev.pshell.app`.

Neu/besser:
- **Steckdosen**: schalten, Leistung live, Verbrauch heute/gestern/Monat,
  Kosten nach Anbieter-Tarif, Kalibrieren, Netzwerk suchen und hinzufügen;
  Zeitpläne und „aus nach n Minuten“.
- **Energie**: Monatsprognose, Verbrauch je Steckdose, Verlauf 30 Tage.
- **Geräte aus Home Assistant** und die Geräte-Karte (Räume als Fläche).
- **Saugroboter** mit Karte, **Waschmaschine**, **3D-Drucker** (Fortschritt,
  Kamera, Jobs, Trockner).
- Home zeigt nur Geräte, an denen man etwas einstellen kann (LED-Streifen,
  Waschmaschine, Saugroboter, Drucker), nie Steckdosen-Schalter; der Tab Devices
  heißt „Sockets“ (2026-12-09).
- **Geräte nach Steckdose** statt nach Raum: jede Steckdose mit den
  Geräten, die an ihr hängen (auch in Energy), dazu „Not on a plug“.
- **Waschmaschine**: eigene Presets anlegen (aus den aktuellen Einstellungen
  speichern), sie stehen vor den Programmen.
- **Waschmaschine und Saugroboter mit allen Funktionen des Portals**:
  Starten/Programm/Modus groß oben, alles Weitere (Stationspflege,
  Hindernisse, Zeitplan, Wartung, Karte …) kompakt in Gruppen darunter.
- **Saugroboter-Meldungen aus Home Assistant** (Sensoren reinigen, Filter
  tauschen …): unter den Knöpfen, ✓ erledigt sie in HA, die erste auf der
  Home-Karte, jede neue als Push (2026-12-15, Mockup `redesign/vacuum-care.html` A).
  Gehört in die Smart-Home-App, kein eigenes App-Thema.
- **Drucker**: Kamera live (Vollbild) und Licht an/aus, Geschwindigkeit,
  Trockner, Jobs.
- Rechner an/aus (`/api/power`).
- Benachrichtigungen: Wäsche fertig, Roboter steckt fest, Druck fertig,
  Steckdose zieht ungewöhnlich viel.

Widgets: Szenen, Helligkeit/Farbe eines Streifens, alles aus,
Steckdosen-Schalter (eine oder mehrere), Strom jetzt/Kosten Monat,
Zählerstand, Waschmaschine, Drucker, Saugroboter.

Zählerstände (2026-12-14, Entwurf `docs/mockups/redesign/smarthome-meter.html`):
bleibt in Smart Home (Energy), keine eigene App – es ist der Strom des
Hauses, die Steckdosen liefern die Lücke zwischen zwei Ablesungen. pcore
(`meter.py`) rechnet Stand heute, Abrechnungsjahr, Nachzahlung/Guthaben
und Tarifwechsel; der Monats-Forecast kommt dann vom Zähler, damit folgt
der Ausgaben-Eintrag „Electricity forecast“ von selbst. Erinnerung einmal
im Monat mit Eingabe direkt in der Benachrichtigung, Widget „Meter“, das
Portal zeigt und nimmt Zählerstände im Provider-Dialog.

Gebaut 2026-12-09 als `:apps:smarthome` (`dev.pshell.smarthome`, docs/smarthome-app.md,
Testliste docs/testing/smarthome-app.md), Licht inklusive: alle 16 Screens des
Entwurfs plus Effektliste und PC-Beleuchtung aus `light-app.html`. Streifen
zuhause direkt per WLED-WebSocket (je sichtbarem Streifen eine, 30 ms, neuester
Wert gewinnt, Oberfläche sofort), unterwegs über pcore; pcore erkennt
LAN-Änderungen über seine eigene Verbindung, zählt Effekte (`used`) und nimmt
sie als „von Hand“. Ein Farbrad für alles (Tests prüfen die Lage von Rot/Grün/
Blau), Farbtest beim Einrichten setzt die Farbreihenfolge. Neu auf pcore:
Szenen (`scenes.py`, Event `scenes`, Auslöser Zeit/Sonnenuntergang/Serie/Spiel,
„Back afterwards“), Steckdose schalten und Zeitplan (aus nach, aus um, Alarm
über n W), Lampen aus Home Assistant (`/api/smarthome/lights`), Hinweise
(`/api/smarthome/notices`: Wäsche fertig, Roboter steckt fest, Druck fertig,
Steckdosen-Alarm), was der PC spielt (`/api/smarthome/activity`, Shell
`HomeActivity.qml`, auch PC-Licht-Modus und Event `lighting` zurück). Drucker
über das Shell-Topic `printer`, Kamera über `/stream/printer` durch netcore
(ICore.blob, netcore neu installieren). Alte App `dev.pshell.app` bleibt
unverändert (Lighting/Printer dort wie bei Games/Remote nicht entfernt).
Offen: Portal-Oberfläche für Szenen und Zeitpläne, Push ohne laufende App (die
App fragt alle 15 min), Segmente einzeln bearbeiten, Raumkarte (bewusst nicht).

Stand 2026-12-15: Drucker hängt nicht mehr an einem PC. pcore hält selbst die
Verbindung zum Kobra (`pshell_core/printer.py`, `GET /api/smarthome/printer`,
Event `printer`), die App zeigt Kachel, „Running“ und Druckerseite immer aus
pcore und steuert Pause/Weiter/Stopp/Licht/Tempo/Trockner über pcore; die
Kamera kommt als FLV über pcore (`/api/smarthome/printer/camera`, zuhause und
im VPN). Nur die Jobs kommen noch vom PC mit dem Plugin (Dateien und Slicer
liegen dort). Bleibt in der Smart-Home-App, keine
eigene App (Drucker ist ein Gerät unter anderen, die Jobs brauchen den PC).

Stand 2026-12-15 (Filament): Spulen-Verwaltung in der Smart-Home-App, auf
der Druckerseite (Tabs Print / Filament / Stats, Entwurf
`docs/mockups/redesign/printer-filament.html`). Keine eigene App: die Spulen
gehören zum Drucker, der ein Gerät dieser App ist, und der Spulenwechsel
gehört auf dessen Seite. Daten aus pcore (`/api/smarthome/filament`, Event
`filament`): Bestand mit Gramm, Spule im Drucker, Wiegen per QR-Etikett
(`pshell:spool:<id>`, zxing wie Basis-App) und Tastenfeld, Spule anlegen und
bearbeiten, Countdown bis zum Wechsel mit „Swap now“, wartender Wechsel mit
Spulenwahl und Resume, Monatskosten/Verbrauch/Ausschuss. Push
`spool_swap_soon`, `spool_swap` (Aktionen Resume, „Other spool“),
`filament_low`. Widget Filament 2×2 und 4×1. Braucht das neue pcore (noch
nicht ausgerollt); bis dahin bleiben die Tabs weg.

Stand 2026-12-14: Redesign umgesetzt (`docs/mockups/redesign/smarthome.html`,
Build 499151): Akzent SmartHome, schwebendes Dock, große Titel, „Now“-Karte auf
Home (aktive Szene, warum – Serie/Spiel/Sonnenuntergang/Zeit –, „geht danach
zurück“), Szenen als Cookie/Squircle mit Ring, Zeitpläne der Steckdosen als
Chips direkt auf der Karte (geschaltet wird weiter nur unter Sockets). Widgets
mit `:lib:widget`, je Größe eigenes Layout (Szenen 1×1–4×2, Licht in den
Streifenfarben 1×1–4×1, Strom mit Prognose-Balken, Waschmaschine grün wenn
fertig, Alles aus/Saugen als Cookie oder Pille); keine Steckdose in Widgets.
Offen: Energie-Prognose als blasse Balken für den Rest des Monats, Licht-Kachel
Long-Press = Farbsheet, „läuft gerade“-Streifen (Waschmaschine/Drucker/Sauger
in einer Zeile) als Widget, Waschmaschine/Drucker als großer Ring mit Phasen;
Verbindungen: Hero-Link in die laufende Folge/das Spiel (Streams/Games),
„Waschmaschine fertig“ im Kalender, Strom-Prognose in Ausgaben, Szenen-Trigger
„Musik am PC“ – brauchen pcore bzw. die anderen Apps.

Stand 2026-12-17 (Struktur, `docs/mockups/redesign/structure-home-pc.html`,
Build 503637): Tabs Home · Light · Energy · Sockets. **Drucker, Filament,
Spulen, Kamera sind in die eigene App Printer gezogen** (siehe 10a); Home
behält eine Zeile „Printer ›“, alte Links `page=printer` leiten dorthin weiter,
die Drucker-Notices (`print_*`, `spool_*`, `filament_low`) zeigt nur noch
Printer, das Filament-Widget gibt es nur dort. Zahnrad auf Home → Einstellungen
(Abschlag/Preis – vorher €-Knopf auf Energy –, Home Assistant, Gerät
hinzufügen, Benachrichtigungen Waschmaschine/Sauger, Sprache zuletzt). Jedes
Gerät einmal auf Home: laufende Waschmaschine/Sauger nur unter Running.
Steckdosen schalten nur auf Sockets und der Steckdosenseite; Ausschalten einer
Steckdose, an der etwas hängt, fragt erst. Light: Chips Lights/Scenes unter
dem Kopf, „+“ für Szenen im Kopf statt FAB. Kit: PageHeader/BackHeader,
KitSheet, ConfirmSheet, EmptyState. Links hinein: `tab` = home, light,
energy, sockets (+ `node` = Steckdose öffnet deren Seite), `page` = settings,
strip/washer/vacuum/plug + `node`.

### 10a. Printer (eigene App, `dev.pshell.printer`)

Seit 2026-12-17 (`docs/mockups/redesign/structure-home-pc.html`, Build 503636)
eine kleine App, aus Smart Home herausgelöst: ein Kobra S1, **eine Spule, kein
ACE** (Slots und Trockner gibt es in der App nicht mehr). Tabs Print ·
Filament · Stats. Print: Kamera (Licht, Vollbild), Druck mit Pause/Stopp,
Wechsel-Karte während des Drucks, Spule im Drucker, Jobs vom PC mit dem
Plugin (Job gegen die eingelegte Spule), Tempo, Steckdose (nur Anzeige,
„Smart Home ›“ öffnet Sockets mit der Steckdose – geschaltet wird nur dort).
Filament: Spule im Drucker (Wiegen, Wechseln), Bestand mit Chips All/Low,
QR-Scan und „+“ im Kopf, Spulenseite mit Etikett. Stats: Monat, Drucke.
Einstellungen: Drucker, Filament-Schwellen (Low, Wechselreserve, Warnung,
Trocknen; `PATCH /api/smarthome/filament/settings`), Steckdose des Druckers,
Strompreis kommt aus Smart Home (die App gleicht `kwh` der Filament-Einstellung
an `provider.price` an), Benachrichtigungen Druck fertig / Wechsel steht an.
Daten wie zuvor aus pcore (`/api/smarthome`, `/api/smarthome/printer`,
`/api/smarthome/filament`, Events `printer`, `filament`, `smarthome_notice`).
Links hinein: `tab` = print, filament, stats; `ask` = weigh, load, swap, add;
`page` = camera, settings, spool (+ `node`). Offen: Drucken ohne ACE vom
Handy – das PC-Topic `printer` (core/phone/PrinterTopic.qml, `print`) verlangt
noch je Filament einen Slot; die App schickt `mapping: []`, das Topic muss das
für einen Drucker ohne ACE annehmen (`Printer.start(id, [])` bzw.
`Filament.start`). Kamera an/aus in den Einstellungen fehlt (pcore hat keine
Aktion dafür).

### 11. Ausgaben

Heute: nur im Portal (`expenses.py`): Gruppen, Anteile, Preise mit
Verlauf, Fälligkeiten, Kündigungsfristen, Einkommen.

Neu/besser: nativ, Abo aus einer Mail erkennen.

**Mit der Kalender-App verbunden**: Fälligkeiten, Vertragsenden und
Kündigungsfristen stehen als eigener Kalender in der Kalender-App (eigene
Farbe, ein-/ausblendbar), Erinnerung vor Fälligkeit und vor Ablauf der
Kündigungsfrist; ein Tippen auf so einen Eintrag öffnet ihn in Ausgaben.
Was diese Woche abgebucht wird, steht in Ausgaben › Due (nicht mehr auf Kalenders Heute).

Widgets: Diesen Monat, nächste Fälligkeit.

Entwurf: `docs/mockups/expenses-app.html` (freigegeben 2026-12-09).

Gebaut 2026-12-09 als `:apps:expenses` (`dev.pshell.expenses`, docs/expenses-app.md,
Testliste docs/testing/expenses-app.md): alle sieben Screens des Entwurfs, zwei
Tabs (Overview, Due). Alles über `GET /api/expenses` (Cache für Kaltstart und
Widgets, Event `expenses` solange offen, alle 15 min im Hintergrund); Gruppen
anlegen/ändern/löschen (Name, Farbe, Icon wie im Portal), Einträge mit Preis-
Verlauf und „New amount from“, Pausieren, Laufzeit/Kündigungsfrist/Verlängerung
(„Too late“), eigener Anteil je Eintrag, Betrag aus dem Smart Home, Mitglieder
lesen/schreiben mit Anteilen, Verlassen, Einkommen. Neuer Eintrag aus einer Mail:
Teilen-Ziel für `text/plain` und `message/rfc822` (auch eine geöffnete `.eml`),
Parser in reinem Kotlin (Anbieter, Betrag mit Komma/Punkt, Intervall deutsch und
englisch, nächste Zahlung). Benachrichtigungen vor Fälligkeit (Erinnerung des
Eintrags) und 14 Tage vor Ende der Kündigungsfrist macht nur diese App
(Stufe der Quelle `expenses` aus den Erinnerungen zählt); die Kalender-App
erinnert nicht, damit nichts doppelt kommt. Zwei Widgets (Diesen Monat mit
gestapeltem Balken, Nächste Fälligkeit). Kalender-App: eigener Kalender
„Expenses“ (Cyan, ein-/ausblendbar) mit Abbuchungen, letztem Kündigungstag und
Vertragsende, Tippen öffnet den Eintrag in Ausgaben, Heute-Seite „Debited this
week“. pcore unverändert. Offen: die Mail der Shell direkt ans Handy geben (heute
nur `.eml` übers Teilen ans Handy), Abos in der Mailliste erkennen, Icon je
Eintrag auf pcore.

Stand 2026-12-14: Redesign umgesetzt (`docs/mockups/redesign/expenses.html`,
Build 499146): Akzent Expenses, Dock, große Titel, Hero mit dem Monatsanteil als
große Zahl und „± vs last month“, Gruppen als 2×2-Kacheln in ihren Farben,
Fällig als Tages-Zeitleiste (Datum als Spalte), beim Import aus einer Mail die
gefundenen Felder (Betrag, Name) im Mailtext markiert (`MailMarks`, getestet).
Widgets je Größe: Monat (1×1 bis 4×4 mit Gruppenliste), Nächste Fälligkeit
(Tage-Countdown, Liste mit Datumsspalte, gelbe „Cancel by“-Variante bei
Kündigungsfrist ≤ 30 Tage).
Offen: Jahresansicht mit 12 Balken, Wischen auf Einträgen (Pause/neuer Betrag),
Preisverlauf als Stufen-Diagramm, Anbieter-Initialen als Icon; Verbindungen:
„Add to Expenses“ in Messages, Strom aus Smart Home mit Monatsprognose,
ungenutzte Abos aus Streams/Games – brauchen die anderen Apps/pcore.

**Struktur (2026-12-17, `docs/mockups/redesign/structure-daily.html`)**: die
eine Stelle für Geld, drei Tabs Overview, Due, Receipts. Receipts liest die
Bons, die Kitchen nach dem Einkauf speichert (`bon:` der Haushalts-Sammlung
`kitchen`), mit Monatssumme, je Laden und den Positionen im Sheet; die Kamera
oben öffnet Kitchens Bon-Sheet (Scannen bleibt in Kitchen). Due hat dazu
„Debited this week“ (früher auf Kalenders Today). Overview: Strom-Abschlag und
Prognose als Karte, der Verbrauch selbst ist eine Zeile nach Smart Home.
Zahnrad → Einstellungsseite (Net income, Due payments-Stufe, Kitchen receipts,
Language zuletzt).

### 12. System

Heute: Systemmonitor, Verbindungen, Updates, SSH, VMs, Studio.

Neu/besser: Task-Manager mit Prozessen und Alarmen, VPN-Karte, Plugins je
Gerät, Studio (Wallpaper, Stile – Look je Gerät, von einem anderen Gerät
übernehmen; Bild des Tages aus allen Quellen von `studio.daily`, auch NASA
und Wikimedia Commons, die die alte App noch nicht anbietet).

Widgets: CPU/RAM/Temperatur je PC, Updates.

Entwurf: `docs/mockups/system-app.html` (freigegeben 2026-12-10). Tabs Monitor
(je PC und Server: CPU, RAM, Temperatur, GPU, Netz, Platten, Alarme oben,
Verbindungen), Tasks (alle Prozesse, Sortierung, Pause/Beenden/Kill/Zeigen;
Alarme Hitze, Speicher, Leck, Last aufs Handy), Updates (je PC, Arch-News,
alles/einzeln, Terminal), Access (VPN-Karte und -Seite mit allen Geräten,
SSH, VMs, Terminal), Studio (Look je Gerät, von einem anderen übernehmen,
Paletten, Stile, Bewegung, Cursor, Icons, Bild des Tages aus allen Quellen
auf PC oder Handy); Plugins je Gerät mit markierten Unterschieden. Fehlt
dafür: volle Prozessliste und Alarme fürs Handy (`system`/TaskManager),
`vpn status` für Handys, Plugins lesen/schalten je Gerät, Looks je Gerät auf
pcore (Übernehmen).

Gebaut 2026-12-10 als `:apps:system` (`dev.pshell.system`, docs/system-app.md,
Testliste docs/testing/system-app.md), alle zehn Screens des Entwurfs. Eigene
App, weil Monitor, Tasks, Updates, Zugang und Studio zusammen zu groß für
netcore sind; netcore behält Server-Verwaltung und Geräte, die App liest für
den Server-Chip nur `/api/health/now`. Alles von den PCs über netcores Link:
`system` mit Alarmen (`alarms`, letzte `alerts`, Netz, GPU-Temperatur) und den
Aufrufen `tasks`/`task`/`show`/`alarms` (Taskmgr-Daemon `list`/`task`);
`vpn status`/`up`/`down`/`autoconnect` für Handys (Plugin `phone-vpn`);
`plugins list`/`set` je PC (Unterschiede über den Link des anderen PCs, nicht
über Sync: der Schalter gilt nur, wo er liegt); Studio `look`, `take`,
`dailies`, `dailyAuto`, `adopt`. Looks je Gerät als Sync-Sammlung `looks`
(Adapter `Looks`, Datensatz `look:<host>`, Geltungsbereich `user`, weil der
Sync-Daemon nur den kennt; jeder PC schreibt nur seinen). Terminal über
netcore ICore 5 (`terminal`). Alarme als Benachrichtigung, sobald die App
oder ihr 15-Minuten-Job `system` liest, und per Push über Daemon und netcore
(seit 2026-12-11). Bild des Tages aufs Handy
über WallpaperManager, täglich per WorkManager. Zwei Widgets (PC, Updates).
Offen: Push für Alarme, Wallpaper beim Übernehmen vom anderen PC holen, Look
des Handys.

Stand 2026-12-14: Redesign umgesetzt (`docs/mockups/redesign/system.html`,
`system-widgets.html`): Akzent `AppAccent.System`, schwebendes Dock, große
Titel; Monitor mit einer großen Live-CPU-Kurve als Hero und Kacheln für
RAM/GPU, Farbe nur bei echtem Alarm; Updates mit Zahl als Hero, Balken nach
Quelle (Repo/AUR) und Filter; Task-Sheet mit eigener CPU-/RAM-Kurve (RAM
amber, wenn er stetig wächst); Widgets PC und Updates mit eigenem Layout je
Größe. Offen: Flatpak als dritte Quelle (Updates-Topic der Shell), Schalter
„melden, wenn es leckt“ je Prozess (Shell), Alarme in netcores Eingang
(pcore), VPN als Karte, zwischen Rechnern wischen.

Stand 2026-12-17 (Struktur `docs/mockups/redesign/structure-home-pc.html`):
Tabs Monitor · Tasks · Access · Look. Monitor: Zahnrad → Einstellungen,
Updates als Zeile (eigene Seite), Server nur noch als eine Zeile, die netcore
öffnet (kein Server-Chip, keine eigenen Server-Werte). Tasks: Prozesse |
Agenten (aus Work: Topic `agents` jedes PCs, Antworten Ja/Nein/Text, „Am PC
zeigen“; Verlauf/Transkript bleibt vorerst in Work). Alarme Hitze, Speicher,
Leck, Last als Schalter in den Einstellungen (Glocke weg), Sprache als
letzte Zeile. Access: VPN, SSH, VMs, je PC „Dateien senden“ und Plugins.
Look (statt Studio): Look je PC, Stile/Bewegung/Cursor/Icons, Sounds, Bild
des Tages. Öffnen von außen: `dev.pshell.system/.MainActivity` mit Extra
`tab` = `monitor`, `tasks`, `agents`, `access`, `look`, `updates`, `sounds`,
`daily`, `settings` (optional `pc`).

### 13. Uhr & Gesundheit

Heute: Amazfit, Gesundheit, Kopfschmerz-Log, Wasser.

Neu/besser: Zusammenhänge (Schlaf ↔ Kopfschmerz ↔ Bildschirmzeit ↔
Pausen), alles über Sync.

Widgets: Schritte/Schlaf, Wasser.

Entwurf: `docs/mockups/health-app.html` (freigegeben 2026-12-10; Uhr-Daten müssen vollständig und richtig gesammelt und angezeigt werden – die alte App zeigt z. B. über 1000 h Schlaf; Benachrichtigungen von Handy und PC gehen an die Uhr, wenn man an beiden abwesend ist). Tabs Today
(Schritte, Schlaf, Wasser als Ringe; Glas und Kopfschmerz mit einem Tipp;
Luftdruck-Warnung; Puls, Stress, Bildschirmzeit; Pausen), Sleep (letzte
Nacht mit Phasen, 14 Nächte mit Kopfschmerz-Tagen markiert), Body (Puls,
Stress, SpO₂, HRV, Haut, Schritte, PAI; Tag/Woche/Monat), Insights
(Kopfschmerz-Tage gegen andere: Schlaf, Wasser, Bildschirm, Pausen,
Stress, Luftdruck; Sätze wie „7 von 9 nach unter 6 h 30 Schlaf“), Watch
(Uhr, Fetch, Find, Faces, Benachrichtigungen, Wecker mit Smart Wake,
verbunden halten); Kopfschmerz-Eintrag neu mit Stärke 1–5, Ort, Mittel und
dem automatischen Stand; Wasser & Pausen mit Flasche, Woche, Intervallen.
Fehlt dafür: Sync-Sammlung `health` (Pausen, Wasser, Kopfschmerz mit den
neuen Feldern, Schlaf/Tage der Uhr), Auswertung für Insights.

Gebaut 2026-12-10 als `:apps:health` (`dev.pshell.health`, „Health";
docs/health-app.md, Testliste docs/testing/health-app.md): Zepp-OS-Code aus
der alten App nach `:lib:zepp` gezogen; die Health-App besitzt die
Uhr-Verbindung (die alte App verbindet nicht mehr, sobald Health installiert
ist). Datenfehler behoben (Handy und PC): eine noch laufende Schlafaufnahme
(Ende 0xFFFF) wurde zu einer „Nacht" von ≈ 1092 h, 45 Tage in der Zukunft,
und blieb „letzte Nacht"; die fertige Aufnahme wurde danach nie mehr geholt;
Summen ungeprüft, doppelte Sitzungen, Tagesgrenzen +86 400 s (Sommerzeit),
0 als Stress; maximaler/manueller Puls, Nickerchen, Atmung, Stress per Hand,
Distanz/Kalorien kamen nie an. Jede Nacht wird jetzt überall geprüft (< 24 h,
nicht in der Zukunft). Benachrichtigungen an die Uhr nur, wenn man an Handy
und allen PCs weg ist, auf genau einem Weg (Handy besitzt die Uhr → PC
schweigt; sonst der PC); warum es nicht mehr ging: die alte App verwarf ihre
eigenen Kopien der PC-Benachrichtigungen, auf cogi fehlt der Uhr-Schlüssel.
Sync-Sammlung `health` (Adapter `Health`: `day:`, `h:`, `wd:`, `wn:`),
Kopfschmerz mit Stärke/Ort/Mittel, Insights aus Sync (30/90/365 Tage, Sätze),
drei Widgets. Braucht Shell-Reload und Neustart des Phone-Daemons auf beiden
PCs, kein pcore-Deploy. Offen: Benachrichtigungen der Basis-App selbst.

Ergänzt 2026-12-10: Workouts (0x05 Zusammenfassung als Protobuf, 0x06
Verlauf: Puls alle 5 s, Kraft-Sätze) und SpO₂ im Schlaf (0x26) werden auf
Handy und PC gleich gelesen (Regeln von Gadgetbridge), gespeichert und
gesynct (`wo:<start>`, Nächte mit `spo2`); gehören in die Health-App (keine
eigene App: dieselbe Uhr-Verbindung, derselbe Speicher), dort aber noch ohne
Anzeige – der Entwurf hat keinen Platz dafür; das kommt mit dem Entwurf des
Workout Planners (Liste, ein Workout mit Pulszonen und Sätzen, Wochenlast).

Idee Sport: siehe „Ideen & offen“.

Stand 2026-12-14: Redesign umgesetzt (`docs/mockups/redesign/health.html`,
`health-widgets.html`, Build 499151): Akzent `AppAccent.Health`, schwebendes
Dock, eine feste Farbe pro Messwert überall (`ui/Parts.kt` `Metric`: Schritte
grün, Schlaf periwinkle, Wasser himmelblau, Herz koralle, Stress amber, kcal
orange, Protein pink), Ringe füllen sich beim Öffnen. Plan: Heute-Hero, Wochen-
streifen (erledigte Tage als Cookie-Form), Wasser- und Kopfschmerz-Karten
(„days clear“). Watch: Unter-Tabs als leichte Textzeile, Today mit drei
verschachtelten Ringen. Food: kcal- und Protein-Ringe. Workout: für **jede**
Übung eine Form-Karte (animierte Figur in Compose je Bewegungsmuster,
`train/Form.kt` ordnet alle 880 Übungen einem von 22 Mustern zu; Hinweise,
Fehler, Tempo je Muster, Schritte aus dem `how`-Text der Datenbank) und ein
Form-Sheet (Cues/Muscles/Mistakes/Steps, Muskeln auf der Körperfigur); in der
Pause zeigt die Karte schon die nächste Übung. Progress: die Körper-Heatmap ist
wieder Mittelpunkt (This week / Level / Recovery, Muskel antippen). Kopfschmerz-
Sheet zeigt Schlaf, Wasser, Bildschirmzeit, Pause und Luftdruck vor dem
Speichern. Widgets über `:lib:widget` mit eigenem Layout je Größe: Today
(1×1 bis 4×4), Water (Glas, „+ Glass“ ohne App), Headache (Cookie-Knopf,
14-Tage-Punkte, Druck), neu: Workout des Tages.

Stand 2026-12-15: Stretching, Haltung, Trainingstage, Fokus und Ess-Log
(docs/health-stretching.md, Entwurf `docs/mockups/redesign/health-stretch.html`,
Build 500780): Warm-up/Cool-down in jedem Workout, buchbare Stretch-Sessions,
Haltung (Hohlkreuz, Kopf vorne) als Tausch im Plan ohne Muskelverlust,
Trainingstage von Hand, Fokus-Gruppen, neue Übungen mit Form-Figuren,
Mobility-Karten, Progress › Flexibility/Posture, Food › gegessene Einträge
mit Entfernen und Nährstoff-Herkunft. Bleibt in der Health-App (dieselben
Daten, derselbe Trainer); kein pcore-Deploy nötig (Sync `training`).
Stück pro Zutat (Build 500854, Entwurf `docs/mockups/redesign/health-pieces.html`):
`ing:` hat `piece` (g) und `piece_name` („Toast“), im Haushalt geteilt; Essen
und Gerichte in Stück („2 × Toast“), ein Gericht-Teil merkt sich `pieces`,
gerechnet wird mit Gramm; `ate:` speichert `pieces`/`piece_name`.
Workout-Pause (2026-12-16, Build 501969, Entwurf `docs/mockups/workout-pause.html`):
Pause-Knopf im Workout und im PC-Coach, Uhr/Satzpause/Puls stehen still,
`ses:` speichert `paused_ms`, Minuten und kcal ohne Pausen. Bleibt in der
Health-App (gehört zur laufenden Session); PC über `train.act` pause/resume.
Struktur 2026-12-17 (`docs/mockups/redesign/structure-daily.html`): Dock
Plan · Food · Progress · Watch – Album ist jetzt der Chip „Cards“ in Progress
(neben Strength/Flexibility/Posture), Watch hat nur noch Today/Sleep/Body/
Insights, „Device“ (Uhr, Akku, Fetch/Find, Wecker) ist eine Seite unter
Settings › Watch. Ein Settings-Seite (Zahnrad nur auf Plan, Kit-SettingsPage):
Profile, Training (alle Features, Progress photos), Coach, Watch (Device,
Faces, Keep connected, Watch settings), Notifications (Notify, Water & breaks),
Language zuletzt – statt Train settings + Watch-Zahnrad + Profil-Knopf.
Kopfschmerzen gehören Mind: Plan zeigt nur noch Wasser plus Link-Zeile
„Mood & headaches“ → Mind; Kopfschmerz-Sheet und -Liste sind weg, das
Kopfschmerz-Widget öffnet Mind (Ein-Tipp-Eintrag bleibt im Widget, Daten
weiter `health` › `h:`). Food hat die Link-Zeile „Recipes & pantry“ → Kitchen.
Alle Sheets über `KitSheet`. Wecker der Uhr bleiben auf der Device-Seite
(Calendar kann die Zepp-Wecker nicht stellen).

Offen (braucht andere Apps/Server):
- Music: „Start“ eines Workouts startet die Workout-Playlist (Music-App/PC).
- Work/Shell: Pausen und Bildschirmzeit in den Insights, nach Kopfschmerz-Tag
  längere Pausen vorschlagen.
- Calendar: Workouts als Blöcke, bei Terminen automatisch verschieben.
- Mind (opt-in): Stimmung neben der Trainingslast in Progress.
- Smart Home: Weck-Licht vom Smart-Wake der Uhr.
- Pause-Ring auf der Uhr, Workout-Widget als Pausen-Countdown während eines
  Workouts, Druckwarnung nur bei bekanntem Kopfschmerz-Zusammenhang,
  „Ate something“ öffnet direkt die Kamera / Long-Press wiederholt Frühstück,
  Sätze per Wischen rückgängig/kopieren, Zoom-Animation Karte → Workout.
- Figuren der Form-Anleitung sind schematische Strichfiguren je Muster
  (keine eigene Figur pro Übung).

### 14. Spiele

Heute: nur am Desktop (`Games.qml`, `GameMode.qml`, `Party.qml`,
`game-sessions.json`).

- **Bibliothek wie am PC**: alle Spiele (Steam, Lutris, …) mit Cover, zuletzt
  gespielt, Spielzeit, Filter und Suche; Spiele aller PCs.
- **Spielen**: Antippen → der PC wird bei Bedarf geweckt (`/api/power`),
  das Spiel startet am PC, Sunshine startet mit, und die App leitet
  automatisch an Moonlight weiter und verbindet (`:lib:stream`, wie bei
  Remote). Game-Mode am PC an, beim Beenden wieder aus.
- Alternativ nur am PC starten (für den Fernseher/Monitor).
- PartyDeck (Split-Screen) starten.
- **Gratis-Spiele** (pcore `/api/games/free`): was gerade und bald gratis
  ist (Epic, Steam), Benachrichtigung bei neuen, Link zum Holen.
- **Wunschliste** (`/api/games/wishes`): Spiele mit Preis und Rabatt,
  Benachrichtigung bei Preissenkung, hinzufügen per Teilen aus dem Store.

Widgets: **Spielstatistik** (Spielzeit heute/Woche, meistgespielt, zuletzt
gespielt mit „weiterspielen“), Gratis-Spiele, Wunschliste im Angebot.

Gebaut 2026-12-09 als `:apps:games` (`dev.pshell.games`, docs/games-app.md,
Testliste docs/testing/games-app.md): Bibliothek aller PCs aus der
Sync-Sammlung `games` (Export von `games.py`, Adapter `Games`, je PC eigene
Datensätze; Cover als Steam-CDN-Adressen, eigene Bilder des PCs über den
Link), Sitzungen mit „gestreamt an …“, Statistik daraus, „Hier spielen“
(Wecken mit `stream`, Start über das Phone-Daemon-Topic `games`, Sunshine,
Moonlight mit „Desktop“) und „Am PC“, Gratis-Spiele und Wunschliste mit
Zielpreis (pcore `PATCH /api/games/wishes/<id>`, `low`), Teilen aus dem
Store, Party-Lobby über den PC, Anleitungen, vier Widgets,
Benachrichtigungen (stündlich in der App, pcore meldet dem Handy nichts).
`:lib:stream` aus Remote herausgezogen (Remote nutzt es unverändert).

Stand 2026-12-15: Die Shell spielt Spiele anderer PCs genauso (docs/games.md „Another PC's
games“): Bibliothek mit PC-Auswahl aus dem Sync, Start über pcore `command game`. Kein neues
Handy-UI nötig, die App kann das schon über den Link; sie nimmt den pcore-Weg dazu, wenn der PC
angemeldet, aber noch nicht verbunden ist (`Repo.startThroughCore`, `Power.game`, `PowerPc.games`).

Stand 2026-12-14: Redesign umgesetzt (docs/mockups/redesign/games.html): Akzent
Indigo, Dock, große Titel, „Continue“-Hero mit Play here / On PC, Suche findet
auch Guides, „Recent“ sortiert nach zuletzt gespielt, Spielseite mit großem
Hero, Stats mit großen Zahlen und heutigem Balken, Free mit großem Bild und
Countdown, Wunschliste mit bestem Rabatt oben, Play-Sheet zeigt den
verbundenen Controller (warnt ohne). Widgets neu mit `:lib:widget` (Continue
1×1–4×2 im Cover mit Play here/On PC, Woche mit Vergleich zur Vorwoche, Free
now mit Countdown, On sale mit Rabatt-Cookie). Offen: pcore schickt
Gratis-Spiele und Preisstürze als Event statt stündlich abzufragen,
Preisverlauf gegen Zielpreis (pcore-Preisdaten), Erinnerung für kommende
Gratis-Spiele, Licht-Szene „Gaming“ (Smart Home), Spielzeiten im Kalender,
gekauftes Wunschspiel als Ausgabe.

Stand 2026-12-17: Struktur nach docs/mockups/redesign/structure-media.html
(Kit aus `:lib:ui`): 3 Tabs Library, Stats, Deals (vorher 4: Library, Stats,
Free, Wishlist); Deals mit Segment Free | Wishlist (+ im Kopf nur bei
Wishlist). Library zeigt alle PCs zusammen, ein Spiel pro Name (Kopie des
Standard-PCs zuerst, `Library.merged`); die PC-Chips sind weg, der PC wird im
Play-Sheet gewählt (Segment, wenn das Spiel auf mehreren PCs liegt; dann
Start statt Sofortstart). Eine Chip-Reihe All · N, Recent, Co-op, Steam,
Other. Zahnrad → Einstellungsseite: Standard-PC, Free games (vorher Glocke im
Free-Tab), Wishlist discounts (neu, `tell-sale`), Language zuletzt. Leere
Zustände mit `EmptyState`, Sheets mit `KitSheet`.

### 15. Wörterbuch & Übersetzung

Heute: am PC (`Dictionary.qml`, `Translator.qml`); Übersetzen in
`dev.pshell.app` als Textauswahl-Eintrag.

- **Wörterbuch wie am PC**: Bedeutungen, Aussprache, Beispiele, Synonyme,
  Verlauf.
- **Übersetzung wie am PC**: gleiche Quellen und Sprachen, Sprache erkennen,
  Verlauf.
- Textauswahl-Einträge „Nachschlagen“ und „Übersetzen“.

Widgets: **Suchleiste Wörterbuch**, **Suchleiste Übersetzung**.

Entwurf: `docs/mockups/words-app.html` (freigegeben 2026-12-09).

Gebaut 2026-12-09 als `:apps:words` (`dev.pshell.words`, „Words“; docs/words-app.md):
- **Eine Implementierung**: das Nachschlagen aus `scripts/dictionary.py` liegt jetzt in
  `pcore/server/pshell_core/words.py`; das Skript importiert es aus dem Repo, pcore bietet es als
  `GET /api/words/lookup` an (gleiche Quellen, gleiche Regeln, gleiche Ausgabe, Bilder nur als
  Adressen). Kein Kotlin-Port: ~450 Zeilen Wikitext-Regeln doppelt zu pflegen wäre teurer als die
  Abhängigkeit von pcore, das unterwegs über das VPN erreichbar ist; das Handy hält Antworten einen
  Monat (Fehlschläge einen Tag).
- **Übersetzen** direkt vom Handy (Google dict-chrome-ex, MyMemory), Regeln wie `Translator.qml`.
- **Verlauf** als Sync-Sammlung `words` (Nutzer-Scope, `d:`/`t:`-Records, je 100), am PC über den
  Adapter `Words` mit `dictionary.json`/`translations.json`; die Chips von `>d` zeigen auch die
  Wörter vom Handy. `>t` zeigt (noch) keinen Verlauf – das wäre neue Oberfläche.
- Textauswahl „Look up“/„Translate“ als Popup über der anderen App, zwei Such-Widgets.
- Die alte App behält „Translate (AI)“ (nichts entfernt, wie bei den anderen Apps).

Stand 2026-12-14: Redesign umgesetzt (`docs/mockups/redesign/words.html`,
Build 499146): Akzent Words, Dock, große Titel, letzte Wörter als Karten mit
erster Bedeutung, Eintrag mit Stichwort in Serifenschrift und Sprache als
Kicker, Umrechner mit zwei Wertkarten (Ergebnis getönt, Tippen kopiert), im
Textauswahl-Popup ein Umschalter Meaning/Translation. Widgets je Größe:
Cookie-Knopf, Pille, Suchleiste mit Mikrofon (spricht direkt ins Wörterbuch
bzw. den Übersetzer), ab 2×2 das zuletzt nachgeschlagene Wort bzw. die letzte
Übersetzung.
Stand 2026-12-17: Struktur nach `docs/mockups/redesign/structure-media.html`
(Build 503626): zwei Tabs Dictionary und Translate. Der Umrechner ist raus
(Tab, `Convert.kt`, `ConvertView.kt`, Kurse im Repo, `ConvertTest`) und gehört
jetzt in die Suche von netcore. Wörterbuch-Sprache als Chips unter dem Kopf,
das Zahnrad öffnet die Einstellungen (Aus anderen Apps nachschlagen = die
beiden Textauswahl-Einträge an/aus, Übersetzen in, Sprache zuletzt). Der
Eintrag hat eine Zeile „Translate“ mit der Übersetzung, die den Übersetzer
mit dem Wort öffnet. Die Quellsprache wählen Chips Auto · German · English
(weitere über „More“); die Zielsprache steht in den Einstellungen, Tauschen
sitzt im Ergebnis.
Offen: Merkliste mit Karteikarten, Wort des Tages (von pcore, gleich in Shell und
Handy), Rhymes-Verknüpfung („Rhymes for this word“), Übersetzen in
Messages/Chat.

### 16. KI-Chat

Heute: KI-Chat in `dev.pshell.app` mit den Ollama-Modellen eines PCs
(`features/chat.py`), „Ask AI“ über markiertem Text.

- **Alle lokalen Modelle aller PCs** in einer Auswahl (Modell und PC,
  Größe, kann Bilder sehen); ein PC, der aus ist, kann geweckt werden.
- **Modell auf einem PC installieren** (`ollama pull` mit Fortschritt),
  entfernen, Speicherplatz.
- Verläufe über Sync auf allen Geräten (auch mit dem Launcher am PC),
  Bilder und Textdateien, Nachricht ändern, neu fragen.
- Textauswahl „KI fragen“ (erklären, zusammenfassen, verbessern, eigene
  Frage).

Widgets: Schnellfrage (Eingabefeld, Antwort in der App).

- **Claude Code und Codex** (wo am PC installiert) stehen mit ihren Modellen
  in derselben Auswahl wie die lokalen Modelle.
- **Standard für andere Apps**: ein Modell (plus Ersatz, wenn dessen PC aus
  ist), das genutzt wird, wenn eine andere App etwas mit KI macht
  (Textauswahl „Ask AI“, Todos-Kategorien, Ausgaben aus Mails …).

Entwurf: `docs/mockups/chat-app.html` (freigegeben 2026-12-09).

Gebaut 2026-12-09 als `:apps:chat` (`dev.pshell.chat`, „AI Chat“, docs/chat-app.md):

- Gerechnet wird am PC über den Phone-Daemon (Topic `chat`), nicht über die
  pcore-Queue aus Teil D: Antworten müssen Wort für Wort ankommen, und die
  Modelle liegen ohnehin auf dem PC (wie bei `rhymes-pc`). Ein PC, der aus
  ist, wird über `/api/power` geweckt.
- **Claude Code und Codex** laufen über `scripts/ai_run.py` ohne jedes
  Werkzeug: Claude mit `--tools ""`, leerer strikter MCP-Konfiguration,
  `--safe-mode` (keine Hooks, Plugins, Skills, CLAUDE.md) und `dontAsk`;
  Codex mit Read-only-Sandbox, ohne Shell-Werkzeug, Hooks, Plugins, Apps,
  ohne Freigaben und ohne die Nutzer-Konfiguration; beide in einem leeren
  Ordner, ohne gespeicherte Sitzung. Codex-Modelle kommen aus Codex' eigenem
  Modell-Cache, nichts fest eingetragen.
- **Verläufe** als Sync-Sammlung `chats` (Adapter `Chats`, ein Datensatz je
  Chat und je Nachricht), auch mit `>chats` im Launcher; `AiChat.qml`
  beobachtet jetzt seine Datei und kann `claude/…`- und `codex/…`-Modelle.
- **Standard für andere Apps** als Datensatz `default` in `chats`, am PC
  `ai-default.json`: ihm folgen `>ai`/Regale/Web-Menü (`AiActions.qml`),
  Todo-Kategorien (`classify.py`) und der Mail-Assistent (`assist.py`), wenn
  dort nichts eigenes gewählt ist; andere Handy-Apps lesen ihn über den
  Content-Provider `dev.pshell.chat.ai`.
- Offen: Claude/Codex in der Modellauswahl des Launchers (nur über den
  Standard und gesyncte Chats erreichbar), Stream-Recaps (`streams`-Daemon)
  folgen dem Standard noch nicht, Bilder werden nicht gesynct (wie bisher am
  PC), Rahmen des Mail-Assistenten bleibt beim schnellsten lokalen Modell.

Stand 2026-12-14: Redesign umgesetzt (docs/mockups/redesign/chat.html): Akzent
Sand, Dock, Chats mit Frage-Feld oben (startet sofort einen Chat), Antworten
über die volle Breite, Codeblöcke mit Kopieren-Knopf, Modellwahl mit
Awake/Asleep und Symbolen (sieht Bilder, denkt, schnell), Models mit
„Used by“ (Ask AI, Todo-Kategorien, Mail-Assistent, Stream-Recaps) und
Hinweis auf 3 Monate ungenutzte Modelle, Ask AI zeigt die Auswahl und
„Continue in chat“. Widget Ask neu mit `:lib:widget` (1×1 Cookie, 2×1 Pille mit
Mikro → Diktat, 4×1 Leiste mit Modellzustand und Wake, 4×2 letzte Fragen, 4×4
letzte Antwort mit Kopieren). Offen: Spracheingabe über Whisper am PC (jetzt
Androids Spracherkennung), Dateien/PDFs von NAS und Files in einen Chat,
„Explain in context“ aus Words, GPU-Last des PCs während er antwortet (Remote).

Stand 2026-12-17 (docs/mockups/redesign/structure-files-talk.html): Name
**Assistant** (Paket/applicationId bleiben `dev.pshell.chat`), kein Dock mehr.
Eine Startseite (Suche + Zahnrad, Frage-Feld, Recent, + Chat); die Modellwahl
ist ein Sheet (vom Frage-Feld und vom Chat-Kopf). Settings: „For other apps“
(Default model, Fallback), „Models on PCs“ (Installieren/Entfernen, vorher Tab
Models), Language zuletzt. Direkt öffnen: Extra `page` = `settings` / `models`
(Messages' Settings verlinken so hierher).

### 17. Mind (Stimmung und Tagebuch)

Eigene App statt Tab in Health, weil sie andere Datenschutz-Regeln braucht
als alles andere. Nur auf dem Handy, kein PC-Teil (keine Shell-Ansicht,
kein Launcher-Eintrag).

- **Ende-zu-Ende-verschlüsselt** wie `vault`: eigene Sync-Sammlung `mind`,
  `data` nur Chiffretext, Schlüssel im Android Keystore, verpackt nur für
  die Handys des Nutzers. pcore, NAS-Backups und der Admin-Lesezugriff der
  Nutzerverwaltung sehen nur Chiffretext. Wiederherstellungsschlüssel
  (12 Wörter) in den Einstellungen.
- **App-Sperre** mit Fingerabdruck oder PIN, sperrt nach 30 s im
  Hintergrund wieder; `FLAG_SECURE` (keine Screenshots, leere Vorschau in
  den letzten Apps); Erinnerungen ohne Inhalt („Time to check in“); das
  Widget zeigt nichts außer dem Check-in-Knopf.
- **Keine Cloud-KI**, keine Analyse außerhalb des Handys; Sprachnotizen
  werden auf dem Handy in Text umgewandelt.
- **Check-in**: Stimmung (5 Stufen), Energie, Angst, Stress, Gefühle,
  was eine Rolle gespielt hat (Tags, eigene möglich), Notiz; morgens und
  abends erinnert, ohne Serien.
- **Journal**: Tagebuch mit wechselnder Einstiegsfrage, Dankbarkeit (drei
  Dinge), Gedanken-Protokoll (Situation, Gedanke, Gefühl mit Stärke, dafür/
  dagegen, ausgewogener Gedanke, Gefühl danach), Sprachnotiz.
- **Insights**: Jahr in Pixeln, Tag mit allem, was die anderen Apps an dem
  Tag wussten; Muster über 30/90 Tage/Jahr aus Uhr (Schlaf, HRV, Stress,
  Schritte), Health (Kopfschmerzen, Bildschirmzeit, Training, Essen),
  Kalender (Termine pro Tag) und eigenen Tags.
- **Nur lesen**: Mind liest diese Quellen (je Quelle abschaltbar), nichts
  geht zurück; „Mood to Health“ ist aus, bis man es einschaltet.
- **Export** (nur auf Wunsch, in Downloads) und **Alles löschen** (auf allen
  Geräten, mit Fingerabdruck).
- Später vielleicht: Notfallplan und Übungen, Therapie-Notizen (bewusst
  nicht in Runde 1).

Entwurf: `docs/mockups/mind-app.html` (freigegeben 2026-12-12).

Gebaut 2026-12-12 als `:apps:mind` (`dev.pshell.mind`, docs/mind-app.md): 15 Wörter als
Wiederherstellungsschlüssel, Admin-Lesezugriff auf `mind` gesperrt (`access.PRIVATE_COLS`),
Sprachnotizen nur mit On-Device-Erkennung.

Stand 2026-12-14: Redesign umgesetzt (`docs/mockups/redesign/mind.html`,
Build 499146): Akzent Mind, Dock, große Titel, ruhige Stimmungsskala (Indigo →
Blau → Sand → Salbei → warmes Gelb, kein Rot/Grün), fälliger Check-in als
Hero mit Cookie-Knopf, „A year/month ago“-Karte auf Today, Journal als ein
Strom nach Tagen mit Stimmungspunkt, „New“ als FAB über dem Dock. Widget neu
in Glance mit `:lib:widget` (1×1 Cookie bis 4×2): nur Begrüßung und Wege
hinein (Check-in, Journal, Voice, Gratitude, Thought) – nie Stimmung, Eintrag
oder Serie; alles öffnet hinter der Sperre.
Offen: Stimmungsformen als weiche Blobs, Gedankenprotokoll eine Frage pro
Screen, Atemübung bei hoher Angst; Verbindungen (Kalender-Tage, Musik des
Tages, „Mood to Health“) nur nach Freigabe.

Struktur 2026-12-17 (`docs/mockups/redesign/structure-daily.html`): Mind
besitzt Stimmung, **Kopfschmerzen** (aus Health) und **Notizen** (aus Work).
Tabs Today · Journal · Insights. Ein Editor mit Typ-Chips Journal /
Gratitude / Thought / Voice / Note (statt vier Seiten und dem „New“-Sheet);
Today hat die Kacheln Write und Headache. Journal: Kopf mit Suche und +,
Chips All / Check-ins / Entries / Notes / Headaches. Kopfschmerzen schreibt
Mind wie Health in `health` › `h:<ms>` (Stärke, wo, genommen, Wasser und
Bildschirmzeit des Tages); Notizen sind die Sammlung `notes` (Automerge-Texte
wie auf den PCs, nicht verschlüsselt). Intents: `tab=today|journal|insights`,
`view=notes|headaches|checkins|entries` (Work verlinkt auf Journal › Notes),
`write=headache` (Health-Widget). Settings über die Kit-Seite: Privacy,
Check-ins (Erinnerungszeiten bleiben in Mind, Calendar liefert sie noch nicht),
Data (Sources, Mood to Health, Export, Delete everything), Language zuletzt.

### 18. Skin (Hautpflege)

Idee von EV (Mitglied auf pcore, Android, ohne Uhr). Nur Handy, kein
Shell-Teil. Eigene App, weil Routine, Produkt-Datenbank und Bewertungen
zusammen zu groß für einen Tab in Health sind.

- **Daten**: Sync-Sammlung `skin`, Klasse `user` (nur sie): Produkte
  (Mine/Wishlist/Used up, Inhaltsstoffe, Preis, geöffnet am + Haltbarkeit
  nach dem Öffnen, Füllstand), zwei Bewertungen je 1–5 Sterne (Online: Qualität,
  Rezeptur, Preis – von der KI aus den Inhaltsstoffen; Meine: Wirkung, Preis,
  Gefühl), Routine (Slots Morning/Evening/Before shower, Produkt pro
  Wochentag), Protokoll (benutzt/übersprungen mit Grund), Duschtage.
- **Ohne Uhr**: Erinnerungen über pcores Reminder-Trigger (Zeit oder „zu
  Hause nach 21:00“ über `presence`), beantwortet direkt in der
  Benachrichtigung (Done / Not all / Skip; „Shower today?“ Yes/No);
  Widget mit der fälligen Routine zum Abhaken.
- **Keine Werbung**: die App schlägt nie Produkte vor (keine Empfehlungen,
  keine Kauf-Links, kein „passt zu dir“ für Fremdprodukte). Vorschläge gibt
  es nur für die Routine aus ihren eigenen Produkten.
- **Sofort-Check beim Scannen, ohne KI**: lokale Inhaltsstoff-Tabelle (INCI,
  mit der App ausgeliefert) und ihr Hautprofil (Typ, Anliegen, Meiden,
  schwanger/stillend) → *Safety* (Safe/Caution/Avoid: in der EU verbotene
  Stoffe, Allergene, Schwangerschaft), *For you* (Worth it/Maybe/Skip:
  hilft bei ihren Anliegen, Wirkstoff schon in einem ihrer Produkte,
  Konflikt mit der Routine, Meiden-Liste, wie sie Produkte mit demselben
  Wirkstoff bewertet hat), *Does* (Wirkungen). Auch auf jeder Produktseite.
- **Meiden-Liste** (startet leer): freie Liste von Inhaltsstoffen; Tipp auf
  einen Inhaltsstoff → Wirkung, worin er steckt, „Avoid“. „Feel“ 1–2★ oder
  „Skin irritated“ fragt nach, welche Stoffe sie meiden will (vorgeschlagen:
  die, die in gut vertragenen Produkten nicht vorkommen).
- **Erkennen ohne KI**: Barcode → Open Beauty Facts (Abzug auf pcore
  gespiegelt); Foto → OCR auf dem Handy (ML Kit), Liste nach
  „Ingredients/INCI“ an Kommas trennen, unscharf gegen die INCI-Tabelle
  abgleichen, Unbekanntes als „unknown“; Link → GTIN aus den Produktdaten
  der Seite (dann wie Barcode) oder der Inhaltsstoff-Abschnitt, sonst Foto/KI.
- **KI** (optional, nur auf Knopfdruck) über pcores Claude-Anfragen:
  Online-Bewertung aus den Inhaltsstoffen, Konflikte (z. B. Retinal + Säuren am selben Abend),
  Routine-Vorschlag aus ihren Produkten und Zielen.
- **Duschtage planen** (in den Einstellungen abschaltbar): die nächsten 14
  Tage, gleichmäßige Abstände ab der letzten Dusche, Anzahl pro Woche
  automatisch aus den letzten 4 Wochen oder fest, gewohnte Wochentage aus
  dem Verlauf, Sport-Tage immer (kommen aus Health: Sammlung `training`,
  `plan.split` + `chg:` für den Tag, `ses:` für erledigte; im Prototyp nur
  von Hand); „Shower today?“ nur an geplanten Tagen.
- **Schritte ohne Produkt** in der Routine (z. B. Zähne putzen abends,
  eigene Namen möglich) und **eigene Erinnerungen** (Haarmaske,
  Gesichtsmaske, Nägel …; Tag, Uhrzeit, einmal/wöchentlich/alle 2 Wochen/
  monatlich; in der Benachrichtigung Done / In 1 h / Tomorrow) über pcores
  Reminder, im Kalender sichtbar.
- **Anlegen**: Barcode, Link, Foto der Inhaltsstoffe.
- **Verbindungen**: Kalender-Ebene (Routine, Duschtage), Ausgaben (Kauf,
  Preis pro Anwendung), Todos („fast leer“ → Einkaufsliste), Pakete
  (Wishlist-Produkt kommt an → Mine); später Luftfeuchte im Bad als
  Dusch-Hinweis, Health-Daten für Muster.

Entwurf: `docs/mockups/redesign/skin.html` (klickbarer Prototyp),
`skin-widgets.html` (freigegeben 2026-12-15).

Gebaut 2026-12-15 als `:apps:skin` (`dev.pshell.skin`, docs/skin-app.md,
Build 500766 im App-Store): alles aus dem Prototyp außer KI-Online-Bewertung
(EV hat keinen PC, der pcores KI-Anfragen abarbeitet), „nur wenn zu Hause“
und „fast leer → Einkaufsliste“ (es gibt noch keine Einkaufsliste auf pcore).

Struktur 2026-12-17 (`docs/mockups/redesign/structure-daily.html`): Tabs
Today · Products · Routine – der eigene Calendar-Tab ist weg, Routine hat
die Link-Zeile „Reminders & shower days“ → Calendar. Ein Zahnrad (Today) für
die Kit-Settings: Times, Shower, Routine (Erinnerungen, Training days from
Health, My skin als Unterseite), Language zuletzt; Glocke auf Routine und
die Karte in die Settings sind weg, „netcore fehlt“ ist eine Settings-Zeile
mit Warnpunkt. Products: Status als Chips (Mine / Wishlist / Used up), Suche
und + im Kopf statt FAB; Suggest ist das Icon im Routine-Kopf. Sheets über
`KitSheet`.

### 19. Kitchen (Kochen, Einkauf, Vorrat)

Eigene App für Rezepte, Einkaufsliste, Vorrat und Ausgaben/Angebote. Dazu
ein Shell-Panel (Shop, diese Woche) und `+ …` im Launcher, eine Seite in der
Uhr-App.

- **Zutaten und Gerichte aus Health**: die Haushalts-Sammlung `food`
  (`ing:` mit Nährwerten pro 100 g, Barcode, Stückgewicht; `dish:` mit
  Zutaten in Gramm und Portionen). Ein Rezept ist ein Gericht plus
  Schritte, Zeit und Herkunft. Jedes Rezept ist automatisch ein Gericht in
  Health; Health-Gerichte werden nur auf Wunsch Rezepte („From a Health
  dish“). Bei verknüpften gehen Änderungen an Name, Portionen und Zutaten
  auf die andere Seite, Löschen auch. Instagram-Bildposts (ohne Video)
  liest der PC als Bildunterschrift plus Bilder. Für Videos, Posts und Fotos
  wählt Claude ein Bild, das das fertige Gericht zeigt (oder keins, wenn
  keins passt); es erscheint auf Kachel und Rezeptseite. Auf der Rezeptseite
  sucht ein Knopf das Bild später noch einmal aus dem Video/Post (ohne
  Transkript) oder von der Rezeptseite (Chefkoch & Co.: die Bilder der Seite,
  schon beim Import); ein Bild lässt sich dort auch entfernen.
  Ein Rezept ist in Health immer **eine Portion**. Kennt Health die Zutaten
  nicht (keine Nährwerte), schätzt Claude eine Portion auf Knopfdruck
  (Kitchen: Rezeptseite, Health: Gericht › Estimate with Claude; `aq:` mit
  `for_dish`, die Antwort geht ins Gericht). Kitchen schickt dafür alles an
  den PC (`kq:` Quelle "nutrition": Rezept mit Zeilen und Schritten, Bild,
  Link samt Caption/Transkript/Folien); vom Post selbst genannte Werte gehen
  vor. Schon der Import liefert die Nährwerte einer Portion mit.
  Unbekannte Zutaten über Open Food Facts (Suche, Barcode) wie in Health.
- **Rezept-Import**: Link einfügen oder aus TikTok/Instagram/YouTube/Browser
  an Kitchen teilen. Ein Link mit `schema.org/Recipe` (Chefkoch & Co.) liest
  pcore selbst (Parser, z. B. `recipe-scrapers`). Ohne gute Daten, bei
  Videos und bei Fotos (bis 6, z. B. Kochbuchseiten) geht eine Anfrage mit
  optionaler Notiz an Claude: Sammlung wie Health's `aq:` (warten →
  ein PC übernimmt → fertig/fehlgeschlagen), ohne PC mit Claude Code wartet
  sie. Weil `ai_run.py` Claude keine Werkzeuge gibt, holt der PC vorher alles:
  Seite als Text; Video mit `yt-dlp` (Instagram braucht
  oft eine Anmeldung → Fehler mit „Screenshots schicken“), Ton mit
  `whisper-cli` (large-v3-turbo liegt in `~/.local/share/pshell/whisper`),
  Beschreibung/Untertitel und einige Einzelbilder (`ffmpeg`, Text im Bild).
  Ergebnis immer über einen **Prüfschritt**: jede Zutat einer Health-Zutat
  zugeordnet, Gramm, Originalzeile daneben, unsichere markiert, neue über
  Open Food Facts; erst „Save“ legt Rezept und Gericht an. Kocht ein Video
  mehrere Gerichte, legt Claude mehrere an; der Prüfschritt zeigt sie
  nacheinander (Chips oben), jedes wird einzeln gespeichert oder verworfen.
- **Kochen**: Schritt für Schritt mit Timern, Display bleibt an; danach
  Portionen in Health eintragen und die verbrauchten Mengen vom Vorrat
  abziehen. Wochenplan (Kalender), fehlende Zutaten gehen auf die Liste.
- **Shop**: nur Karten; Tippen = im Wagen, nochmal Tippen = zurückgelegt.
  „Done shopping“ → Bon scannen (OCR auf dem Handy) → Ausgaben (Haushalt
  geteilt mit EV oder nur ich), gekaufte Mengen in den Vorrat. Preise
  stammen aus den Bons.
- **Vorrat**: echte Mengen (g/ml/Stück, Packungsgröße), von Hand erfassbar
  (Suche in Health-Zutaten, Barcode mit Packungsgröße aus Open Food
  Facts); unter ¼ Packung → Shop (abschaltbar).
  **Haltbarkeit**: jedes Vorrats-Teil hat ein Mindesthaltbarkeitsdatum mit
  Herkunft: vom Etikett gelesen (Foto, Texterkennung auf dem Handy wie beim
  Bon), von Hand gesetzt oder geschätzt (typische Haltbarkeit je Lebensmittel,
  ungeöffnet/geöffnet, Tabelle wie USDA FoodKeeper; „geöffnet“ verkürzt sie).
  Open Food Facts und Bons kennen kein Datum. Gekaufte Mengen bekommen die
  Schätzung, bis ein Datum gelesen oder gesetzt ist.
- **Use up** (eigener Tab): was in den nächsten 5 Tagen abläuft, Rezepte
  danach sortiert, wie viel davon sie verbrauchen (frühere Daten zählen mehr,
  fehlende Zutaten kosten), „In den Plan“; „Neues Rezept daraus“ fragt
  Claude (wie der Rezept-Import, über einen PC); Erinnerung am Vortag.
- **Mit Health** (dasselbe Mitglied, Sync `training`): Ziele des Tages
  (`Targets`: kcal, Protein, Kohlenhydrate, Fett, Trainingstag), schon
  gegessen (`ate:`), Mikros soweit bekannt. Cook zeigt „Today · left“ und
  „Suggested“ (Protein Richtung Rest, nicht über die kcal, Kohlenhydrate im
  Rest, niedrige Mikros wie Eisen; dazu bald Ablaufendes und vorhandene
  Zutaten), Filter „Fits today“, im Rezept „Today with a serving“; Use up
  sortiert mit; die Claude-Anfrage nimmt den Rest des Tages mit; Gekochtes
  geht in Health und zählt sofort.
  „For you“: Hinweise aus den letzten 7 Tagen und heute (Protein an n Tagen
  zu wenig, wenig Ballaststoffe, viel Zucker/Salz, Eisen niedrig wo bekannt,
  heute noch x g Protein), jeweils mit dem Rezept, das am meisten hilft;
  wegwischbar für die Woche.
- **Spent**: Monat aus den Bons, je Laden, Bons; **Angebote** der Läden in
  der Nähe von marktguru (bündelt die Prospekte von REWE, Lidl, Aldi,
  Edeka, Penny, Kaufland; inoffizielle API, pcore fragt sie wie
  `gamedeals.py` ab), „For you“ = auf der Liste, im Wochenplan, knapp im
  Vorrat oder oft gekauft; Rabatt auch als Marke auf der Shop-Karte.
- **Verbindungen**: Printer/Filament (Spule knapp → Shop, heute als Todo),
  Presence/Places (am Laden erinnern), Kalender, Ausgaben, Health.
  Nicht: Waschmittel (hOn meldet keinen Stand), Paketverfolgung (braucht
  eine Sendungsnummer, kommt über Parcels in Kalender).
- **Uhr**: Shop-Seite in der pshell-Uhr-App (Active 2 Square); die App
  spricht heute nur mit dem PC, im Laden bräuchte sie eine Verbindung
  über das Handy.

Entwurf: `docs/mockups/redesign/kitchen.html` (klickbarer Prototyp mit
Handy, Shell-Panel und Uhr, 2026-12-15, noch nicht freigegeben).

**Struktur (2026-12-17, `docs/mockups/redesign/structure-daily.html`)**: drei
Tabs Cook, Shop, Pantry. *Use up* ist ein Chip in Pantry (neben Fridge,
Cupboard, Freezer), *Spent* ist weg: Bons gehen nach Ausgaben › Receipts
(Bon-Symbol oben in Shop → Save to Expenses), *On sale* ist ein Abschnitt in
Shop. Cooks Filter-Chips stehen unter dem Kopf; „Left today“ ist eine Zeile
nach Health (Nährwerte gehören Health). Die Postleitzahl und ein Fehler von
marktguru sind Zeilen mit Warnpunkt in den Einstellungen (Zahnrad auf Cook),
kein Hinweis im Inhalt.

### Nicht geplant

- **Browser** bekommt keine App (Lesen/Highlights bleiben auf pcore und im
  Browser).
- **Bitwarden**: weder App noch Tresor in pcore.
- **WhatsApp** nicht in Nachrichten.
- **Unnützes Wissen** fällt weg.
- **RPG** fällt weg, auch komplett aus der Shell (eigene Aufgabe).
- Gratis-Spiele nicht in System (sondern in Spiele).
- **Asteroiden**, **Radialmenü** und **Display-Profile** aus der alten App
  kommen in keine neue App (Entscheidung des Nutzers, 2026-12-10).

---

## Teil C: Das Portal aufteilen (Web)

Gleicher Schnitt wie auf dem Handy, damit es überall dieselben Apps gibt.

- `pcore/web/lib/` gemeinsam: `api`, `store`, `theme`, `ui`, `motion`,
  `icons`, `charts`, `confirm`, `when`, neu `sync.js` und `vault.js`.
- `pcore/web/apps/<id>/`: je App `index.html`, eigenes
  `manifest.webmanifest` (installierbar als PWA, eigenes Icon), eigene
  Views. pcore liefert sie unter `/<id>/` aus.
- Eine Anmeldung für alle (Session-Cookie gilt für den ganzen Host).
- `/` wird die **Basis-App** im Web: App-Start, Konto, Verwaltung.
- Die NAS-Web-Oberfläche (`nas/web`) wird die NAS-App im Web, mit denselben
  `lib`-Bausteinen.
- Die Logik liegt in pcore; native und Web-Oberflächen bleiben dünn.

| Portal heute (`pcore/web/js/views`) | App |
|---|---|
| `home`, `login`, `services`, `devices`, `sessions`, `security`, `health`, `settings` | Basis-App (`/`) |
| `calendar`, `reminders` (+ Pakete, Watches – neu im Web) | Kalender & Wetter (`/calendar`) |
| `wled`, `wled-fx`, `smarthome`, `smarthome-canvas`, `vacuum`, `washer` | Smart Home (`/smarthome`, Licht unter `/smarthome/light`) |
| `canvas` | Remote (`/remote`) |
| (`/api/games/*` Gratis-Spiele, Wünsche – bisher ohne Seite) | Spiele (`/games`) |
| `expenses` | Ausgaben (`/expenses`) |
| `nas/web` (eigener Dienst) | NAS (`/nas` bzw. NAS-Port) |
| neu | keine – Streams, Musik, Rhymes, Arbeit, KI-Chat usw. nur nativ |

---

## Teil D: Rechenarbeit

- Das Handy (oder der Browser) fragt an, rechnen tut der PC: Ollama,
  `claude`/`codex`, Whisper, Real-ESRGAN, Chromaprint, ffmpeg, LADSPA.
- Aufträge gehen **über pcore** (eine Queue, wie die NAS-Tasks mit dem
  Worker-Protokoll): PC an → sofort; PC aus → eingereiht, optional PC
  wecken (`/api/power`). Ergebnis landet auf pcore/NAS und kommt per Event
  zu allen Geräten.
- Leichtes darf auf den Pi (Feeds lesen, Regeln, Zeitpläne, Pakete).
- **Streams-Daemon auf netcore** (entschieden): Datenbank und leichte Teile
  (Feeds, Twitch/YouTube abfragen, Regeln, Entdecken, Fortschritt, Plan,
  Benachrichtigungen) laufen auf pcore, also auch bei ausgeschaltetem PC.
  Auf dem PC bleiben Player-Proxy (HLS/DASH für den Desktop-Player), KI,
  Analyse, Recap-Schnitt und Nachtladen – als Worker der Queue. Pi-Speicher
  beobachten (yt-dlp-Aufrufe begrenzen, ein Video nach dem anderen).
- **Claude auf netcore** (entschieden 2026-12-16, Claude Code mit dem Abo):
  der AI-Worker `pshell-ai` (docs/core.md "AI worker") beantwortet Healths
  Essensschätzungen, Skins Bewertungen und Kitchens Importe sofort, auch bei
  ausgeschaltetem PC; die PCs bleiben Ersatz. Keine eigene App: Health, Skin
  und Kitchen sagen nur noch "Waiting for Claude" statt "… for a PC"
  (Kitchen steht noch aus).

---

## Ideen & offen

- **Kalender: Quick-Reminder-Widget** (2026-12-10, Mockup
  `docs/mockups/calendar-quick-reminder.html`): auf dem Startbildschirm eine
  Zeile „Remind me…“ (4×1, als 4×2 mit den nächsten Erinnerungen darunter);
  ein Tipp öffnet nur ein kleines Blatt über dem Startbildschirm mit
  Tastatur (die Kalender-App bleibt zu), die Zeile geht durch
  `POST /api/reminders/parse` (Deutsch/Englisch) und zeigt live, was daraus
  wird; ohne Zeit Schnellwahl (in 1 h, heute Abend, morgen 9:00, …), Stufe
  (still/normal/wichtig/Vollbild), Mikrofon für Sprache; „Add“ legt die
  Erinnerung an (offline später gesendet), Rückmeldung mit Undo.
  Gebaut 2026-12-10 (`widget/Widgets.kt` `QuickWidget`, `quick/QuickActivity.kt`,
  `docs/calendar-app.md` Widgets).

- **Kalender: geteilte Erinnerungen** (2026-12-14, Mockup
  `docs/mockups/reminder-shared.html`, wartet auf Freigabe): core teilt eine
  Erinnerung mit `members` (docs/reminders.md „Shared“). Gehört in die
  Kalender-App, weil die die Erinnerungen schon selbst klingeln lässt – ein
  eigenes App lohnt nicht. Schon drin: `@name` im Quick-Add geht an core, und
  geteilte Erinnerungen klingeln bei allen Empfängern auf der Stufe des
  Besitzers. Fehlt (nach Freigabe): „from lu“/„with EV“ in Liste, Blatt und
  Vollbild, „Share with“ im Blatt eigener Erinnerungen, und im Blatt fremder
  keine Stufenwahl (core lehnt das mit 403 ab).

Eine Stelle für alles, was noch fehlt. Die „Offen:“-Sätze in den Abschnitten
bleiben als Kontext stehen.

### Ideen

Idee (2026-12-10, noch nicht entworfen): **Sport**. Wieder mit Sport
anfangen: die Health-App zeigt dafür die passenden Werte (Trainings der Uhr,
Puls-Zonen, Erholung, Ruhepuls und HRV über Wochen), verfolgt den
Fortschritt (Gewichte, Wiederholungen, Zeiten, Strecken je Übung) und geht
einen Trainingsplan durch – auch mit dem PC verbunden: Übungen anzeigen
(Name, Bild/Video, Sätze × Wiederholungen), Zeiten mit Pausen-Countdown,
weiter mit einem Tipp oder von der Uhr. Plan und Verlauf über Sync. Braucht
einen eigenen Entwurf.

Erweitert (2026-12-10): **Smart Workout Planner** in der Health-App (sie
heißt Health, nicht Watch), Vorbild OpenGym und ähnliche Apps.
- **Profil**: vorhandene Geräte (Hanteln mit Gewichten, Bank, Klimmzugstange,
  Bänder, Studio …), Körpergewicht, Größe, Alter, Umfänge/Muskelmaße,
  Körperfett, Ziel (Kraft, Muskelaufbau, Ausdauer, Abnehmen), Erfahrung,
  verfügbare Tage und Zeit pro Einheit, Verletzungen/Einschränkungen.
  Dazu Essen und Trinken (Kalorien, Eiweiß, Wasser; Wasser gibt es schon aus
  `breaks`) und alles, was die Genauigkeit verbessert – Schlaf, Ruhepuls,
  HRV, Schritte und Trainings kommen von der Uhr.
- **Dynamischer Plan**: die App baut daraus einen Wochenplan (Split,
  Übungen passend zu den Geräten, Sätze × Wiederholungen, Gewicht,
  Pausen) und steigert ihn selbst (progressive Überlastung nach den
  geloggten Sätzen).
- **Tägliches Feedback**: Muskelkater (pro Muskelgruppe), erschöpft,
  Kopfschmerzen, schlecht geschlafen, Stress, krank, Gelenkschmerzen, wenig
  Zeit, Motivation … – der Plan passt sich sofort an, dauerhaft („ab jetzt
  mittwochs diese Übung statt der vorherigen“) oder nur für heute („heute
  eine andere Muskelgruppe“, leichter, kürzer, Pause). Änderungen sind
  sichtbar und zurücknehmbar. Die Uhr-Werte (Schlaf, HRV, Erholung)
  fließen mit ein; Kopfschmerzen auch aus dem Kopfschmerz-Log.
- **Training**: Übung für Übung mit Satz-Logging, Pausen-Countdown, weiter
  per Tipp oder Uhr, am PC großes Bild; Fortschritt je Übung und
  Muskelgruppe.
- **Level pro Muskelgruppe mit Übungs-Varianten** (2026-12-10): jede Übung
  hat eine Leiter von Varianten nach Level (z. B. Liegestütze: L1 auf den
  Knien, L3 normal, L5 weit, L7 erhöht, L10 Diamond; Plank: L1 normal, L5
  weiter zurückgelehnt …). Mit steigendem Level der Muskelgruppe wird die
  schwerere Variante vorausgewählt (Standard), die leichtere bleibt einen
  Tipp entfernt. Level steigen mit echtem Volumen/sauberen Sätzen und
  **sinken**, wenn der Plan nicht eingehalten wird (ausgelassene Einheiten
  einer Muskelgruppe); Krankheit/Kopfschmerz-Pausen zählen nicht dagegen.
- **Uhr tief integriert** (wenn gekoppelt): Trainings der Uhr automatisch im
  Verlauf, Puls und Zonen pro Satz, Erholung/HRV/Schlaf steuern die
  Tagesbelastung, die Uhr vibriert am Pausenende, „Satz fertig“ per
  Uhr-Knopf, Puls live am Handy/PC.
- **Übungen**: die ganze free-exercise-db (gemeinfrei, gut 800 Übungen mit
  Bildern, offline in der App), daraus kuratierte Level-Leitern (anfangs
  ~40, mehr später), dazu Aufwärmen/Mobility/Dehnen; eigene Übungen
  möglich. Mehr ist besser.
- **Körper männlich/weiblich** im Profil (2026-12-10, auch „keine Angabe“):
  die App wählt danach automatisch passend – Startgewichte und
  Start-Level, Kalorien- und Eiweißbedarf (Grundumsatz-Formel),
  Körperfett-Bereiche, Standard-Schwerpunkte; weiblich optional
  zyklusbewusst (Belastung nach Zyklusphase). Alles bleibt per Hand
  änderbar; die Übungen selbst stehen allen offen.
- **Sammelkarten** (2026-12-10): jede Übungsvariante ist eine Karte, frei
  beim ersten sauberen Satz auf ihrem Level; Seltenheit nach Schwierigkeit
  (Common L1–2, Uncommon 3–4, Rare 5–6, Epic 7–8, Legendary 9–10, Mythic für
  Außergewöhnliches); Rahmen Bronze/Silber/Gold nach 10/50/100 sauberen
  Sätzen; Foil nach einem Rekord. Enthüllung mit Effekten nach Seltenheit
  (Flip, Lichtblitz, Holo-Schimmer per Gyro, Partikel, Strahlen, Ton, Uhr
  vibriert, Legendary groß am PC). Album pro Muskelgruppe mit Silhouetten,
  Sets mit Bonus-Karte, Erfolgskarten (Serien, erster Klimmzug, 1000
  Liegestütze …), sonntags ein verdienter Booster. Kein Kauf, kein Tausch,
  kein Zeitdruck.
  Gebaut 2026-12-11 (Health-App: `train/Cards.kt`, `train/Moves.kt`,
  `ui/TrainCards.kt`): Album-Tab, Rarities, Enthüllung, Unlocks,
  Wochenrückblick am Sonntag 18 Uhr mit Booster, Streak, Schalter in den
  Train-Einstellungen; „Show on the PC“ über `PcCoach.showCard`. Offen: Ton
  bei der Enthüllung.
- **Aufbau** (2026-12-10): Train ist ein Tab der Health-App; nur wenn er
  gewählt ist, erscheinen darunter die Bereiche **Plan · Food · Progress ·
  Album**; Profil und Einstellungen als Symbole oben.
- **Körpermaße und Vorher-/Nachher-Fotos** (2026-12-10, Mockup
  `docs/mockups/train-body-photos.html`): Maße nicht nur Brust/Arm/Taille,
  sondern Nacken, Schultern, Brust, Taille, Hüfte, Po, Bizeps (links/rechts,
  locker und angespannt), Unterarm, Handgelenk, Oberschenkel und Wade (je
  links/rechts); „Measure now“ führt der Reihe nach durch, mit Figur, wo und
  wie gemessen wird, Verlauf und Änderung seit dem ersten Mal; Erinnerung
  wöchentlich/alle 2/alle 4 Wochen. Fotos wöchentlich oder monatlich (oder
  aus), Posen vorn/seitlich/hinten, Umriss vom letzten Mal als Hilfe,
  Selbstauslöser; Galerie nach Monaten, Vergleich zweier Tage mit Schieber
  und den Maß-Änderungen. Die Fotos gehen nicht durch Sync, sondern auf die
  **NAS in einen eigenen Ordner je Account** (`Health/<account>/Progress
  photos`), nicht in die Handy-Galerie; Maße als sync `training`
  (`measure:<datum>`), nutzergebunden. Gebaut 2026-12-10 (`ui/TrainBody.kt`,
  `data/Progress.kt`, NAS-Client jetzt `:lib:nas`).
- **Genug gegessen?** (2026-12-10, Mockup `docs/mockups/train-fuel.html`):
  Food zeigt oben, wie der Tag steht (kcal und Eiweiß gegen das Ziel); das
  Ziel folgt dem Trainingsziel (Muskelaufbau: Überschuss, Abnehmen:
  Defizit) und dem Tag (Trainingstag mehr, Ruhetag weniger). „Today“:
  Ring, Makros und Wasser gegen das Ziel, was noch fehlt mit passenden
  üblichen Gerichten zum Antippen, Bezug zum heutigen Training. „This week“:
  kcal und Eiweiß pro Tag (Trainingstage markiert) und darunter der Weg vom
  Ziel bis zum Workout: Energie (mit Gewichtstrend), Eiweiß, Essen vor dem
  Training, jeweils mit Status und was es für den Plan bedeutet (z. B.
  Steigerung wartet, Volumen bleibt) – dieselben Schwellen wie der
  Optimierer, keine neue Logik. Gebaut 2026-12-10 (`ui/TrainFuel.kt`,
  `train/Fuel.kt`); die Ziele folgen dem aktuellen Gewicht aus den Maßen
  und dem Training des Tages.
- **Jeder Faktor optimiert den Plan, aber stabil** (2026-12-10): Essen
  (Kalorien-/Eiweiß-Bilanz über Tage), Schlaf, HRV/Ruhepuls, Feedback,
  Kopfschmerzen, Zyklus, eingehaltene Einheiten, Level und Ziel fließen in
  den Plan. Damit er sich nicht jede Woche ändert: Schwellen mit Hysterese
  (eine Änderung erst, wenn ein Wert über mehrere Tage außerhalb liegt, und
  zurück erst deutlich später), gleitende Durchschnitte statt Tageswerte,
  Mindestdauer pro Plan-Block (z. B. 3–4 Wochen) außer bei Warnsignalen
  (krank, Schmerzen), Tagesanpassungen („nur heute“) getrennt von
  Plan-Änderungen. Jede Änderung mit Grund und Undo.
- **Essen eintragen mit einem Tipp, gut sichtbar** (2026-12-10): „Ate
  something“ ganz oben im Train-Tab (und auf Today), dazu Widget, Kachel in
  den Schnelleinstellungen und Teilen-Ziel (Foto aus der Kamera teilen);
  Standard-Mahlzeiten zur Uhrzeit oben.
- **Figur nach Körper** (2026-12-10): bei „weiblich“ eine weibliche Figur
  (Silhouette, Proportionen) mit denselben Muskeln.
- **Kein Workout-Tracking der Uhr** (2026-12-10): Zepp OS lässt sich ein
  Training nicht vom Handy aus starten (kein Befehl bekannt, Gadgetbridge
  #6477). Die App zeichnet die Session selbst auf und nimmt dafür den
  Live-Puls der Uhr (Heart-Rate-Service 0x001d); kein Trainingsplan auf
  die Uhr, kein Start auf der Uhr nötig.
- **Feedback entscheidet selbst** (2026-12-10): die App rechnet, ob eine
  Änderung nötig ist – normale oder einmalige Beschwerden lassen den Plan
  stehen, wiederholte oder unpassende ändern ihn automatisch (nur heute oder
  dauerhaft, mit Grund). Man kann den Plan trotz Empfehlung behalten
  („Keep my plan anyway“). Muskelgruppen werden nur nach „Sore“ abgefragt.
- **Progress** (2026-12-10): Gesamtlevel aus den Muskel-Levels (mit Rang,
  Punkten der Woche), detaillierte Anatomie vorn/hinten mit den echten
  Muskeln (Bizeps-Curls färben nur den Bizeps), Muskel-Level als Abzeichen
  (Bronze/Silber/Gold, ↓ bei Verlust), „Unlocks ready“: Punkte werden zu
  Freischaltungen – man sieht, wie viele bereit sind, aber nicht, wie weit
  es bis zur nächsten ist. Dazu Rekorde, Monat als Trainings-Kalender,
  Workouts (Uhr und Plan) im Progress-Bereich.
- **Essen** (2026-12-10):
  - **Gerichte**: aus Foto und/oder Text (Name, Zutaten) – mit Text ist das
    Foto optional, mit Foto der Text. Ausgewertet mit **Claude Code auf
    einem PC** (wie die Shell es schon nutzt, `scripts/ai_run.py`, kein
    API-Schlüssel): Zutaten mit Mengen und alle Nährwerte möglichst genau;
    ist kein PC mit Claude erreichbar, wartet die Anfrage in einer
    Warteschlange, bis einer an ist. Das Gericht wird gespeichert.
  - **Portionen**, wo sie passen (kleine/normale/große Schüssel, Teller …;
    bei einem Sandwich z. B. nicht) – die Auswertung schlägt sie vor.
  - **Zutaten**: eingescannt (Barcode) oder per **Suche** nach Name (Open
    Food Facts), gespeichert, einzeln als gegessen eintragbar (z. B. eine
    Wurst).
  - **Alle Nährwerte, die bekannt sind**: neben kcal/Eiweiß/Wasser auch
    Kohlenhydrate, Zucker, Fett, gesättigte Fette, Ballaststoffe, Salz,
    Vitamine und Mineralstoffe (mit Angabe, für wie viel vom Tag sie
    bekannt sind).
  - **Gerichte- und Zutaten-Datenbank im Haushalt geteilt** (gespeicherte
    Artikel und Gerichte sehen alle; was jemand gegessen hat, bleibt
    privat).
  - **Food-Planer**: Gerichte aus Zutaten mit Mengen zusammenstellen
    (Nudeln + Tomatensoße + Sahne), Werte pro Portion. Zutaten kommen aus
    den schon gespeicherten (zuletzt benutzte oben, Suche darin), per Suche
    in Open Food Facts oder per Scan.
  - Bibliothek mit Gerichten und Zutaten, „Eat“ mit einem Tipp; gelernte
    Standard-Mahlzeiten zur passenden Uhrzeit; ohne Eintrag rechnet die
    App mit dem üblichen Tag („geschätzt“). Wasser aus der Work-App.
    Das Gegessene ist nutzergebunden.
- **Karten-Bilder**: jede Übung hat ein eigenes Piktogramm, das die
  Bewegung zeigt (kein gemeinsames Icon).
- **Jede Funktion einzeln an/aus** (Train-Einstellungen): Sammelkarten,
  Effekte, Level und Varianten, Level-Verlust, Serie, Wochenrückblick,
  Coach am Handy/PC, Uhr, Playlist.
- **Uhr-Daten im Planner**: Workout-Liste (Uhr und Plan) im
  Progress-Bereich, Detail mit Pulskurve und Zonen, Wochenlast, VO₂max;
  SpO₂ im Schlaf (Kurve, Tiefstwert) auf dem Schlaf-Screen.
- **Coach wählbar**: PC (großes Bild, Playlist) oder Handy im Vollbild –
  oder beide; die Uhr ergänzt.
  Gebaut (Runde 2, 2026-12-11): bleibt in der Health-App (die Session
  läuft am Handy), PC über Topic `train` (Phone-Daemon → Shell-Plugin
  `train-coach`, Knöpfe zurück ans Handy), Uhr über den Musik-Screen
  (Pause als „Song“, Play/Pause/Weiter = Satz fertig); kein pcore, der
  Zustand ist nur live. docs/health-app.md „The PC and the watch as coach“.
- **Ohne Uhr nutzbar** (2026-12-10): jeder Nutzer (z. B. EV) kann Health
  installieren, eigene Werte eintragen (Schlaf, Gewicht, Maße, Essen,
  Trinken, Kopfschmerzen …) und den Planner voll nutzen; die Uhr liefert nur
  zusätzlich Werte und Funktionen (Puls, HRV, Pausen-Vibration). Alles ist
  nutzergebunden (pcore-Nutzerverwaltung), nichts davon sieht ein anderer.
- Plan, Profil, Feedback und Verlauf über Sync (pcore). Die Logik zur
  Anpassung: Regeln zuerst, KI (Ollama am PC) nur als Ergänzung, damit es
  auch ohne PC geht.
- **Motivation**:
  - Fortschritt in Zahlen („seit 1. Januar: Bankdrücken +12 kg, Ruhepuls −4,
    Schlaf-Score +6“), wöchentlich als Karte in Health und am PC.
  - Persönliche Rekorde: kurzer Moment an PC, Uhr und Handy.
  - Körperkarte: Muskelgruppen nach Wochenvolumen eingefärbt, man sieht,
    was zu kurz kommt.
  - Streak in Trainingswochen statt Tagen, mit Puffer: krank/Kopfschmerzen
    melden pausiert die Serie, statt sie zu brechen.
  - Minimum-Training: an schlechten Tagen „nur 10 Minuten“, zählt trotzdem.
  - Fester Termin im Kalender, Erinnerung dort, wo man gerade ist, mit
    Vorschau („Heute Beine, 35 min“).
  - PC als Coach: Übung, Satz und Countdown groß, Workout-Playlist startet.
  - Uhr: vibriert am Ende der Pause, Puls live, „Satz fertig“ per Knopf.
  - Level pro Muskelgruppe, die mit echtem Volumen steigen.
  - Wochenrückblick am Sonntag: geschafft, was der Plan nächste Woche ändert
    und warum.

### Offen

- **Basis-App / netcore**: Bestätigen per UI; `:lib:sync`, `:lib:vault`,
  Glance-Bausteine in `:lib:ui`, `Format` liegt noch in der Basis-App.
- **Remote**: Gamepad-Modus, Auflösung/FPS an Moonlight, Terminal (aus der
  alten App).
- **Streams**: Daemon auf dem Pi, yt-dlp auf dem Pi (JS-Runtime/Anmeldung),
  Twitch-Chat, Together, Offline, Einstellungen pro Serie.
- **Kalender & Wetter**: einzeln geänderte Serientermine aus dem
  Samsung-Kalender, Kontaktfotos Handy ↔ Baikal, Orte-Seite, Gäste einladen,
  Notizen zu Meetings, Regenradar als Animation, Öffnungszeiten der
  Abholstelle, in Mails erkannte Sendungen, Android-Kalenderspeicher
  (Sync-Adapter), Web-Teil, `state: delivered` und `calendar`-Event in core.
- **Musik**: Wiedergabe-Stand (`music-session.json`) über `progress`,
  Playlist-Ansicht im Desktop-Player, Erkennen über den PC, wenn die NAS weg
  ist; Spotify in Musik und eigenes Smart Shuffle (Randnotiz, Schritt 11).
- **Rhymes**: Wellenform vom PC statt am Handy, Tempo/Tonart am Handy finden,
  Versions-Diff (Studio bleibt am Desktop).
- **NAS**: Intro-Marken,
  Bewertungen/Bearbeiten/Upscale für Bilder, Upload-Links aus der App, Karte
  für Orte, PC wecken, Musik, Web-Teil; `pdf`-Task `sign` noch nicht
  deployt.
- **Dateien**: eigene Downloads des Handys, Tags ohne PC, NAS-Status,
  Video-Streaming statt ganz laden.
- **Nachrichten**: eigene Ordner außer Posteingang/Gesendet/Archiv,
  Outlook-Aliasse als Absender. (Anhang vom Handy senden erledigt 2026-12-11.)
- **Arbeit**: KI-Kategorie ohne PC. (Push für wartende Agenten erledigt 2026-12-11: Daemon
  `features/agents.py` → Event `agents.waiting`/`resolved` → Basis-App `EventsToApps` →
  Broadcast `dev.pshell.work.AGENT` → Work-Benachrichtigung; Regeln wie PC-Benachrichtigungen.)
- **Smart Home**: Portal-Oberfläche für Szenen und Zeitpläne, Push ohne
  laufende App, Segmente einzeln bearbeiten (Raumkarte bewusst nicht).
- **Ausgaben**: Mail der Shell direkt ans Handy, Abos in der Mailliste
  erkennen, Icon je Eintrag auf pcore.
- **System**: Wallpaper beim Übernehmen vom anderen PC holen, Look des
  Handys. (Push für Alarme erledigt 2026-12-11: Shell-Event `system.alert` →
  Daemon `features/alarms.py` (Regeln wie PC-Benachrichtigungen, verpasste
  der letzten halben Stunde beim Wiederverbinden) → Basis-App `EventsToApps` →
  Broadcast `dev.pshell.system.ALARM` → System-Benachrichtigung, gleiche
  Dedupe wie der 15-Minuten-Job; gespiegelte Kopie mit `alarm` fällt weg,
  solange System installiert ist.)
- **Uhr & Gesundheit**: Anzeige von Workouts und SpO₂ im Schlaf (Daten da,
  Entwurf fehlt), Benachrichtigungen der Basis-App selbst.
- **Spiele**: Handy als Controller (Schritt 12), Spiel am Handy beenden,
  Party über mehrere Bildschirme.
- **Wörterbuch**: Verlauf in `>t` (UI), Wörterbuch ganz ohne pcore.
- **KI-Chat**: Claude/Codex in der Modellauswahl des Launchers, Stream-Recaps
  folgen dem Standard nicht, Bilder werden nicht gesynct, Rahmen des
  Mail-Assistenten bleibt beim schnellsten lokalen Modell.
- **Portal**: Web-Teile (Kalender, NAS, Smart Home) offen, siehe Teil C.

## Reihenfolge

1. **pcore-Grundlage** (Server erledigt 2026-12-08: `sync.py`, `vault.py`,
   `peers.py`, `tests/test_sync.py`, docs/core.md; auf dem Pi seit 2026-12-08;
   Shell-Client für Notizen, Todos, Regale und Fortschritt (Video, PDF)
   erledigt, docs/sync.md; Tresor-Client (`scripts/sync/vault.py`) und Peers im
   Phone-Daemon (`features/peers.py`) erledigt; offen: Bestätigen per UI,
   Android-`:lib:sync`/`:lib:vault`): `sync.py`, Events, Scopes, `vault` (Schlüssel,
   Geräte bestätigen, Wiederherstellung); Shell-Client `Sync.qml`.
   Erste Domänen: Notizen, Todos, Regale, Fortschritt.
2. **Basis-App pcore** nativ (Konto, Sync, Tresor, Verwaltung) und die
   PC-Verbindung aus `dev.pshell.app` hineinziehen; Gradle-Module. Die alte
   App bleibt als Übergang, bis alles umgezogen ist. Im Web: `lib/` und
   Basis-App unter `/`.
   Basis-App nativ (Konto, Geräte, Tresor, Server, Widgets) erledigt 2026-12-08;
   PC-Verbindung über Peers (statt QR), Zwischenablage/Senden/Finden/Sperren,
   Wallpaper-Farben, 1×1-Widgets und Teilen erledigt 2026-12-08;
   `:lib:ui`, `:lib:core`, `:lib:link` und der Bound Service (`CoreService`,
   Client `CoreConnection`: Konto, Adresse, Geräte-Token, Palette, PCs,
   Link-Aufrufe und -Topics) erledigt 2026-12-08 (docs/core.md › App);
   PC-Verbindung der alten App vollständig umgezogen 2026-12-10 (`mobile/core`
   `phone/`, docs/core.md › App): Dienst im Vordergrund (Link immer offen,
   nach Neustart zurück), Entsperren/sudo per Fingerabdruck, Fragen, Finden,
   Benachrichtigungen beider Richtungen, Anrufe, Handy-Dateien für den PC,
   Zwischenablage PC → Handy, Handoff und „Weiter am PC“, Status, Medien-
   steuerung, Kopfhörer, Kacheln; solange `dev.pshell.app` installiert ist,
   bleibt die Basis-App dabei still (danach deinstallieren). Geräte › dieses
   Handy erledigt 2026-12-10 (Entwurf `docs/mockups/netcore-phone-pc.html`):
   Berechtigungen, Schalter, stummgeschaltete Apps (eine Liste auf dem Handy für
   PCs und Uhr, `phone.apps`, Health über ICore 6), Zwischenablage-Verlauf,
   Fingerabdruck je PC, Formular für `phone.ask`. Offen: `:lib:sync`,
   `:lib:vault`, Glance-Bausteine in `:lib:ui`, `Format` (Texte) liegt noch in
   der Basis-App.
3. **Kalender & Wetter** mit Paketen (Daten liegen schon auf pcore) –
   nativ und Web. Entwurf: `docs/mockups/calendar-app.html`.
   Native App `:apps:calendar` (`dev.pshell.calendar`) nach dem Entwurf
   gebaut 2026-12-08 (docs/calendar-app.md, Testliste
   docs/testing/calendar-app.md): Heute, Monat/Woche/Tag/Agenda, Termin
   anlegen/bearbeiten/löschen, Termin aus einem Satz, Microsoft 365 über den
   PC, Geburtstage aus Kontakten mit Geschenkideen, Pakete (Barcode,
   Zwischenablage, Teilen), Preise, Seiten, Wetter mit DWD-Warnungen und
   Radar, sechs Widgets inkl. vollem Monatskalender; offen: Android-
   Kalenderspeicher (Sync-Adapter), Kontakte- und Orte-Seiten, Gäste,
   Radar-Animation, Web-Teil, in core `state: delivered` für Pakete und ein
   `calendar`-Event.
4. **NAS** (Code gibt es zum großen Teil, plus NAS-Web). Entwurf:
   `docs/mockups/nas-app.html`.
   Native App `:apps:nas` (`dev.pshell.nas`) nach dem Entwurf gebaut 2026-12-08
   (docs/nas-app.md, Testliste docs/testing/nas-app.md): Dateien, Teilen an NAS
   mit Hintergrund-Upload, Fotos, Viewer in `:lib:viewer`, Aktivität, Speicher,
   vier Widgets; NAS-Server: `ls?counts=1`, `du?kinds=1`, `pdf`-Task `sign` mit
   NAS-Pfad (noch nicht deployt); offen: `nas backup` im Phone-Daemon, Web-Teil.
5. **Remote** (vor allem Umzug, dann Videostream mit Touch). Entwurf:
   `docs/mockups/remote-app.html` (freigegeben).
   Native App `:apps:remote` (`dev.pshell.remote`) gebaut 2026-12-08
   (docs/remote-app.md, Testliste docs/testing/remote-app.md): Stream über
   Moonlight, Touchpad mit Gesten auf dem Handy (`0x04`), Air-Mouse, Tastatur,
   Medien, Befehle & Fenster, Canvas, Präsentieren, vier Widgets; Phone-Daemon
   (`0x04`) und Shell (`session` `laser`/`slides`) brauchen einen Neustart;
   offen: Gamepad-Modus, Terminal, Radialmenü.
6. **Streams**: Domäne `streams` auf pcore, dann die App. Entwurf:
   `docs/mockups/streams-app.html` (freigegeben).
   Native App `:apps:streams` (`dev.pshell.streams`) gebaut 2026-12-09
   (docs/streams-app.md, Testliste docs/testing/streams-app.md): Sync-Sammlung
   `streams` aus dem Export des Streams-Daemons (`phone.py`, Adapter `Streams`,
   Teile beim Senden), Fortschritt und Entscheidungen zurück (`phoneApply`),
   pcore `/api/streams/play` und `/api/streams/live` (`streams.py`, yt-dlp im
   Image), Phone-Daemon-Topic `streams-pc`; braucht pcore-Deploy (Image neu
   bauen), Neustart des Streams-Daemons und des Phone-Daemons, Shell-Reload
   (Sync mit `--col streams`); offen: Daemon auf dem Pi, Twitch-Chat, Together,
   Offline, Einstellungen pro Serie.
7. **Rhymes**: Bibliothek auf NAS + Sync, dann die App, Rendern über Queue.
   Entwurf: `docs/mockups/rhymes-app.html` (freigegeben).
   Native App `:apps:rhymes` (`dev.pshell.rhymes`) gebaut 2026-12-09
   (docs/rhymes-app.md, Testliste docs/testing/rhymes-app.md): Sync-Sammlung
   `rhymes` (Adapter `Rhymes`: Songs, Tage, Versionen, Ideen, Log, Config;
   Texte als Automerge, auf dem Handy über automerge-java), Beats/Takes/
   Mixdowns auf der NAS unter `/Lyrics/.pshell/`, Reime offline (Engine nach
   Kotlin portiert, Wörterbuch beim Bauen aus CMUdict + Wortliste, Thesaurus
   einmal geladen), alle acht Screens, Teilen als Idee, drei Widgets;
   Rechnen (Zeilen aus Take, Mixdown, Tagesbeat ziehen, Behalten) auf dem PC
   über das Phone-Daemon-Topic `rhymes-pc` statt über die NAS-Queue (die
   Queue rechnet auf dem Pi/PC ohne die Bibliothek; der PC hat sie ohnehin).
   Braucht Shell-Reload (Sync mit `--col rhymes`, Rhymes-Fenster) und
   Neustart des Phone-Daemons; offen: Wellenform vom PC statt am Handy,
   Tempo/Tonart am Handy finden, Versions-Diff, Studio bleibt am Desktop.
8. **Spiele** zusammen mit Remote-Streaming (`:lib:stream`).
   Entwurf: `docs/mockups/games-app.html` (freigegeben 2026-12-09).
   Native App `:apps:games` (`dev.pshell.games`) gebaut 2026-12-09
   (docs/games-app.md, Testliste docs/testing/games-app.md): `:lib:stream`
   (Power, Stream, Moonlight, StepRow/PairRow) aus Remote gezogen; Export
   `games.py export` (auch nach `list` und jeder Sitzung) → Sync-Sammlung
   `games`; Phone-Daemon-Topic `games` (laufende Spiele, Start, Cover,
   Party-Lobby); pcore Zielpreis und Tiefstpreis für Wünsche. Braucht
   Shell-Reload (Sync mit `--col games`), Neustart des Phone-Daemons und des
   Sync-Daemons, pcore-Deploy (gamedeals.py); offen: Handy als Controller
   (Schritt 12), Spiel am Handy beenden, Party über mehrere Bildschirme.
9. Smart Home mit Licht (Entwurf
   `docs/mockups/smarthome-app.html`, freigegeben 2026-12-09).
   Native App `:apps:smarthome` (`dev.pshell.smarthome`) gebaut 2026-12-09
   (docs/smarthome-app.md, Testliste docs/testing/smarthome-app.md): Licht
   (Streifen direkt im LAN, Lampen, PC-Beleuchtung, Effekte nach Häufigkeit,
   Farbtest), Szenen auf pcore, Steckdosen mit Zeitplan, Energie, Geräte nach
   Steckdose, Waschmaschine, Saugroboter, Drucker mit Kamera, sechs Widgets,
   Hinweise. Braucht pcore-Deploy (Code, Container neu starten), Shell-Reload
   (`HomeActivity.qml`) und neue netcore-APK (Kamera); offen: Portal-Teil für
   Szenen/Zeitpläne, echte Push-Hinweise.
   Ausgaben (Entwurf `docs/mockups/expenses-app.html`, freigegeben
   2026-12-09): Native App `:apps:expenses` (`dev.pshell.expenses`) gebaut
   2026-12-09 (docs/expenses-app.md, Testliste docs/testing/expenses-app.md):
   alles aus dem Portal (Gruppen, Einträge, Anteile, Mitglieder, Einkommen,
   Preisverlauf, Pausieren, Kündigungsfristen), neuer Eintrag aus einer geteilten
   Mail, zwei Widgets, Hinweise vor Fälligkeit und Kündigungsfrist; Kalender-App
   mit eigenem Kalender „Expenses“ und „Debited this week“ auf Heute. Kein
   pcore- oder Shell-Deploy nötig, nur die zwei APKs (Ausgaben neu, Kalender neu).
   Offen: Mail aus der Shell direkt ans Handy, Icon je Eintrag auf pcore.
   Arbeit (Entwurf `docs/mockups/work-app.html`, freigegeben 2026-12-09):
   Native App `:apps:work` (`dev.pshell.work`) gebaut 2026-12-09
   (docs/work-app.md, Testliste docs/testing/work-app.md): Timer über die
   Sync-Sammlung `qtrack` (Adapter `Qtrack`, uid-Spalte in tracker.db, am
   Handy starten/am PC stoppen und umgekehrt), Tage prüfen, bearbeiten und an
   Teamwork senden vom Handy mit Zugang aus dem Tresor (netcore ICore v3
   `secret`) und Tages-Lock auf pcore gegen Doppelbuchungen, Rundung gegen
   qtrack-local getestet, Todos (`todo`), Agenten mit Frage und Antwort aus der
   Benachrichtigung, Fokus mit DND auf PC und Handy, Bildschirmzeit aller
   Geräte (`screentime`), fünf Widgets. Braucht Shell-Reload (Sync mit
   `--col qtrack --col screentime`, Agenten/Notifs/Timer-Topic), damit
   Neustart des Sync-Daemons, neue netcore-APK und einmal
   `qtrack-local vault-put`; kein pcore-Deploy. Offen: Push für Agenten,
   KI-Kategorie ohne PC.
   Wörterbuch & Übersetzung (Entwurf `docs/mockups/words-app.html`,
   freigegeben 2026-12-09): Native App `:apps:words` (`dev.pshell.words`)
   gebaut 2026-12-09 (docs/words-app.md, Testliste docs/testing/words-app.md):
   Wörterbuch über pcore `GET /api/words/lookup` (`words.py`, dieselbe
   Implementierung wie `>d`: `scripts/dictionary.py` importiert sie), Übersetzen
   direkt (Google, MyMemory, Regeln wie `>t`), Verlauf als Sync-Sammlung `words`
   mit dem Launcher (Adapter `Words`, `dictionary.json`, `translations.json`),
   Textauswahl „Look up“/„Translate“ als Popup, zwei Widgets. Braucht
   pcore-Deploy (Code, Container neu starten), Shell-Reload (`Dictionary.qml`,
   `Translator.qml`, Sync mit `--col words`), damit Neustart des Sync-Daemons;
   `scripts/dictionary.py` wirkt sofort (pro Aufruf). Offen: Verlauf in `>t`
   (UI), Wörterbuch ganz ohne pcore.
   KI-Chat (Entwurf `docs/mockups/chat-app.html`, freigegeben 2026-12-09):
   Native App `:apps:chat` (`dev.pshell.chat`) gebaut 2026-12-09
   (docs/chat-app.md, Testliste docs/testing/chat-app.md): alle
   Ollama-Modelle aller PCs plus Claude Code und Codex (ohne Werkzeuge,
   `scripts/ai_run.py`) in einer Auswahl, PC wecken, Modelle installieren
   (Fortschritt, Tempo, Restzeit), entfernen, Speicherplatz, zuletzt benutzt;
   Chats als Sync-Sammlung `chats` mit dem Launcher (Adapter `Chats`), Bilder
   und Textdateien, Nachricht ändern, neu fragen, Denken, kurze Antworten,
   Stopp; Standardmodell plus Ersatz für andere Apps (Datensatz `default`,
   `ai-default.json`), dem `>ai`, Todo-Kategorien und Mail-Assistent folgen;
   „Ask AI“ über markiertem Text, Widget. Braucht Neustart des
   Phone-Daemons auf beiden PCs (`chat.py`), Shell-Reload (`AiChat.qml`,
   `AiActions.qml`, `Todos.qml`, `MailAssist.qml`, Sync mit `--col chats`),
   damit Neustart des Sync-Daemons; `ai_run.py`, `classify.py`, `assist.py`
   wirken sofort; kein pcore-Deploy. Offen: siehe Abschnitt 16.
   Musik (Entwurf `docs/mockups/music-app.html`, freigegeben 2026-12-09):
   Native App `:apps:music` (`dev.pshell.music`) gebaut 2026-12-09
   (docs/music-app.md, Testliste docs/testing/music-app.md): Bibliothek
   (Alben, Künstler, Playlists, Songs, Own) aus dem neuen Tag-Index der NAS
   (`music.py`, Task `music`, Cover, Wellenform, Lyrics über
   `scripts/lyrics.py`), Playlists und erkannte Songs als Sync-Sammlung
   `music` (Adapter `Music`: `~/Music/Playlists/*.m3u8`, `song.json`), eigene
   Songs aus `rhymes`, Media3 mit Sperrbildschirm/Bluetooth/Android Auto,
   offline (Playlists halten sich aktuell), getimte Lyrics, Übergabe
   Handy ↔ PC an derselben Stelle (`media` `playNas`/`handoff`), PC wecken,
   Erkennen mit dem Mikro auf der NAS (`song_detect.py identify`), drei
   Widgets. Braucht NAS-Deploy (Code, `lyrics.py`/`song_detect.py` nach
   `files/`, Container-Neustart), Shell-Reload (`MediaTopic.qml`, Sync mit
   `--col music`), damit Neustart des Sync-Daemons; kein pcore-Deploy, kein
   Neustart des Phone-Daemons, netcore unverändert. Offen: siehe Abschnitt 4.
   Nachrichten (Entwurf `docs/mockups/messages-app.html`, freigegeben
   2026-12-09; WhatsApp nicht dabei): Native App `:apps:messages`
   (`dev.pshell.messages`) gebaut 2026-12-09 (docs/messages-app.md, Testliste
   docs/testing/messages-app.md): Mail als Chats aller Postfächer über den
   Mail-Daemon des PCs, ohne PC der zuletzt gesehene Stand; Snooze, Entwürfe
   und Benachrichtigungsstufe (Wichtig/Alle/Nie, `importance.py`) als
   Sync-Sammlung `mail`, Kunden als `customers`; Ordner, Mail-Assistent
   (ganz/Anrede-Schluss, Zusammenfassen, Fast/Good mit KI-Standard),
   Newsletter, Identitäten aus dem Tresor (Migration im Sync-Daemon),
   Sendungsnummern → Kalender, Anhänge, Absender-Wahl, zwei Widgets.
   Braucht Shell-Reload (`Mail.qml`, `Customers.qml`, `Identities.qml`,
   `MessagesTopic.qml`, Sync mit `--col mail --col customers --col
   identities`), damit Neustart des Sync-Daemons; Mail-Daemon startet mit dem
   Reload neu (Wichtig, Ordner, Archiv, Alias); `assist.py` wirkt sofort; neue
   netcore-APK (Tresor-Freigabe); kein pcore-Deploy, kein Neustart des
   Phone-Daemons. Offen: siehe Abschnitt 8.
   Dateien (PC) (Entwurf `docs/mockups/files-app.html`, freigegeben
   2026-12-10): Native App `:apps:files` (`dev.pshell.files`) gebaut 2026-12-10
   (docs/files-app.md, Testliste docs/testing/files-app.md): PC-Dateien mit
   Vorschaubildern, Viewer, Mehrfachauswahl, Datei-Sheet (aufs Handy, am PC
   öffnen/zeigen, Regal, an anderen PC senden, teilen, umbenennen, Tags,
   Sammlungen), Downloads und Torrents live mit Download-Watcher, Regale,
   Übertragungen PC↔PC und Handy, Teilen-Ziel, drei Widgets. Topic `library`
   erweitert, `downloads` mit `source`, neues Topic `torrents`, `pcs` für
   Handys; Tags/Favoriten/Sammlungen als Sync-Sammlung `files`; netcore ICore
   v4 (`upload`) und `phone.files receive` → Files-App. Braucht Shell-Reload
   auf beiden PCs (`LibraryTopic.qml`, `TorrentsTopic.qml`, `DownloadsTopic.qml`,
   `FileLibrary.qml`, `Files.qml`, Sync mit `--col files`, damit Neustart des
   Sync-Daemons), Neustart des Phone-Daemons (`pcs.py`), neue netcore-APK; kein
   pcore-Deploy. Offen: siehe Abschnitt 7.
   System (Entwurf `docs/mockups/system-app.html`, freigegeben 2026-12-10):
   Native App `:apps:system` (`dev.pshell.system`) gebaut 2026-12-10
   (docs/system-app.md, Testliste docs/testing/system-app.md): Monitor je PC
   und Server, Alarm oben, Verbindungen; Tasks mit allen Prozessen
   (Apps/Alle/Pausiert, CPU/RAM), Sheet mit Pause/Ende/Kill/Zeigen, Alarme an
   PC und Handy; Updates je PC mit Arch-News, Terminal; Zugang mit VPN-Karte
   und -Seite, SSH (Dateien, Terminal), VMs; Studio mit Look je Gerät
   (Sync-Sammlung `looks`, „Take“), Paletten, Kombinationen, Stile,
   Bewegung, Cursor, Icons, Bild des Tages aus allen Quellen auf PC oder
   Handy, täglich je Gerät; Plugins je PC mit Unterschieden; zwei Widgets.
   netcore ICore v5 (`terminal`). Braucht Shell-Reload auf beiden PCs
   (`SystemTopic.qml`, `TaskManager.qml`, `Sync.qml` mit `looks`, damit
   Neustart des Sync-Daemons), Neustart des Phone-Daemons (`vpn.py`,
   `studio.py`, `plugins.py`), neue netcore-APK; der Taskmgr-Daemon nimmt
   den neuen Code nach 30 s ohne Clients; kein pcore-Deploy. Offen: siehe
   Abschnitt 12.
   Uhr & Gesundheit (Entwurf `docs/mockups/health-app.html`, freigegeben
   2026-12-10): Native App `:apps:health` (`dev.pshell.health`) gebaut
   2026-12-10 (docs/health-app.md, Testliste docs/testing/health-app.md):
   Today (Ringe, Glas, Kopfschmerz, Luftdruck, Puls/Stress/Bildschirm,
   Pausen), Sleep (Phasen, 14 Nächte mit Kopfschmerz-Tagen, Nickerchen),
   Body (Tag/Woche/Monat), Insights (Kopfschmerz-Tage gegen andere, Sätze),
   Watch (Uhr, Fetch, Find, Faces, Notify, Wecker mit Smart Wake, Einstellungen,
   versteckte Einstellungen, Gadgetbridge-Import, verbunden halten), Wasser &
   Pausen, drei Widgets. Zepp-Code in `:lib:zepp`, die Health-App besitzt die
   Uhr (alte App tritt zurück); Uhr-Daten auf Handy und PC korrigiert und
   vollständig (siehe Abschnitt 13); Benachrichtigungen nur bei Abwesenheit
   von Handy und PCs, ein Weg. Sync-Sammlung `health`. Braucht Shell-Reload
   auf beiden PCs (`Amazfit.qml`, `Breaks.qml`, `BreaksTopic.qml`,
   `Incoming.qml`, `Sync.qml` mit `--col health`, damit Neustart des
   Sync-Daemons), Neustart des Phone-Daemons (`health.py`), neue APKs
   (Health, alte App); kein pcore-Deploy. Offen: siehe Abschnitt 13.
10. Restliche Domänen auf Sync umstellen, alte JSON-Dateien und die
   NAS-`kv`-Namensräume entfernen.
11. Danach, als Randnotiz: Spotify in Musik und eigenes Smart Shuffle.
12. Später: **Handy als Controller** – eine eigene kleine App (nicht in
   der Spiele-App), die das Handy zum Gamepad macht und sich mit pshell am
   PC verbindet; mehrere Handys gleichzeitig als Spieler 1–4 (passt zur
   Party/PartyDeck-Lobby). Ohne Anmeldung und ohne netcore: gedacht für
   Gäste, die nichts mit dem Ökosystem zu tun haben und nur mitspielen
   wollen. Deshalb eigene Sicherheit statt Geräte-Token: z. B. ein
   Kopplungscode/QR, den der PC für die Party zeigt, nur im Heimnetz, nur
   Controller-Eingaben (virtuelles Gamepad über uinput), nichts sonst; die
   Kopplung endet mit der Party.

Jeder Schritt wird in einer Kopie und einem verschachtelten niri getestet
(siehe `CLAUDE.md`), pcore gegen den Dev-Server (`--dev`, Port 8097).

## Offene Entscheidungen

Keine. Neue Fragen kommen hier dazu.
