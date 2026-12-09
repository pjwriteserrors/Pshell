# Testliste: Remote

APK: `mobile/apps/remote/build/outputs/apk/debug/remote-debug.apk`
Vorher: neue netcore-APK (`mobile/core/build/outputs/apk/debug/core-debug.apk`,
ICore Version 2) installieren, Phone-Daemon neu starten (Frame `0x04`), Shell
neu laden (`session laser`). Moonlight aus dem Play Store (oder zum Testen des
Installieren-Knopfs erst weglassen).
Abhaken mit `[x]`, bei Fehlern kurz notieren, was passiert ist.

## 1. Start
- [ ] Ohne netcore: „Install netcore“ öffnet den Store
- [ ] Mit netcore (angemeldet): PC-Seite erscheint, Farben wie netcore
- [ ] PC-Chips zeigen alle PCs, Wechsel merkt sich die App nach Neustart
- [ ] Status „Awake · unlocked · LAN“ stimmt; über VPN „VPN“; PC gesperrt → „locked“
- [ ] Ausgeschalteter PC: „Asleep“, Power-Knopf → Wake weckt ihn
- [ ] Power-Knopf → Lock sperrt, Sleep schickt in den Ruhezustand
- [ ] Restart / Shut down: erst zweiter Knopf führt aus
- [ ] Mini-Player zeigt, was läuft; Play/Pause und Weiter wirken

## 2. Stream
- [ ] PC wach, Sunshine aus: „Sunshine starting“ → „running“
- [ ] PC schläft: „Waking“, PC fährt hoch, meldet sich an, Sunshine läuft
- [ ] Vorschau-Bild erscheint, „Preview · n s ago“ zählt
- [ ] Moonlight fehlt: „Install Moonlight“ öffnet den Store
- [ ] Erstes Mal: in Moonlight PC antippen, PIN in der App eingeben → „Paired“ abgehakt, Moonlight ist gekoppelt
- [ ] Connect mit „Desktop“: Moonlight öffnet direkt den Desktop-Stream
- [ ] Connect mit „Apps“: Moonlight zeigt die App-Liste des PCs
- [ ] „Mute PC“: PC-Lautsprecher stumm beim Verbinden
- [ ] „Paired“ antippen: Kopplung vergessen, PIN-Feld wieder da

## 3. Touchpad
- [ ] Keine Scroll-Leiste, große Fläche
- [ ] Ein Finger bewegt den Zeiger flüssig, ohne Ruckeln/Verzögerung
- [ ] Tippen = Linksklick
- [ ] Zwei Finger tippen = Rechtsklick (Kontextmenü)
- [ ] Drei Finger tippen = Mittelklick
- [ ] Zwei Finger ziehen = Scrollen, weich (nicht in Rasten), Richtung wie am Handy
- [ ] Waagerecht scrollen mit zwei Fingern
- [ ] Tippen und gleich wieder aufsetzen + ziehen = Ziehen (Fenster/Text markieren)
- [ ] Doppeltippen = Doppelklick (Wort markieren)
- [ ] Nach dem Scrollen einen Finger liegen lassen: Zeiger springt nicht
- [ ] Linke/rechte Taste unten: halten = gedrückt halten
- [ ] Air mouse an: Handy drehen/kippen bewegt den Zeiger, ruhige Hand = Stillstand
- [ ] Screen verlassen: nichts bleibt gedrückt, Air mouse aus
- [ ] Mit altem Daemon (vor Neustart): Touchpad geht trotzdem (rohe Finger), kein Air-mouse-Chip
- [ ] PC-Chip eines PCs, mit dem netcore nicht verbunden ist: Fläche sagt „… is not connected“, statt still nichts zu tun
- [ ] Daemon am PC neu starten, während das Touchpad offen ist: nach dem nächsten Aufsetzen bewegt sich der Zeiger wieder
- [ ] Präsentation am PC mit altem Daemon: Halten bewegt den Zeiger trotzdem

## 4. Tastatur
- [ ] Type: Handy-Tastatur öffnet sich, Text erscheint am PC, Löschen löscht
- [ ] Schnell ein paar Wörter tippen und sofort alles wieder löschen (Löschtaste halten): am PC bleibt nichts übrig
- [ ] Im leeren Feld Löschtaste: löscht am PC weiter (auch nach Enter)
- [ ] Autokorrektur ersetzt ein Wort: am PC steht das ersetzte Wort, nicht beide
- [ ] Enter schickt Return
- [ ] Ctrl antippen, dann „c“ tippen: kopiert; Ctrl ist danach wieder aus
- [ ] Super antippen und mit dem Finger ziehen: Fenster wird verschoben
- [ ] Esc, Tab, Pfeile wirken
- [ ] Paste: Zwischenablage des Handys wird am PC getippt
- [ ] Launcher: Suche, Antippen startet das Programm am PC
- [ ] Kachel „Keyboard“ auf der PC-Seite öffnet Touchpad mit Tastatur

## 5. Medien
- [ ] Medien öffnen, während nichts spielt: kein Absturz, „Nothing plays“
- [ ] Medien öffnen mit PC ohne Verbindung: kein Absturz
- [ ] Cover, Titel, Interpret erscheinen; Position läuft mit
- [ ] Spulen mit dem Regler
- [ ] Zurück/Play/Weiter
- [ ] System-Lautstärke und Lautstärke pro App (Spotify, Firefox) ändern
- [ ] Ausgabe-Chip wechseln (Lautsprecher/Headset/TV)
- [ ] Mehrere Player: Chip wählt den Player

## 6. Befehle & Fenster
- [ ] Lock, Screenshot, Sleep wirken
- [ ] Do not disturb, Keep awake, Bluetooth leuchten passend zum PC
- [ ] Record startet/stoppt die Aufnahme, Kachel leuchtet währenddessen
- [ ] Brightness: Regler für Laptop-Display bzw. Monitore (DDC)
- [ ] Eigene Befehle aus `commands.json` erscheinen; mit Feldern/Rückfrage: Dialog; mit Ausgabe: Ausgabe wird gezeigt
- [ ] Stift: Kacheln aus-/einblenden, bleibt nach Neustart
- [ ] Fensterliste: Antippen fokussiert, ⇄ verschiebt auf anderen Workspace, × schließt

## 7. Canvas
- [ ] Monitore erscheinen als Karte in richtiger Anordnung, Fenster darin
- [ ] Fenster antippen: wird fokussiert
- [ ] Freie Fläche antippen: Kamera fährt dorthin
- [ ] Szene antippen: wird angewendet, Chip leuchtet
- [ ] Save: Name eingeben, Szene erscheint (auch im Portal)
- [ ] Verlauf: Liste, Antippen stellt wieder her

## 8. Präsentieren
- [ ] PDF am PC präsentieren: Titel und „Slide n / m“ erscheinen
- [ ] Weiter/Zurück-Knöpfe blättern
- [ ] Lautstärke-Tasten des Handys blättern (laut = zurück, leise = weiter)
- [ ] Fläche halten: Laserpunkt am PC an, Handy neigen/Finger ziehen bewegt ihn, loslassen: aus
- [ ] Timer läuft, Antippen setzt ihn zurück
- [ ] Bildschirm des Handys bleibt an

## 9. Widgets
- [ ] Medien 4×2: Cover/Titel, Knöpfe wirken, Anzeige zieht nach
- [ ] Befehle 2×2: beim Platzieren vier Kacheln wählen; Kacheln wirken, DND-Kachel leuchtet passend
- [ ] Befehle: Stream-Kachel öffnet das Stream-Sheet
- [ ] Szenen 2×1: Antippen wendet die Szene an
- [ ] PC 2×1: schlafend → Wecken, wach → Sperren; Status zieht nach
- [ ] Widgets in den Wallpaper-Farben

## Absturzberichte
- [ ] Nach einem Absturz (Remote, NAS oder Kalender) und Neustart der App steht der Trace in `~/.local/state/pshell/phone/crashes.log` des bevorzugten PCs, mit App-Namen im Kopf
