"""plugins: the plugins of this PC, listed and switched from the phone like
in the shell's settings (core/services/Plugins.qml). The switches live in
~/.local/state/pshell/plugins.json; the shell watches that file and the hub
publishes the new state (`plugins`) by itself. Another PC only reads the
state; it switches nothing here."""

from .. import config
from ..hub import Refused

KINDS = ("phone", "shell", "cli")


def listing():
    registry = config.host.registry()
    switched = config.host.switches()
    wanted, state = config.host.resolve(registry, switched)
    names = {plugin["id"]: plugin.get("name", plugin["id"]) for plugin in registry}
    categories = []
    plugins = []
    for plugin in registry:
        category = plugin.get("category", "")
        if category not in categories:
            categories.append(category)
        requires = list(plugin.get("requires", []))
        item = {
            "id": plugin["id"], "name": plugin.get("name", plugin["id"]), "category": category, "icon": plugin.get("icon", ""),
            "requires": requires, "wanted": wanted[plugin["id"]], "on": state[plugin["id"]],
            "missing": [names.get(required, required) for required in requires if not state.get(required)],
            "switched": plugin["id"] in switched,
        }
        if plugin.get("group"):
            item["group"] = plugin["group"]
        plugins.append(item)
    return {"host": config.hostname(), "categories": categories, "plugins": plugins}


def setup(hub, _daemon):
    @hub.action("plugins", "list", kinds=KINDS)
    async def list_(_peer, _args):
        return listing()

    @hub.action("plugins", "set", kinds=KINDS)
    async def set_(peer, args):
        plugin = str(args.get("id", ""))
        on = args.get("on") is True
        if plugin == "phone" and not on and getattr(peer, "kind", "") == "phone":
            raise Refused("not-here", "Not from the phone")
        if not config.host.switch(plugin, on):
            raise Refused("unknown-plugin", plugin)
        return listing()
