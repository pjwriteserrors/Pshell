# Testliste: Arbeit (Work)

APK: `mobile/apps/work/build/outputs/apk/debug/work-debug.apk`
netcore: `mobile/core/build/outputs/apk/debug/core-debug.apk` (neu installieren, ICore Version 3)
Abhaken mit `[x]`, bei Fehlern kurz notieren, was passiert ist.

Vorher (am Laptop cogi, in dieser Reihenfolge):
1. Shell neu laden: `quickshell ipc -c shell call shell reload`
2. Sync-Daemon neu starten, damit er `qtrack`, `screentime` und die Reader-Texte in `progress` übernimmt:
   `python3 ~/.config/quickshell/shell/scripts/sync/daemon.py stop` (die Shell startet ihn binnen 30 s neu)
3. `~/.cache/pshell/sync.log` zeigt Runden für `qtrack` und `screentime`; `sqlite3 ~/.local/state/qtrack/tracker.db "select uid from sessions limit 3"` hat uids
4. Teamwork-Zugang in den Tresor: `~/.config/quickshell/shell/scripts/qtrack/qtrack-local vault-put`
5. Für Fragen der Agenten: Hooks in `~/.claude/settings.json` (siehe docs/work-app.md bzw. `scripts/agent_hook.py`)

## 1. Installieren und Start
- [ ] Beide APKs installieren sich, „Work“ im Launcher (Koffer mit Uhr), kein Anmelden
- [ ] Ohne netcore: „Install netcore“
- [ ] Beim ersten Start fragt Android nach Benachrichtigungen
- [ ] Flugmodus nach dem ersten Laden: Tage, heutige Einträge und Todos sind da

## 2. Track
- [ ] Läuft am PC ein Timer: Karte mit „Projekt · #Ticket“, Ticketname, Beschreibung, Zeit tickt, „Started on cogi · runs on every device“
- [ ] Kacheln: heute (gerundet wie am PC), Wasser und Augenpause wie im Breaks-Panel des PCs; Wasser antippen zählt am PC ein Glas
- [ ] „Today“: Einträge wie in der Tagesansicht des PCs (Minuten gerundet gleich), „no ticket“ gelb
- [ ] Play bei einem anderen Eintrag: der laufende wird pausiert/beendet, der neue läuft – am PC binnen Sekunden sichtbar
- [ ] Pause/Resume/Stop am Handy → Leiste am PC folgt
- [ ] Am PC gestoppt → Handy zeigt nach Vordergrund/Pull „gestoppt“ (Karte weg)

## 3. Start
- [ ] Ohne Suche: zugewiesene Tickets aus Teamwork; „Looks like“ zeigt TimerGuards Vermutung (am PC ohne Timer gearbeitet) oder den letzten Eintrag
- [ ] Suche „checkout“: Tickets mit Projekt, #Nummer, „due Fri“; „Looks like“ passt zur Suche
- [ ] Description setzen → Start mit Ticket → am PC: Projekt „Projekt / Ticket“, Beschreibung wie eingegeben
- [ ] „Without ticket“ mit Suchtext startet ohne Ticket
- [ ] Ohne Tresor-Eintrag: unter Teamwork „No Teamwork access in the vault“

## 4. Days und Day
- [ ] Tage mit Stunden wie `qtrack-local days`, Tags „n to send“ / „n open“ (gelb) / „sent“ (grün), Balken gegen 8 h
- [ ] This week: Tracked, Screen time · all devices (PCs + Handy; ohne Nutzungszugriff antippen → Einstellungen), Focus sessions
- [ ] Day: Balken mit den gerundeten Zeiten, Zeilen mit Uhrzeiten wie `qtrack-local report --day …`
- [ ] Haken antippen → am PC abgehakt (und umgekehrt)
- [ ] Zeile wählen → Description, Ticket (Suche), Shift time (±15 Start/Ende/beides), Billable → am PC gleich
- [ ] Gesendeter Eintrag: Ticket/Description/Billable → „already been synced …“
- [ ] Lange drücken → Delete mit Rückfrage; über Mitternacht bleibt der andere Tag
- [ ] „Send n to Teamwork · h“: Zeiten erscheinen in Teamwork, Tag danach „sent“; nochmal senden → „Nothing new to send“
- [ ] Gleichzeitig am PC „sync-teamwork“ für denselben Tag: einer sendet, der andere meldet „… is sending this day …“; in Teamwork nichts doppelt
- [ ] Am PC gesendeter Tag: Handy zeigt „sent“ und bucht nichts nochmal

## 5. Todos
- [ ] Gruppen als Chips mit Anzahl offener, Kategorien als Überschriften, Reihenfolge wie im Todo-Board des PCs
- [ ] Antippen: offen → in Arbeit → erledigt; Symbol antippen: erledigt/offen; Tasks.md am PC ändert sich gleich
- [ ] Lange drücken: Titel, Beschreibung, Zustand, Priorität, Delete
- [ ] „New todo“ mit PC: landet in einer Kategorie (KI); ohne PC (Flugmodus/PC aus): in der Gruppe ohne Kategorie, später am PC da
- [ ] `#gruppe` und `!!` im neuen Todo wirken

## 5a. Notes (Notizen des PCs)
- [ ] Chip „Notes · n“: Kacheln in zwei Spalten wie die Notizen des PCs, angepinnte zuerst mit Pin, lange Notiz über beide Spalten
- [ ] Notiz öffnen, Titel und Text ändern → binnen Sekunden in notes.json bzw. auf dem Desktop des PCs; „synced HH:MM“
- [ ] Am PC geändert → in der offenen Notiz am Handy binnen 20 s (solange am Handy nicht getippt wird)
- [ ] Pin aus → verschwindet vom Desktop des PCs, Zeile zeigt nur „synced …“; Pin an → wieder da
- [ ] „+ Note“: neue Notiz erscheint am PC (angepinnt, am Ende); leer zurück → keine Notiz
- [ ] Löschen (mit Rückfrage) → am PC weg
- [ ] Flugmodus: Notiz ändern, wieder online → Änderung kommt am PC an; gleichzeitig am PC eine andere Zeile geändert → beide bleiben
- [ ] Buch-Symbol: Notiz öffnet „Read fast“

## 5b. Reading
- [ ] In einer anderen App Text markieren → „Read“ im Menü → Work öffnet „Read fast“: Wörter, Minuten, Vorschau
- [ ] Teilen (Text) → „Read“ → dasselbe
- [ ] „Paste a text“ nimmt die Zwischenablage
- [ ] wpm-Chips ändern die Minuten; die Wahl bleibt beim nächsten Mal
- [ ] „Read here“: 3-2-1, dann ein Wort nach dem anderen, Pivot-Buchstabe rot auf der Mitte, Wort davor/danach blass, Zähler „n of N“
- [ ] Satzende und Komma bleiben spürbar länger stehen (wie am PC)
- [ ] Zurück 10 Wörter, Pause/Play; Bildschirm bleibt an, solange es läuft
- [ ] Zurück → „Continue“ zeigt den Text mit Balken und „n min left · W wpm“; Play geht dort weiter
- [ ] Monitor-Knopf im Reader: Reader am PC öffnet beim selben Wort
- [ ] „On the PC“ im Sheet: Reader am PC startet
- [ ] Am PC weitergelesen und pausiert → „Continue“ am Handy zeigt die neue Stelle (nach Pull: App in den Vordergrund)
- [ ] Am PC einen Text gelesen (Drop-Befehl „Read“) → erscheint am Handy unter „Continue“; reader.json am PC behält wpm/size

## 6. Agents
- [ ] Wartender Claude am PC: Karte gelb, „waiting n min“, letzte Frage
- [ ] Yes / No / Show diff und Antwortfeld: Text erscheint im Terminal am PC, Karte wird „working“
- [ ] Arbeitender Agent: „working n min“; fertig: „done … ago“ mit Haken
- [ ] Tipp auf einen Agenten (Phone-Daemon vorher neu gestartet): Verlauf mit „project · Name“, PC und Zustand; deine Nachrichten rechts, Werkzeugschritte als graue Zeilen mit Symbol („Read …“, „Edited … (+n)“), Antworten mit `Code`
- [ ] Copy → letzte Antwort in der Zwischenablage; „Show on the PC“ holt das Terminal am PC nach vorn
- [ ] Antwort unten tippen → erscheint im Terminal, der Verlauf zeigt sie nach ein paar Sekunden
- [ ] Zwei Agenten in verschiedenen Projekten: jeder zeigt seine eigene Sitzung
- [ ] App im Hintergrund, Agent wartet: binnen 15 min Benachrichtigung mit Frage; „Reply“ direkt aus der Benachrichtigung tippt am PC

## 7. Focus
- [ ] Ziel-Symbol auf Track: Fokus startet (25 min), Ring läuft, Ticket und „timer runs“
- [ ] Do not disturb an: am PC DND „Focus“ (Notifs), am Handy Prioritätsmodus (beim ersten Mal Zugriff erlauben)
- [ ] Break after antippen: 5 → 10 → 15 min
- [ ] End focus: DND an PC und Handy aus; nach Ablauf: Benachrichtigung „Focus done · Break …“
- [ ] Days › Focus sessions zählt hoch

## 8. Widgets
- [ ] Timer 4×1: Ticket, Name, Zeit tickt; Stop ohne App zu öffnen → am PC gestoppt; ohne Timer: Start öffnet die Startseite
- [ ] Todos 2×2: offene nach Priorität
- [ ] Agents 2×2: Anzahl wartend, „waiting · …“, „n working“
- [ ] Wasser 1×1 und Augenpause 1×1 mit den letzten Werten des PCs
- [ ] Farben folgen dem Wallpaper (Palette von netcore)

## 9. iseeu (später, wenn er an ist und den neuen Code hat)
- [ ] Shell-Reload und Sync-Daemon-Neustart auch dort; gemeinsame Sitzungen erscheinen nicht doppelt
- [ ] Timer am Handy gestartet läuft auch dort
