// :lib:widget – the redesign's home screen widgets (docs/mockups/redesign/widgets.css):
// sizes with one layout each (Glance SizeMode.Responsive), surfaces, and what
// Glance cannot draw itself (icons, big numerals in the app font, rings,
// charts, shapes) as pictures. Shared by every app with widgets.
plugins {
	id("com.android.library")
	id("org.jetbrains.kotlin.plugin.compose")
}

android {
	namespace = "dev.pshell.lib.widget"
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
	api("androidx.glance:glance-appwidget:1.2.0")
	implementation("androidx.core:core-ktx:1.19.1")

	testImplementation("junit:junit:4.13.2")
}
