// netcore: the base app of pshell-core – account, devices, vault, server and
// two home screen widgets, native (docs/core.md › App)
plugins {
	id("com.android.application")
	id("org.jetbrains.kotlin.plugin.compose")
}

// The vault's word list (scripts/sync/words.txt) is the same file the PC
// uses, copied at build time; the icons come with :lib:ui.
abstract class CoreAssets : DefaultTask() {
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

val shellRoot = rootProject.projectDir.parentFile
val coreAssets = tasks.register<CoreAssets>("coreAssets") {
	words.set(shellRoot.resolve("scripts/sync/words.txt"))
}

androidComponents {
	onVariants { variant ->
		variant.sources.assets?.addGeneratedSourceDirectory(coreAssets, CoreAssets::output)
	}
}

android {
	namespace = "dev.pshell.core"
	compileSdk = 37

	defaultConfig {
		applicationId = "dev.pshell.core"
		minSdk = 30
		targetSdk = 36
		versionCode = 2
		versionName = "2.0"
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
	implementation("com.journeyapps:zxing-android-embedded:4.3.0")
	implementation("androidx.glance:glance-appwidget:1.2.0")
	implementation("androidx.work:work-runtime-ktx:2.11.2")
	implementation("androidx.biometric:biometric:1.4.0")
	// X25519, XSalsa20-Poly1305 and BLAKE2b for libsodium's sealed box (crypto/Box.kt),
	// pure Java, so the same code runs in the JVM unit tests
	implementation("org.bouncycastle:bcprov-jdk18on:1.80.2")

	testImplementation("junit:junit:4.13.2")
	// a link certificate for the tests against the real phone daemon (LinkTest)
	testImplementation("org.bouncycastle:bcpkix-jdk18on:1.80.2")
}
