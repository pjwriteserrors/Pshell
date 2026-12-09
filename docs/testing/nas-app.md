# Testliste: NAS-App

APK: `mobile/apps/nas/build/outputs/apk/debug/nas-debug.apk`
Abhaken mit `[x]`, bei Fehlern kurz notieren, was passiert ist.
Vorher: NAS-Server mit den neuen Änderungen deployen (`nas/deploy.sh`: `ls?counts=1`, `du?kinds=1`,
`pdf`-Task `sign` mit `image_path`), netcore installiert und angemeldet.

## 1. Installieren und Verbindung
- [ ] APK installiert sich, im Launcher „NAS“, netcore listet die App auf Home
- [ ] Ohne netcore: ein Knopf „Install netcore“; netcore abgemeldet: „Sign in with netcore“
- [ ] Start zuhause im WLAN: Ordner `/` erscheint
- [ ] Start nur über VPN: Ordner erscheint (10.8.0.1)
- [ ] Gerät von netcore ohne NAS-Zugriff: die App holt sich einen Token vom PC (PC verbunden) und zeigt dann die Dateien
- [ ] Ohne Netz: letzte Ordner und Recent aus dem Cache, „NAS not reachable“ wo nichts da ist
- [ ] App-Farben = Wallpaper-Farben wie netcore

## 2. Files
- [ ] Recent zeigt die neuesten Dateien; ein angeschautes Video zeigt „xx % watched“
- [ ] Ordner zeigen „42 items“/„7 folders“; Dateien „2.4 MB · Mar 3“
- [ ] Brotkrumen: Tippen springt zurück; Zurück-Taste geht einen Ordner hoch
- [ ] Suche (Lupe) findet Dateien, Tippen öffnet
- [ ] ⋮ → New folder legt einen Ordner an
- [ ] Upload: Dateien wählen → landen in diesem Ordner, Fortschritt in Activity
- [ ] Lange drücken → Offline: Datei wird geladen, grüner Pfeil; „Remove offline“ entfernt ihn
- [ ] Favourite: Stern-Ordner; erscheint im Teilen-Blatt
- [ ] Share link: Teilen-Dialog mit Link, Link-Symbol in der Liste
- [ ] Open with: öffnet in einer anderen App
- [ ] On PC: öffnet die Datei am PC
- [ ] Rename, Delete (landet im Papierkorb)

## 3. Teilen an NAS
- [ ] Galerie: 1 Foto teilen → „NAS“ im Teilen-Menü → Blatt „Save 1 photo“
- [ ] Galerie: 14 Fotos → „Save 14 photos“, 4 Vorschaubilder und „+10“, Größe auf dem Knopf
- [ ] Last used ist vorausgewählt (Häkchen), Favoriten darunter, Browse… wählt einen anderen Ordner
- [ ] By date: landen in `…/2026/12` (nach Aufnahmedatum, alte Fotos in ihrem Monat)
- [ ] Rename „Urlaub“: „Urlaub 01.jpg“ … „Urlaub 14.jpg“
- [ ] New folder: wird angelegt und gewählt
- [ ] Delete originals: nach dem Upload kommt eine Benachrichtigung, Antippen → Android fragt, Fotos sind weg
- [ ] Video und PDF aus anderen Apps (Dateien, Mail-Anhang) teilen: kommen an
- [ ] Großes Video, während des Uploads WLAN aus/an: Upload geht an der Stelle weiter
- [ ] Handy neu starten während eines Uploads: geht danach weiter
- [ ] Benachrichtigung mit Fortschritt während des Uploads

## 4. Photos
- [ ] Zeitleiste nach Monaten, Nachladen beim Scrollen
- [ ] „A year ago“-Karte mit Ort und Anzahl, Antippen zeigt die Fotos
- [ ] Suche „Hund am Strand“: Treffer nach Bedeutung (Embeddings auf dem NAS)
- [ ] Suche nach einem Personennamen / Ort: deren Fotos
- [ ] People, Places, Albums, Videos zeigen jeweils ihre Liste
- [ ] Mit Camera backup an: Monat zeigt „all saved“ bzw. „N to save“
- [ ] Foto antippen: Bildbetrachter, wischen, zoomen (zwei Finger, Doppeltipp)

## 5. Video
- [ ] Video öffnet und spielt (Spulen, ±10 s, Pause)
- [ ] `.srt`/`.vtt` neben dem Video: Untertitel sichtbar, Subtitles schaltet um
- [ ] Picture: Bild-in-Bild, läuft weiter
- [ ] Querformat: nur das Bild
- [ ] Mitten im Video schließen, am PC öffnen: macht an der Stelle weiter (Sync)
- [ ] Am PC weiterschauen, am Handy öffnen: beginnt an der PC-Stelle
- [ ] On PC: Video pausiert, PC spielt ab derselben Stelle
- [ ] Offline: lädt, danach auch ohne Netz abspielbar

## 6. PDF
- [ ] PDF öffnet, Seiten scrollen, „Page 3 / 9“ stimmt
- [ ] Suche (Android 15): Treffer markiert, springt zur Seite
- [ ] Mark: Marker-Modus, über Text ziehen markiert, Antippen entfernt; bleibt nach Neuöffnen
- [ ] Read: liest ab der aktuellen Seite vor, Stop hält an
- [ ] Ask (PC-Worker verbunden): Frage → Antwort mit PC-Name; ohne Worker keine Ask/Summary-Knöpfe
- [ ] Summary: Zusammenfassung erscheint
- [ ] Sign: Unterschrift zeichnen → „Signed“, `… (signed).pdf` liegt daneben
- [ ] Seite merken: am PC öffnen → gleiche Seite

## 7. Activity
- [ ] Laufende Uploads mit Balken „9 / 14“, Pause/Weiter
- [ ] Camera backup antippen: On/Wi-Fi only/While charging; nach dem Einschalten Berechtigung, dann „Up to date“
- [ ] Neue Kamerafotos kommen nach `/Phone photos/JJJJ/MM` (nichts doppelt, was die alte App schon hochgeladen hat)
- [ ] Tasks: laufende mit Prozent, wartende „Waiting for iseeu“ mit ×, fertige „Done · 9:12“
- [ ] Backups: PCs mit letzter Sicherung, grün/gelb; Now (erst nach Phone-Daemon-Erweiterung)

## 8. Storage
- [ ] „2.71 TB of 4 TB“, farbiger Balken mit Videos/Photos/Music/Other
- [ ] Duplicates: Gruppen, eine Kopie löschen
- [ ] Shared links: Liste, Antippen teilt den Link, × beendet ihn
- [ ] Offline on this phone: Anzahl und Größe, × entfernt
- [ ] Trash: Wiederherstellen, Empty
- [ ] Largest folders: Antippen öffnet den Ordner in Files

## 9. Widgets
- [ ] A year ago (2×2): Foto und Ort, Antippen öffnet die Fotos
- [ ] Upload (2×1): „9 of 14 photos“ mit Balken während des Uploads
- [ ] Storage (2×1): Prozent und frei
- [ ] Recent files (4×2): letzte Dateien, Antippen öffnet die Datei
- [ ] Widgets nehmen die Wallpaper-Farben an
