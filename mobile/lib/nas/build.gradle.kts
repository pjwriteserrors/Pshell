// :lib:nas – a feature app's way to pshell-nas (docs/nas.md › HTTP API): where
// it is, the token (the base app's device token, else a NAS token from a
// linked PC), JSON calls, the resumable upload, downloads (Rhymes, Health)
plugins {
	id("com.android.library")
}

android {
	namespace = "dev.pshell.lib.nas"
	compileSdk = 37

	defaultConfig {
		minSdk = 30
	}

	compileOptions {
		sourceCompatibility = JavaVersion.VERSION_17
		targetCompatibility = JavaVersion.VERSION_17
	}
}

dependencies {
	api(project(":lib:link"))
}
