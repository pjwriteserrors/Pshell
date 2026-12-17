# lib/ui structure kit

The "Kit" of `docs/mockups/redesign/structure-kit-netcore.html`. Package `dev.pshell.lib.ui`
(new parts in `Structure.kt`, dock changes in `Kit.kt`). Replace the app's own
`Head`/`BigHead`/`PageHead`/`SubHead`, `Sheet`/`SheetBox`/`SheetTitle`, `Empty`/`Quiet`,
`SettingRow` and `LanguageSheet` with these, then delete the app's copies.
Inside an app's own `ui` package its own same-named function wins over `dev.pshell.lib.ui.*`,
so delete the local one (or import the kit one explicitly) when switching.

## Headers

```kotlin
data class HeaderAction(val icon: String, val warn: Boolean = false, val onClick: () -> Unit)
fun PageHeader(title: String, modifier: Modifier = Modifier, actions: List<HeaderAction> = emptyList())   // max 2 icons, extras dropped
fun BackHeader(title: String, onBack: () -> Unit, modifier: Modifier = Modifier, action: HeaderAction? = null)
fun HeaderIcon(icon: String, onClick: () -> Unit, modifier: Modifier = Modifier, warn: Boolean = false, ghost: Boolean = false)
```
```kotlin
PageHeader(tr("Cook"), actions = listOf(HeaderAction("magnify") { search = true }, HeaderAction("cog_outline", warn = keyMissing) { nav.push(Page.Settings) }))
BackHeader(tr("Clipboard"), nav::pop, action = HeaderAction("delete_outline") { confirm = true })
```
Cog only on the first tab; `warn` puts the amber dot on it when a settings row has one.

## Chips and pills (existing, unchanged)

```kotlin
fun ChipRow(modifier: Modifier = Modifier, content: @Composable RowScope.() -> Unit)        // one row right under the header
fun KitChip(text: String, on: Boolean = false, icon: String? = null, outline: Boolean = false, modifier: Modifier = Modifier, onClick: (() -> Unit)? = null)
fun KitPill(text: String, tone: Tone = Tone.Neutral, icon: String? = null, modifier: Modifier = Modifier)   // state, not tappable
```
```kotlin
ChipRow { filters.forEach { f -> KitChip(tr(f), on = f == filter) { filter = f } } }
KitPill(tr("running"), Tone.Ok)
```

## Sheet (the only one)

```kotlin
fun KitSheet(onDismiss: () -> Unit, title: String? = null, scroll: Boolean = true, content: @Composable ColumnScope.() -> Unit)
fun SheetOption(text: String, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier, first: Boolean = false)
fun <T> PickSheet(title: String, options: List<T>, selected: T?, label: (T) -> String, onPick: (T) -> Unit, onDismiss: () -> Unit)
fun ConfirmSheet(title: String, confirm: String, onConfirm: () -> Unit, onDismiss: () -> Unit, content: (@Composable ColumnScope.() -> Unit)? = null)
```
```kotlin
if (editKey) KitSheet({ editKey = false }, tr("marktguru key")) { Field(key, { key = it }, tr("Key")); Btn(tr("Save"), ::save, Modifier.fillMaxWidth().padding(top = 16.dp)) }
if (pick) PickSheet(tr("Videos in"), listOf("ask", "streams"), current, { tr(it) }, ::setVideos) { pick = false }
if (clear) ConfirmSheet(tr("Clear history?"), tr("Clear"), onConfirm = { clearAll(); clear = false }, onDismiss = { clear = false })
```
Grab bar, scrim, tap outside / back close it (Material ModalBottomSheet). `scroll = false` when the content is a LazyColumn.

## Empty state

```kotlin
fun EmptyState(icon: String, text: String, modifier: Modifier = Modifier)
```
```kotlin
if (clips.isEmpty()) EmptyState("clipboard_text_outline", tr("No clips"))
```
Icon + 1–3 words, nothing else (no buttons, no explanation).

## Settings

```kotlin
fun SettingsPage(onBack: () -> Unit, modifier: Modifier = Modifier, title: String = tr("Settings"), language: Boolean = true,
                 padding: PaddingValues = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 24.dp), content: @Composable ColumnScope.() -> Unit = {})
fun SettingsGroup(modifier: Modifier = Modifier, label: String? = null, content: @Composable ColumnScope.() -> Unit)
fun SettingRow(icon: String, label: String, modifier: Modifier = Modifier, sub: String? = null, value: String? = null, warn: Boolean = false,
               nav: Boolean = false, danger: Boolean = false, enabled: Boolean = true, onClick: (() -> Unit)? = null, end: @Composable RowScope.() -> Unit = {})
fun SettingToggle(icon: String, label: String, on: Boolean, onChange: (Boolean) -> Unit, modifier: Modifier = Modifier, sub: String? = null, warn: Boolean = false, enabled: Boolean = true)
fun SettingSteps(options: List<String>, selected: Int, onSelect: (Int) -> Unit, modifier: Modifier = Modifier)
fun LanguageRow(follow: Boolean = true, onCore: (String) -> Unit = Lang::chooseCore)
fun WarnDot(modifier: Modifier = Modifier)
```
```kotlin
is Page.Settings -> SettingsPage(nav::pop) {
    SettingsGroup {
        SettingToggle("heart_pulse", tr("Health goals"), s.health, { s.health = it })
        SettingRow("volume_high", tr("Volume keys")) { SettingSteps(listOf("2 %", "5 %", "10 %"), step, { step = it }) }
        SettingRow("key_variant", tr("marktguru key"), value = if (key.isEmpty()) tr("Missing") else tr("Set"), warn = key.isEmpty(), nav = true, onClick = { editKey = true })
    }
    SettingsGroup(label = tr("Account")) { SettingRow("logout", tr("Sign out"), danger = true, onClick = { signOut = true }) }
}   // Language is added last by SettingsPage
```
- `SettingsPage` is a full-screen scrolling page: BackHeader "Settings", the app's groups, then a group with `LanguageRow()`. No insets applied; the app's Root keeps applying status/nav bar padding as for its other pages.
- The trailing lambda of `SettingRow` is the `end` slot; pass taps as `onClick =`. Same for `ConfirmSheet` (trailing lambda = extra content): name `onDismiss =`.
- `SettingRow` end order: warn dot · value · `end` slot · chevron (`nav`). Rows have the surface background; put them in a `SettingsGroup` (lines between rows come from the group).
- A config error = one row with `warn = true` in settings (and `warn` on the cog's `HeaderAction`), never a banner in content.
- `LanguageRow()` (apps): picker netcore / English / Deutsch, "netcore" = follow netcore (`Lang.choose("")`), stored per app as before.
  netcore: `SettingsPage(onBack, language = false) { …; SettingsGroup { LanguageRow(follow = false) { app.language = it } } }`.
- `LanguagePicker` / `LanguageSheet` still exist (LanguageSheet now uses KitSheet); replace them with the settings page + `LanguageRow`.

## Dock on pages below a tab

```kotlin
fun Dock(items: List<DockItem>, selected: Int, onSelect: (Int) -> Unit, modifier: Modifier = Modifier, visible: Boolean = true)
fun AboveDock(modifier: Modifier = Modifier, onClick: (() -> Unit)? = null, dock: Boolean = true, content: @Composable RowScope.() -> Unit)
fun dockPadding(aboveDock: Boolean = false, horizontal: Dp = 18.dp, dock: Boolean = true): PaddingValues
```
```kotlin
Dock(items, nav.tab.ordinal, { nav.go(TabId.entries[it]) }, Modifier.align(Alignment.BottomCenter), visible = page == null)
AboveDock(Modifier.align(Alignment.BottomCenter), dock = page == null) { MiniPlayer() }
```
`visible = false` slides the dock out (replaces `if (page == null) Dock(…)`, which still works); `AboveDock(dock = false)` moves the mini strip down to the edge; `dockPadding(dock = false)` is the bottom padding of a page without dock.
