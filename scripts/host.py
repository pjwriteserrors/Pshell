#!/usr/bin/env python3
"""The host profile for shell scripts, resolved exactly like core/services/Host.qml.

  host.py name              profile name (PSHELL_HOST, else hosts/machines.json)
  host.py has <plugin>      exit 0 when the plugin is on
  host.py plugins           the plugins that are on, one per line
  host.py get <key.path>    a value; strings plain, everything else as JSON
  host.py hooks             the theme hooks that are on (plugins hook-<name>), one per line
"""

import json
import os
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent


def load(path):
    try:
        return json.loads(path.read_text())
    except (OSError, ValueError):
        return {}


def hostname():
    # core/services/Host.qml reads /etc/hostname; the kernel's name only
    # stands in for scripts when that file is missing
    try:
        return Path("/etc/hostname").read_text().strip()
    except OSError:
        return os.uname().nodename


def profile_name():
    if os.environ.get("PSHELL_HOST"):
        return os.environ["PSHELL_HOST"]
    return str(load(ROOT / "hosts" / "machines.json").get(hostname(), ""))


def profile():
    name = profile_name()
    return load(ROOT / "hosts" / f"{name}.json") if name else {}


def state_dir():
    return Path(os.environ.get("XDG_STATE_HOME") or Path.home() / ".local" / "state") / "pshell"


def registry():
    """core/plugins.json: every plugin, in the order the settings list them."""
    data = load(ROOT / "core" / "plugins.json") or []
    return data if isinstance(data, list) else []


def switches():
    """What was switched on this setup (state plugins.json): { id: bool }."""
    data = load(state_dir() / "plugins.json")
    return data if isinstance(data, dict) else {}


def fallback(plugin, defaults=None, hooks_of_profile=None):
    """A plugin's state until it is switched: the profile's, a theme hook's, the registry's."""
    if defaults is None:
        defaults = profile().get("plugins", {})
        hooks_of_profile = profile().get("themeHooks")
    if plugin["id"] in defaults:
        return defaults[plugin["id"]] is True
    # a theme hook starts on when the profile lists it under themeHooks
    if "hook" in plugin and isinstance(hooks_of_profile, list):
        return plugin["hook"] in hooks_of_profile
    return plugin.get("default") is not False


def resolve(listing=None, switched=None):
    """(wanted, state): each plugin's own switch and whether it is on, its
    requirements counted, exactly like core/services/Plugins.qml."""
    listing = registry() if listing is None else listing
    switched = switches() if switched is None else switched
    by_id = {plugin["id"]: plugin for plugin in listing}
    defaults = profile().get("plugins", {})
    hooks_of_profile = profile().get("themeHooks")
    wanted = {}
    for plugin in listing:
        wanted[plugin["id"]] = switched[plugin["id"]] is True if plugin["id"] in switched else fallback(plugin, defaults, hooks_of_profile)
    state = {}

    def on(name):
        if name not in state:
            plugin = by_id.get(name)
            # a cycle in `requires` reads as off
            state[name] = False
            if plugin:
                state[name] = wanted[name] and all(on(required) for required in plugin.get("requires", []))
        return state[name]

    for name in by_id:
        on(name)
    return wanted, state


def plugins():
    """Every plugin's state, resolved exactly like core/services/Plugins.qml."""
    return resolve()[1]


def switch(plugin_id, on):
    """Switches a plugin like Plugins.qml set(): the switch is dropped when it
    equals the fallback. Switching on also switches on what it requires."""
    listing = registry()
    by_id = {plugin["id"]: plugin for plugin in listing}
    if plugin_id not in by_id:
        return False
    switched = dict(switches())
    _, state = resolve(listing, switched)

    def put(name, value):
        if value == fallback(by_id[name]):
            switched.pop(name, None)
        else:
            switched[name] = value

    def turn_on(name, seen):
        if name in seen or name not in by_id:
            return
        seen.add(name)
        put(name, True)
        for required in by_id[name].get("requires", []):
            if not state.get(required):
                turn_on(required, seen)

    if on:
        turn_on(plugin_id, set())
    else:
        put(plugin_id, False)
    path = state_dir() / "plugins.json"
    path.parent.mkdir(parents=True, exist_ok=True)
    # written in place: the shell watches this file
    with open(path, "w") as handle:
        handle.write(json.dumps(switched, indent="\t", ensure_ascii=False) + "\n")
    return True


def hooks():
    """The theme hooks that are on: every plugin with a `hook` whose state is on.

    Each hook is a plugin (hook-<name> in core/plugins.json), switched like any
    other in >plugins; a host profile's themeHooks only says which ones a
    fresh setup starts with. The profile's order is kept, hooks switched on
    beyond it follow in registry order.
    """
    state = plugins()
    on = [plugin["hook"] for plugin in registry() if "hook" in plugin and state.get(plugin["id"]) is True]
    listed = [hook for hook in profile().get("themeHooks", []) if hook in on]
    return listed + [hook for hook in on if hook not in listed]


def lookup(data, key):
    for part in key.split("."):
        if not isinstance(data, dict) or part not in data:
            return None
        data = data[part]
    return data


def main(args):
    if not args:
        print(__doc__.strip(), file=sys.stderr)
        return 2
    command = args[0]
    if command == "name":
        print(profile_name())
        return 0
    if command == "has" and len(args) == 2:
        return 0 if plugins().get(args[1]) is True else 1
    if command == "plugins":
        for name, on in plugins().items():
            if on:
                print(name)
        return 0
    if command == "get" and len(args) == 2:
        value = lookup(profile(), args[1])
        if value is None:
            return 1
        print(os.path.expanduser(value) if isinstance(value, str) else json.dumps(value))
        return 0
    if command == "hooks":
        for hook in hooks():
            print(hook)
        return 0
    print(__doc__.strip(), file=sys.stderr)
    return 2


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
