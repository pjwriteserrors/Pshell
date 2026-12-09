# Testliste: Streams

APK: `mobile/apps/streams/build/outputs/apk/debug/streams-debug.apk`
Abhaken mit `[x]`, bei Fehlern kurz notieren, was passiert ist.

Vorher: pcore deployt (Image neu gebaut, `yt-dlp` drin), Streams-Daemon und
Phone-Daemon neu gestartet, Shell neu geladen (Sync läuft mit `--col streams`:
`python3 scripts/sync/daemon.py status` zeigt `streams`).

## 1. Installieren und Daten
- [ ] APK installiert sich, „Streams“ erscheint im Launcher und in netcore
- [ ] Ohne netcore-Anmeldung: Knopf „Sign in with netcore“ öffnet netcore
- [ ] Nach dem Start (PC an): Serien, Live, Plan, Kanäle sind innerhalb ~1 Minute da
- [ ] `~/.local/state/pshell/streams/phone.json` existiert und wird bei Änderungen neu geschrieben
- [ ] Im Portal/pcore: Sammlung `streams` hat Einträge (`GET /api/sync`)
- [ ] App schließen, Flugmodus, wieder öffnen: der letzte Stand ist da

## 2. Tonight
- [ ] „Live now“ zeigt, wer gerade live ist (Bild, Twitch/YouTube-Zeichen, Zuschauer)
- [ ] Antippen eines Live-Kanals spielt den Stream auf dem Handy
- [ ] „Continue“ zeigt angefangene Folgen (auch am PC angefangene), mit Rest-Minuten
- [ ] „Tonight's list“ entspricht dem Abend am PC, mit „recap“ wo es einen gibt
- [ ] Lange drücken → Move up/down: Reihenfolge bleibt nach Neustart (gleicher Tag)
- [ ] Lange drücken → Watched: verschwindet, am PC ist die Folge gesehen
- [ ] Lupe: Suche findet Serie, Folge und Video aus dem Feed

## 3. Plan
- [ ] Mo–So mit Datum, heute markiert, vergangene Tage grau
- [ ] Vergangener Stream mit Kategorie und Länge, verpasste mit „Missed“ (gelb)
- [ ] Laufender Stream mit LIVE
- [ ] Angekündigter Stream mit Glocke; Glocke antippen → am PC ist der Kanal stumm bzw. wieder an
- [ ] Übliche Zeiten blass mit gestrichelter Linie („Usually around now“)
- [ ] „New episodes“ zeigt die Folgen dieser Woche

## 4. Explore
- [ ] Vorschläge mit drei Bildern, Kanal, Anzahl, Gründen
- [ ] Follow: Karte verschwindet; nach ~1 Minute ist die Serie am PC und in der App da
- [ ] Not now: am PC taucht der Vorschlag nicht mehr auf
- [ ] Filter-Knopf blendet reine Playlist-Vorschläge aus (bleibt nach Neustart)
- [ ] „Your channels together“ zeigt Videos, in denen sich Kanäle treffen

## 5. Series und Workshop
- [ ] Liste der Serien, Zahl der „maybe“ als Pille
- [ ] Serie: Bild, „Ep. N“ (mit „with recap“ wenn vorhanden), Folgenliste mit gesehen/Rest
- [ ] Lange drücken → Watched / Not watched / Watched up to here: am PC gleich
- [ ] ⋮ → Benachrichtigungen aus/an: am PC übernommen
- [ ] Mit PC: Tabs Story, Who's who, Said erscheinen und laden; ohne PC: nur Episodes
- [ ] Said: Suche nach einem Wort zeigt Stellen, Antippen spielt ab dort
- [ ] Monitor-Knopf: Folge läuft am PC an der richtigen Stelle
- [ ] Workshop (Regler-Symbol): „maybe“-Videos mit markiertem Treffer
- [ ] Belongs / Not in it: Karte geht, am PC entschieden
- [ ] Regel antippen → Remove; „+ Rule“ fügt Titel/Beschreibung/Nicht/Minuten hinzu; am PC sichtbar

## 6. Player
- [ ] Folge startet dort, wo sie (am PC oder Handy) aufgehört hat
- [ ] Ton ist der Originalton, kein KI-Dub (Video mit Dubs probieren)
- [ ] „progress synced“: nach Pause steht die Stelle am PC (Streams-Fenster) richtig
- [ ] Am PC weitergeschaut, dann am Handy öffnen: beginnt an der PC-Stelle
- [ ] Sponsor-Abschnitt wird übersprungen; Intro grün auf der Leiste, „Skip intro“ springt
- [ ] Recap vor der nächsten Folge spielt (mit PC), „Skip recap“ springt zur Folge
- [ ] Ende einer Folge: „Play · 10“ zählt herunter und spielt die nächste; „Stop“ hält an
- [ ] Ende des Abends (letzte Folge der Liste): keine nächste
- [ ] Mit PC: Who zeigt den zuletzt genannten Namen oben links
- [ ] Ask: Frage → Antwort mit Zitat
- [ ] Highlights: gelbe Striche auf der Leiste; nochmal antippen blendet aus
- [ ] Clip: „Clip kept“, am PC unter Clips
- [ ] On PC: Handy pausiert, PC spielt ab derselben Stelle
- [ ] Ohne PC (Laptop aus): die PC-Knöpfe fehlen, Abspielen geht trotzdem (über pcore)
- [ ] Twitch live spielt (HLS), ohne Zeitleiste
- [ ] Querformat: nur das Bild; App verlassen während es läuft: Bild-im-Bild

## 7. Channels
- [ ] „All“ und Kanal-Chips (zusammengelegte Kanäle als einer)
- [ ] Live zuerst mit rotem LIVE, dann neue Videos mit Datum, „was live“ bei Stream-Videos
- [ ] Lange drücken auf Kanal → Favourite / Every video / Live only / Silent: am PC übernommen
- [ ] + → Adresse eines Kanals: nach kurzer Zeit am PC und in der App

## 8. Widgets und Benachrichtigungen
- [ ] Live-Widget zeigt, wer live ist; Antippen spielt
- [ ] Next-episode-Widget zeigt die nächste Folge; Antippen spielt sie
- [ ] This-week-Widget zeigt laufend/kommend
- [ ] Neue Folge einer gefolgten Serie: Benachrichtigung (einmal), Antippen spielt
- [ ] Lieblingskanal geht live: Benachrichtigung (auch mit PC aus, über pcore/Twitch)
- [ ] Farben folgen der Wallpaper-Palette

## 9. PC aus
- [ ] Laptop aus: App zeigt den letzten Stand, Folgen spielen (YouTube über pcore)
- [ ] Fortschritt und Entscheidungen mit PC aus, dann PC an: kommen am PC an
- [ ] `docker stats pshell-core` während des Abspielens: Speicher bleibt unter dem Limit
