# Testliste: Games

APK: `mobile/apps/games/build/outputs/apk/debug/games-debug.apk`
Abhaken mit `[x]`, bei Fehlern kurz notieren, was passiert ist.

Vorher: pcore neu deployt (gamedeals.py), auf dem PC Shell neu geladen
(Sync mit `games`), Phone-Daemon und Sync-Daemon neu gestartet, Plugin
`games` an. Remote-APK ebenfalls neu installiert (`:lib:stream`).

## 1. Installieren und Bibliothek
- [ ] APK installiert sich, „Games“ im Launcher, kein Anmelden (netcore reicht)
- [ ] Ohne netcore: „Install netcore“ erscheint
- [ ] Am PC `scripts/games.py export` (oder Spiele-Bibliothek öffnen): `~/.local/state/pshell/games/phone.json` entsteht
- [ ] Nach ~1 Minute: Spiele des PCs erscheinen in der App (auch mit WLAN aus am Handy und PC aus, nach dem ersten Laden)
- [ ] PC-Chips: iseeu (Monitor) und cogi (Laptop), Wechsel zeigt die Spiele des anderen PCs
- [ ] Cover: alle Steam-Spiele mit Cover, auch neue (z. B. PEAK, WE'RE ALL IN!, Chef Knight, Pack Ripper Demo: Steams Adressen mit Hash-Ordner)
- [ ] Nicht-Steam-Spiele (Disco Elysium, Dice Vaders, Divinity, The Jackbox Party Pack) zeigen ihr Cover auch mit PC aus (kleines Bild aus dem Datensatz), scharf sobald der PC verbunden ist
- [ ] Am PC: `jq '.records[] | select(.cover == "") | {name, thumb: (.thumb | length)}' ~/.local/state/pshell/games/phone.json` – jedes Spiel ohne Cover-Adresse hat ein `thumb` (≤ 20000 Zeichen)
- [ ] Kein „Legacy Steam Runtime“ mehr in der Bibliothek
- [ ] „Continue“ zeigt das zuletzt gespielte Spiel mit „vor … · Stunden“
- [ ] Filter All · n, Recent, Co-op, Steam, Other filtern richtig
- [ ] Lupe: Suche filtert nach Namen
- [ ] Laufendes Spiel am PC: „RUNNING“ auf dem Cover (innerhalb ~5 s)
- [ ] Runterziehen lädt neu

## 2. Spiel
- [ ] Antippen öffnet die Seite mit Hero, Name, „Steam · iseeu“; fehlt Steams Hero, steht dort der Header bzw. das Cover
- [ ] Fakten: Spielzeit, diese Woche, zuletzt stimmen ungefähr mit dem PC überein
- [ ] Sessions: Liste mit Zeiten, „on iseeu“ bzw. „streamed to <Handy>“
- [ ] Party-Zeile nur bei Koop-Spielen und installiertem PartyDeck
- [ ] Guides-Zeile nur, wenn am PC Anleitungen gemerkt sind; Antippen → Liste → öffnet im Browser
- [ ] Menü ⋮ → Store page öffnet die Steam-Seite, Refresh lädt neu

## 3. Hier spielen / am PC
- [ ] PC an: „Play here“ → iseeu awake ✓, Game started ✓ („game mode on“), Sunshine ✓, Moonlight öffnet sich mit dem Desktop, Spiel läuft
- [ ] Noch nicht gekoppelt: PIN-Zeile erscheint; PIN aus Moonlight eingeben → Pair → geht weiter
- [ ] Schon in Remote gekoppelt: „Paired“ antippen → geht weiter
- [ ] PC schläft: „Play here“ weckt ihn („waking“ → „woken“), danach wie oben (bis ~4 min)
- [ ] „On PC“: Spiel startet nur am PC, Sheet schließt sich mit Meldung
- [ ] Spiel, das nicht startet: Schritt rot, Meldung, „Again“ versucht es neu
- [ ] Ohne Moonlight: „Install Moonlight“ öffnet den Store
- [ ] Nach dem Spielen: Sitzung erscheint (nach Sync) als „streamed to …“

## 4. Statistik
- [ ] Heute und diese Woche stimmen mit den gespielten Sitzungen
- [ ] Balken Mo–So, heute gelb
- [ ] „Most played“ mit Balken, Antippen öffnet das Spiel
- [ ] Chip wechselt zu „Last week“ und zurück

## 5. Gratis
- [ ] „Free now“ zeigt Epic/Steam-Spiele mit Bild, Store-Tag und „until …“
- [ ] „Get“ öffnet die Store-Seite
- [ ] „Next week“ zeigt kommende Spiele mit „from …“
- [ ] Glocke schaltet die Benachrichtigungen (Symbol wechselt)

## 6. Wunschliste
- [ ] Wünsche aus pcore erscheinen (gleich wie am PC)
- [ ] „+“ → Steam-Link einfügen → Titel erscheint auf dem Knopf → hinzugefügt
- [ ] Im Browser/Steam-App eine Store-Seite teilen → „Add to wishlist“ → landet in der Liste (Steam, GOG, Epic)
- [ ] Antippen: Zielpreis setzen (z. B. 39) → „Target 39 €“; leer lassen + Set entfernt ihn
- [ ] Im Angebot: Rabatt grün, alter Preis durchgestrichen, „lowest so far“ beim Tiefstpreis
- [ ] Remove entfernt den Wunsch (auch am PC weg)

## 7. Party
- [ ] Party-Zeile → Lobby öffnet sich (Controller am PC an)
- [ ] Controller am PC einschalten: Karte erscheint live; A am Controller → wird Player 1 (vibriert)
- [ ] Karte antippen → tritt bei / tritt aus
- [ ] Vorschau oben zeigt die Aufteilung, Antippen wechselt das Layout
- [ ] „Start on iseeu“ startet die Party am PC
- [ ] Seite verlassen ohne Start: Lobby am PC beendet (keine hängenden Prozesse `party.py watch`)

## 8. Widgets
- [ ] „This week“: Summe und Balken
- [ ] „Continue“: Cover des zuletzt gespielten Spiels, Antippen öffnet Spiel und „Play here“
- [ ] „Free now“: Titel der Gratis-Spiele
- [ ] „On sale“: Wunsch mit größtem Rabatt
- [ ] Farben folgen der Wallpaper-Palette

## 9. Benachrichtigungen
- [ ] Erstes Mal: keine Flut (alles Bekannte gilt als gemeldet)
- [ ] Neues Gratis-Spiel (pcore `POST /api/games/check`): eine Meldung, Antippen öffnet den Store
- [ ] Wunsch fällt im Preis / erreicht Zielpreis: eine Meldung, nicht wiederholt

## 10. Remote (wegen `:lib:stream`)
- [ ] Remote → Stream: Sunshine-Schritt, Koppeln mit PIN, Moonlight öffnet sich wie vorher
- [ ] „Mute PC“ schaltet den Ton am PC stumm

## 11. Stop (`docs/mockups/games-stop.html`)
- [ ] Spiel läuft am PC: Game-Seite zeigt „Play here“ + rotes „Stop“, darunter „Running on <PC> for … · Sunshine on“
- [ ] Stop → „Stop on <PC>“: „Close <Spiel> and Sunshine“ schließt Fenster, Spiel weg, Sunshine aus, Spielmodus aus, Sitzung in Stats
- [ ] „Close only <Spiel>“: Sunshine läuft weiter; „Stop only Sunshine“: Spiel läuft weiter
- [ ] Spiel mit Rückfrage-Dialog: nach ~10 s beendet („force-closed“)
- [ ] Library → Continue → Play: nach Moonlight zurück steht man auf der Game-Seite mit Stop
