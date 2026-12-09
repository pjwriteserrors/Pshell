// :lib:core – the pcore client: where core is, the account, the device
// token, the API's answers (docs/core.md › App)
plugins {
	id("com.android.library")
}

android {
	namespace = "dev.pshell.lib.core"
	compileSdk = 37

	defaultConfig {
		minSdk = 30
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
	api("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")
	api("org.jetbrains.kotlinx:kotlinx-serialization-json:1.11.0")
	api("com.squareup.okhttp3:okhttp:5.5.0")

	testImplementation("junit:junit:4.13.2")
}
