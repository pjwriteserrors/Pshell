# Testliste: Music

APK: `mobile/apps/music/build/outputs/apk/debug/music-debug.apk`
Abhaken mit `[x]`, bei Fehlern kurz notieren, was passiert ist.

Vorher (in dieser Reihenfolge):
1. NAS deployen: `NAS_PI=lu@10.8.0.1 nas/deploy.sh` (neuer Code `music.py`, Task `music`,
   dazu `scripts/lyrics.py` und `scripts/song_detect.py` in `files/`; Neustart des Containers,
   kein Neubau des Images)
2. Warten, bis die NAS die Tags gelesen hat: `curl …/api/music/status` (mit Token) zeigt
   `pending` gegen 0 (60 Songs pro Minute, schneller wenn der PC-Worker verbunden ist)
3. Shell auf dem PC neu laden: `quickshell ipc -c shell call shell reload`
   (`MediaTopic.qml`: `nas`, `handoff` mit NAS-Pfad, `playNas`; `Sync.qml`: `--col music`)
4. Sync-Daemon neu starten, damit er `music` übernimmt:
   `python3 ~/.config/quickshell/shell/scripts/sync/daemon.py stop` (die Shell startet ihn binnen 30 s neu)
5. NAS ist am PC gemountet (`~/NAS`), Plugins „Music“ und „NAS“ sind an
6. netcore läuft und ist mit dem PC verbunden

## 1. Installieren und Start
- [ ] APK installiert, „Music“ im Launcher (Noten-Symbol), kein Anmelden
- [ ] Tabs Library, Recognize, Offline unten, Farben wie die anderen Apps (Wallpaper)
- [ ] Beim ersten Start wird nach Benachrichtigungen gefragt

## 2. Bibliothek
- [ ] Albums: Raster mit Covern, „Künstler · Jahr“; Alben ohne Bild zeigen ein Bild aus dem Ordner
      (cover.jpg/folder.jpg) oder einen Farbverlauf
- [ ] Ein Cover, das noch gemacht wird, erscheint nach ein paar Sekunden von selbst
- [ ] Zwei Alben mit gleichem Namen in verschiedenen Ordnern (ohne Albumkünstler) sind zwei Alben
- [ ] Artists: Liste mit „n albums · m songs“, antippen → Alben und Songs des Künstlers
- [ ] Songs: alle Songs nach Titel; antippen spielt, langes Drücken → Menü
- [ ] Own: die Mixdowns aus Rhymes mit Text-Symbol; im Albums-Raster ein Album mit Feder „Own · n songs“
- [ ] Lupe: Suche nach Titel, Künstler, Album findet Künstler, Alben und Songs
- [ ] Nichts aus versteckten Ordnern (`.pshell`, `.thumbnails`) taucht auf

## 3. Album
- [ ] Großes Cover, Titel, Künstler, „2024 · 10 songs · 41 min“
- [ ] Play spielt ab Song 1, Shuffle zufällig
- [ ] Der laufende Song ist farbig mit Lautsprecher-Symbol; Songs mit `.lrc` zeigen „lyrics“
- [ ] Mehrere CDs: Nummern „1.3“, „2.1“, richtig sortiert
- [ ] ⋮ und langes Drücken: Play next, Add to queue, Add to playlist, Go to artist

## 4. Abspielen
- [ ] Mini-Player über den Tabs: Cover, Titel, Künstler, Pause/Weiter, Fortschrittslinie
- [ ] Musik läuft im Hintergrund weiter; Benachrichtigung und Sperrbildschirm mit Cover und Knöpfen
- [ ] Bluetooth-Kopfhörer: Play/Pause/Weiter gehen; Kopfhörer ab → Pause
- [ ] Nach App-Beenden: Play am Bluetooth-Gerät setzt die letzte Warteschlange fort
- [ ] Übergang zwischen zwei Songs eines Live-/Gapless-Albums ohne Lücke
- [ ] Vorspulen in einem großen FLAC geht sofort (kein Laden der ganzen Datei)
- [ ] Android Auto (falls vorhanden): Albums, Playlists, Own, Offline durchblättern; ein Song spielt
      mit seinem Album

## 5. Now playing
- [ ] Großes Cover, Titel, „Künstler · Album“, Wellenform wie am Desktop
- [ ] Antippen/Ziehen auf der Wellenform springt dorthin, Zeiten stimmen
- [ ] Shuffle und Repeat (aus → alle → einer) leuchten auf
- [ ] Warteschlange (Listen-Symbol): antippen springt, ✕ nimmt einen Song heraus, „+“ speichert sie als Playlist
- [ ] Ausgabe-Chip unten zeigt „This phone“

## 6. Lyrics
- [ ] Text-Symbol → Lyrics mit farbigem Hintergrund, gesungene Zeile hell, frühere blass
- [ ] Zeilen laufen mit; Zeile antippen springt dorthin
- [ ] Song mit `.lrc` neben der Datei: deren Text; sonst LRCLIB (über die NAS)
- [ ] Eigener Song (Own): der Text aus Rhymes mit den gesetzten Zeitmarken
- [ ] Song ohne Text: „No lyrics for this song“

## 7. Play on (Übergabe)
- [ ] Ausgabe-Chip → Sheet „Play on“: This phone (Titel · Zeit), PCs „Continues at 1:34“
- [ ] cogi antippen → der Song läuft am PC im Musik-Player an derselben Stelle weiter, mit der
      Warteschlange; das Handy pausiert
- [ ] Mini-Player zeigt dann „Künstler · on cogi“, Pause/Weiter steuern den PC
- [ ] Am PC einen NAS-Song im Musik-Player spielen → Sheet: „This phone“ mit „Continues at …“ →
      antippen → läuft am Handy an derselben Stelle, der PC pausiert
- [ ] iseeu aus: „Off“ mit „Wake“ → PC fährt hoch (über pcore)
- [ ] PC ohne gemountete NAS: Meldung „The NAS is not mounted on this PC“

## 8. Playlists
- [ ] Playlists → „New playlist“ → Name → leere Playlist; Songs per langem Drücken hinzufügen
- [ ] Am PC erscheint `~/Music/Playlists/<Name>.m3u8` (binnen einer Minute), öffnet im Musik-Player
- [ ] Am PC eine `.m3u8` mit Songs aus `~/NAS/…` anlegen → erscheint in der App
- [ ] Umbenennen und Löschen (⋮ in der Playlist) → Datei am PC umbenannt / im Papierkorb
- [ ] Song aus der Playlist entfernen (langes Drücken)

## 9. Offline
- [ ] Download-Knopf neben Play/Shuffle: lädt, Kreis dreht sich, dann grüner Haken; im Raster
      ein Haken am Album
- [ ] Offline-Tab: „3.2 GB on the phone / 41 GB free“ mit Balken; Album „Album · 10 songs · 98 MB“
- [ ] Playlist offline: „keeps itself up to date“; am PC einen Song hinzufügen → kommt aufs Handy
      (spätestens nach dem nächsten Öffnen der App)
- [ ] Own-Album offline: „Own songs · 2 of 6“ mit Balken während des Ladens
- [ ] Flugmodus: Offline-Songs spielen, mit Text und Wellenform
- [ ] Langes Drücken im Offline-Tab → „Remove … from the phone?“ → Platz wird frei

## 10. Recognize
- [ ] Großer Mikrofon-Knopf → beim ersten Mal Mikrofon-Erlaubnis → „Listening…“, Knopf pulsiert
- [ ] Musik in der Nähe → nach ~7 s Treffer, oben unter „Found“
- [ ] Song in der Bibliothek: „Künstler · in your library“, Play spielt ihn
- [ ] Song nicht in der Bibliothek: „Künstler · Today“, Text-Symbol zeigt den Text
- [ ] Stille: „Nothing to hear“; unbekannt: „No match“
- [ ] Funktioniert auch, wenn alle PCs aus sind (läuft auf der NAS)
- [ ] Am PC mit „Was läuft?“ erkannte Songs erscheinen ebenfalls unter Found („on cogi“)
- [ ] Langes Drücken → „Remove from Found?“

## 11. Widgets
- [ ] Player-Widget (4×1): Cover, Titel, „Künstler · This phone“ bzw. „· cogi“, Zurück/Pause/Weiter funktionieren
- [ ] Lyrics-Widget (4×1): zeigt die gesungene Zeile, wechselt mit dem Song
- [ ] Recognize-Widget (1×1): öffnet Recognize und hört sofort zu
- [ ] Widgets folgen den Wallpaper-Farben
