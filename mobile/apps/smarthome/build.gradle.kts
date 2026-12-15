// Smart Home: lights (WLED strips straight on the LAN at home, Home Assistant
// lamps, the PCs' OpenRGB), scenes, plugs and energy, the washing machine,
// the vacuum and the 3D printer, widgets (docs/smarthome-app.md,
// docs/mockups/smarthome-app.html). Signed like :core, so it may bind the
// base app's CoreService.
plugins {
	id("com.android.application")
	id("org.jetbrains.kotlin.plugin.compose")
}

android {
	namespace = "dev.pshell.smarthome"
	compileSdk = 37

	defaultConfig {
		applicationId = "dev.pshell.smarthome"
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
	// the printer's camera (FLV through the PC's link)
	implementation("androidx.media3:media3-exoplayer:1.8.0")
	implementation("androidx.media3:media3-ui:1.8.0")
	// spool labels (QR `pshell:spool:<id>`), scanned and shown; as the base app, Calendar and Health
	implementation("com.journeyapps:zxing-android-embedded:4.3.0")

	testImplementation("junit:junit:4.13.2")
}
