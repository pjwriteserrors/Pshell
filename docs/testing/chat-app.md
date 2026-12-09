# Testliste: AI Chat

APK: `mobile/apps/chat/build/outputs/apk/debug/chat-debug.apk`
Abhaken mit `[x]`, bei Fehlern kurz notieren, was passiert ist.

Vorher (in dieser Reihenfolge):
1. Phone-Daemon auf **beiden** PCs (iseeu und cogi) neu starten, damit `chat.py` die neuen
   Aufrufe (`models` mit Claude Code/Codex, `pull`, `remove`, `send` mit `provider`) kennt
2. Shell auf beiden PCs neu laden: `quickshell ipc -c shell call shell reload`
3. Sync-Daemon neu starten, damit er `chats` übernimmt:
   `python3 ~/.config/quickshell/shell/scripts/sync/daemon.py stop` (die Shell startet ihn binnen 30 s neu)
4. `~/.cache/pshell/sync.log` zeigt Runden für `chats`
5. netcore läuft und ist mit beiden PCs verbunden; Plugin „AI chat“ ist auf beiden PCs an

## 1. Installieren und Start
- [ ] APK installiert, „AI Chat“ im Launcher (Sprechblase mit Funken), kein Anmelden
- [ ] Tabs Chats und Models unten, Farben wie die anderen Apps (Wallpaper)

## 2. Chats
- [ ] Die Chats aus dem Launcher (`>chats`) erscheinen mit Titel, „Modell · PC“ und Zeit („2 h“, „Mon“)
- [ ] Symbol: Bild-Chat mit Bild-Symbol, Chat mit Datei mit Dokument-Symbol, sonst Sprechblase
- [ ] Suche findet Titel und Text in Nachrichten
- [ ] „+ Chat“ öffnet einen neuen Chat mit dem Standardmodell, Tastatur ist offen
- [ ] Langes Drücken → „Delete …?“ → Chat verschwindet, binnen einer Minute auch aus `>chats` am PC

## 3. Chat
- [ ] Modell-Pille oben: „qwen2.5-coder 14B · iseeu“, grüner Punkt wenn der PC verbunden ist
- [ ] Frage senden → Antwort kommt Wort für Wort, Cursor am Ende, Stopp-Knopf statt Senden
- [ ] Stopp beendet die Antwort, der bisherige Text bleibt
- [ ] Gehirn-Knopf (Denken) an: bei einem Denk-Modell erst „Thinking“, danach „Thought for N s“, antippen klappt das Gedachte auf
- [ ] Blitz-Knopf (kurze Antworten) an: Antwort in 1–3 Sätzen
- [ ] Büroklammer: Bild anhängen → Modell, das Bilder sieht (llava), beschreibt es; Bild steht über der Frage
- [ ] Textdatei anhängen → Modell kennt den Inhalt; Chip mit Dateinamen an der Nachricht
- [ ] Stift unter eigener Nachricht → Text im Feld, ändern, Senden → alles danach fällt weg, neue Antwort
- [ ] Kopieren und Neu-fragen (Pfeil) unter der letzten Antwort
- [ ] Markdown: Code-Block, `Code`, **fett**, Listen werden lesbar dargestellt
- [ ] Während einer Antwort auf Chats zurück und wieder hinein: Antwort läuft weiter
- [ ] Menü (⋮) → „Delete chat“
- [ ] Chat am Handy → nach einer Minute in `>chats` am PC, Antworten vollständig
- [ ] Chat am PC weitergeführt → erscheint in der App (beim Öffnen oder nach einer Minute)
- [ ] Text an AI Chat teilen → neuer Chat mit dem Text im Feld; Bild teilen → Bild angehängt

## 4. Modell wählen
- [ ] Pille antippen → „Model“: je PC eine Karte (Symbol, Name, „RTX · 24 GB“ bzw. „CPU“)
- [ ] Zeilen: „qwen2.5-coder 14B“, „9.0 GB · loaded“, Standardmodell mit Marke „Default“, „sees images“ bei llava
- [ ] Gewähltes Modell hervorgehoben mit Haken
- [ ] Karte „Claude Code“ mit Opus/Sonnet/Haiku und dem PC (cogi), Karte „Codex“ mit „Default model · from Codex's config“ und den Modellen aus Codex
- [ ] Claude Code wählen, fragen → Antwort kommt (am PC kein Werkzeug: Frage „lies ~/.bashrc“ wird nicht ausgeführt)
- [ ] Codex wählen, fragen → Antwort kommt als Ganzes
- [ ] PC aus: Karte gedimmt mit „Wake“ → PC startet, Modelle erscheinen nach dem Hochfahren
- [ ] Chat eines ausgeschalteten PCs: Zeile „iseeu is off“ mit „Wake“

## 5. Models
- [ ] „Default for other apps“: Stern-Zeile = Standard, leerer Stern = Ersatz mit „… · when iseeu is off“
- [ ] Antippen → Auswahl, gewähltes Modell steht danach dort; Ersatz lässt sich mit „No fallback“ entfernen
- [ ] Standard am PC angekommen: `~/.local/state/pshell/ai-default.json` auf beiden PCs
- [ ] PC-Chips wechseln den PC; Zeile „Models · 22 GB … 148 GB free“ mit Balken
- [ ] „Install a model, e.g. gemma2:9b“ → `gemma2:2b` + Enter → Karte mit Prozent, „x of y GB · MB/s · min“
- [ ] Abbrechen (×) beendet die Installation
- [ ] Fertig → „gemma2 2B is installed“, Modell in der Liste und im Launcher (`>ollama`)
- [ ] Liste: „used now“ beim geladenen Modell, sonst „last used Nov 2“; Papierkorb → „Remove …?“ → weg

## 6. Standard und Ersatz
- [ ] Standard auf einem iseeu-Modell, Ersatz Claude auf cogi; iseeu aus → Ask AI und „+ Chat“ nehmen den Ersatz
- [ ] Beide PCs aus → Ask AI zeigt „iseeu is off“ mit „Wake“
- [ ] Am PC: `>ai` ohne eigenes Modell nutzt den Standard (bzw. Claude über `ai_run.py`)
- [ ] Todos-Kategorien und Mail-Assistent ohne eigene Wahl nutzen den Standard

## 7. Textauswahl „Ask AI“
- [ ] Text markieren in einer anderen App → „Ask AI“ im Menü
- [ ] Popup unten: „Ask AI · qwen2.5-coder 14B · iseeu“, Kopieren-Knopf
- [ ] Explain, Summarize, Improve wording, Reply draft: gewählter Knopf hervorgehoben, Antwort läuft ins Feld (Deutsch wie am PC)
- [ ] „Ask something else about it“ → eigene Frage zum Text
- [ ] Antwort antippen → App öffnet sie als neuen Chat (auch in `>chats`)
- [ ] Antippen außerhalb schließt das Popup, die andere App bleibt wie sie war
- [ ] Ohne Standardmodell: „No default model“ und „Choose“ → Models-Tab

## 8. Widget
- [ ] Widget „Ask AI“ (4×1): Funken, „Ask AI“, Chip mit dem Standardmodell („qwen2.5-coder“)
- [ ] Antippen → App mit neuem Chat, Tastatur offen, Standardmodell gewählt
- [ ] Standard ändern → Chip im Widget wechselt

## 9. Andere Apps
- [ ] `adb shell content call --uri content://dev.pshell.chat.ai --method default` wird verweigert (keine pshell-Berechtigung)
