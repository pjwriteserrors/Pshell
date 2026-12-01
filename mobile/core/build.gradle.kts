// netcore: the pshell-core portal (pcore/web) as an app of its own, a
// WebView without the browser around it (docs/core.md › App)
plugins {
	id("com.android.application")
}

android {
	namespace = "dev.pshell.core"
	compileSdk = 37

	defaultConfig {
		applicationId = "dev.pshell.core"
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
		buildConfig = true
	}

	compileOptions {
		sourceCompatibility = JavaVersion.VERSION_17
		targetCompatibility = JavaVersion.VERSION_17
	}
}
