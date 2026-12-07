pragma ComponentBehavior: Bound

import QtQuick
import QtQuick.Layouts
import qs.style.theme
import qs.style.widgets
import qs.core.services

// Bitwarden (services/Bitwarden.qml): the account rbw signs in to, how it
// unlocks and locks, the clipboard, the defaults of sites.
SettingsPage {
	id: root

	title: "Bitwarden"

	signal open(string page)

	readonly property var settings: Bitwarden.settings
	readonly property var defaults: Object.keys(root.settings.defaults || {}).sort().map(host => ({
		host: host,
		item: Bitwarden.items.find(item => item.id === root.settings.defaults[host]) ?? null
	}))

	SettingCard {
		anchor: "bitwarden-account"
		title: "Account"
		icon: "shield_key"

		GridLayout {
			Layout.fillWidth: true
			columns: 2
			columnSpacing: 12
			rowSpacing: 8

			StyledText {
				text: "Server"
				tone: Theme.textMuted
			}

			Field {
				id: serverField

				Layout.fillWidth: true
				text: Bitwarden.server
				placeholder: "https://vault.example.com"
				icon: "web"
				clearable: false
				onAccepted: emailField.focusInput()
			}

			StyledText {
				text: "E-mail"
				tone: Theme.textMuted
			}

			Field {
				id: emailField

				Layout.fillWidth: true
				text: Bitwarden.email
				icon: "account_outline"
				clearable: false
				onAccepted: root.save()
			}
		}

		RowLayout {
			Layout.fillWidth: true
			spacing: 8

			Glyph {
				icon: Bitwarden.unlocked ? "lock_open_variant" : "lock"
				color: Bitwarden.unlocked ? Theme.success : Theme.textMuted
			}

			StyledText {
				Layout.fillWidth: true
				text: {
					if (!Bitwarden.connected) return "Starting…";
					switch (Bitwarden.state) {
					case "absent": return "rbw is not installed";
					case "setup": return "Not set up";
					case "loggedout": return "Signed out";
					case "locked": return "Locked";
					default: return `Unlocked · ${Bitwarden.items.length} entries`;
					}
				}
			}

			TextButton {
				visible: serverField.text !== Bitwarden.server || emailField.text !== Bitwarden.email || (Bitwarden.state !== "absent" && !Bitwarden.ours && Bitwarden.email !== "")
				text: "Save"
				variant: "filled"
				onActivated: root.save()
			}

			TextButton {
				visible: Bitwarden.state === "loggedout"
				text: "Sign in"
				variant: "filled"
				busy: Bitwarden.busy === "login"
				onActivated: Bitwarden.login()
			}

			TextButton {
				visible: Bitwarden.state === "locked"
				text: "Unlock"
				icon: Bitwarden.kept && Bitwarden.finger ? "fingerprint" : "key_variant"
				busy: Bitwarden.busy === "unlock"
				onActivated: Bitwarden.unlock()
			}

			TextButton {
				visible: Bitwarden.unlocked
				text: "Sync"
				icon: "sync"
				variant: "ghost"
				busy: Bitwarden.busy === "sync"
				onActivated: Bitwarden.sync()
			}

			TextButton {
				visible: Bitwarden.unlocked
				text: "Lock"
				icon: "lock"
				onActivated: Bitwarden.lock()
			}
		}

		StyledText {
			Layout.fillWidth: true
			visible: text !== ""
			text: root.problem !== "" ? root.problem : Bitwarden.error
			tone: Theme.danger
			font.pixelSize: Theme.size.small
			wrapMode: Text.Wrap
		}
	}

	property string problem: ""

	function save() {
		root.problem = "";
		Bitwarden.setup(serverField.text.trim(), emailField.text.trim(), (data, error) => root.problem = error);
	}

	SettingCard {
		anchor: "bitwarden-unlock"
		title: "Unlocking"
		icon: "fingerprint"

		FlagRow {
			title: "Fingerprint"
			icon: "fingerprint"
			checked: root.settings.finger !== false
			onToggled: on => Bitwarden.setOption("finger", on)
		}

		FlagRow {
			title: "Lock with the screen"
			icon: "lock"
			checked: root.settings.lockWithScreen !== false
			onToggled: on => Bitwarden.setOption("lockWithScreen", on)
		}

		RowLayout {
			Layout.fillWidth: true
			spacing: 12

			StyledText {
				Layout.fillWidth: true
				text: "Lock after"
			}

			Segmented {
				Layout.preferredWidth: 360
				options: [{ value: "5", label: "5 min" }, { value: "15", label: "15 min" }, { value: "60", label: "1 h" }, { value: "240", label: "4 h" }]
				current: String(root.settings.lockMinutes ?? 15)
				onSelected: value => Bitwarden.setOption("lockMinutes", Number(value))
			}
		}

		TextButton {
			visible: Bitwarden.kept
			text: "Forget master password"
			variant: "ghost"
			onActivated: Bitwarden.forget()
		}
	}

	SettingCard {
		anchor: "bitwarden-clipboard"
		title: "Clipboard"
		icon: "content_copy"

		RowLayout {
			Layout.fillWidth: true
			spacing: 12

			StyledText {
				Layout.fillWidth: true
				text: "Clear after"
			}

			Segmented {
				Layout.preferredWidth: 360
				options: [{ value: "0", label: "Never" }, { value: "15", label: "15 s" }, { value: "30", label: "30 s" }, { value: "60", label: "60 s" }]
				current: String(root.settings.clearSeconds ?? 30)
				onSelected: value => Bitwarden.setOption("clearSeconds", Number(value))
			}
		}
	}

	SettingCard {
		anchor: "bitwarden-browser"
		visible: Plugins.on("browser-vault")
		title: "Browser"
		icon: "web"

		FlagRow {
			title: "Fill in defaults"
			icon: "star"
			checked: root.settings.autofill !== false
			onToggled: on => Bitwarden.setOption("autofill", on)
		}

		Repeater {
			model: root.defaults

			delegate: RowLayout {
				id: line

				required property var modelData

				Layout.fillWidth: true
				spacing: 10

				Glyph {
					icon: "star"
					color: Theme.primary
				}

				StyledText {
					Layout.preferredWidth: 220
					text: line.modelData.host
					elide: Text.ElideRight
				}

				StyledText {
					Layout.fillWidth: true
					text: line.modelData.item ? [line.modelData.item.name, line.modelData.item.user].filter(part => part !== "").join(" · ") : (Bitwarden.unlocked ? "Entry gone" : "")
					tone: Theme.textMuted
					elide: Text.ElideRight
				}

				IconButton {
					icon: "close"
					onClicked: Bitwarden.dropDefault(line.modelData.host)
				}
			}
		}
	}
}
