# Testliste: Smart Home

APK: `mobile/apps/smarthome/build/outputs/apk/debug/smarthome-debug.apk`
Abhaken mit `[x]`, bei Fehlern kurz notieren, was passiert ist.

Vorher: pcore auf dem Pi neu deployt (smarthome.py, wled.py, hass.py, washer.py,
scenes.py) und Container neu gestartet; auf dem PC Shell neu geladen
(`HomeActivity.qml`, `Printer.qml`); netcore-APK neu installiert (Kamera des
Druckers über `/stream/printer`).

## 1. Installieren und Start
- [ ] APK installiert sich, „Smart Home“ im Launcher, kein Anmelden (netcore reicht)
- [ ] Ohne netcore: „Install netcore“ erscheint
- [ ] Home: Leistung jetzt (W) und Kosten diesen Monat „/ Abschlag“ stimmen mit dem Portal überein
- [ ] Szenen-Leiste zeigt die ersten vier Szenen, die aktive hervorgehoben
- [ ] „Running“: Waschmaschine, Drucker, Saugroboter nur, wenn sie laufen
- [ ] Steckdosen-Kacheln: Antippen schaltet (Steckdose klickt), Knopf oben rechts öffnet die Steckdose
- [ ] Glühbirnen-Knopf oben: alle Lichter aus (Streifen, Steckdosen bleiben)

## 2. Licht
- [ ] Streifen-Kacheln in ihren echten Farben (Kitchen: Farben wie am Streifen), Füllung = Helligkeit
- [ ] Tippen: an/aus, sofort (unter einer Sekunde) zuhause
- [ ] Seitlich wischen: Helligkeit folgt dem Finger flüssig am Streifen
- [ ] Unterwegs (WLAN aus, VPN an): Tippen und Wischen gehen über pcore, etwas langsamer, aber gehen
- [ ] Portal offen nebenbei: Änderung am Handy erscheint dort (pcore hat sie über seine eigene Verbindung)
- [ ] Keine Home-Assistant-Lampen: Licht-Tab zeigt nur Streifen und „PC“-Kacheln, unter Steckdosen keine Lampen
- [ ] PC-Beleuchtung iseeu: Kachel zeigt Modus und Geräteanzahl; Tippen schaltet aus und wieder auf den alten Modus

## 3. LED-Streifen
- [ ] Knopf auf der Kachel öffnet den Streifen; Kopf-Kachel: Wischen = Helligkeit, Tippen = aus
- [ ] Farbpunkte: drei Farben des Streifens; Punkt wählen, nochmal tippen → Farbrad
- [ ] Farbrad: Rot am Rad → Streifen rot, Grün → grün, Blau → blau (nicht gespiegelt), beim Ziehen live
- [ ] Hex-Feld und Schnellfarben setzen die Farbe
- [ ] „Most used“: nach ein paar Effektwechseln stehen die häufigsten vorn (auch nach Wechsel im Portal oder in der WLED-App)
- [ ] „All effects · n“: Suche, Antippen setzt den Effekt
- [ ] Paletten und Presets; „+“ speichert den aktuellen Look als Preset
- [ ] Speed und Intensity ändern den Effekt live
- [ ] Follows: drei Quellen, „n more“ zeigt alle; Schalter an/aus wirkt (z. B. Wallpaper colours)

## 4. Einrichtung und Farbtest
- [ ] Zahnrad: LEDs, Farbreihenfolge, Max power, Transition, Segmente, Name, Adresse stimmen
- [ ] Check colours → Start: Streifen zeigt Rot, man tippt die gesehene Farbe, dann Grün, dann Blau
- [ ] Kitchen (RGB eingestellt): Ergebnis „Colours are right“ oder neue Reihenfolge; danach zeigt der Streifen wieder seinen alten Look
- [ ] Falsche Reihenfolge absichtlich setzen (z. B. GRB) und Test wiederholen: App stellt RGB zurück, Streifen startet neu
- [ ] Identify blinkt den Streifen, Restart startet ihn neu

## 5. Szenen
- [ ] Licht → Scenes: Liste mit Auslöser („Sunset · 4 lights“, Serien, Spiele, Zeit)
- [ ] Antippen wendet die Szene an (alle Lichter in < 2 s), Szene leuchtet in der Leiste
- [ ] „+ Scene“: Name, Symbol, „Take lights as they are now“ übernimmt alle Lichter
- [ ] Licht antippen: an/aus, Helligkeit, Farbe, Effekt, „Follows“; PC: Wallpaper/Live/Off; Remove
- [ ] Time an: 21:30–23:30, Mo–Fr / Every day / From sunset / eigene Tage; Zeit antippen ändert sie
- [ ] Series an: „Any series“; „+“ → Liste der Serien aus Streams (Suche), „Twitch: any live stream“
- [ ] Games an: „Any game“; „+“ → Spiele aus Games
- [ ] Speichern, Bearbeiten, Löschen; andere Geräte (Portal/zweites Handy) sehen die Änderung
- [ ] Zeit-Szene startet zur Startzeit und mit „Back afterwards“ geht am Ende alles zurück
- [ ] Serien-Szene: Folge am PC starten → Szene an; Folge beenden → zurück
- [ ] Spiel-Szene: Spiel starten → Szene an; Spiel beenden → zurück
- [ ] PC-Licht in einer Szene schaltet OpenRGB am PC um

## 6. Energie und Geräte
- [ ] Energy: Kosten Monat, Prognose, Abschlag; 30 Balken, heute gelb; € öffnet Abschlag/Preis/Grundgebühr
- [ ] Je Steckdose kWh und € des Monats, darunter die Geräte an der Steckdose
- [ ] Home: nur Geräte zum Einstellen/Bedienen (LED-Streifen, Waschmaschine, Saugroboter, Drucker); Tippen öffnet das Gerät; auf Home lässt sich keine Steckdose schalten
- [ ] Tab heißt „Sockets“: Steckdosen mit Schalter und ihren Geräten, „Not on a plug“ mit Saugroboter und Drucker
- [ ] Radar: Netzwerksuche findet Steckdosen und Streifen, bekannte mit Haken; neue hinzufügen
- [ ] „+“: eigenes Gerät oder Gerät aus Home Assistant hinzufügen

## 7. Steckdose
- [ ] Watt groß, Volt und Ampere, heute/gestern/Monat
- [ ] Schalter oben schaltet
- [ ] „Add device“ hängt ein Gerät an die Steckdose
- [ ] Off after 2 min (zum Test): Steckdose geht 2 min nach dem Einschalten aus
- [ ] Off at: zur Uhrzeit aus
- [ ] Tell me above 20 W (zum Test, Verbraucher an): Benachrichtigung „… draws …“ am Handy, nur einmal
- [ ] Calibrate (Spannung, bekannte Last), Undo; Name und Adresse ändern

## 8. Waschmaschine
- [ ] Eigene Presets zuerst, dann Programme, „All · n“ mit Suche
- [ ] Temperatur, Schleudern, Optionen, „Ends at“; Start (Schloss, wenn Fernstart aus)
- [ ] Aktuelle Einstellungen als Preset speichern, umbenennen, löschen
- [ ] Läuft: Ring mit Restzeit, Phasen, Wasser/Strom, „Hold to stop“ (halten)
- [ ] More: letzte Läufe, Fertig-Hinweis, Fernstart, Trommelreinigung
- [ ] Fertig: Benachrichtigung „Washing machine done“ (nicht doppelt mit Erinnerung)

## 9. Saugroboter
- [ ] Karte mit Räumen, Räume antippen (nummeriert), „Clean 2 rooms“
- [ ] Zone ziehen, ×1–3; Punkt „Go here“; Roboter finden
- [ ] Vacuum / Both / Mop, Saugkraft, Wasser, Durchgänge
- [ ] Start, Pause, Station; Stationsstände, letzter Lauf
- [ ] Settings: alle Gruppen, Verschleißteile per Halten zurücksetzen
- [ ] Steckt fest: Benachrichtigung „… is stuck“

## 10. 3D-Drucker
- [ ] Kamera live (LIVE), Vollbild, Licht an/aus
- [ ] Fortschritt, Restzeit, Schicht, Temperaturen
- [ ] Pause/Weiter, Stop (fragt nach)
- [ ] Slots, Geschwindigkeit, Trockner
- [ ] Jobs: neuen Job drucken (Slots zugeordnet), vergessen
- [ ] Druck fertig: Benachrichtigung „Print done“ (am PC kommt zusätzlich die eigene Meldung)

### Filament (braucht pcore mit `filament.py`; Schreibendes nur gegen einen Test-pcore)
- [ ] Tabs Print / Filament / Stats erscheinen erst mit dem neuen pcore
- [ ] Filament: Spule im Drucker mit Gramm, Bestand nach Gramm, wenig Rest gelb, „Low“ filtert
- [ ] „+ Spool“: Material, Farbe + Name, Marke, Netto, Leerspule, Preis, Anzahl, Orca-Profil
- [ ] QR-Scan eines Etiketts (`pshell:spool:<id>`) öffnet Wiegen; fremder Code: „Not a spool label“
- [ ] Wiegen: Brutto tippen, Leerspule (Marke gemerkt), Rest stimmt; Druckertaste lädt sie auch
- [ ] Spulenseite: Ring, Opened/Dried setzen, Fits, Verlauf, Bearbeiten, Löschen, QR-Etikett
- [ ] Druck mit Plan: Wechsel-Countdown, „Swap now“ fragt nach
- [ ] Wartender Wechsel: „Load …“, Spule wählen, Resume
- [ ] Push „Spool swap in … min“, „Printer paused · load …“ mit Resume / Other spool, „… g left“
- [ ] Stats: Monatskosten, Verbrauch, Ausschuss, letzte Drucke mit Kosten

## 11. Widgets
- [ ] Scenes (4×1): Antippen wendet an
- [ ] Light (2×1): zeigt den zuletzt geöffneten Streifen in Farbe, Antippen schaltet
- [ ] Power (2×2): Leistung, Monat, Prognose; Antippen öffnet Energy
- [ ] Washer (2×1), All off (1×1), Clean (1×1) startet den Saugroboter
- [ ] Filament (2×2): Spule im Drucker, Gramm; 4×1: beim Druck Wechsel-Countdown (Knopf öffnet „Swap now“), sonst Spule, Bestand, Wiegen
