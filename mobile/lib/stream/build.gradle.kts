// :lib:stream – a PC ready for Moonlight: pcore's power look, waking,
// Sunshine, pairing by PIN and the hand-over to Moonlight's trampoline.
// Shared by Remote and Games (docs/mobile-apps.md › pcore, docs/games-app.md).
plugins {
	id("com.android.library")
	id("org.jetbrains.kotlin.plugin.compose")
}

android {
	namespace = "dev.pshell.lib.stream"
	compileSdk = 37

	defaultConfig {
		minSdk = 30
	}

	buildFeatures {
		compose = true
	}

	compileOptions {
		sourceCompatibility = JavaVersion.VERSION_17
		targetCompatibility = JavaVersion.VERSION_17
	}

	testOptions {
		unitTests.isReturnDefaultValues = true
	}
}

dependencies {
	api(project(":lib:ui"))
	api(project(":lib:core"))

	testImplementation("junit:junit:4.13.2")
}
