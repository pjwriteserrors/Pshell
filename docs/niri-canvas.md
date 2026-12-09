# niri-canvas: Infinite Canvas als zweiter Modus in niri (Konzept)

Stand 2026-12-07. Grundlage: niri 26.04 (`8ed0da4`), DriftWM `main` (`3ecd349`,
2026-12-07). Noch kein Code.

## Ziel

Jeder **Monitor** kann zwischen dem bekannten Scrolling-Tiling und einem
**Canvas** umschalten: eine unendliche 2D-Fläche, auf der Fenster in ihrer
eigenen Größe liegen und der Bildschirm eine Kamera mit Pan und Zoom ist. Der
Wechsel ist eine Animation derselben Fenster: nichts schließt sich, nichts wird
neu gestartet, und Video, Musik und Spiele laufen weiter.

Auf der Canvas liegen **alle Workspaces des Monitors als Zeilen** untereinander
(Workspace 1 oben). Zurück im Tiling wird jede Zeile wieder ein Workspace:
Fenster nebeneinander werden Spalten, Fenster übereinander kommen auf einen
Workspace darunter. Gestapelte Fenster in einer Spalte sind im Alltag selten,
deshalb entsteht beim Rückweg nie eine Spalte mit mehreren Fenstern.

Die anderen Monitore bleiben dabei, wie sie sind.

Interaktive Visualisierung (offline): `docs/niri-canvas.html`.

Umgesetzt wird das als Fork von niri. Die Shell bindet den Modus wie jedes
andere Feature an.

## DriftWM: was wir übernehmen

DriftWM (Rust/Smithay, GPL-3.0-or-later wie niri, laut README „primarily built
with AI“, experimentell) ist ein reiner Canvas-Compositor ohne Workspaces und
ohne Tiling. Bewertet ist jedes Feature gegen dein Setup:

- Laptop mit Touchpad (natural scroll), am Dock mit 3 Monitoren, am PC eine
  LG UltraGear;
- viele schwebende Fenster (kitty, nemo, mpv, yazi, qView, PiP);
- eigener Alt-Tab-Switcher, Parking und Launcher in der Shell;
- Videos laufen nebenbei.

| DriftWM-Feature | Entscheidung | Warum / wie |
|---|---|---|
| Pan mit Momentum („drift“), Zoom per Pinch/Scroll | **übernehmen** | Kern des Modus; dein Touchpad mit natural scroll passt. Zoom nur heraus (max 1.0) wie bei DriftWM: Fenster bleiben scharf. |
| `interact_min` (unter z. B. 0.5 Zoom sind Fenster nicht bedienbar, ein Klick zoomt hin) | **übernehmen** | Verhindert Fehlklicks in verkleinerte Fenster. |
| Snapping, implizite Cluster (angedockte Fenster bewegen sich gemeinsam) | **übernehmen**, zentral | Ein Cluster ist das Gegenstück zur niri-Spalte bzw. Spaltengruppe. Darauf baut der Übergang (siehe unten). |
| Richtungsnavigation zum nächsten Fenster | **übernehmen** | Liegt auf deinen bestehenden `Mod+H/J/K/L` und Pfeiltasten. |
| Zoom-to-fit (alles / nur Cluster) | **übernehmen** | Ersetzt im Canvas `Mod+O`. |
| Fit window (Maximieren mit Wiederherstellen), Fill free space | **übernehmen** | Entspricht `Mod+F` / `Mod+Ctrl+F`; dein `toggle-float-max.sh` wird im Canvas überflüssig. |
| `pinned_to_screen` (Fenster ignoriert Pan/Zoom) | **übernehmen**, früh | mpv und Picture-in-Picture bleiben beim Pannen stehen. Im Canvas ersetzt es das „Floating“ (`Mod+V`). |
| Edge-Pan beim Ziehen eines Fensters | **übernehmen** | Ohne ihn lassen sich Fenster nicht weit verschieben. |
| Bookmarks (benannte Kamerapositionen) | **übernehmen**, pro Monitor | Wird in der Shell angezeigt (Bar, Launcher), nicht über `ext-workspace`. |
| Home-Toggle (Ursprung und zurück) | übernehmen, klein | Fällt mit Bookmarks fast gratis ab. |
| MRU-Alt-Tab | **nicht** | Gibt es schon in der Shell (Switcher). Fokus per IPC lässt die Kamera hinfahren. |
| Eine Canvas über alle Monitore (Monitore = Kameras) | **nicht** | Jeder Monitor hat seine eigene Canvas (siehe Multi-Monitor). |
| Window suspend / Session restore | **später, in der Shell** | Verwandt mit Parking. Siehe Shell-Anbindung. |
| Unendlicher Hintergrund (Shader, Kacheln, Gigapixel) | **später, optional** | Würde den Shell-Wallpaper ersetzen; erst nach dem Kern. |
| Widgets auf der Canvas | **nicht** | Die Shell lebt im Layer-Shell und bleibt am Bildschirm. |
| Eigene Deko, Blur, Hot Corners, Titelleisten | **nicht** | niri hat Rahmen, Schatten und Hot Corner selbst. |
| Touchscreen-Gesten | **nicht** | Kein Touchscreen im Setup. |

Code: Beide Projekte stehen unter GPL-3.0-or-later, also darf übernommen
werden. In Frage kommen `layout/snap.rs`, `layout/cluster.rs`,
`state/navigation.rs`, `state/viewport_animation.rs` (Momentum) und
`layout/fill.rs`. Sie werden aber auf niris Typen umgeschrieben und gründlich
geprüft, nicht kopiert: DriftWM ist experimentell und KI-generiert.

## Architektur im Fork

### Wo es in niri andockt

`Monitor` (`src/layout/monitor.rs`) hält die Workspaces des Outputs, jeder
`Workspace` (`src/layout/workspace.rs`) zwei Räume: `scrolling:
ScrollingSpace` und `floating: FloatingSpace`. Die Canvas sitzt eine Ebene
höher, am Monitor:

```
Monitor
├── workspaces: Vec<Workspace>    (unverändert; je ScrollingSpace + FloatingSpace)
├── canvas:     CanvasSpace       (neu, eine pro Monitor)
└── mode:       Tiling | Canvas | Transition { from, to, progress }
```

Im Canvas-Modus sind die Workspaces des Monitors leer (bis auf den einen, den
niri immer braucht). Alle Tiles liegen in der `CanvasSpace`. Workspace-
Aktionen (`focus-workspace-*`, `move-column-to-workspace`) sind dort
abgeschaltet oder werden umgedeutet: „Workspace n“ heißt dann „Kamera auf
Zeile n“.

Andere Monitore sind nicht betroffen. Fenster, die per
`move-column-to-monitor-*` auf einen Canvas-Monitor kommen, landen in seiner
Canvas neben dem fokussierten Fenster.

`CanvasSpace` (neue Datei `src/layout/canvas.rs`) baut auf dem Code von
`FloatingSpace` auf, denn der hält schon `Tile`s mit freien Positionen,
Stapelreihenfolge, Resize und Close-Animationen. Die Unterschiede:

- Positionen in Weltkoordinaten **ohne** `clamp_within_working_area`;
- eine `Camera { pos, zoom, velocity, animation }`;
- Cluster-Infos (aus der Snap-Logik abgeleitet, nicht gespeichert);
- Fenster mit `pinned_to_screen` als eigene Liste, die in Bildschirm-
  koordinaten gezeichnet wird.

Die Tiles wandern beim Umschalten zwischen den Räumen; es gibt nie zwei Kopien
eines Fensters.

### Rendering und Zoom

- niri zeichnet Workspaces in der Übersicht schon verkleinert
  (`overview_zoom`, Rescale-Elemente in `monitor.rs`) und rechnet die Eingabe
  dort zurück. Der Canvas-Zoom nutzt denselben Weg, nur pro Monitor und
  stufenlos.
- Clients merken vom Zoom nichts: keine neue Größe, keine neue Skalierung. Das
  macht DriftWM genauso, und es vermeidet Neuzeichnen bei jedem Zoomschritt.
- Nur sichtbare Tiles werden gezeichnet (Culling gegen den Kamera-
  ausschnitt). Das ist wichtig bei weit herausgezoomter Canvas mit vielen
  Fenstern.

### Eingabe

- Hit-Testing: Bildschirm → Welt = `screen / zoom + camera`. Unter
  `interact_min` treffen Klicks nur „das Fenster“, nicht seinen Inhalt.
- niri reicht Pinch-Gesten heute nur an Clients durch (`on_gesture_pinch_*`
  in `src/input/mod.rs`). Im Canvas-Modus fängt der Fork sie ab, wenn sie auf
  der freien Fläche beginnen oder mit Mod gehalten werden.
- 3-Finger-Swipe bewegt heute Spalten bzw. Workspaces. Im Canvas pannt er in
  beide Achsen, mit Momentum.

### Konfiguration (KDL, im Stil von niri)

```kdl
layout {
    canvas {
        zoom-step 1.1
        min-zoom 0.05
        interact-min 0.5
        drift 0.5
        snap { gap 12; distance 24; break-force 32; }
        edge-pan { zone 100; }
    }
}

output "HP Inc. HP Z24i G2 6CM7330ZS9" {
    default-mode "canvas"
}

window-rule {
    match app-id="mpv"
    match app-id="firefox$" title="^Picture-in-Picture$"
    canvas-pinned-to-screen true
}
```

### IPC (`niri-ipc`)

- Actions: `toggle-canvas [output]`, `set-output-mode`, `canvas-pan`, `canvas-zoom`,
  `canvas-zoom-to-fit [cluster]`, `canvas-center-window`, `canvas-bookmark-set|jump`,
  `canvas-move-window --x --y` (Welt), `toggle-pinned-to-screen`.
- Daten: `Output` bekommt `mode` und `camera { x, y, zoom }`; das Layout
  eines `Window` bekommt `canvas_pos` und `pinned_to_screen`.
- Events: `OutputModeChanged`, `CanvasCameraChanged` (gedrosselt, z. B.
  30 Hz, nur bei Abonnenten), Fenster-Layout-Änderungen wie bisher.

## Der Übergang

Das ist der Teil, der sich „smooth“ anfühlen muss. Grundsatz: **Im ersten
Frame des neuen Modus steht jedes Fenster genau dort, wo es vorher war.** Erst
danach bewegt sich etwas.

### Tiling → Canvas

1. Die Weltposition jedes Tiles ist seine aktuelle Bildschirmposition. Das gilt
   für alle Workspaces des Monitors: Workspace n liegt wie im Tiling um
   n × (Höhe + Abstand) unter dem ersten, mit seinem eigenen Scroll-Offset.
   Die Kamera steht auf dem aktiven Workspace, Zoom 1.0. Visuell ändert sich
   nichts.
2. Spalten liegen mit `gap` nebeneinander, die Workspaces mit Abstand
   untereinander. Damit ergeben sich die Cluster von selbst aus der
   Snap-Logik: jeder Workspace wird ein Cluster.
3. Schwebende Fenster werden Canvas-Fenster an ihrer Position. Ein Merker hält
   fest, dass sie vorher geschwebt haben. `pinned_to_screen`-Fenster (mpv,
   PiP) bleiben am Bildschirm.
4. Gestapelte und Tabbed-Spalten: Die Fenster liegen untereinander bzw. als
   Stapel an derselben Stelle (offene Frage, siehe unten).
5. Danach fährt die Kamera auf Zoom-to-fit über alle Zeilen, als Animation
   (niris Spring/Easing-Config), sodass man den Wechsel sieht.

### Canvas → Tiling

1. **Unverändert zurück:** Hat sich seit dem letzten Wechsel nichts an
   Positionen und Größen geändert, kommt der gespeicherte Tiling-Zustand exakt
   wieder: Workspaces, Spalten, Breiten, Scroll-Offsets, Tabs, Floating.
2. **Sonst Workspaces ableiten:**
   - Fenster nach y sortieren und zu Zeilen gruppieren: Ein Fenster gehört zu
     einer Zeile, wenn es sich vertikal mindestens zur Hälfte mit ihr
     überlappt **und** keinem Fenster der Zeile in x im Weg steht. Sonst
     beginnt es eine neue Zeile.
   - Zeilen nach y sortieren: Zeile 1 = Workspace 1 und so weiter. Darunter
     kommt wie immer ein leerer Workspace. Leere Workspaces dazwischen fallen
     weg; fehlende legt niri an.
   - Innerhalb einer Zeile Fenster nach x sortieren: jedes wird eine eigene
     Spalte. Spaltenbreite = bisherige Pixelbreite (`fixed`) oder aufs
     nächste Preset gerundet (offen).
   - Benannte Workspaces behalten ihren Namen, wenn ihre Fenster noch
     überwiegend in derselben Zeile liegen.
   - Fenster, die vorher geschwebt haben, und `pinned_to_screen`-Fenster
     schweben wieder, auf dem aktiven Workspace.
3. Aktiv wird der Workspace mit dem fokussierten Fenster. Sein Scroll-Offset
   hält das Fenster an seiner aktuellen x-Position.
4. Jedes Tile animiert von seinem Canvas-Rechteck (mit Zoom) an seinen Platz.
   Fenster anderer Workspaces gleiten dabei aus dem Bild nach oben/unten.
   niri hat dafür Move- und Resize-Animationen pro Tile (inklusive
   Snapshot-Crossfade, während der Client neu zeichnet).

### Was gemerkt wird

Pro Monitor und Fenster beide Zustände: die letzte Canvas-Position und den
letzten Tiling-Platz. Zwei Wechsel hintereinander ergeben so wieder das
Ausgangslayout. Neue Fenster im Canvas-Modus bekommen beim Wechsel ins Tiling
einen Platz nach ihrer Position.

## Bedienung

Gleiche Tasten, Bedeutung je nach Modus. So bleibt das Muskelgedächtnis.

| Taste (heute) | Tiling | Canvas |
|---|---|---|
| neu: `Mod+Z` | → Canvas | → Tiling |
| `Mod+H/J/K/L`, Pfeile | Spalte/Fenster fokussieren | nächstes Fenster in Richtung, Kamera folgt |
| `Mod+Ctrl+H/J/K/L` | Spalte/Fenster verschieben | Fenster zum nächsten Snap-Punkt |
| `Mod+F` | `maximize-column` | Fit window (wieder drücken: zurück) |
| `Mod+Ctrl+F` | auf freie Breite | Fill free space |
| `Mod+Shift+F` | Vollbild | Vollbild |
| `Mod+G` / `Mod+Ctrl+G` | Spalte / sichtbare Spalten zentrieren | Fenster zentrieren / Zoom-to-fit Cluster |
| `Mod+O` | niri-Übersicht | Zoom-to-fit; zweimal: niri-Übersicht |
| `Mod+V` | schweben an/aus | an den Bildschirm pinnen an/aus |
| `Mod+R`, `Mod+Minus/Equal` | Breite | Fensterbreite (gleiche Presets) |
| `Mod+W` | Tabs | — (offen) |
| `Mod+MouseForward` | `toggle-float-max.sh` | Fit window |
| 3-Finger-Swipe | Spalten / Workspaces | Pan (2D, Momentum) |
| 2-Finger-Pinch | — | Zoom |
| 4-Finger-Pinch | → Canvas (Geste) | → Tiling (Geste) |

### Maus auf der Canvas: alles mit Mod

Auf der Canvas wird alles mit `Mod` + Maus bewegt, keine zweite Taste.
Ohne `Mod` gehen Klick, Ziehen und Rad an die App. Einzige Ausnahme: Ein Klick
unter 50 % Zoom fokussiert das Fenster und fliegt hin, statt in die App zu
gehen.

| Maus | Tiling | Canvas |
|---|---|---|
| `Mod`+LMB-Ziehen auf Fenster | Fenster ziehen | Fenster ziehen, bei jedem Zoom (Snap, Edge-Pan; Kamera bleibt stehen) |
| `Mod`+LMB-Ziehen auf freier Fläche | — | Pan, kurzer Schwung (kein Schwung, wenn vor dem Loslassen angehalten) |
| `Mod`+RMB-Ziehen auf Fenster | Größe | Größe |
| `Mod+Wheel` | Workspace hoch/runter | Zoom am Cursor (Workspaces sind hier Zeilen; `Mod+U/I` fährt sie an) |
| `Mod`+MMB-Ziehen hoch/runter | → Canvas (Geste) | → Tiling (Geste) |
| `Mod`+Doppelklick | — | auf Fenster: in die Bildmitte, Zoom bleibt; auf freier Fläche: alles zeigen; auf Inselname: umbenennen |
| `Mod`+Maus-Zurück/Vor | Fenster schließen / `toggle-float-max.sh` (heute) | Kamera zurück/vor |

`Mod+1–9` und `Mod+U/I` fahren im Canvas die Kamera auf Zeile n bzw. die
Zeile darüber/darunter. Bookmarks: `Mod+Alt+1–4` springen,
`Mod+Alt+Shift+1–4` speichern.

## Shell-Anbindung

- **`core/services/Niri.qml`:** liest `mode`, `camera`, `canvas_pos`,
  `pinned_to_screen` aus dem Event-Stream. Alle Views bekommen das über den
  einen Stream, der schon da ist.
- **Bar / Workspaces:** Symbol für den Modus pro Monitor; Klick schaltet um.
  Im Canvas zeigen die Workspace-Punkte die Zeilen, ein Klick fährt hin.
  Bookmarks als Untereinträge.
- **Minimap:** neues Overlay (Layer-Shell, pro Monitor). Es zeigt Fenster als
  Rechtecke und den Kameraausschnitt; Ziehen pannt, Klick fokussiert.
  Erscheint beim Pannen/Zoomen und blendet aus. Bilder der Fenster kommen auf
  Wunsch aus `scripts/window_shots.py`, das der Switcher schon nutzt.
- **Switcher (Alt+Tab):** unverändert. Er fokussiert per IPC, und der Fork
  fährt die Kamera zum Fenster. In der Vorschau steht beim Fenster, ob es auf
  einer Canvas liegt.
- **Launcher:** Treffer „Canvas umschalten“, die Bookmarks des aktuellen
  Workspaces, und Fenster-Treffer fahren die Kamera hin.
- **Parking:** Parking erkennt heute ein Ablegen am rechten Bildschirmrand
  während niris interaktivem Move. Auf der Canvas pannt derselbe Rand
  (Edge-Pan). Vorschlag: Parking dort nur mit gehaltenem Shift beim
  Loslassen, oder über die Minimap. Entscheidung offen.
- **niri-Einstellungen (`NiriSettings`, `scripts/niri_settings.py`):** eine
  Seite „Canvas“ für `layout.canvas` (Snap-Abstand, Drift, Zoom-Schritt), der
  Standardmodus pro benanntem Workspace.
- **Keybinds-Seite:** die neuen Actions erscheinen dort automatisch, sobald der
  Fork sie hat (Liste der Actions prüfen).
- **Szenen (später, mit pcore):** Canvas-Layouts eines Workspaces als „Szene“
  speichern: welche Apps, wo, mit welcher Kamera und welchen Bookmarks. Die
  Shell stellt sie nach einem niri-Neustart wieder her, indem sie die Apps
  startet und per `canvas-move-window` platziert. Liegen Szenen auf pcore,
  lassen sie sich vom Handy oder der Web-UI aus öffnen („Coding-Szene am PC
  öffnen“), und am Laptop und PC gibt es dieselben.
- **Teams, Games, Streams:** Vollbild und `pinned_to_screen` decken sie ab;
  sonst ändert sich nichts. Spiele laufen meist ohnehin auf eigenen
  Workspaces im Tiling-Modus.

## Wann sich Canvas lohnt (Canvas-Regel)

Die Shell misst pro Monitor, ob die Fenster, mit denen du gerade arbeitest,
zusammen auf den Bildschirm passen. Sie schlägt dann vor umzuschalten oder
schaltet selbst. Der niri-Fork braucht dafür nichts Neues: alles kommt aus dem
Event-Stream, den `Niri.qml` schon hat (Fokus, Fenster-Layouts, Übersicht,
Vollbild).

### Arbeitsset und R

- **Arbeitsset:** Fenster des Monitors, die in den letzten 5 Minuten
  mindestens zweimal fokussiert wurden oder zusammen mindestens 20 s im Fokus
  waren, plus das fokussierte Fenster.
- **R** = Summe der Fensterflächen des Arbeitssets ÷ nutzbare Fläche des
  Monitors (ohne Bar).

| R | Bedeutung | Modus |
|---|---|---|
| ≤ 1 | Das Arbeitsset passt nebeneinander | Tiling |
| 1 bis 4 | Passt nicht auf einen Bildschirm, bei 50 % Zoom aber noch lesbar | **Canvas** |
| > 4 | Auch herausgezoomt zu viel | Tiling, aufteilen |

Die 4 ergibt sich aus `interact-min 0.5`: Bei halbem Zoom passt die vierfache
Fläche auf den Bildschirm. Die untere Grenze 1 ist die Startschwelle; sie
wird gelernt (siehe unten). Weil R pro Monitor gerechnet wird, kippt der
kleinere Laptop-Bildschirm bei denselben Fenstern früher.

### Signale

Ein großes Arbeitsset allein reicht nicht, es muss auch Wege kosten:

| Signal | Schwelle | Quelle |
|---|---|---|
| Pendeln: Fokuswechsel, bei dem das vorige oder das neue Fenster zu weniger als der Hälfte sichtbar war | ≥ 6 in 3 min | Fokus-Events, Fenster-Layouts |
| Übersicht geöffnet (`Mod+O`) | ≥ 3 in 5 min | Overview-Events |
| Schwebe-Chaos: sich überlappende schwebende Fenster | ≥ 3 | Fenster-Layouts |

### Wann vorgeschlagen wird

- **→ Canvas:** R liegt im Band **und** mindestens ein Signal ist erfüllt,
  ununterbrochen seit 2 Minuten.
- **→ Tiling:** Eine dieser Bedingungen trifft zu:
  - R ≤ Schwelle seit 5 Minuten;
  - ein einziges Fenster ist seit 10 Minuten im Fokus (sofort);
  - ein Fenster ist im Vollbild (Spiel, Video; sofort).
- Die unterschiedlichen Zeiten für hin und zurück verhindern, dass der
  Vorschlag flackert.

### Stufen (pro Monitor, Canvas-Seite der niri-Einstellungen)

1. **Aus**
2. **Vorschlagen** (Standard): Das Modus-Symbol des Monitors in der Bar
   leuchtet; ein Klick schaltet um. Kein Toast, kein Text.
3. **Automatisch:** Schaltet selbst, aber nicht:
   - bei Vollbild oder laufendem Spiel;
   - während ein Fenster gezogen wird;
   - während getippt wird (letzte 3 s);
   - in den 15 Minuten nach einem manuellen Umschalten.

### Lernen

- Jedes **manuelle** Umschalten ins Canvas speichert R in diesem Moment.
  Ab 10 Einträgen ist die untere Schwelle der Median davon (begrenzt auf
  0,8–2,5).
- Ein Vorschlag, der 2 Minuten lang ignoriert wird, hebt die Schwelle um 15 %
  an und erlischt.
- Gespeichert in `canvas-rule.json` im Shell-State, pro Monitor (nach
  Monitorname, also gleich für den Laptop am Dock und unterwegs).

### Wo es lebt

- `core/services/CanvasRule.qml`: Arbeitsset, R, Signale, Zeiten, Lernen. Es
  liest `Niri.qml` und ruft `niri msg action toggle-canvas <output>`.
- Bar: Leuchten am Modus-Symbol.
- niri-Einstellungen: Stufe pro Monitor und die gelernte Schwelle mit
  „zurücksetzen“.
- Die Visualisierung (`docs/niri-canvas.html`) hat ein Messgerät pro Monitor
  mit denselben Regeln im Zeitraffer (1 s Demo = 10 s echt).

## Erweiterungen

Alles hier ist in `docs/niri-canvas.html` nachgebaut und steht dort in der
Testliste. **Fork** = im niri-Fork, **Shell** = in der Shell.

### Übergang

- **Übergang mit Fortschritt (Fork):** Jeder Wechsel ist ein Plan, der jedem
  Fenster für einen Fortschritt 0…1 ein Rechteck gibt. Der Knopf spielt ihn
  zeitlich ab, die Geste treibt ihn direkt. Abbrechen heißt: Fortschritt
  zurück auf 0.
- **Geste (Fork):** 4-Finger-Pinch oder `Mod`+MMB-Ziehen startet den Wechsel
  und folgt den Fingern. Beim Loslassen entscheiden Schwung und Fortschritt
  (> 50 %), wohin es kippt; zurückziehen bricht ab. Technik wie niris
  Workspace-Swipe (`gesture_swipe`, Geschwindigkeit aus den letzten Events).
- **Versetzter Übergang (Fork):** Jedes Fenster startet etwas später als das
  vorige: insgesamt höchstens 35 % der Dauer. Die Reihenfolge ist zeilenweise
  von links nach rechts bzw. nach dem Ziel im Tiling.

### Darstellung

- **Semantischer Zoom (Fork):** Unter 50 % Zoom bekommt jedes Fenster ein
  großes App-Icon und den Titel als Overlay. Unter 25 % wird es eine Karte
  in App-Farbe mit Icon, Titel und Status. Den Status liefert die Shell per
  IPC (`set-window-status <id> <text>`): Teams ungelesen, Agent arbeitet/fertig,
  Spotify spielt.
- **Inseln (Fork + Shell):** Fenster, die aneinander kleben (Abstand ≤ Snap-
  Abstand an einer Kante und Überlappung auf der anderen Achse), bilden eine
  Insel. Sie wird als weiche Fläche in der Farbe der häufigsten App-Kategorie
  gezeichnet, mit Namen darüber.
  - Name: Die Shell schlägt einen aus den Kategorien vor (Coding, Recherche,
    Kommunikation, Medien, Dateien, Design).
  - Umbenennen per `Mod`+Doppelklick auf ihr Namensschild.
  - Ein Name bleibt erhalten, solange mindestens die Hälfte der Fenster
    dieselbe ist.
- **Spotlight (Fork):** Liegt der Fokus in einer Insel, werden Fenster
  außerhalb entsättigt und abgedunkelt.
- **Parallax (Fork):** Der Hintergrund hat drei Ebenen mit 0,12×, 0,25× und
  0,6× der Kamerabewegung. Das Wallpaper aus dem Theme ist die hinterste
  Ebene.

### Navigation

- **Kamera zurück/vor (Fork):** `Mod`+Maus-Zurück/Vor, auf der Tastatur
  `Mod+Alt+←/→`. Gemerkt werden Sprünge
  (Hinfliegen, Zoom-to-fit, Suche, Handy) und weite Pans (mehr als eine halbe
  Bildschirmbreite), bis zu 30 Einträge.
- **Suche auf der Canvas (Shell):** Tippen im Launcher zoomt die Canvas-
  Monitore heraus, Treffer leuchten, der Rest tritt zurück. Enter fliegt zum
  Treffer und legt den Ort davor in den Kamera-Verlauf. Esc stellt die
  Ansicht wieder her.

### Fenster

- **Platzierung (Shell + Fork):** Ein neues Fenster öffnet neben dem
  fokussierten, in der Reihenfolge rechts → unten → links → oben, an der
  ersten freien Stelle. Im Tiling kommt es als Spalte rechts daneben.
  - Wird eine App auf der Canvas geschlossen, merkt sich die Shell die Stelle
    und öffnet die App beim nächsten Mal dort, wenn sie frei ist.
  - Agent-Terminals öffnen neben dem Editor bzw. der Insel ihres Projekts. Die
    Zuordnung kommt über das Arbeitsverzeichnis.

### Ökosystem

- **Handy (Shell + pcore):** pcore bekommt pro Monitor die Fenster-Rechtecke,
  Inseln und die Kamera, gedrosselt auf etwa 2 Hz. Das Handy zeigt daraus die
  Minimap.
  - Antippen eines Fensters fokussiert es und fliegt hin. Antippen der freien
    Fläche fährt die Kamera dorthin.
  - Auf einem Tiling-Monitor wählt ein Tipp das Fenster oder den Workspace.
- **Verlauf (Shell):** Alle paar Minuten (Demo: alle 4 s) speichert die Shell
  einen Stand: Positionen und Kamera, bis zu 40 Stände. Ein Regler
  spult zurück; ganz rechts ist wieder jetzt. Gespeicherte Stände sind die
  Grundlage für Szenen in pcore.

## Multi-Monitor

- Jeder Monitor hat seine eigene Canvas und schaltet für sich um. Laptop,
  HP links und HP rechts können also gleichzeitig verschiedene Modi haben.
- Fenster zwischen Monitoren verschieben wie heute (`move-column-to-monitor-*`
  bewegt im Canvas ein Fenster bzw. einen Cluster).
- Wird ein Monitor im Canvas-Modus abgesteckt, wandern seine Fenster wie bei
  niri üblich auf einen anderen Monitor. Vorher werden sie per „Workspaces
  ableiten“ in Workspaces umgewandelt.
- Eine gemeinsame Canvas über alle Monitore (DriftWM-Modell) ist bewusst
  nicht vorgesehen.

## Fork-Strategie

- Repo `~/src/niri-canvas`: Branch `canvas` auf dem niri-Release-Tag. Bei
  jedem niri-Release wird rebased.
- Den Diff klein und abgegrenzt halten: Neues in eigene Dateien
  (`layout/canvas.rs`, `layout/canvas/{camera,snap,cluster,nav}.rs`). In
  `workspace.rs`, `monitor.rs`, `input/mod.rs` und `niri-ipc` nur Hooks.
  Ohne `mode canvas` verhält sich alles wie upstream.
- Tests: niri hat randomisierte Layout-Tests (`src/layout/tests.rs`, Operationen
  per proptest). Dort kommen die Canvas-Operationen und das Umschalten dazu,
  mit der Invariante „Hin und zurück ohne Änderung ergibt das gleiche Layout“.
- Ausprobieren nur verschachtelt (niri im niri-Fenster) mit eigenem `HOME`
  nach dem Muster in `CLAUDE.md`. Erst eine fertige Phase wird gebaut und
  installiert.
- Installation: `system/install-niri-canvas.sh` holt niri v26.04 nach
  `~/src/niri-canvas` (oder nimmt `$NIRI_CANVAS_SRC`), spielt
  `system/niri-canvas/niri-canvas.patch` ein, baut gedrosselt (6 GB, `-j 4`,
  `nice`) und legt `~/.local/bin/niri` ab. Ein Drop-in
  `~/.config/systemd/user/niri.service.d/canvas.conf` startet ab dem nächsten
  Login diesen niri, mit `~/.local/bin` vorn im PATH, damit die Shell für
  `niri msg` die CLI des Forks nimmt. Das Paket `niri` bleibt unverändert.
  Mod+Z (`toggle-canvas`) schreibt `add-binds.py` erst kurz vor dem Start in
  `keybinds.kdl`, weil upstream-niri die Aktion ablehnt und dann die ganze
  Config verwirft. `--remove` nimmt Drop-in und Taste wieder heraus.
- Patch erneuern: im Fork `git add -N` für neue Dateien, dann
  `git diff v26.04 -- . ':!proptest-regressions' > system/niri-canvas/niri-canvas.patch`.

## Phasen

| Phase | Inhalt | Fertig, wenn |
|---|---|---|
| 0 Spike | `CanvasSpace` pro Monitor aus `FloatingSpace`-Code, ohne Clamp, Kamera nur Pan per Tastatur, Umschalten ohne Animation | Hin und zurück verliert keine Fenster, Zeilen ⇄ Workspaces stimmen |
| 1 Kamera | Zoom (Rendering + Eingabe), Momentum, Touchpad-Pan und -Pinch, `interact_min`, Kamera zurück/vor | flüssig mit 20 Fenstern auf dem Laptop |
| 2 Übergang | Plan mit Fortschritt 0…1, versetzt, Geste mit Abbruch, Zustand merken, Floating/Tabs | Wechsel ohne Sprung im ersten Frame, Geste bricht sauber ab |
| 3 Canvas-Werkzeuge | Snap, Cluster, Richtungsnavigation, Fit, Fill, Edge-Pan, `pinned_to_screen` | Alltag im Canvas ohne Maus-Gefummel |
| 4 Stil | Semantischer Zoom, Inseln, Spotlight, Parallax | herausgezoomt lesbar, Inseln stabil beim Verschieben |
| 5 Shell | IPC, Niri.qml, Bar, Minimap, Launcher-Suche, Einstellungsseite, Canvas-Regel, Platzierung, Agents-Status | alles aus der Shell bedienbar, Vorschläge treffen |
| 6 pcore | Handy-Minimap, Verlauf, Szenen, Lesezeichen | vom Handy steuerbar, Stand von gestern wiederherstellbar |

### Stand der Umsetzung

Fork in `~/src/niri-canvas`, Branch `canvas` auf niri 26.04, noch nicht installiert.
Gebaut und getestet nur gedrosselt (`systemd-run --user --scope -p MemoryMax=6G`,
`-j 4`) und mit den Layout-Tests ohne Bildschirm.

- **Phase 0:** `toggle-canvas`, Zeilen ⇄ Workspaces, exakte Rückkehr ohne
  Änderung, Workspace hoch/runter schwenkt, Fenster eine Zeile verschieben,
  Vollbild auf der Canvas.
- **Phase 1:** Zoom 10–100 % (Rendering und Treffer), `Mod`+Rad zoomt am
  Cursor, 2-Finger-Pinch zoomt, `Mod`+LMB auf freier Fläche und 3 Finger
  pannen mit kurzem Schwung, `Mod`+LMB auf einem Fenster zieht es bei jedem Zoom, Aktionen
  `canvas-zoom-in/out/reset/fit` und `canvas-camera-back/forward`.
- **Phase 2:** Umschalten ins Canvas fährt danach auf „alles zeigen“; zurück
  gleitet erst auf 100 % um das fokussierte Fenster, dann gleitet jedes Fenster
  an seinen Tiling-Platz (zweites Umschalten währenddessen: sofort). Geste per
  `Mod`+MMB (hoch = Canvas, auf der Canvas runter = Tiling) und
  4-Finger-Pinch, Abbruch unter 50 % mit Schwung. Gemerkte Canvas: Ist das
  Tiling seit dem letzten Verlassen gleich, kommt die alte Canvas samt Kamera
  zurück. Auf der Canvas werden Workspace-Befehle zu Zeilen: Wechseln schwenkt,
  Verschieben legt das Fenster in die Zeile, Workspaces umsortieren geht nicht.
- **Phase 3:** Auf der Canvas belegen die bestehenden Aktionen neu:
  Fokus-Richtungen wählen das nächste Fenster in Blickrichtung (Querabstand
  zählt doppelt); Spalte verschieben dockt an den Nachbarn bzw. springt an
  ihm vorbei, ohne zu überlappen; `maximize-column` = Fit window (nochmal:
  zurück); `expand-column-to-available-width` = freien Platz füllen;
  `center-column` = Kamera aufs Fenster; `center-visible-columns` = Gruppe
  zeigen; `toggle-overview` = erst alles zeigen, dann Übersicht;
  `toggle-window-floating` = an den Bildschirm pinnen. Ablegen nach
  `Mod`+Ziehen rastet ein (16 px), Ziehen an den Rand schwenkt die Kamera.
- **Phase 4:** Inseln (Gruppen ab zwei angedockten Fenstern) als weiche,
  getönte Fläche, Name per `canvas-name-island <name>`, bleibt solange die
  Hälfte der Fenster zusammen ist; Spotlight dunkelt Fenster außerhalb der
  fokussierten Insel ab (×0,55); unter 50 % Titelband, unter 25 % Karte in
  App-Farbe mit Titel und Status (`canvas-set-window-status --id <id>
  <text>`); Parallax: das Wallpaper (Background-Layer) folgt der Kamera mit
  0,12×, läuft bei 4 % der Bildschirmgröße sanft aus und wird nur so weit
  vergrößert, dass kein Rand sichtbar wird.
- **Phase 5 (Fork):** Event `CanvasesChanged` und `niri msg canvases`
  (Ausgang, Zoom, Kamera, Fenster, Inseln; beim Bewegen höchstens alle
  100 ms, die Endlage immer), `toggle-canvas --output <name>`.
- **Phase 5 (Shell):** `NiriCanvas.qml` (nicht `Canvas`, das ist ein
  QtQuick-Typ) liest den Stream und schaltet; `CanvasRule.qml` mit
  Arbeitsset, R, Signalen, Stufen, Lernen (`canvas-rule.json`); Modus-Symbol
  je Monitor in der Workspace-Kapsel der Bar (Klick schaltet, leuchtet bei
  Vorschlag); Minimap unten rechts beim Bewegen der Kamera (Klick fokussiert);
  Launcher `>canvas`, `>island <Name>`; Einstellungsseite „Canvas“;
  Agent-Status („Claude working/done“) als Fensterstatus; IPC-Ziel `canvas`
  (`toggle`, `island`, `status`, `level`, `state`). Plugin „canvas“; ohne
  den Fork bleibt alles unsichtbar.
- **Phase 6 (Fork):** `canvas-move-window --id <id> --x --y [--width --height]`
  setzt ein Fenster an eine Stelle der Canvas, `canvas-set-camera [--output] --x --y
  [--zoom]` fährt die Kamera hin (der Ort davor kommt in „Kamera zurück“),
  `canvas-name-island --window <id> <Name>` benennt die Insel eines bestimmten Fensters.
- **Phase 6 (Shell, `CanvasStore.qml`):** Verlauf: alle 5 Minuten ein Stand aller
  Canvases, wenn sich etwas geändert hat (die neuesten 40, ältere: der letzte jedes
  Tages für 14 Tage), in `canvas-store.json`. Wiederherstellen ordnet die Fenster zu
  (gleiche ID, sonst gleiche App mit dem ähnlichsten Titel), holt sie vom anderen
  Monitor, setzt Stelle, Größe, Kamera und Inselnamen; ein Tiling-Monitor wird dafür
  erst zur Canvas. Szenen: benannte Stände; Öffnen startet fehlende Apps über ihren
  Desktop-Eintrag und setzt ihre Fenster, sobald sie erscheinen (30 s). Lesezeichen:
  Kameraorte. Einstellungsseite: Verlaufsregler mit Vorschau und „Restore“, Szenen
  (speichern, öffnen, löschen), Lesezeichen. Launcher `>scene <Name>` und `>mark
  <Name>` (öffnen bzw. springen, sonst speichern). IPC `canvas`: `record`,
  `restore <index>`, `scene <Name>`, `mark <Name>`.
- **Phase 6 (pcore + Handy):** `pshell_core/canvas.py` (docs/core.md „Canvas“): die
  Shell meldet ihre Monitore (höchstens 2 Hz) und spiegelt den Verlauf, Szenen liegen
  pro Mitglied auf pcore (offline gespeicherte gehen beim nächsten Kontakt hoch).
  Portal-Seite „Canvas“: Karte je Monitor (Fenster antippen = fokussieren, freie
  Fläche = Kamera hin, „alles zeigen“), Tiling-Monitore als Workspace-Zeilen,
  Lesezeichen, Szenen am PC öffnen, Verlauf mit Regler und Wiederherstellen.
- **Test in der echten Sitzung (2026-12-07):** Umschalten (Mod+Z, 4 Finger,
  IPC, Handy über pcore in 75 ms), Hin und zurück identisch, Zoom (Mod+Rad,
  2 Finger), Pannen (Mod+Ziehen, 3 Finger), Andocken beim Ziehen (16 px) mit
  Rand-Schwenk, Richtungsfokus, Verlauf, Szenen, Lesezeichen, Minimap,
  Titelband/Karten. Behoben: der leere letzte Workspace bekam beim Zurück
  eine neue ID; eine Workspace-Wischgeste auf der Canvas konnte die
  Workspace-Liste verbiegen (jetzt gesperrt); Karten verdeckten den
  Spotlight (sie dunkeln jetzt selbst ab). Offen: `Mod`+MMB kam nicht an
  (Maus ohne mittlere Taste?).
- **Maus auf der Canvas (2026-12-08, simuliert):** `src/tests/canvas_input.rs`
  im Fork schickt Tasten, Knöpfe und Zeigerpositionen über ein falsches
  Eingabe-Backend durch niris echten Eingabeweg, mit echten Wayland-
  Testfenstern; `CANVAS_SIM_CONFIG=<config.kdl>` nimmt eine echte Config.
  Behoben: ein Klick auf ein Fenster (mit oder ohne `Mod`) fuhr die Kamera
  hin, beim Ziehen glitt sie deshalb weg; das Ablegen ging über „Zeile
  zeigen“ und verschob Kamera und Fokus; `Mod`+Rechts-Ziehen (Größe) ging
  unter 100 % gar nicht, jetzt bei jedem Zoom und die Kante folgt dem
  Zeiger; `Mod`+Doppelklick auf ein Fenster holt es in die Bildmitte (Zoom
  bleibt).
- **Abweichung Phase 4:** kein App-Icon auf Karten (niri hat keine
  Icon-Theme-Suche), Karte = App-Farbe aus der App-ID; Parallax mit einer
  Ebene statt drei; Umbenennen per `Mod`+Doppelklick braucht einen Dialog in
  der Shell (Phase 5).
- **Noch offen aus Phase 3:** Fensterregel `pinned-to-screen` (mpv, PiP
  automatisch), Gruppe gemeinsam verschieben.
- **Noch offen aus Phase 2:** versetzter Start der Fenster (Stagger) und ein
  Übergang, bei dem jedes Fenster seine Größe animiert statt sie zu tauschen.
- **Abweichung:** Unter 100 % bekommt der Inhalt der Fenster keine
  Eingaben, ein Klick aktiviert nur (wie in der Übersicht); Ziehen und
  Größe ändern mit `Mod` gehen bei jedem Zoom. Skalierte Eingaben in den
  Inhalt (`interact_min` 0.5) bräuchten Umrechnungen in Smithay; das kommt
  später, falls nötig.

## Offene Fragen

1. **`Mod`+Maus-Zurück auf der Canvas:** Kamera zurück wie oben, oder wie im
   Tiling Fenster schließen? Gleiche Taste mit anderer Wirkung kann
   versehentlich Fenster schließen bzw. nicht schließen.
2. **3-Finger-Swipe vertikal:** Auf der Canvas pannen (Workspace-Wechsel dann
   mit 4 Fingern)?
3. **Tabbed-Spalten** beim Wechsel ins Canvas: als Stapel an einer Stelle
   lassen oder auffächern?
4. **Spaltenbreiten** beim Rückweg: exakte Pixel oder aufs nächste Preset
   (0.5 …) runden?
5. **Standardmodus:** Alle Monitore starten im Tiling, oder ein bestimmter
   (z. B. HP rechts) startet als Canvas?
6. **Parking auf der Canvas:** Shift beim Ablegen, nur über die Minimap, oder
   dort ganz aus?
