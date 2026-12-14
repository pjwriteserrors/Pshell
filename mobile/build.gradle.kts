import com.android.build.api.variant.ApplicationAndroidComponentsExtension
import org.gradle.api.provider.ValueSource
import org.gradle.api.provider.ValueSourceParameters

plugins {
	id("com.android.application") version "9.4.1" apply false
	id("com.android.library") version "9.4.1" apply false
	id("org.jetbrains.kotlin.plugin.compose") version "2.4.20" apply false
}

/**
 * The build of every app (netcore's app store, docs/mobile-apps.md): the
 * versionCode is the minute of the build since 2026-01-01, so each build is
 * newer than the one before on whatever PC; the versionName is the number of
 * commits, with "+" when mobile/ has changes not committed yet.
 */
abstract class BuildMinute : ValueSource<Int, ValueSourceParameters.None> {
	override fun obtain(): Int = ((System.currentTimeMillis() / 60_000L) - 29_455_200L).toInt().coerceAtLeast(100)
}

abstract class BuildName : ValueSource<String, BuildName.Params> {
	interface Params : ValueSourceParameters {
		val dir: org.gradle.api.file.DirectoryProperty
	}

	private fun git(vararg args: String): String = runCatching {
		val process = ProcessBuilder(listOf("git") + args).directory(parameters.dir.get().asFile).redirectErrorStream(true).start()
		process.inputStream.bufferedReader().readText().trim().also { process.waitFor() }
	}.getOrDefault("")

	override fun obtain(): String {
		val count = git("rev-list", "--count", "HEAD").toIntOrNull() ?: return "dev"
		val dirty = git("status", "--porcelain", "--", ".").isNotEmpty()
		return "$count" + if (dirty) "+" else ""
	}
}

val buildMinute = providers.of(BuildMinute::class.java) {}
val buildName = providers.of(BuildName::class.java) { parameters.dir.set(layout.projectDirectory) }

subprojects {
	plugins.withId("com.android.application") {
		extensions.configure<ApplicationAndroidComponentsExtension>("androidComponents") {
			onVariants { variant ->
				variant.outputs.forEach { output ->
					output.versionCode.set(buildMinute)
					output.versionName.set(buildName)
				}
			}
		}
	}
}
