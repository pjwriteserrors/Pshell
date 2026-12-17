// Mind: mood and journal, end-to-end encrypted, phone only
// (docs/mind-app.md, docs/mockups/mind-app.html).
// Signed like :core, so it may bind the base app's CoreService.
plugins {
	id("com.android.application")
	id("org.jetbrains.kotlin.plugin.compose")
}

// the recovery key's words: the vault's list (scripts/sync/words.txt), copied at build time
abstract class MindAssets : DefaultTask() {
	@get:InputFile
	abstract val words: RegularFileProperty

	@get:OutputDirectory
	abstract val output: DirectoryProperty

	@TaskAction
	fun run() {
		val out = output.get().asFile
		out.mkdirs()
		words.get().asFile.copyTo(out.resolve("words.txt"), overwrite = true)
	}
}

val mindAssets = tasks.register<MindAssets>("mindAssets") {
	words.set(rootProject.projectDir.parentFile.resolve("scripts/sync/words.txt"))
}

androidComponents {
	onVariants { variant ->
		variant.sources.assets?.addGeneratedSourceDirectory(mindAssets, MindAssets::output)
	}
}

android {
	namespace = "dev.pshell.mind"
	compileSdk = 37

	defaultConfig {
		applicationId = "dev.pshell.mind"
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
		// automerge's jar carries the desktop libraries too; the APK takes androidnative's
		resources.excludes += listOf("/META-INF/{AL2.0,LGPL2.1}", "/META-INF/versions/9/OSGI-INF/MANIFEST.MF", "native/**")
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
	implementation("androidx.biometric:biometric:1.4.0")
	implementation("org.bouncycastle:bcprov-jdk18on:1.80.2")
	// the notes' texts (sync `notes`, Automerge documents as on the PCs; moved over from Work)
	implementation("org.automerge:automerge:0.0.9")
	runtimeOnly("org.automerge:androidnative:0.0.9")

	testImplementation("junit:junit:4.13.2")
}
