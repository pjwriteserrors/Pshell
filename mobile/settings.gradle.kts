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
// the viewers for video, pictures and PDF (NAS now, Files later)
include(":lib:viewer")
// a PC ready for Moonlight: wake, Sunshine, pairing, the hand-over (Remote and Games)
include(":lib:stream")
// the feature apps (docs/mobile-apps.md › Teil B)
include(":apps:calendar")
// AI Chat: every PC's Ollama models, Claude Code and Codex, the chats through
// pcore's sync (`chats`, with the launcher's >chats), the default model for
// other apps, Ask AI on selected text (docs/chat-app.md, docs/mockups/chat-app.html)
include(":apps:chat")
include(":apps:expenses")
include(":apps:games")
// Music: the NAS library, playlists through sync (`music`), own songs from
// Rhymes, offline, lyrics, hand-over with the PCs, recognition (docs/music-app.md)
include(":apps:music")
include(":apps:nas")
include(":apps:remote")
include(":apps:rhymes")
include(":apps:smarthome")
include(":apps:streams")
include(":apps:work")
include(":apps:words")
