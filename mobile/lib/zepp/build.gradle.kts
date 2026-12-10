// :lib:zepp – Zepp OS without the radio (docs/amazfit.md): the chunked
// transport and its encryption, the auth (ECDH on B-163), every endpoint the
// phone uses, the activity fetch and the days and nights built from it, the
// weather answer, and the rule for which notifications go to the watch.
// Shared by the Health app (which owns the watch link) and the old app.
plugins {
	id("com.android.library")
}

// the catalogue of settings is the PC's file, copied at build time
abstract class ZeppAssets : DefaultTask() {
	@get:InputFile
	abstract val catalog: RegularFileProperty

	@get:OutputDirectory
	abstract val output: DirectoryProperty

	@TaskAction
	fun run() {
		val out = output.get().asFile
		out.mkdirs()
		catalog.get().asFile.copyTo(out.resolve("zepp.json"), overwrite = true)
	}
}

val shellRoot = rootProject.projectDir.parentFile
val zeppAssets = tasks.register<ZeppAssets>("zeppAssets") {
	catalog.set(shellRoot.resolve("scripts/amazfit/zepp/catalog.json"))
}

androidComponents {
	onVariants { variant ->
		variant.sources.assets?.addGeneratedSourceDirectory(zeppAssets, ZeppAssets::output)
	}
}

android {
	namespace = "dev.pshell.zepp"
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
	testImplementation("junit:junit:4.13.2")
	testImplementation("org.json:json:20240303")
}
