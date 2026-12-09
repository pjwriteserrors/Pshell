// :lib:ui – the apps' look: palette, theme, fonts, icons and the mockup's
// pieces (docs/mockups/pcore-app.html), shared by the base app and the feature apps
plugins {
	id("com.android.library")
	id("org.jetbrains.kotlin.plugin.compose")
}

// The shell's icon names (style/theme/Icons.qml) are the same file the PC
// uses, copied at build time into the assets of every app that uses the lib.
abstract class IconAssets : DefaultTask() {
	@get:InputFile
	abstract val icons: RegularFileProperty

	@get:InputFile
	abstract val allIcons: RegularFileProperty

	@get:OutputDirectory
	abstract val output: DirectoryProperty

	@TaskAction
	fun run() {
		val out = output.get().asFile
		out.mkdirs()
		val entry = Regex("\"([a-z0-9_]+)\":\\s*\"([^\"]+)\"")
		val names = sortedMapOf<String, String>()
		for (source in listOf(allIcons, icons)) entry.findAll(source.get().asFile.readText()).forEach { names[it.groupValues[1]] = it.groupValues[2] }
		val glyphs = names.entries.joinToString(",\n") { "\"${it.key}\": \"${it.value}\"" }
		out.resolve("icons.json").writeText("{\n$glyphs\n}\n")
	}
}

val shellRoot = rootProject.projectDir.parentFile
val iconAssets = tasks.register<IconAssets>("iconAssets") {
	icons.set(shellRoot.resolve("style/theme/Icons.qml"))
	allIcons.set(shellRoot.resolve("mobile/app/icons-md.json"))
}

androidComponents {
	onVariants { variant ->
		variant.sources.assets?.addGeneratedSourceDirectory(iconAssets, IconAssets::output)
	}
}

android {
	namespace = "dev.pshell.lib.ui"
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
	api(platform("androidx.compose:compose-bom:2026.09.00"))
	api("androidx.compose.ui:ui")
	api("androidx.compose.foundation:foundation")
	api("androidx.compose.material3:material3")
	api("org.jetbrains.kotlinx:kotlinx-serialization-json:1.11.0")

	testImplementation("junit:junit:4.13.2")
}
