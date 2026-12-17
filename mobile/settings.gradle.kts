pluginManagement {
	repositories {
		google()
		mavenCentral()
		gradlePluginPortal()
	}
}

dependencyResolutionManagement {
	repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
	repositories {
		google()
		mavenCentral()
	}
}

rootProject.name = "pshell"
include(":app")
include(":core")
// shared by the base app and the feature apps (docs/mobile-apps.md › pcore)
include(":lib:ui", ":lib:core", ":lib:link")
// a feature app's way to pshell-nas: where, the token, calls, the resumable upload (Rhymes, Health)
include(":lib:nas")
// the viewers for video, pictures and PDF (NAS now, Files later)
include(":lib:viewer")
// a PC ready for Moonlight: wake, Sunshine, pairing, the hand-over (Remote and Games)
include(":lib:stream")
include(":lib:widget")
// Zepp OS without the radio: transport, auth, endpoints, the activity fetch and
// the days and nights built from it (the Health app and the old app)
include(":lib:zepp")
// the feature apps (docs/mobile-apps.md › Teil B)
include(":apps:calendar")
// AI Chat: every PC's Ollama models, Claude Code and Codex, the chats through
// pcore's sync (`chats`, with the launcher's >chats), the default model for
// other apps, Ask AI on selected text (docs/chat-app.md, docs/mockups/chat-app.html)
include(":apps:chat")
include(":apps:expenses")
// Files (PC): the PCs' files with thumbnails and viewers, tags and collections,
// downloads and torrents live (download watcher), shelves, transfers between the
// PCs, the NAS and the phone, share target (docs/files-app.md, docs/mockups/files-app.html)
include(":apps:files")
include(":apps:games")
// Health: the watch (link, notifications when away, alarms, faces, settings), what it
// measured (sleep, body), water, breaks and headaches through sync (`health`) and what
// comes with headaches (docs/health-app.md, docs/mockups/health-app.html)
include(":apps:health")
// Music: the NAS library, playlists through sync (`music`), own songs from
// Rhymes, offline, lyrics, hand-over with the PCs, recognition (docs/music-app.md)
include(":apps:music")
// Messages: mail as chats from every mailbox through the PC's mail daemon, snooze,
// drafts, notify levels and customers through sync (`mail`, `customers`), the mail
// assistant, identities from the vault (docs/messages-app.md, docs/mockups/messages-app.html)
include(":apps:messages")
// Mind: mood check-ins, journal, gratitude, thought records, voice notes, the year in
// pixels and patterns from the watch, Health and the calendar; end-to-end encrypted
// (sync collection `mind` holds only ciphertext), app lock (docs/mind-app.md)
include(":apps:mind")
include(":apps:nas")
// Skin: skincare routine (morning, evening, before the shower), products with an
// ingredient check without AI (Open Beauty Facts, OCR, a bundled INCI table),
// own ratings, shower-day plan, own reminders; sync `skin` (docs/skin-app.md)
include(":apps:skin")
// Kitchen: recipes (Health's dishes with steps), cooking, the household's shopping list,
// the pantry with best-before dates, receipts, offers nearby; imports by Claude on a PC
// (sync `kitchen`, `food`, `ai`; docs/kitchen-app.md, docs/mockups/redesign/kitchen.html)
include(":apps:kitchen")
include(":apps:remote")
include(":apps:rhymes")
// Printer: the Kobra S1 through core, its camera, the PC's jobs, the spools with one in the printer
// (no ACE), swaps, stats, the Filament widget (docs/mobile-apps.md › Printer)
include(":apps:printer")
include(":apps:smarthome")
include(":apps:streams")
// System: the PCs and the server live, tasks with alarms, updates, VPN, SSH, VMs,
// a terminal, Studio with the look of each device and the picture of the day,
// plugins per PC (docs/system-app.md, docs/mockups/system-app.html)
include(":apps:system")
include(":apps:work")
include(":apps:words")
