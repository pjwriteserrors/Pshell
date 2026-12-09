# Testliste: netcore (Basis-App)

APK: `mobile/core/build/outputs/apk/debug/core-debug.apk`
Abhaken mit `[x]`, bei Fehlern kurz notieren, was passiert ist.

## 1. Installieren und Anmelden
- [ ] APK installiert sich über die alte netcore-App (gleicher Name im Launcher)
- [ ] Start zuhause im WLAN: findet pcore von selbst
- [ ] Start nur über VPN (WLAN aus, WireGuard an): findet pcore über 10.8.0.1
- [ ] Ohne Netz: Adressfeld erscheint, mit Adresse geht es weiter
- [ ] Anmelden als `lu` klappt
- [ ] Falsches Passwort: Fehlermeldung, kein Absturz
- [ ] App schließen und neu öffnen: bleibt angemeldet
- [ ] Im Portal (Geräte) taucht das Handy als neues Gerät mit Besitzer `lu` auf

## 2. Home
- [ ] Begrüßung zeigt `lu` und Zuhause/VPN richtig
- [ ] Suche filtert die Apps
- [ ] Installierte Pshell-Apps erscheinen, Antippen öffnet sie
- [ ] PC-Karte `cogi` erscheint
- [ ] Innerhalb ~1 Minute nach Anmeldung: Status wechselt auf „Awake · unlocked“
- [ ] Laptop sperren: Status wird „Awake · locked“
- [ ] Clipboard: Text auf dem Handy kopieren, antippen → liegt in der Zwischenablage des Laptops
- [ ] Send: Datei wählen → landet im Downloads-Ordner des Laptops (Name mit Umlaut/Leerzeichen testen)
- [ ] Lock: sperrt den Laptop
- [ ] Ausgeschalteter/schlafender PC: Wecken-Knopf erscheint und weckt ihn
- [ ] Farben der App wechseln auf die Wallpaper-Farben des Laptops
- [ ] Wallpaper am Laptop ändern: App-Farben ziehen nach

## 3. Devices
- [ ] Liste zeigt alle Geräte mit richtigem Online-Status
- [ ] Antippen klappt die Schnellaktionen auf
- [ ] Find: Laptop macht sich bemerkbar
- [ ] Find lange drücken → Pointer: Mauszeiger wird gezeigt
- [ ] Gedrückt halten → Rename: neuer Name erscheint (auch im Portal)
- [ ] Gedrückt halten → Remove an einem Testgerät: Rückfrage, dann weg
- [ ] Sessions: Liste stimmt, eine beenden klappt
- [ ] Pair: QR-Scanner öffnet sich, gescannter Text erscheint
- [ ] Menü ⋮ → Sign out: zurück zur Anmeldung

## 4. Vault
- [ ] Ohne Tresor: „Create vault“ legt ihn an, Wiederherstellungsschlüssel wird einmal angezeigt, Copy geht
- [ ] Zähler (Entries, Devices, Requests) stimmen
- [ ] Laptop beitreten lassen: `~/.local/share/pshell/sync-venv/bin/python scripts/sync/vault.py join`
  - [ ] Anfrage erscheint in der App (Home-Karte und Vault)
  - [ ] Blatt zeigt dieselben sechs Wörter wie der Laptop
  - [ ] Allow fragt nach Fingerabdruck, danach ist der Laptop im Tresor (`vault.py status`)
- [ ] Deny an einer zweiten Anfrage: Anfrage verschwindet
- [ ] App im Hintergrund, neue Anfrage: Benachrichtigung „Vault“ kommt (bis zu 15 Min), Antippen öffnet das Blatt
- [ ] Recovery: Schlüssel eingeben auf einem frisch angemeldeten Gerät → kommt in den Tresor

## 5. Server
- [ ] Speicher, SSD, Temperatur, Last werden angezeigt
- [ ] Kurve der letzten 24 h erscheint
- [ ] Dienste mit Zustand und Speicherbalken
- [ ] Security: letzte Anmeldung, Antippen zeigt das Protokoll
- [ ] Glocke auf Home öffnet das Protokoll
- [ ] Live: Dienst auf dem Pi stoppen/starten → Zustand ändert sich ohne Neuladen

## 6. Widgets
- [ ] PCs (2×2): Status stimmt, Sperren/Wecken gehen
- [ ] netcore (2×1): RAM, Temperatur, SSD stimmen
- [ ] Clipboard to PC (1×1): kopierter Text landet am Laptop
- [ ] Send to PC (1×1): Dateiauswahl öffnet sich, Datei landet am Laptop
- [ ] Widgets haben die Wallpaper-Farben

## 7. Teilen
- [ ] Aus dem Browser einen Link teilen → netcore: liegt in der Zwischenablage des Laptops
- [ ] Aus der Galerie ein Foto teilen → netcore: landet in Downloads am Laptop
- [ ] Mehrere Fotos auf einmal teilen

## 8. Robustheit
- [ ] Zwischen WLAN und Mobilfunk/VPN wechseln: Verbindung kommt wieder
- [ ] Laptop-Daemon neu starten (`systemctl --user restart pshell-phone`): App verbindet sich wieder
- [ ] Bildschirm drehen auf jedem Screen: nichts geht verloren
- [ ] Alte App `dev.pshell.app` läuft parallel weiter wie bisher

## Notizen
