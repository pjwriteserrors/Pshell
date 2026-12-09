// :lib:link – how a feature app reaches the base app: the bound service's
// AIDL, the client (CoreConnection) and the PC protocol's shared parts
// (docs/core.md › App, "Feature apps")
plugins {
	id("com.android.library")
}

android {
	namespace = "dev.pshell.lib.link"
	compileSdk = 37

	defaultConfig {
		minSdk = 30
	}

	buildFeatures {
		aidl = true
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
	api(project(":lib:core"))

	testImplementation("junit:junit:4.13.2")
}
