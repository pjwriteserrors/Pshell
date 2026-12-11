# Testliste: Messages

APK: `mobile/apps/messages/build/outputs/apk/debug/messages-debug.apk`
netcore (neu, Tresor-Freigabe für Messages): `mobile/core/build/outputs/apk/debug/core-debug.apk`
Abhaken mit `[x]`, bei Fehlern kurz notieren, was passiert ist.

Vorher (in dieser Reihenfolge):
1. Shell auf dem PC neu laden: `quickshell ipc -c shell call shell reload`
   (`Mail.qml`, `Customers.qml`, `Identities.qml`, `Sync.qml`, `MessagesTopic.qml`;
   der Mail-Daemon startet dabei mit dem neuen Code neu)
2. Sync-Daemon neu starten, damit er `mail`, `customers` und `identities` übernimmt:
   `python3 ~/.config/quickshell/shell/scripts/sync/daemon.py stop` (die Shell startet ihn binnen einer Minute neu)
3. Dieser PC ist im Tresor (`scripts/sync/vault.py status` → `me.state: active`), sonst
   `vault.py join` und am anderen Gerät bestätigen; das Handy ebenso (netcore › Tresor)
4. netcore-APK neu installieren (sonst „Not allowed by netcore“ bei Identitäten)
5. Plugins „Messages“, „Mail“ an; für Newsletter „mail-unsubscribe“, für den Assistenten
   „mail-ai“, für Identitäten „identities“

## 1. Installieren und Start
- [ ] APK installiert, „Messages“ im Launcher (Brief-Symbol), kein Anmelden
- [ ] Tabs Chats, Customers, Letters, Identities unten, Farben wie die anderen Apps
- [ ] Beim ersten Start wird nach Benachrichtigungen gefragt

## 2. Chats
- [ ] „Messages“, Lupe und Ordner oben; Chips „All · n“ und je Postfach (Work, Private, …)
- [ ] Chats aller Postfächer, neueste oben, Uhrzeit/Wochentag/Datum rechts, Ungelesene mit Zahl
- [ ] Kunden-Chat zeigt den Kundennamen, „Customer“-Tag und „Lisa: …“
- [ ] Chat mit Anhang zeigt die Büroklammer
- [ ] Chip eines Postfachs zeigt nur dessen Chats, nochmal antippen → alle
- [ ] Lupe: Suche nach Name, Betreff, Vorschau
- [ ] „+ Mail“ öffnet eine neue Mail

## 3. Chat
- [ ] Antippen öffnet den Chat; am PC wird er gelesen (auch im Messages-Panel, wenn offen)
- [ ] Blasen nach Tag („Monday“, „Today“), eigene rechts, Betreff fett
- [ ] Gruppe: Name des Absenders über der Blase
- [ ] Anhang antippen → wird geladen und mit passender App geöffnet (PDF)
- [ ] Mail mit Sendungsnummer (z. B. DHL 00340…): blaue Zeile „Track in Calendar“
- [ ] Antippen → „DHL parcel in Calendar“; in der Kalender-App unter Parcels; zweimal → „Already in Calendar“
- [ ] Bestell-/Kundennummern, Telefonnummern, IBAN werden nicht als Sendung erkannt
- [ ] „From …“ zeigt die Adresse des Postfachs; mit Aliassen: antippen → Auswahl
- [ ] Antwort tippen, Senden → „Sending“; kommt nach ~8 s im Chat an (nur an eigene Testadresse!)
- [ ] Antwort halb tippen, zurück: am PC im Panel steht der Entwurf; am PC weiterschreiben → am Handy beim nächsten Öffnen
- [ ] ⋮: Mark unread, Flag, Archive, Delete, Customer (Kunde anlegen/zuordnen)

## 4. Mail-Assistent
- [ ] „Draft reply“: Feld „What should it say?“, Chips Whole mail / Only greeting and closing, Fast / Good
- [ ] Write → Entwurf mit Modell oben („Sonnet · default“ bei Good, kleines Ollama-Modell bei Fast)
- [ ] Again schreibt neu, Use setzt den Text ins Antwortfeld
- [ ] Only greeting and closing: der eigene Text bekommt Anrede, Dank und Schlusssatz
- [ ] „Summarize“: kurze Zusammenfassung des Chats, Again

## 5. Snooze
- [ ] Wecker im Chat oder langes Drücken in der Liste → „Snooze until“: Later today 18:00, Tomorrow Do 09:00, Next week Mo 09:00, Pick a day
- [ ] Danach steht der Chat mit „Snoozed until …“ und Wecker in der Liste
- [ ] Am PC ist er im Panel weggelegt (nach dem nächsten Sync, ≤ 1 Minute)
- [ ] Zur Zeit kommt er am PC als ungelesen zurück
- [ ] ⋮ Wake holt ihn sofort zurück (auch am PC)

## 6. Postfächer
- [ ] Ordner-Symbol → „Mailboxes“: je Postfach Inbox (mit Zahl), Sent, Archive, Other wo vorhanden
- [ ] Ordner antippen → Chatliste nur dieses Postfachs/Ordners, Chip mit ✕ hebt es auf
- [ ] Archive zeigt auch Chats, die nur noch im Archiv liegen
- [ ] Notify: Important only / All / Never; am PC gilt dieselbe Stufe für die Toasts

## 7. Benachrichtigungen
- [ ] App zu, eigene Testmail direkt an mich → innerhalb von 15 min (oder sofort, solange die Verbindung steht) eine Benachrichtigung
- [ ] Newsletter, automatische Mails, Cc-Mails melden sich bei „Important only“ nicht, bei „All“ schon
- [ ] Mail eines Kunden meldet sich immer (außer „Never“)
- [ ] „Mark read“ in der Benachrichtigung markiert am PC gelesen
- [ ] Gelesen am PC → Benachrichtigung verschwindet beim nächsten Abgleich

## 8. Kunden
- [ ] Liste mit Kürzel, „n people · last: today“, Ungelesene als Zahl
- [ ] Antippen → darunter „<Kunde> · recent“ mit den Personen und ihrem letzten Chat
- [ ] + legt einen Kunden an (Name, Postfach); erscheint am PC im Panel
- [ ] Langes Drücken: umbenennen, Personen abwählen, Delete; am PC übernommen
- [ ] Am PC angelegter Kunde erscheint in der App

## 9. Newsletter
- [ ] Letters: Absender mit „n mails · 3 a week/weekly/monthly“
- [ ] Ankreuzen zeigt „Leave n“; ohne Tippen auf „Leave“ passiert nichts
- [ ] Nur mit einem Test-Newsletter: Leave → verschwindet aus der Liste, am PC unter „left“

## 10. Identitäten
- [ ] Nach der Migration: die gespeicherten Identitäten des PCs stehen in der App (`vault.py list` zeigt `identities`)
- [ ] Erste Karte offen: Mail, Phone, Born; antippen kopiert
- [ ] Am PC Code an die Nummer/Mail → in der App „SMS · n min ago 482 913“
- [ ] + macht am PC eine neue Identität; gespeichert erscheint sie in der App
- [ ] Am Laptop (zweiter PC) erscheinen dieselben Identitäten; Löschen an einem PC entfernt sie am anderen
- [ ] Ohne Tresor auf dem Handy: „This phone is not in the vault“

## 11. Ohne PC
- [ ] PC aus/Shell zu: App zeigt die Chats wie zuletzt, Chip mit WLAN-aus und der Uhrzeit
- [ ] Zuletzt geöffnete Chats sind lesbar
- [ ] Snooze, Notify-Stufe, Kunde anlegen gehen; kommen am PC an, sobald er wieder da ist

## 12. Widgets
- [ ] „Unread“: Zahl und „2 Work · 1 Private“
- [ ] „Recent“: die drei neuesten Chats; antippen öffnet den Chat
- [ ] Farben folgen dem Wallpaper

## 12b. Anhänge vom Handy (an eine eigene Adresse senden, nie an Fremde)
- [ ] Büroklammer → Sheet: Photos, Camera, Files, NAS, darunter die letzten Fotos; Haken an/aus ändert die Chips
- [ ] Chips: Vorschau, Name, Größe, × nimmt ihn weg; NAS-Datei mit „· NAS“
- [ ] Datei > 18 MB: Chip amber umrandet, Zeile „<Name> goes as a NAS link (too big for mail)“
- [ ] Senden: Blase sofort, „Sending · x of y MB“ mit Balken; Mail kommt mit Anhängen und dem NAS-Link an (Link öffnet die Download-Seite)
- [ ] NAS-Datei klein: kommt als Anhang (PC hängt sie aus `~/NAS` an); NAS nicht gemountet → „Not sent · The NAS is not mounted on the PC“, Try again
- [ ] PC aus beim Senden: „Waiting for a PC“; PC an → geht von selbst
- [ ] App schließen und wieder öffnen: gewählte Anhänge eines Chats sind noch da (nur auf diesem Handy)
- [ ] Am PC ist `~/.cache/pshell/messages/outgoing/` nach dem Senden leer

## 13. Danach
- [ ] `~/.config/niri` unverändert, keine Fehler in `~/.cache/pshell/sync.log` zu `mail`, `customers`, `identities`
