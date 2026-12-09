// :lib:viewer – video, pictures and PDF as on the desktop, shared by the NAS
// app and the future Files app (docs/mobile-apps.md › 6. NAS, docs/nas-app.md)
plugins {
	id("com.android.library")
	id("org.jetbrains.kotlin.plugin.compose")
}

android {
	namespace = "dev.pshell.lib.viewer"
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
	api("com.squareup.okhttp3:okhttp:5.5.0")
	api("io.coil-kt.coil3:coil-compose:3.6.3")
	api("io.coil-kt.coil3:coil-network-okhttp:3.6.3")
	implementation("androidx.media3:media3-exoplayer:1.8.0")
	implementation("androidx.media3:media3-datasource-okhttp:1.8.0")
	implementation("androidx.media3:media3-ui:1.8.0")
	implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")
	implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.11.0")

	testImplementation("junit:junit:4.13.2")
}
