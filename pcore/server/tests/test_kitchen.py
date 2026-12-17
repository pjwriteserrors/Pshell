"""Kitchen (kitchen.py): recipes from JSON-LD (plain, @graph, lists,
HowToSection/HowToStep, HTML in strings) and microdata, durations and
yields; the fetch rules (https, port 443, public addresses only, every
redirect and every resolved address checked); marktguru's offers normalised
from a recorded-shaped answer, kept 6 h per zip and term, a failure keeping
the last good ones; over HTTP: members only, `kitchen` shared with the
household. Nothing is fetched from the net (fetch and marktguru are faked)."""
import asyncio
import json
import time

from common import Client, Core, run  # noqa: E402
from pshell_core import kitchen as mod  # noqa: E402
from pshell_core import sync as sync_mod  # noqa: E402

URL = "https://www.example-recipes.de/rezept/123"

PLAIN = """<html><head><title>Pasta – Example</title>
<script type="application/ld+json">{"@context": "https://schema.org", "@type": "Recipe", "name": "Spaghetti &amp; Tomaten",
 "recipeYield": ["4", "4 Portionen"], "totalTime": "PT1H5M", "image": ["/img/pasta.jpg"],
 "recipeIngredient": ["400 g Spaghetti", "800 g <b>Tomaten</b>", ""],
 "recipeInstructions": "Wasser kochen.\\nNudeln kochen.\\n\\nSoße rühren."}</script></head><body></body></html>"""

GRAPH = """<script type="application/ld+json">{"@context": "https://schema.org", "@graph": [
 {"@type": "WebPage", "name": "Page"}, {"@type": "Person", "name": "Ann"},
 {"@type": ["Recipe", "NewsArticle"], "name": "Linsencurry", "recipeYield": 2, "prepTime": "PT10M", "cookTime": "P0DT0H25M",
  "image": {"@type": "ImageObject", "url": "https://cdn.example.de/curry.jpg"},
  "recipeIngredient": ["200 g rote Linsen", "1 Dose Kokosmilch"],
  "recipeInstructions": [
   {"@type": "HowToSection", "name": "Vorbereiten", "itemListElement": [
     {"@type": "HowToStep", "text": "Zwiebel <i>würfeln</i>."}, {"@type": "HowToStep", "name": "Linsen waschen."}]},
   {"@type": "HowToSection", "name": "Kochen", "itemListElement": [{"@type": "HowToStep", "text": "Alles 25 min köcheln."}]}]}]}</script>"""

LIST = """<script type="application/ld+json">[{"@type": "BreadcrumbList"}, {"@type": "Recipe", "name": "Pfannkuchen",
 "recipeYield": "8 Stück", "totalTime": "PT0.5H", "recipeIngredient": ["250 g Mehl", "3 Eier"],
 "recipeInstructions": ["Teig rühren.", {"@type": "HowToStep", "text": "Ausbacken."}]}]</script>
<script type="application/ld+json">{ broken json </script>"""

HTML_STEPS = """<script type="application/ld+json">{"@type": "Recipe", "name": "Salat", "recipeIngredient": ["1 Kopfsalat"],
 "recipeInstructions": "<ol><li>Waschen.</li><li>Schneiden &amp; anmachen.</li></ol>"}</script>"""

MICRO = """<html><body><div itemscope itemtype="https://schema.org/Recipe">
 <h1 itemprop="name">Kartoffelsuppe</h1>
 <img itemprop="image" src="https://img.example.de/suppe.jpg">
 <div itemprop="author" itemscope itemtype="https://schema.org/Person"><span itemprop="name">Not the name</span></div>
 <meta itemprop="recipeYield" content="3 Portionen">
 <time itemprop="prepTime" datetime="PT15M">15 min</time><time itemprop="cookTime" datetime="PT30M">30 min</time>
 <ul><li itemprop="recipeIngredient">1 kg Kartoffeln</li><li itemprop="recipeIngredient">1 l Brühe</li></ul>
 <ol itemprop="recipeInstructions"><li>Schälen.</li><li>Kochen.</li><li>Pürieren.</li></ol>
</div></body></html>"""

NONE = "<html><head><title>Blog</title></head><body><p>No recipe here.</p></body></html>"

# the shape of api.marktguru.de/api/v1/offers/search (the fields udondan/marktguru's api.ts reads)
MARKT = {"totalResults": 4, "results": [
    {"id": 101, "price": 1.99, "oldPrice": 2.79, "description": "je 500-g-Packung", "externalUrl": None,
     "product": {"id": 1, "name": "Spaghetti"}, "brand": {"name": "Barilla"}, "advertisers": [{"name": "REWE"}],
     "validityDates": [{"from": "2026-12-14T00:00:00Z", "to": "2026-12-20T22:59:59Z"}], "referencePrice": 3.98,
     "unit": {"shortName": "kg"}, "volume": 0.5, "quantity": 1},
    {"id": 102, "price": 0.89, "oldPrice": None, "description": "", "externalUrl": "https://www.lidl.de/p/123",
     "product": {"id": 2, "name": "Barilla Spaghetti n.5"}, "brand": {"name": "Barilla"}, "advertisers": [{"name": "Lidl"}],
     "validityDates": [{"from": "2026-12-15", "to": "2026-12-19T22:59:59Z"}]},
    {"id": 101, "price": 1.99, "product": {"name": "Spaghetti"}, "advertisers": [{"name": "REWE"}]},
    {"id": 103, "price": None, "product": {"name": "No price"}},
    {"id": 104, "price": 1.49, "oldPrice": 0.99, "product": {"name": "Odd"}, "brand": None, "advertisers": [],
     "validityDates": [], "externalUrl": "http://plain.example/"}]}


def units():
    assert mod.minutes_of("PT1H30M") == 90 and mod.minutes_of("P0DT0H45M") == 45 and mod.minutes_of("PT20M40S") == 21
    assert mod.minutes_of("P1D") == 1440 and mod.minutes_of(25) == 25 and mod.minutes_of("45 min") == 45
    assert mod.minutes_of("1 Std. 10 Min.") == 70 and mod.minutes_of("") is None and mod.minutes_of("P") is None
    assert mod.minutes_of(True) is None and mod.minutes_of(["PT5M"]) == 5
    assert mod.servings_of("4 Portionen") == 4 and mod.servings_of(["", "6 servings"]) == 6 and mod.servings_of(2.0) == 2
    assert mod.servings_of(None) == 0 and mod.servings_of("a few") == 0 and mod.servings_of(True) == 0

    r = mod.recipe_of(PLAIN, URL)
    assert r == {"name": "Spaghetti & Tomaten", "servings": 4, "minutes": 65, "image": "https://www.example-recipes.de/img/pasta.jpg",
                 "lines": ["400 g Spaghetti", "800 g Tomaten"], "steps": ["Wasser kochen.", "Nudeln kochen.", "Soße rühren."],
                 "url": URL}, r
    r = mod.recipe_of(GRAPH, URL)
    assert r["name"] == "Linsencurry" and r["servings"] == 2 and r["minutes"] == 35 and r["image"] == "https://cdn.example.de/curry.jpg", r
    assert r["steps"] == ["Zwiebel würfeln.", "Linsen waschen.", "Alles 25 min köcheln."] and len(r["lines"]) == 2, r
    r = mod.recipe_of(LIST, URL)
    assert r["name"] == "Pfannkuchen" and r["servings"] == 8 and r["minutes"] == 30 and r["steps"] == ["Teig rühren.", "Ausbacken."] and r["image"] == "", r
    r = mod.recipe_of(HTML_STEPS, URL)
    assert r["steps"] == ["Waschen.", "Schneiden & anmachen."] and r["servings"] == 0 and r["minutes"] == 0, r
    r = mod.recipe_of(MICRO, URL)
    assert r == {"name": "Kartoffelsuppe", "servings": 3, "minutes": 45, "image": "https://img.example.de/suppe.jpg",
                 "lines": ["1 kg Kartoffeln", "1 l Brühe"], "steps": ["Schälen.", "Kochen.", "Pürieren."], "url": URL}, r
    assert mod.recipe_of(NONE, URL) is None

    # the fetch rules
    for bad in ("http://example.de/", "ftp://example.de/", "https://127.0.0.1/", "https://[::1]/", "https://10.1.2.3/x",
                "https://192.168.1.1/", "https://169.254.169.254/latest", "https://localhost/", "https://router/",
                "https://printer.local/", "https://example.de:8443/", "https://user:pw@example.de/", "https://[::ffff:127.0.0.1]/",
                "https://100.64.0.1/", "https://0.0.0.0/", "https://[2002:c0a8:0101::1]/", "javascript:alert(1)", ""):
        try:
            mod.check_url(bad)
        except mod.Blocked:
            continue
        raise AssertionError(bad)
    assert mod.check_url("https://www.chefkoch.de/rezepte/1") == "https://www.chefkoch.de/rezepte/1"
    assert mod.public("8.8.8.8") and not mod.public("172.17.0.1") and not mod.public("fe80::1") and not mod.public("224.0.0.1")

    o = mod.offers_of(MARKT)
    assert o == [{"title": "Barilla Spaghetti", "store": "REWE", "price": 1.99, "was": 2.79, "until": "2026-12-20", "url": ""},
                 {"title": "Barilla Spaghetti n.5", "store": "Lidl", "price": 0.89, "was": None, "until": "2026-12-19", "url": "https://www.lidl.de/p/123"},
                 {"title": "Odd", "store": "", "price": 1.49, "was": None, "until": "", "url": ""}], o
    assert mod.offers_of({}) == [] and mod.offers_of(None) == [] and mod.offers_of({"results": "x"}) == []
    assert mod.key_candidates('headers:{"x-apikey":"abcdefghijklmnop"}, apiKey: "qrstuvwxyz0123"') == ["abcdefghijklmnop", "qrstuvwxyz0123"]


class FakeResolver:
    def __init__(self, hosts):
        self.hosts = hosts

    async def resolve(self, host, port=0, family=0):
        return [{"hostname": host, "host": h, "port": port, "family": 2, "proto": 0, "flags": 0} for h in self.hosts[host]]

    async def close(self):
        pass


class FakeResponse:
    def __init__(self, status, headers=None, text=""):
        self.status, self.headers, self.charset = status, headers or {}, "utf-8"
        raw = text.encode()

        class Content:
            async def iter_chunked(self, n):
                for i in range(0, len(raw), n):
                    yield raw[i:i + n]
        self.content = Content()

    async def __aenter__(self):
        return self

    async def __aexit__(self, *a):
        return False


class FakeClient:
    def __init__(self, pages):
        self.pages, self.asked = pages, []

    def get(self, url, allow_redirects=True):
        assert allow_redirects is False
        self.asked.append(url)
        return self.pages[url]


async def fetch_rules():
    # names that resolve to a private address (or one of several) are refused before any connection
    resolver = mod.PublicResolver(FakeResolver({"evil.example": ["127.0.0.1"], "mixed.example": ["93.184.216.34", "192.168.0.10"],
                                               "fine.example": ["93.184.216.34", "2606:2800:220:1::1"]}))
    for host in ("evil.example", "mixed.example"):
        try:
            await resolver.resolve(host, 443)
            raise AssertionError(host)
        except mod.Blocked:
            pass
    assert len(await resolver.resolve("fine.example", 443)) == 2
    # a real session with that resolver: the refusal surfaces as Blocked
    client = mod.session(mod.PublicResolver(FakeResolver({"evil.example": ["10.0.0.1"]})))
    try:
        await mod.fetch("https://evil.example/", client)
        raise AssertionError("fetched")
    except mod.Blocked:
        pass
    finally:
        await client.close()
    # redirects are followed by hand and each hop checked
    fake = FakeClient({"https://a.example/r": FakeResponse(302, {"Location": "/r2"}),
                       "https://a.example/r2": FakeResponse(301, {"Location": "https://b.example/page"}),
                       "https://b.example/page": FakeResponse(200, text=PLAIN),
                       "https://a.example/bad": FakeResponse(302, {"Location": "http://b.example/"}),
                       "https://a.example/inner": FakeResponse(302, {"Location": "https://192.168.178.1/admin"}),
                       "https://a.example/big": FakeResponse(200, text="x" * (mod.MAX_BYTES + 5000))})
    final, status, text = await mod.fetch("https://a.example/r", fake)
    assert (final, status) == ("https://b.example/page", 200) and "Spaghetti" in text
    for url in ("https://a.example/bad", "https://a.example/inner"):
        try:
            await mod.fetch(url, fake)
            raise AssertionError(url)
        except mod.Blocked:
            pass
    assert "https://192.168.178.1/admin" not in fake.asked
    assert len((await mod.fetch("https://a.example/big", fake))[2]) == mod.MAX_BYTES
    loop = {f"https://l.example/{i}": FakeResponse(302, {"Location": f"https://l.example/{i + 1}"}) for i in range(10)}
    try:
        await mod.fetch("https://l.example/0", FakeClient(loop))
        raise AssertionError("loop")
    except mod.Blocked:
        pass


async def main():
    units()
    await fetch_rules()
    core = await Core().start()
    core.add_user("lu", "lu password 1", "admin")
    core.add_user("ev", "ev password 1")
    lu, ev, stranger = Client(core.base), Client(core.base), Client(core.base)
    pages = {"https://r.example/pasta": (200, PLAIN), "https://r.example/none": (200, NONE), "https://r.example/gone": (404, "")}

    async def fake_fetch(url):
        mod.check_url(url)
        if url not in pages:
            raise OSError("no route")
        status, text = pages[url]
        return url, status, text

    core.app["kitchen_fetch"] = fake_fetch
    offers = core.app["kitchen_offers"]
    asked = []
    state = {"down": False, "key": "GOODKEY0123456789=="}

    async def fake_get(url, headers=None):
        asked.append((url, dict(headers or {})))
        if state["down"]:
            raise OSError("unreachable")
        if url == mod.MARKTGURU + "/":
            return 200, '<html><script src="/static/app.js"></script><script src="https://evil.example/x.js"></script></html>'
        if url.endswith("/static/app.js"):
            return 200, f'const c={{"x-apikey":"OLDKEY0123456789"}};var o={{apiKey:"{state["key"]}"}};'
        if url.startswith(mod.MARKTGURU_API + "/offers/search"):
            if (headers or {}).get("x-apikey") != state["key"]:
                return 401, "{}"
            return 200, json.dumps(MARKT)
        return 404, ""

    offers.get = fake_get
    try:
        await lu.login("lu", "lu password 1")
        await ev.login("ev", "ev password 1")
        assert (await stranger.post("/api/kitchen/parse", {"url": "https://r.example/pasta"}))[0] == 401
        assert (await stranger.get("/api/kitchen/offers?zip=10115"))[0] == 401

        status, data = await ev.post("/api/kitchen/parse", {"url": "https://r.example/pasta"})
        assert status == 200 and data["name"] == "Spaghetti & Tomaten" and data["servings"] == 4 and data["url"] == "https://r.example/pasta", data
        assert set(data) == {"name", "servings", "minutes", "image", "lines", "steps", "url"}
        assert (await ev.post("/api/kitchen/parse", {"url": "https://r.example/none"}))[1] == {"error": "no_recipe"}
        assert (await ev.post("/api/kitchen/parse", {"url": "https://r.example/gone"}))[1] == {"error": "unreachable"}
        assert (await ev.post("/api/kitchen/parse", {"url": "https://r.example/down"}))[1] == {"error": "unreachable"}
        assert (await ev.post("/api/kitchen/parse", {"url": "http://r.example/pasta"}))[1] == {"error": "not_allowed"}
        assert (await ev.post("/api/kitchen/parse", {"url": "https://127.0.0.1:8080/api/users"}))[1] == {"error": "not_allowed"}
        assert (await ev.post("/api/kitchen/parse", {}))[0] == 400

        # offers: the key read from marktguru's page (the dead one skipped), 6 h per zip and term
        assert (await ev.get("/api/kitchen/offers?zip=abc"))[0] == 400
        assert (await ev.get("/api/kitchen/offers?zip=10115"))[1] == {"updated": 0, "offers": []}     # nothing to look for
        status, data = await ev.get("/api/kitchen/offers?zip=10115&q=Spaghetti,%20spaghetti%20")
        assert status == 200 and [o["store"] for o in data["offers"]] == ["REWE", "Lidl", ""] and data["updated"] > 0, data
        searches = [u for u, _ in asked if "/offers/search" in u]
        assert any("zipCode=10115" in u and "q=Spaghetti" in u for u in searches), searches
        assert offers.data["key"] == state["key"]
        assert oct((core.state / "kitchen" / "offers.json").stat().st_mode & 0o777) == "0o600"
        n = len(asked)
        assert (await lu.get("/api/kitchen/offers?zip=10115&q=spaghetti"))[1]["offers"] == data["offers"]
        assert len(asked) == n                                            # from the cache
        # the household's list gives the terms when there is no q
        now_ms = int(time.time() * 1000)
        clock = f"{now_ms:015d}-0000-p"
        recs = [{"id": "it:1", "fields": {"name": "Milch", "got": False}}, {"id": "it:2", "fields": {"name": "Brot", "got": True}},
                {"id": "pt:mehl", "fields": {"name": "Mehl", "amount": 100, "pack": 1000}},
                {"id": "pt:reis", "fields": {"name": "Reis", "amount": 900, "pack": 1000}},
                {"id": "settings", "fields": {"zip": "80331"}}]
        for r in recs:
            r["clocks"] = {k: clock for k in r["fields"]}
        status, out = await ev.post("/api/sync/kitchen", {"scope": "household", "records": recs})
        assert status == 200, out
        assert (await lu.get("/api/sync/kitchen?scope=household"))[1]["records"][0]["id"] == "it:1"
        assert mod.household_terms(core.app["db"]) == ["Milch", "Mehl"]
        status, data = await lu.get("/api/kitchen/offers")
        assert status == 200 and data["offers"], data
        assert any("zipCode=80331" in u and "q=Milch" in u for u, _ in asked)
        # a key that stopped working is read again
        state["key"] = "NEWKEY0123456789abcdef=="
        offers.data["zips"].clear()
        assert (await lu.get("/api/kitchen/offers?zip=10115&q=Butter"))[1]["offers"]
        assert offers.data["key"] == state["key"]
        # marktguru away: {error} and the last good offers kept
        state["down"] = True
        offers.data["zips"]["10115"]["terms"]["butter"]["at"] -= mod.OFFERS_EVERY + 1
        status, data = await lu.get("/api/kitchen/offers?zip=10115&q=Butter")
        assert status == 200 and data["error"] and len(data["offers"]) == 3, data
        status, data = await lu.get("/api/kitchen/offers?zip=12345&q=Butter")
        assert data["error"] and data["offers"] == [], data
        assert json.loads((core.state / "kitchen" / "offers.json").read_text())["zips"]["10115"]["terms"]["butter"]["offers"]
        assert "kitchen" in sync_mod.HOUSEHOLD_COLS
    finally:
        for c in (lu, ev, stranger):
            await c.close()
        await core.stop()


if __name__ == "__main__":
    run(main)
