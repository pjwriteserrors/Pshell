// Health: the Amazfit watch (its link, owned here: notifications while the user
// is away from phone and PCs, calls, music, weather, find, alarms with smart
// wake, faces, settings), what it measured (sleep with stages and naps, heart,
// stress, SpO2, HRV, skin, steps, PAI), water, breaks and headaches through
// sync (`health`) and what comes with headaches; three widgets
// (docs/health-app.md, docs/mockups/health-app.html). Signed like :core, so it
// may bind the base app's CoreService.
plugins {
	id("com.android.application")
	id("org.jetbrains.kotlin.plugin.compose")
}

android {
	namespace = "dev.pshell.health"
	compileSdk = 37

	defaultConfig {
		applicationId = "dev.pshell.health"
		minSdk = 30
		targetSdk = 36
		versionCode = 1
		versionName = "1.0"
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
		resources.excludes += listOf("/META-INF/{AL2.0,LGPL2.1}", "/META-INF/versions/9/OSGI-INF/MANIFEST.MF")
	}

	testOptions {
		unitTests.isReturnDefaultValues = true
	}
}

dependencies {
	implementation(project(":lib:ui"))
	implementation(project(":lib:widget"))
	implementation(project(":lib:core"))
	implementation(project(":lib:link"))
	implementation(project(":lib:zepp"))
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
	implementation("androidx.glance:glance-appwidget:1.2.0")
	implementation("androidx.work:work-runtime-ktx:2.11.2")
	// barcodes of food (Train › Food), as the base app and Calendar scan
	implementation("com.journeyapps:zxing-android-embedded:4.3.0")
	// a nutrition label read on the phone (its text goes to Claude with the photo), as Kitchen does
	implementation("com.google.mlkit:text-recognition:16.0.1")
	// progress photos (Train › Progress › Photos): the preview with last time's photo over it
	implementation("androidx.camera:camera-camera2:1.6.2")
	implementation("androidx.camera:camera-lifecycle:1.6.2")
	implementation("androidx.camera:camera-view:1.6.2")

	testImplementation("junit:junit:4.13.2")
	testImplementation("org.json:json:20240303")
}
