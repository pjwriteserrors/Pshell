# Testliste: Rhymes

APK: `mobile/apps/rhymes/build/outputs/apk/debug/rhymes-debug.apk`
Abhaken mit `[x]`, bei Fehlern kurz notieren, was passiert ist.
Vorher: Shell neu geladen (Sync mit `--col rhymes`), Phone-Daemon neu gestartet.

## 1. Installieren und Sync
- [ ] APK installiert sich, Name „Rhymes“ im Launcher, Farben wie netcore
- [ ] Ohne netcore-Anmeldung: Knopf „Sign in with netcore“
- [ ] Songs vom Laptop erscheinen (Titel, BPM, Takes/Mixdown, Datum)
- [ ] `qs ipc call sync status` am Laptop zeigt `rhymes` ohne Fehler
- [ ] Am Laptop eine Zeile schreiben: erscheint auf dem Handy (innerhalb ~20 s, sonst neu öffnen)
- [ ] Am Handy eine Zeile schreiben: erscheint im offenen Rhymes-Fenster, Cursor bleibt
- [ ] Gleichzeitig am Handy und Laptop in verschiedenen Zeilen schreiben: beides bleibt
- [ ] Neuer Song am Handy („+ Song“): Ordner in `~/Music/Lyrics` entsteht
- [ ] Song am Handy löschen (gedrückt halten): am Laptop im Papierkorb
- [ ] Flugmodus: schreiben geht weiter, nach dem Einschalten kommt alles an

## 2. Blatt
- [ ] Silben, Schema-Buchstaben in Farbe, Reimwörter unterstrichen
- [ ] Gleiches Wort am Zeilenende: Buchstabe als Ring
- [ ] `[Hook]` zweimal: „2×“ rechts
- [ ] Reimleiste über der Tastatur passt zu den Wörtern vor dem Cursor
- [ ] Antippen fügt ein, gedrückt halten öffnet „Rhymes & words“
- [ ] Yours zeigt Phrasen aus eigenen Songs/Ideen
- [ ] Song mit Beat: Leiste über der Reimleiste (Play, Zeit, Verlauf, Takt.Schlag, Loop); Play lädt den Beat und spielt
- [ ] Beim Tippen spielt der Beat weiter, Tastatur auf/zu unterbricht nichts
- [ ] Verlauf antippen springt; Loop-Knopf: gespeicherter Loop bzw. der Abschnitt der Cursor-Zeile, läuft in Schleife
- [ ] Takt.Schlag zählt mit (BPM gesetzt), stimmt mit dem Desktop überein
- [ ] Tagesbeat (d:…): Leiste spielt den gestreamten Beat
- [ ] Words: „Get the thesaurus“ lädt, danach Synonyme, reimende zuerst
- [ ] Undo nimmt die letzte Pause zurück
- [ ] Menü: Keep a version → am Laptop in Versions; Versions → Wiederherstellen
- [ ] Titel antippen → umbenennen, am Laptop sichtbar
- [ ] Zeit links antippen öffnet Beat, gedrückt halten löscht sie

## 3. Beat
- [ ] Am PC mit den Beats (iseeu) nach dem Neustart des Sync-Dienstes: `/Lyrics/.pshell/<song>/beat.mp3` auf der NAS, im Datensatz `beat.nas` nicht mehr leer
- [ ] Beat lädt von der NAS (Song mit Beat vom PC), Wellenform mit Takten
- [ ] Beat noch nicht auf der NAS: „Beat not on the NAS yet“ statt leerer Welle (kein fremder Beat)
- [ ] Antippen springt, Stop springt zurück dorthin
- [ ] Gedrückt halten und ziehen: Loop, läuft in Schleife
- [ ] BPM-Kachel mehrfach tippen: Tempo stimmt ungefähr, am Laptop sichtbar
- [ ] Click: Metronom im Takt, erster Schlag höher
- [ ] Speed 0.9×/0.8×: langsamer, Tonhöhe bleibt
- [ ] „Line starts now“ beim Abspielen: Zeit an der Zeile, nächste Zeile kommt dran; Laptop zeigt die Zeiten

## 4. Takes
- [ ] Erstes Aufnehmen fragt nach Mikrofon
- [ ] Einzählen (4…1), dann Pegel, Stop
- [ ] Take erscheint, landet auf der NAS (`/Lyrics/.pshell/<song>/takes/`) und am Laptop im Song
- [ ] Take am Laptop im Studio an der richtigen Stelle (sonst Latenz im Menü anpassen)
- [ ] Monitor mit Kopfhörer: eigene Stimme hörbar
- [ ] Take antippen: an/aus; gedrückt halten: löschen
- [ ] Mit Laptop: „Time lines from take“ setzt Zeiten; „Mixdown“ → Song zeigt „mixdown“
- [ ] Ohne PC: die beiden Knöpfe fehlen

## 5. Rap along
- [ ] Aktuelle Zeile groß, füllt sich, vorige/nächste klein; Tippen pausiert

## 6. Daily
- [ ] Tagesbeat vom Laptop erscheint (Wort, Kategorie, Credit, Bedingungen, Tage übrig)
- [ ] Beat spielt (über pcore gestreamt)
- [ ] Write öffnet den Tag, Wort benutzen → „✓ used“
- [ ] Keep → am Laptop wird der Tag ein normaler Song
- [ ] Ohne Tagesbeat heute und Laptop an: „Draw today“ zieht einen
- [ ] Woche und Log stimmen, Serie im Chip

## 7. Ideen und Widgets
- [ ] Ideen-Tab: Idee hinzufügen → am Laptop in den Ideen
- [ ] Text aus einer anderen App teilen → „Idea“ → landet in den Ideen
- [ ] Widget Today: Wort, Play spielt den Beat
- [ ] Widget letzter Song: letzte zwei Zeilen, öffnet das Blatt
- [ ] Widget Idee: Tippen öffnet Eingabe, Mikrofon spricht ein
