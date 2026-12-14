# Mind (mood and journal)

`:apps:mind` (`dev.pshell.mind`, „Mind“). Entwurf:
`docs/mockups/mind-app.html` (freigegeben 2026-12-12). Nur auf dem Handy;
kein PC-Teil, keine Shell-Ansicht, kein Launcher-Eintrag.

## Datenschutz

- **Ende-zu-Ende-verschlüsselt.** Jeder Eintrag ist ein Datensatz der
  Sync-Sammlung `mind` (scope `user`), der nur `{n, c}` enthält: Nonce und
  XChaCha20-Poly1305-Chiffretext (dieselbe Chiffre wie `vault`), gebunden an
  die Id des Datensatzes (`mind:<id>` als zusätzliche Daten). pcore, die
  NAS-Backups von core.db und die Kopie auf dem Handy (`files/sync/mind.json`)
  halten nur Chiffretext. Klartext gibt es nur im Speicher, solange die App
  entsperrt ist.
- **Schlüssel**: SHA-256 von `pshell-mind-v1\0` ‖ 15 Zufallsbytes. Die 15
  Bytes sind der **Wiederherstellungsschlüssel**, als 15 Wörter der
  Tresor-Liste (`scripts/sync/words.txt`, ein Byte pro Wort, 120 Bit). Auf
  dem Handy liegen sie verpackt mit einem AES-Schlüssel im Android Keystore,
  der nur 20 s nach Fingerabdruck oder PIN arbeitet. Ein zweites Handy kommt
  nur mit den 15 Wörtern hinein (geprüft am Datensatz `key`).
- **Admin**: `GET /api/admin/users/<name>/sync?col=mind` ist 403, und `mind`
  fehlt in der Liste der Sammlungen (`access.PRIVATE_COLS`). Der Sync-Daemon
  der PCs spiegelt `mind` nicht.
- **App-Sperre**: Fingerabdruck oder PIN (BiometricPrompt, BIOMETRIC_STRONG
  | DEVICE_CREDENTIAL); sperrt nach 30 s im Hintergrund (Sofort / 30 s /
  5 min) und vergisst dabei Schlüssel und Klartext.
- `FLAG_SECURE` und kein Bild in den letzten Apps; kein Android-Backup
  (`allowBackup=false`, `no_backup.xml`).
- Erinnerung nur „Time to check in“, das Widget nur ein Knopf.
- Sprachnotizen und Diktat nur mit Androids On-Device-Erkennung
  (`createOnDeviceSpeechRecognizer`); gespeichert wird nur der Text. Ohne
  On-Device-Erkennung gibt es keine.
- **Alles löschen** (mit Fingerabdruck): jeder Datensatz wird zu
  `{_deleted: true, n: null, c: null}` (der Chiffretext ist auch auf pcore
  weg, nach 30 Tagen die Id), dazu der Schlüssel; danach Neustart der
  Einrichtung. **Export**: Klartext-JSON nach Downloads, nur auf Wunsch.

## Datensätze (versiegelt)

- `ci:<id>` Check-in: `at`, `slot` (Morning < 14 Uhr ≤ Evening), `mood`
  1–5, `energy`/`anxiety`/`stress` 0–5 (0: nicht angegeben), `feelings`,
  `tags`, `note`.
- `jo:<id>` Journal: `at`, `prompt`, `text`, `mood` (0: keine), `tags`.
- `gr:<id>` Dankbarkeit: `at`, `items`.
- `th:<id>` Gedanken-Protokoll: `at`, `situation`, `thought`, `feelings`
  [{name, before, after (-1: noch nicht)}], `for`, `against`, `balanced`.
- `vo:<id>` Sprachnotiz: `at`, `seconds`, `text`.
- `prefs`: eigene Gefühle und Tags, `off` (abgeschaltete Quellen, z. B.
  `calendar`, `health.food`), `shareMood`.
- `key`: der Beweis für den Schlüssel.

Auf dem Handy unverschlüsselt (Einstellungen der App): Sperrzeit,
Erinnerungszeiten und das Datum des letzten Check-ins je Tageszeit (damit
die Erinnerung ohne Schlüssel weiß, ob sie kommen muss).

## Quellen (nur lesen)

Aus pcore gelesen, nie geschrieben (eigene Kopien unter `files/sources`):

- `health`: `wn:<date>` Schlaf (`total` Minuten, Datum = Aufwachtag),
  `wd:<date>` `hrv`, `stressDay`, `steps`; `h:<ms>` Kopfschmerzen.
- `screentime`: `st:<host>:<day>` Sekunden aller Geräte zusammen.
- `training`: `ses:<ms>` Trainingstage, `ate:<ms>` kcal.
- Kalender: getimte Termine pro Tag (`/api/calendar/events`, ein Jahr).

Muster (Insights › Patterns): Mittel der Tagesstimmung mit minus ohne, ab je
3 Tagen auf beiden Seiten, über 30/90/365 Tage; Faktoren: unter 6 h Schlaf,
Kopfschmerz, niedrige HRV (unteres Viertel der eigenen Werte), Stress ≥ 50,
5+ Termine, über 5 h Bildschirm, 8 000+ Schritte, Trainingstag, weniger
gegessen als üblich (< 75 % des eigenen Medians), und jeder eigene Tag.

**Mood to Health** (aus, bis man es einschaltet): die Tagesstimmung als
`md:<date>` {date, mood} in `health` – das Einzige, was Mind schreibt außer
`mind`. Health zeigt es noch nicht an.

## Abweichungen vom Entwurf

- Wiederherstellungsschlüssel mit 15 Wörtern (statt 12), deutsch, aus der
  Tresor-Liste.
- Beim ersten Start: „Create key“ oder „Enter recovery key“ (nur Letzteres,
  wenn pcore schon Einträge eines anderen Handys hat).
- Export als `.json` statt `.zip`.
- Diktat im Journal direkt im Text (Mikrofon), statt zur Sprachnotiz zu
  wechseln.
- Check-ins löschen: lange auf den Check-in in der Tagesansicht drücken.
