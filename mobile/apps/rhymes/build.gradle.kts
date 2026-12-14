// Rhymes: the songs, the sheet with rhymes over the keyboard, the beat, takes,
// rap along, daily beats and widgets (docs/rhymes-app.md,
// docs/mockups/rhymes-app.html). Signed like :core, so it may bind the base
// app's CoreService.
plugins {
	id("com.android.application")
	id("org.jetbrains.kotlin.plugin.compose")
}

android {
	namespace = "dev.pshell.rhymes"
	compileSdk = 37

	defaultConfig {
		applicationId = "dev.pshell.rhymes"
		minSdk = 30
		targetSdk = 36
		versionCode = 1
		versionName = "1.0"
		// Automerge's native part: the phones are arm64 (no emulators here)
		ndk { abiFilters += listOf("arm64-v8a") }
	}

	buildTypes {
		release {
			isMinifyEnabled = false
			signingConfig = signingConfigs.getByName("debug")
		}
	}

	buildFeatures {
		compose = true
		buildConfig = true
	}

	compileOptions {
		sourceCompatibility = JavaVersion.VERSION_17
		targetCompatibility = JavaVersion.VERSION_17
	}

	packaging {
		// automerge's jar carries the desktop libraries too (tests use them); the APK takes androidnative's
		resources.excludes += listOf("/META-INF/{AL2.0,LGPL2.1}", "/META-INF/versions/9/OSGI-INF/MANIFEST.MF", "native/**")
	}

	testOptions {
		unitTests.isReturnDefaultValues = true
	}

	// the dictionary, made from the PC's sources at build time (dict.gradle.kts)
	sourceSets {
		getByName("main") {
			assets.directories.add("build/generated/rhymes/assets")
		}
	}
}

apply(from = "dict.gradle.kts")
tasks.named("preBuild") { dependsOn("rhymesDict") }

dependencies {
	implementation(project(":lib:ui"))
	implementation(project(":lib:widget"))
	implementation(project(":lib:core"))
	implementation(project(":lib:link"))
	implementation(project(":lib:nas"))
	implementation(platform("androidx.compose:compose-bom:2026.09.00"))
	implementation("androidx.compose.ui:ui")
	implementation("androidx.compose.foundation:foundation")
	implementation("androidx.compose.material3:material3")
	implementation("androidx.activity:activity-compose:1.13.0")
	implementation("androidx.core:core-ktx:1.19.1")
	implementation("androidx.lifecycle:lifecycle-runtime-compose:2.11.0")
	implementation("androidx.lifecycle:lifecycle-process:2.11.0")
	implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")
	implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.11.0")
	implementation("com.squareup.okhttp3:okhttp:5.5.0")
	implementation("androidx.media3:media3-exoplayer:1.8.0")
	implementation("androidx.media3:media3-datasource-okhttp:1.8.0")
	implementation("androidx.glance:glance-appwidget:1.2.0")
	implementation("androidx.work:work-runtime-ktx:2.11.2")
	// lyrics as Automerge text, the same documents the PCs keep (scripts/sync/textdoc.py)
	implementation("org.automerge:automerge:0.0.9")
	runtimeOnly("org.automerge:androidnative:0.0.9")

	testImplementation("junit:junit:4.13.2")
}
