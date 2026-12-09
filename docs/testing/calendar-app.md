# Testliste: Kalender & Wetter

APK: `mobile/apps/calendar/build/outputs/apk/debug/calendar-debug.apk`
(braucht netcore: `mobile/core/build/outputs/apk/debug/core-debug.apk`, gleicher Schlüssel)
Abhaken mit `[x]`, bei Fehlern kurz notieren, was passiert ist.

## 1. Installieren und Verbinden
- [ ] Ohne netcore: App zeigt nur „Install netcore“, Knopf öffnet den Store/netcore
- [ ] netcore installiert, aber abgemeldet: „Sign in with netcore“ öffnet netcore
- [ ] netcore angemeldet: App startet ohne eigene Anmeldung, Daten kommen
- [ ] In netcore › Home erscheint „Calendar“ unter Apps und öffnet die App
- [ ] Farben = Wallpaper-Farben von netcore, Wallpaper am PC ändern → zieht nach
- [ ] Flugmodus, App neu öffnen: letzte Termine, Pakete, Wetter sind da (Cache)

## 2. Heute
- [ ] Kopf zeigt den Tag („Tuesday, 8“)
- [ ] Zeile „Dentist Friday 3 pm“ → Häkchen: Termin am Freitag 15:00 im Hauptkalender, Snackbar
- [ ] Deutsch geht auch: „morgen 9 Zahnarzt @Praxis Müller“ → Termin mit Ort
- [ ] „Müll raus wenn ich nach Hause komme“ → Erinnerung „When home“ statt Termin
- [ ] Wetterkarte: Temperatur, Hoch/Tief, „rain from …“ wenn Regen kommt, 6 Stunden
- [ ] Termine des Tages, laufender hervorgehoben
- [ ] Teams-Termin (Microsoft 365, PC verbunden): blauer Streifen, „Teams“, Join öffnet Teams
- [ ] Termin mit Adresse: Ort, „leave HH:MM“ (nur mit Standortrecht) und Wetter dort
- [ ] Geburtstag eines Kontakts mit Geschenkideen: rosa, „N gift ideas“
- [ ] Arriving: Paket in Zustellung mit Stufenbalken, Antippen öffnet das Paket
- [ ] Reminders: fällige/heutige/„When home“; Antippen → Done, 1 h, Tomorrow, At PC
- [ ] Lupe springt in Calendar › Agenda mit Suchfeld
- [ ] Ohne Baikal-Passwort in core: Karte „Baikal password“, Speichern lädt den Kalender

## 3. Kalender
- [ ] Monat wie im Entwurf: Wochen ab Montag, Sonntag rot, heute markiert
- [ ] Ganztägige/mehrtägige Termine als volle Balken, über das Wochenende getrennt
- [ ] Zeit-Termine als Zeile mit farbigem Strich
- [ ] Mehr als 3 an einem Tag: „+n“ unter dem Tag
- [ ] Wischen blättert Monate, neue Monate laden nach
- [ ] Tag antippen: Liste darunter („Tue 8 · 3 events“)
- [ ] Day / Week / Agenda zeigen das Gleiche anders; ‹ › bei Day/Week
- [ ] Kalender-Symbol springt auf heute
- [ ] ☰: Kalender und Quellen (Microsoft 365, Birthdays, Parcels, Reminders) aus-/einblenden, bleibt nach Neustart
- [ ] Suche findet Termine nach Titel, Ort, Notiz
- [ ] Paket mit erwartetem Tag erscheint gelb im Kalender, Antippen öffnet das Paket
- [ ] + : neuer Termin (Titel, Kalender, ganztägig, Start/Ende, Ort, Notizen, Wiederholung, Erinnerung) → erscheint, auch im Portal und in der Shell

## 4. Termin
- [ ] Kalendername mit Farbe, Titel, Zeit wie „Tue, Dec 8 · 14:00 – 15:30“
- [ ] Mit Adresse: Karte mit Pin, Ort, Fahrzeit „25 min by car · Leave at 13:35“
- [ ] Wetter zur Zeit des Termins („Dry until 17:00“)
- [ ] Notizen und Erinnerung („30 min before“)
- [ ] Route öffnet die Navigation
- [ ] On PC: Microsoft-Termin/Meeting öffnet sich am PC; Baikal-Termin öffnet den Portal-Kalender am PC
- [ ] ⋮ Edit: Felder sind ausgefüllt (bei Serien: die Serie), Speichern ändert ihn
- [ ] ⋮ Delete: Rückfrage, dann weg (auch im Portal)
- [ ] Wiederholender Termin bearbeiten/löschen betrifft die Serie
- [ ] Termin mit Gästen (z. B. Einladung per DAVx5/Outlook): Zeile „3 guests“ mit Kreisen und Initialen
- [ ] Antippen: Liste mit Name, Mail, „Organizer“ beim Einladenden und Antwort (Yes/No/Maybe/Invited)
- [ ] Termin ohne Gäste: keine Gäste-Zeile

## 5. Tracking
- [ ] Reiter Parcels · Prices · Pages · Gifts mit Anzahl
- [ ] Sendungsnummer in die Zwischenablage kopieren, Tracking öffnen: Karte „… · from the clipboard“, Track legt das Paket an
- [ ] Barcode-Knopf: Paketaufkleber scannen → Formular mit Nummer und erkanntem Zusteller
- [ ] Aus einer Versandmail / DHL-Link „Teilen → Track parcel“: Formular mit der Nummer
- [ ] Paketliste: Zusteller, Status, Tag, Stufenbalken; Delivered darunter
- [ ] Gefallene Preise erscheinen unter Prices (grün „−30 €“)
- [ ] Add auf Prices: Link + Zielpreis → Watch erscheint mit Preis
- [ ] Add auf Pages: Link + CSS-Selektor → Watch erscheint
- [ ] Price/Page antippen: Open, Check, Remove
- [ ] Live: Watch im Portal anlegen → erscheint ohne Neuladen

## 6. Geschenkideen
- [ ] Gifts › Add: Link, Name, „For“ öffnet Kontakte mit Suche
- [ ] Kontakt wählen → Idee steht unter dem Namen mit nächstem Geburtstag
- [ ] Name, der nicht in den Kontakten ist: „Use“-Zeile, Geburtstag MM-DD eingeben
- [ ] Gruppen sortiert nach dem nächsten Geburtstag
- [ ] Idee antippen: bearbeiten, Person ändern, Remove
- [ ] Geburtstag im Kalender (rosa) und auf Heute mit „N gift ideas“; Termin-Seite listet die Ideen
- [ ] Ohne Contacts in core (alter Server): Picker bleibt leer, Name + Geburtstag geht trotzdem

## 7. Paket
- [ ] Kopf: Zusteller · Nummer, Name, Status („At the pickup point“, „Expected Thu“)
- [ ] Abholstelle: Karte, Ort, Entfernung
- [ ] Verlauf: ältester oben, aktueller markiert, nächster grau
- [ ] Picked up: Paket wandert zu Delivered (auch nach Neuladen)
- [ ] ⋮ Rename, Check now, Carrier page, Remove

## 8. Wetter
- [ ] Ohne Ort: Feld „City“ und „Current location“; mit verbundenem PC kommt die Stadt vom PC
- [ ] Ortssymbol: Stadt eingeben oder aktuellen Standort nehmen (Rechte-Abfrage nur hier)
- [ ] Temperatur, „feels like“, Hoch/Tief
- [ ] DWD-Warnung (falls aktiv) als gelbe Karte mit Zeitraum
- [ ] Stunden: Now und alle 2 Stunden
- [ ] Radar: Karte mit Regen und Punkt, „Rain in N h“ mit Uhrzeit oder „Dry for 24 h“
- [ ] Woche: Tage mit Regenwahrscheinlichkeit und Tief/Hoch-Balken

## 9. Widgets
- [ ] Calendar 4×5: Monat mit Balken; ‹ › blättert; Tag antippen öffnet den Tag in der App; + öffnet neuen Termin
- [ ] Calendar-Widget auf ganze Bildschirmgröße ziehen: mehr Zeilen pro Woche, bleibt lesbar
- [ ] Today 4×2: Termine mit Farbe, Zeit, Ort/Teams
- [ ] Weather 2×1 und 2×2 (mit Stunden)
- [ ] Parcels 2×1 („Today“) und 2×2 mit Stufenbalken
- [ ] Next reminder 2×1, Next meeting 2×1 („in 18 min“, Kamera-Knopf öffnet den Link)
- [ ] Neuer Termin in der App → Widgets ziehen gleich nach
- [ ] App geschlossen, Termin im Portal anlegen → Widget innerhalb ~30 Min aktuell
- [ ] Nach Neustart des Handys zeigen die Widgets den letzten Stand

## 10. Live-Aktualisierung (pcore-Ereignis `calendar`)
- [ ] App offen, Termin im Portal anlegen → erscheint in der App nach wenigen Sekunden (ohne Ziehen)
- [ ] App offen, Termin in der Shell (PC) oder per DAVx5 ändern → spätestens nach ~30 s in der App
- [ ] Geteilter Kalender: Besitzer ändert einen Termin → beim anderen Mitglied ebenso schnell
- [ ] Kontakt per DAVx5 ändern (Geburtstag) → Geburtstag im Kalender zieht nach
- [ ] App in den Hintergrund und wieder nach vorn → lädt neu (Rückfall, wenn kein Ereignis kam)

## 11. Handy-Kalender (Samsung-Kalender u. a.)
- [ ] ☰ › „Show in phone calendar“ ist anfangs aus; Einschalten fragt nach Kalender-Rechten
- [ ] Rechte abgelehnt → Schalter bleibt aus
- [ ] Ohne DAVx5: Samsung-Kalender zeigt Konto „Baikal“ mit jedem in der App sichtbaren Baikal-Kalender (Farbe, Name)
- [ ] Mit DAVx5, das den Hauptkalender schon synchronisiert: Snackbar „Already there through DAVx5: …“, kein doppelter Kalender
- [ ] Termine samt Serien (wöchentlich, mit ausgelassenen Terminen, verschobener Einzeltermin), ganztägige am richtigen Tag
- [ ] Erinnerung und Gäste des Termins im Samsung-Kalender sichtbar
- [ ] Im Samsung-Kalender neuen Termin im Baikal-Kalender anlegen → in App, Portal und Shell
- [ ] Im Samsung-Kalender Termin ändern (Zeit, Titel, Ort, Erinnerung) → in App und Portal geändert
- [ ] Im Samsung-Kalender Termin löschen → überall weg
- [ ] Im Samsung-Kalender einen Termin einer Serie löschen („nur dieser“) → fehlt überall, Serie bleibt
- [ ] Im Samsung-Kalender einen Termin einer Serie nur einzeln ändern → wird zurückgesetzt (kann core nicht), Serie bleibt
- [ ] Im Samsung-Kalender Serie ändern („alle“, z. B. alle 2 Wochen) → Regel kommt so in Baikal an
- [ ] Termin im Portal ändern → Samsung-Kalender zieht nach (App offen: sofort; sonst spätestens nach einer Stunde)
- [ ] Gleichzeitig im Portal und im Samsung-Kalender ändern → Portal gewinnt, Samsung zeigt danach dessen Stand
- [ ] Geteilter Kalender nur lesend: im Samsung-Kalender nicht bearbeitbar
- [ ] Kalender in der App (☰) ausblenden → verschwindet aus dem Samsung-Kalender; einblenden → kommt wieder
- [ ] Schalter aus → Konto „Baikal“ und seine Kalender sind aus dem Samsung-Kalender weg
- [ ] Einstellungen › Konten: „Baikal (Calendar)“ da, „Jetzt synchronisieren“ läuft ohne Fehler

## 12. Personen
- [ ] Unten fünf Reiter: Today · Calendar · People · Tracking · Weather
- [ ] People: Suche findet nach Name, Firma, Mail und Ziffern einer Nummer; „arger“ findet „Ärger“
- [ ] Birthdays: die nächsten Geburtstage; wer heute hat, mit Torte und „Today · 34“ in Rosa
- [ ] Liste A–Z mit Buchstaben, Ä/Ö/Ü unter A/O/U; Zeile mit nächstem Geburtstag oder Firma und Geschenk-Zähler
- [ ] Farbe der Initialen bleibt pro Kontakt gleich (auch nach Neustart)
- [ ] Kontakt: Call öffnet den Wähler, Message die SMS-App, Mail die Mail-App
- [ ] Geburtstagskarte: Datum, „Turns N“ (ohne Jahr nur Datum), rechts Today / Tomorrow / Tage
- [ ] Gift ideas: Ideen des Kontakts mit Preis; „+ Gift idea“ öffnet das Formular mit dem Kontakt vorausgewählt
- [ ] Nummern mit Typ („Mobile“), Adresse antippen öffnet Karten
- [ ] Together: kommender Termin mit dem Kontakt als Gast (Mail) oder im Titel; Antippen öffnet ihn
- [ ] Add: Vor-/Nachname, Geburtstag, Telefon, Firma → Save; Kontakt erscheint in der App, im Portal und in DAVx5/Samsung-Kontakten
- [ ] Geburtstag: Räder Tag/Monat/Jahr, „Year unknown“ graut das Jahr aus, „Next: Saturday, in 11 days“ stimmt; Remove löscht ihn
- [ ] Geburtstag ohne Jahr speichern → am Handy (DAVx5/Samsung) Geburtstag ohne Jahr, in der App kein Alter
- [ ] 29. Februar: in Nicht-Schaltjahren am 1. März im Kalender
- [ ] Stift: Felder ausgefüllt; nur Nachname ändern → Foto und sonstige Felder des Kontakts (vom Handy angelegt) bleiben erhalten
- [ ] Gleichzeitig am Handy (Samsung) und in der App ändern → Snackbar „Changed elsewhere…“, Liste lädt neu
- [ ] ⋮ Delete bzw. Delete im Bearbeiten: Rückfrage, dann weg (auch am PC); Geschenkideen bleiben mit „missing“
- [ ] Geburtstag geändert → Heute und Kalender zeigen ihn sofort am neuen Tag
- [ ] Flugmodus: Liste und Kontakt aus dem Cache; Save/Delete → „Server not reachable“
- [ ] Geburtstag im Kalender antippen → Knopf „Contact“ öffnet den Kontakt

## 13. Ohne DAVx5 (Kontakte und Kalender aufs Handy)
- [ ] ☰ › „Sync contacts to phone“ ist anfangs aus; Einschalten fragt nach Kontakt-Rechten; abgelehnt → bleibt aus
- [ ] Mit DAVx5 (gleiches Adressbuch): Snackbar „Already there through DAVx5: Contacts“, keine doppelten Kontakte
- [ ] Beide Schalter an („Show in phone calendar“ und „Sync contacts to phone“): Samsung-Kontakte und Samsung-Kalender zeigen die Baikal-Daten (bei DAVx5 weiterhin nur einmal)
- [ ] DAVx5 deinstallieren → kurz danach (spätestens nach einer Stunde) sind alle Kontakte und Kalender wieder da, jetzt unter Konto „Baikal“
- [ ] Samsung-Kontakte: Kontakt im Konto „Baikal“ anlegen (Name, Nummer, Geburtstag ohne Jahr) → in der App und am PC
- [ ] Samsung-Kontakte: Nummer/Adresse/Notiz eines Kontakts ändern → am PC geändert, Foto und unbekannte Felder der Karte bleiben
- [ ] Samsung-Kontakte: Kontakt löschen → in Baikal weg
- [ ] Samsung-Kalender: Termin im Baikal-Kalender ändern → am PC geändert
- [ ] Kontakt am PC/Portal ändern → Samsung-Kontakte ziehen nach (App offen: gleich; sonst spätestens nach einer Stunde)
- [ ] Kontakte-Schalter aus → Baikal-Kontakte weg vom Handy, Kalender bleiben; Kalender-Schalter aus → Kalender weg, Kontakte bleiben
- [ ] Beide aus → Konto „Baikal“ unter Einstellungen › Konten weg
- [ ] ☰ › „Move phone contacts to Baikal“: Rückfrage mit Anzahl, danach sind sie in Baikal; schon vorhandene (Name + Nummer) nicht doppelt; Originale am Handy bleiben
- [ ] Einstellungen › Konten › „Baikal (Calendar)“: Kontakte und Kalender synchronisieren ohne Fehler
