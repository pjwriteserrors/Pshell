# Testliste: Ausgaben (Expenses)

APK: `mobile/apps/expenses/build/outputs/apk/debug/expenses-debug.apk`
Kalender: `mobile/apps/calendar/build/outputs/apk/debug/calendar-debug.apk` (neu installieren)
Abhaken mit `[x]`, bei Fehlern kurz notieren, was passiert ist.

Vorher: nichts zu deployen (pcore und Shell unverändert). Im Portal unter
`/expenses` am besten zwei Gruppen mit ein paar Einträgen, eine davon mit einem
zweiten Mitglied geteilt, ein Eintrag mit Laufzeit und Kündigungsfrist, einer
pausiert, einer jährlich.

## 1. Installieren und Start
- [ ] APK installiert sich, „Expenses“ im Launcher (Geldbörsen-Icon), kein Anmelden (netcore reicht)
- [ ] Ohne netcore: „Install netcore“ erscheint
- [ ] Beim ersten Start fragt Android nach Benachrichtigungen
- [ ] Flugmodus nach dem ersten Laden: App startet mit den letzten Zahlen

## 2. Overview
- [ ] „Your part · December“: Betrag wie im Portal „Your part“, dahinter „of <Einkommen>“
- [ ] Gestapelter Balken in den Farben der Gruppen, Rest leer; Spent/Left stimmen (Left = Portal „left“)
- [ ] Ohne Einkommen: Balken voll, rechts „A year …“; Antippen der Karte setzt das Einkommen, leer löscht es
- [ ] Gruppen: Icon in Gruppenfarbe, „n entries · shared with EV“, Anteil „of“ Gesamt bei geteilten
- [ ] Fremde Gruppe zeigt „<Besitzer>'s“, nur lesen „· to read“
- [ ] Twelve months: zwölf Balken, aktueller Monat amber, Buchstaben J F M …
- [ ] „+“ → New entry / New group; Portal offen: Änderung am Handy erscheint dort sofort und umgekehrt (App offen)

## 3. Gruppe
- [ ] „Your part · 60 %“ und „Whole group“ (nicht geteilt: „A month“ / „A year“)
- [ ] Zeilen: passendes Icon (Rent, Power, Internet, Netflix …), „Monthly · 1st“, „Yearly · 180 €“,
      „From the smart home“, „Own split · 100 % me“
- [ ] Kündigungsfrist bald: Tag „notice by …“ amber; zu spät: „renews …“ rot
- [ ] Pausiert: „Paused“, Zeile blass, alter Betrag
- [ ] FAB „Entry“ nur bei Besitzer/Schreibrecht
- [ ] ⋮ Name and look: Name, Farbe, Icon ändern → Portal zeigt dasselbe
- [ ] ⋮ Delete group (Besitzer) mit Rückfrage; als Mitglied stattdessen „Leave group“

## 4. Eintrag
- [ ] Großer Betrag, „monthly · your part …“ (jährlich: auch „… a month“)
- [ ] Due on („3rd of the month“), Reminder antippen → 1 day before … speichert sofort
- [ ] Term until „· then monthly“; Notice period „2 months · by Jan 31“ (amber), zu spät rot „Too late · renews …“
- [ ] Own split an: Prozent je Mitglied, Besitzer bekommt den Rest; aus: wieder der Gruppenanteil
- [ ] Price history: „since Jul“, „Jan – Jun“, „2024“ mit Balken
- [ ] Pause → Gruppe zeigt „Paused“, Monat sinkt; Resume zurück
- [ ] New amount from: neuer Betrag ab einem Datum → Verlauf hat neue Zeile, Vormonate behalten alten Preis (Twelve months)
- [ ] Delete mit Rückfrage
- [ ] Stift: alle Felder (Name, Amount/Every, Due on/Reminder, Amount from, Term/Notice/Then, Own split, Note);
      „New amount from“ erscheint nur bei geändertem Betrag; „No due day“/„No term“ löschen
- [ ] Gruppe nur lesen: kein Stift, keine Chips, Reminder nicht antippbar

## 5. Due
- [ ] Notice periods: alle mit Kündigungsfrist, zu späte zuerst („Too late“, „Renews … for 12 months“), sonst „Cancel by … · ends …“ mit Tagen
- [ ] THIS WEEK = heute bis +6 Tage, LATER danach (bis 35 Tage), „Fri, Dec 11 · Subs“, Anteil „of“ Gesamt
- [ ] Antippen öffnet den Eintrag

## 6. Members & split
- [ ] Balken der Anteile, Besitzer „Owner“, Mitglieder „Can write“/„Can read“ mit %
- [ ] Mitglied antippen: Lesen/Schreiben, Prozent, Remove; „Add member“ zeigt die anderen pcore-Nutzer
- [ ] Save nur bei Änderung; über 100 % → Meldung, nichts gespeichert
- [ ] Your income: Netto im Monat ändern → Overview „Left“ ändert sich
- [ ] Als Mitglied: Liste ohne Save, „Leave group“ geht und die Gruppe verschwindet

## 7. Neuer Eintrag aus einer Mail
- [ ] Gmail/K-9: Abo-Mail (z. B. Spotify-Beleg) → Teilen → „New expense“: Mailkarte mit Absender, Betreff, „Dec 8 · 11.99 € · next payment Jan 8“
- [ ] Name, Betrag, Every, Due on vorausgefüllt; Reminder „1 day before“
- [ ] Deutsche Mail (monatlich/jährlich, „11,99 €“, „nächste Abbuchung am 15.01.2027“) wird richtig gelesen
- [ ] Am PC Mail als `.eml` speichern, per Teilen ans Handy (landet in Downloads), dort öffnen → Ausgaben bietet sich an
- [ ] Gruppe wählen (zuletzt benutzte vorne), „+“ legt eine neue Gruppe an; Add → Eintrag erscheint in der Gruppe und im Portal
- [ ] Ohne erkannten Betrag: Felder leer, Add erst nach Eingabe möglich

## 8. Widgets und Hinweise
- [ ] Widget „This month“: Monat, Anteil, gestapelter Balken, „… left“; Antippen öffnet Overview
- [ ] Widget „Next due“: die nächsten zwei mit „Fri · 13.99 €“; Eintrag antippen öffnet ihn
- [ ] Eintrag mit Reminder 1 Tag, fällig morgen: Benachrichtigung „… is due tomorrow“ (ab 9 Uhr), nur einmal, Antippen öffnet den Eintrag
- [ ] Laufzeit mit Frist in < 14 Tagen: „Notice for … by …“
- [ ] Erinnerungs-Stufe für „Expenses“ am PC auf quiet → keine Hinweise am Handy; important → Heads-up
- [ ] Nichts kommt doppelt (Basis-App-Erinnerungen und Kalender-App melden Ausgaben nicht)

## 9. Kalender-App
- [ ] ☰ Calendars: Schalter „Expenses“ (cyan) blendet alles aus/ein
- [ ] Monat: Abbuchungen „Netflix · 13.99 €“ am Fälligkeitstag, „Last day to cancel …“, „… renews“/„… ends“
- [ ] Antippen öffnet den Eintrag in Ausgaben; ohne Ausgaben-App: „Expenses is not installed“
- [ ] Heute: „Debited this week“ mit Name, „Tomorrow · Apartment“, Anteil; Antippen öffnet Ausgaben
- [ ] Änderung in Ausgaben/Portal erscheint im Kalender (App offen: sofort, sonst beim nächsten Öffnen)
- [ ] Kalender-Widgets zeigen die Ausgaben-Tage mit
