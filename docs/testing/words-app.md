# Testliste: Wörterbuch & Übersetzung (Words)

APK: `mobile/apps/words/build/outputs/apk/debug/words-debug.apk`
Abhaken mit `[x]`, bei Fehlern kurz notieren, was passiert ist.

Vorher (in dieser Reihenfolge):
1. pcore deployen: `pcore/deploy.sh` (neuer Code `words.py`, Container startet neu);
   `curl -s -H "Authorization: Bearer <Token>" "http://<pcore>:8097/api/words/lookup?word=Fernweh"` liefert `"type": "entry"`
2. Shell neu laden: `quickshell ipc -c shell call shell reload`
3. Sync-Daemon neu starten, damit er `words` übernimmt:
   `python3 ~/.config/quickshell/shell/scripts/sync/daemon.py stop` (die Shell startet ihn binnen 30 s neu)
4. `~/.cache/pshell/sync.log` zeigt Runden für `words`

## 1. Launcher am PC (unverändert, nur andere Stelle im Code)
- [ ] `>d Fernweh`: Bedeutung, Silben, IPA, Aussprache, Bilder wie bisher
- [ ] `>d serendipity`: englischer Eintrag mit Bildern
- [ ] `>d xqzwv`: „nichts gefunden“
- [ ] Ohne Eingabe: die Chips der letzten Wörter (alte Einträge aus `recent` sind noch da)
- [ ] `>t Kündigungsfrist` → Englisch; `>t The meeting moved` → Deutsch; Chip FR → Französisch
- [ ] `~/.local/state/pshell/translations.json` bekommt die Übersetzung 2,5 s nach dem Tippen, Zwischenstände (`Kündig…`) nicht

## 2. Installieren und Start
- [ ] APK installiert, „Words“ im Launcher (offenes Buch), kein Anmelden
- [ ] Tabs Dictionary, Translate und Convert unten, Farben wie die anderen Apps (Wallpaper)

## 3. Dictionary
- [ ] „Recent“ zeigt die Wörter vom PC (aus `>d`) mit erster Bedeutung und Zeit („2 h“, „Mon“)
- [ ] Chips Auto / German / English; Auswahl bleibt nach Neustart
- [ ] „Fernweh“ + Enter → Eintrag: Wort, Lautsprecher, „noun · neuter · Fern·weh · [ˈfɛʁnˌveː]“, drei Bilder, Wikipedia-Satz, Bedeutung mit Beispiel, Synonyms, Origin, Quellenzeile
- [ ] Lautsprecher spielt die Wiktionary-Aufnahme; bei einem Wort ohne Aufnahme spricht die Handy-Stimme
- [ ] Synonym antippen → dessen Eintrag
- [ ] Quellenzeile öffnet de.wiktionary.org
- [ ] Übersetzen-Knopf → Translate mit dem Wort
- [ ] „xqzwv“ → „No entry“ und Translate
- [ ] Langes Drücken auf einen Verlaufseintrag nimmt ihn heraus – auch am PC (Chips von `>d`)
- [ ] Ein Wort am Handy nachschlagen → binnen einer Minute unter den Chips von `>d` am PC

## 4. Unterwegs
- [ ] Mobile Daten mit VPN: Nachschlagen klappt
- [ ] Flugmodus: schon nachgeschlagenes Wort kommt aus dem Speicher; neues Wort → „Server not reachable“ mit „Try again“
- [ ] Flugmodus: Verlauf bleibt sichtbar, ein Herausnehmen kommt nach dem Wiederverbinden am PC an

## 5. Translate
- [ ] Text tippen → Übersetzung nach kurzer Pause, „Detected: English“, „Google“ unten
- [ ] Auto: Deutsch → Englisch, alles andere → Deutsch (wie `>t`)
- [ ] Linker/rechter Sprachknopf öffnet „Translate from“ / „Translate to“ mit Auto und 12 Sprachen
- [ ] Tauschen: Übersetzung wird zum Text, Sprachen tauschen
- [ ] Mikrofon: Spracheingabe des Systems, Ergebnis steht im Textfeld
- [ ] Lautsprecher liest die Übersetzung in der Zielsprache, Kopieren legt sie in die Zwischenablage
- [ ] „Recent“ zeigt PC-Übersetzungen („DE → EN · notice period“), Antippen übersetzt erneut
- [ ] Übersetzung am Handy → nach einer Minute in `translations.json` am PC

## 6. Textauswahl in einer anderen App
- [ ] Wort markieren: „Look up“ und „Translate“ im Menü (dazu das alte „Translate (AI)“ der alten App)
- [ ] „Look up“ auf „wanderlust“: Popup unten „Dictionary · English“, Wort, „noun · IPA“, Bedeutung, „DE: …“
- [ ] Lautsprecher und Öffnen im Popup (öffnet den Eintrag in der App)
- [ ] „Look up“ auf einem ganzen Satz → Übersetzung statt Eintrag
- [ ] „Translate“ auf einem Satz: „Translate · EN → DE“, Übersetzung groß, Original darunter; Öffnen → Translate mit dem Text
- [ ] Antippen außerhalb schließt das Popup, die andere App bleibt wie sie war
- [ ] Text an Words teilen → Translate mit dem Text

## 6a. Convert (Shell vorher neu geladen: `convert` kann `rates`)
- [ ] Ohne PC-Verbindung (Flugmodus): `10 km mi` → „10 kilometres“, „6,213712 mi“, darunter m, yd, ft mit Kopieren
- [ ] `72 f c` → „72 °F“, „22,22222 °C“; `1/2 cup ml` → „118,2941 ml“; `3 h in min` → „180 min“; `255 in hex` → „ff hex“ (Chips unter „Try“)
- [ ] Gleiche Anfragen in `>conv` am PC: gleiche Zahlen
- [ ] Mit PC: `100 usd eur` → „100 US dollars“, „… €“, „Rate of today HH:MM“, darunter GBP, CHF, JPY; Wert wie `>conv 100 usd eur`
- [ ] Kopieren-Knopf einer Zeile / Tipp auf die große Zahl → Zahl in der Zwischenablage
- [ ] Danach Flugmodus, App neu starten: `100 usd eur` rechnet weiter mit den gemerkten Kursen
- [ ] Frische Installation ohne PC: `100 usd eur` → „No rates yet“; PC verbinden → Kurse kommen
- [ ] Shell noch nicht neu geladen: Kurse kommen trotzdem (über „1 eur“), Zeile „Rate of today …“

## 7. Widgets
- [ ] „Look up a word“ (4×1): Antippen öffnet Dictionary mit Tastatur im Suchfeld
- [ ] „Translate“ (4×1) mit Richtung („EN → DE“), nach einer neuen Übersetzung aktualisiert; Antippen öffnet Translate mit Tastatur
- [ ] Farben folgen dem Wallpaper
