// Messages: mail as chats from every mailbox (the PCs' mail daemon through the
// base app's link), snooze, drafts, notify levels and customers through pcore's
// sync (`mail`, `customers`), the mail assistant on the PC, newsletters,
// identities from the vault, parcel numbers to Calendar, widgets, files from
// the phone or the NAS (big ones as NAS links through :lib:nas)
// (docs/messages-app.md, docs/mockups/messages-app.html). Signed like :core, so
// it may bind the base app's CoreService.
plugins {
	id("com.android.application")
	id("org.jetbrains.kotlin.plugin.compose")
}

android {
	namespace = "dev.pshell.messages"
	compileSdk = 37

	defaultConfig {
		applicationId = "dev.pshell.messages"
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

	testImplementation("junit:junit:4.13.2")
}
