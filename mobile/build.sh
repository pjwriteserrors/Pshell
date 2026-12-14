#!/usr/bin/env bash
# Builds the app with the JDK and SDK it needs, whatever the shell's
# environment says: mobile/build.sh [gradle arguments, default assembleDebug];
# the APKs it made then go into pcore's app store.
set -euo pipefail
cd -- "$(dirname -- "${BASH_SOURCE[0]}")"
if [ -z "${JAVA_HOME:-}" ] || ! "$JAVA_HOME/bin/java" -version 2>&1 | grep -qE '"(17|21)\.'; then
	for candidate in /usr/lib/jvm/java-21-openjdk /usr/lib/jvm/java-17-openjdk "$HOME/.local/jdk-21"; do
		[ -x "$candidate/bin/java" ] && export JAVA_HOME="$candidate" && break
	done
fi
export ANDROID_HOME="${ANDROID_HOME:-$HOME/Android/Sdk}"
[ -f local.properties ] || printf 'sdk.dir=%s\n' "$ANDROID_HOME" > local.properties
./gradlew "${@:-assembleDebug}"
# what was built goes into pcore's app store, netcore installs it from there
# (scripts/apps/publish.py; PSHELL_NO_PUBLISH=1 keeps it here)
# Only the modules this build assembled are sent (":apps:health:assembleDebug"
# -> apps/health): builds running side by side must not upload each other's
# APKs. A bare "assemble…" task builds every module and sends them all.
case " ${*:-assembleDebug} " in
	*assemble*)
		if [ -z "${PSHELL_NO_PUBLISH:-}" ]; then
			modules=()
			for task in "${@:-assembleDebug}"; do
				case "$task" in
					:*:assemble*) module="${task#:}"; module="${module%:assemble*}"; modules+=("${module//://}") ;;
					assemble*) modules=(); break ;;
				esac
			done
			python3 ../scripts/apps/publish.py ${modules[@]+"${modules[@]}"} || true
		fi ;;
esac
