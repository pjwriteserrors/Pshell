"""Kitchen (docs/kitchen-app.md "pcore", docs/core.md "Kitchen"): what the
Kitchen app asks of core while every PC may be off.

- `POST /api/kitchen/parse {url}`: a recipe page's schema.org/Recipe (JSON-LD,
  also inside `@graph`, lists, HowToSection/HowToStep; else microdata) →
  {name, servings, minutes, image, lines, steps, url}, or {error}. The page
  is fetched with the rules every kitchen fetch has: https only, port 443,
  public addresses only (checked on every hop and on every address the name
  resolves to), 2 MB, 15 s, a browser's user agent.
- `GET /api/kitchen/offers?zip=<plz>[&q=a,b]`: offers of the stores nearby
  from marktguru (unofficial API, as github.com/udondan/marktguru uses it:
  `https://api.marktguru.de/api/v1/offers/search?as=web&q=…&zipCode=…` with
  the header `x-apikey`, the key read from www.marktguru.de's scripts). The
  terms: `q`, else what the household's `kitchen` collection names (shop
  list, low pantry, the week's plan, bought often). Each zip and term at most
  every 6 h; kept in `<state>/kitchen/offers.json` (0600). A failure keeps the
  last good answer and says {error}.
"""
import asyncio
import html
import ipaddress
import json
import os
import re
import socket
import time
from pathlib import Path
from urllib.parse import quote, urljoin, urlsplit

import aiohttp
from aiohttp.abc import AbstractResolver

from . import htmlsel
from .services import body

MAX_BYTES = 2 * 1024 * 1024
TIMEOUT = 15
UA = "Mozilla/5.0 (X11; Linux x86_64; rv:140.0) Gecko/20100101 Firefox/140.0"
HEADERS = {"User-Agent": UA, "Accept": "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8",
           "Accept-Language": "de-DE,de;q=0.9,en;q=0.8"}
HOPS = 6
MAX_LINES = 80
MAX_STEPS = 60

OFFERS_EVERY = 6 * 3600
MARKTGURU = "https://www.marktguru.de"
MARKTGURU_API = "https://api.marktguru.de/api/v1"
MAX_TERMS = 25
PER_TERM = 10
ZIP = re.compile(r"^\d{5}$")
KEEP_ZIPS = 20


class Blocked(Exception):
    """The address is not for kitchen fetches (not https, not public)."""


# ── fetching safely ─────────────────────────────────────────────────────────
def public(address):
    """Whether an IP address is on the public internet."""
    try:
        ip = ipaddress.ip_address(str(address).split("%")[0])
    except ValueError:
        return False
    if ip.version == 6:
        inner = ip.ipv4_mapped or ip.sixtofour or (ip.teredo[1] if ip.teredo else None)
        if inner is not None and not (inner.is_global and not inner.is_multicast):
            return False
        if ip.ipv4_mapped:
            ip = ip.ipv4_mapped
    return ip.is_global and not ip.is_multicast


def check_url(url):
    """→ the url when kitchen may fetch it (scheme, port, a literal address); Blocked else."""
    try:
        parts = urlsplit(str(url or "").strip())
        port = parts.port
    except ValueError:
        raise Blocked("Not an address")
    if parts.scheme != "https" or not parts.hostname:
        raise Blocked("Only https addresses")
    if port not in (None, 443):
        raise Blocked("Only the https port")
    if parts.username or parts.password:
        raise Blocked("No sign-ins in addresses")
    host = parts.hostname
    try:
        ipaddress.ip_address(host.strip("[]"))
        literal = True
    except ValueError:
        literal = False
    if literal and not public(host.strip("[]")):
        raise Blocked("Not a public address")
    if not literal and (host == "localhost" or host.endswith(".localhost") or host.endswith(".local") or "." not in host):
        raise Blocked("Not a public address")
    return parts.geturl()


class PublicResolver(AbstractResolver):
    """Resolves like aiohttp does and refuses a name with any address that is not public,
    so a name cannot point at the Pi, the LAN or the router (also after a redirect)."""

    def __init__(self, inner=None):
        self.inner = inner or aiohttp.ThreadedResolver()

    async def resolve(self, host, port=0, family=socket.AF_INET):
        infos = await self.inner.resolve(host, port, family)
        if not infos or any(not public(info["host"]) for info in infos):
            raise Blocked("Not a public address")
        return infos

    async def close(self):
        await self.inner.close()


def session(resolver=None):
    connector = aiohttp.TCPConnector(resolver=resolver or PublicResolver(), limit=8, ttl_dns_cache=0, use_dns_cache=False)
    return aiohttp.ClientSession(connector=connector, headers=HEADERS, trust_env=False,
                                 timeout=aiohttp.ClientTimeout(total=TIMEOUT, connect=8))


def charset_of(response, raw):
    if response.charset:
        return response.charset
    found = re.search(rb"""<meta[^>]+charset=["']?([A-Za-z0-9_-]+)""", bytes(raw[:4096]), re.I)
    return found.group(1).decode() if found else "utf-8"


async def fetch(url, opened=None):
    """→ (final url, status, text) of an https page; redirects followed by hand,
    each hop checked; at most MAX_BYTES read. Blocked or OSError-like on failure."""
    own = opened is None
    client = opened or session()
    try:
        for _ in range(HOPS):
            url = check_url(url)
            async with client.get(url, allow_redirects=False) as response:
                if response.status in (301, 302, 303, 307, 308) and response.headers.get("Location"):
                    url = urljoin(url, response.headers["Location"])
                    continue
                raw = bytearray()
                async for chunk in response.content.iter_chunked(65536):
                    raw.extend(chunk)
                    if len(raw) >= MAX_BYTES:
                        del raw[MAX_BYTES:]
                        break
                try:
                    text = raw.decode(charset_of(response, raw), errors="replace")
                except LookupError:
                    text = raw.decode("utf-8", errors="replace")
                return url, response.status, text
        raise Blocked("Too many redirects")
    finally:
        if own:
            await client.close()


# ── the recipe of a page ────────────────────────────────────────────────────
DURATION = re.compile(r"^P(?:(?P<y>[\d.]+)Y)?(?:(?P<mo>[\d.]+)M)?(?:(?P<w>[\d.]+)W)?(?:(?P<d>[\d.]+)D)?"
                      r"(?:T(?:(?P<h>[\d.]+)H)?(?:(?P<m>[\d.]+)M)?(?:(?P<s>[\d.]+)S)?)?$", re.I)


def minutes_of(value):
    """ISO-8601 duration (PT1H30M, P0DT0H45M), a number of minutes or "45 min" → minutes (int) or None."""
    if isinstance(value, list):
        value = value[0] if value else None
    if isinstance(value, bool) or value is None:
        return None
    if isinstance(value, (int, float)):
        return int(round(value)) if 0 <= value < 100000 else None
    text = str(value).strip()
    found = DURATION.match(text)
    if found and any(found.groupdict().values()):
        g = {k: float(v or 0) for k, v in found.groupdict().items()}
        total = (g["y"] * 525600 + g["mo"] * 43200 + g["w"] * 10080 + g["d"] * 1440 + g["h"] * 60 + g["m"] + g["s"] / 60)
        return int(round(total)) if total < 100000 else None
    hours = re.search(r"(\d+(?:[.,]\d+)?)\s*(?:h|std|stunde|hour)", text, re.I)
    mins = re.search(r"(\d+)\s*(?:m|min)", text, re.I)
    if hours or mins:
        return int(round(float(hours.group(1).replace(",", ".")) * 60 if hours else 0) + (int(mins.group(1)) if mins else 0))
    if re.fullmatch(r"\d+", text):
        return int(text)
    return None


def servings_of(value):
    """recipeYield ("4", 4, "4 Portionen", ["4", "4 servings"]) → int, 0 when unknown."""
    for item in value if isinstance(value, list) else [value]:
        if isinstance(item, bool) or item is None:
            continue
        if isinstance(item, (int, float)):
            if 0 < item <= 1000:
                return int(round(item))
            continue
        found = re.search(r"\d+", str(item))
        if found and 0 < int(found.group()) <= 1000:
            return int(found.group())
    return 0


def text_of(value, limit=2000):
    """A JSON-LD string → plain text (tags out, entities resolved, spaces folded)."""
    if isinstance(value, dict):
        value = value.get("text") or value.get("name") or ""
    if isinstance(value, list):
        value = " ".join(str(v) for v in value if isinstance(v, (str, int, float)))
    text = re.sub(r"<[^>]*>", " ", str(value or ""))
    text = re.sub(r"\s+", " ", html.unescape(html.unescape(text))).strip()
    return re.sub(r" ([.,;:!?)])", r"\1", text)[:limit]


def steps_of(value, depth=0):
    """recipeInstructions in any of its shapes → [text]."""
    if depth > 6 or value is None:
        return []
    if isinstance(value, str):
        text = html.unescape(value)
        if re.search(r"<(?:li|p|br)\b", text, re.I):
            parts = re.split(r"<(?:/?li|/?p|br\s*/?)[^>]*>", text, flags=re.I)
        else:
            parts = re.split(r"\n+", text)
        return [t for t in (text_of(p) for p in parts) if t]
    if isinstance(value, list):
        out = []
        for item in value:
            out += steps_of(item, depth + 1)
        return out
    if isinstance(value, dict):
        if htmlsel.is_a(value, "HowToSection") or htmlsel.is_a(value, "ItemList") or ("itemListElement" in value and "text" not in value):
            return steps_of(value.get("itemListElement"), depth + 1)
        if htmlsel.is_a(value, "ListItem") and isinstance(value.get("item"), (dict, list)):
            return steps_of(value["item"], depth + 1)
        text = text_of(value.get("text") or value.get("name") or value.get("description") or "")
        return [text] if text else []
    return []


def lines_of(value):
    items = value if isinstance(value, list) else [value] if value else []
    out = []
    for item in items:
        text = text_of(item, 300)
        if text:
            out.append(text)
    return out


def recipe(name, yields, minutes, image, lines, steps, url):
    if not lines and not steps:
        return None
    return {"name": text_of(name, 200), "servings": servings_of(yields), "minutes": minutes or 0,
            "image": image if image.startswith("https://") else "", "lines": lines[:MAX_LINES],
            "steps": steps[:MAX_STEPS], "url": url}


def from_json_ld(root, url):
    for block in htmlsel.json_blocks(root):
        for thing in htmlsel.things(block):
            if not htmlsel.is_a(thing, "Recipe"):
                continue
            total = minutes_of(thing.get("totalTime"))
            if total is None:
                parts = [minutes_of(thing.get(k)) for k in ("prepTime", "cookTime", "performTime")]
                total = sum(p for p in parts if p) or None
            image = urljoin(url, htmlsel.first_text(thing.get("image"))) if thing.get("image") else ""
            found = recipe(thing.get("name") or thing.get("headline"), thing.get("recipeYield") or thing.get("yield"), total, image,
                           lines_of(thing.get("recipeIngredient") or thing.get("ingredients")),
                           steps_of(thing.get("recipeInstructions")), url)
            if found:
                return found
    return None


def scoped(node):
    return "itemscope" in node.attrs


def props(item):
    """The itemprop elements of a microdata item, not those of items inside it: [(name, node)]."""
    out = []
    stack = list(reversed(item.elements()))
    while stack:
        node = stack.pop()
        for name in node.attrs.get("itemprop", "").split():
            out.append((name, node))
        if not scoped(node):
            stack.extend(reversed(node.elements()))
    return out


def prop_value(node):
    for attr in ("content", "datetime"):
        if node.attrs.get(attr):
            return node.attrs[attr].strip()
    if node.tag in ("img", "source", "video", "audio", "iframe", "embed"):
        return node.attrs.get("src", "")
    if node.tag in ("a", "link", "area"):
        return node.attrs.get("href", "")
    if node.tag == "meta":
        return node.attrs.get("content", "")
    return node.inner_text(4000)


def micro_steps(node):
    if scoped(node):
        inner = [v for k, v in props(node) if k in ("itemListElement", "step")]
        if inner:
            out = []
            for child in inner:
                out += micro_steps(child)
            return out
        texts = [prop_value(v) for k, v in props(node) if k in ("text", "name")]
        return [t for t in (text_of(x) for x in texts[:1]) if t]
    items = [n for n in node.walk() if n.tag == "li" and n is not node]
    if items:
        return [t for t in (n.inner_text(2000) for n in items) if t]
    return [t for t in (text_of(p) for p in re.split(r"\n+", node.inner_text(8000))) if t]


def from_microdata(root, url):
    for node in root.walk():
        if not scoped(node) or not re.search(r"schema\.org/Recipe\b", node.attrs.get("itemtype", "")):
            continue
        found = props(node)
        first = {}
        for name, prop in found:
            first.setdefault(name, prop)
        total = minutes_of(prop_value(first["totalTime"])) if "totalTime" in first else None
        if total is None:
            parts = [minutes_of(prop_value(first[k])) for k in ("prepTime", "cookTime") if k in first]
            total = sum(p for p in parts if p) or None
        image = urljoin(url, prop_value(first["image"])) if "image" in first else ""
        lines = [text_of(prop_value(p), 300) for k, p in found if k in ("recipeIngredient", "ingredients")]
        steps = []
        for k, p in found:
            if k == "recipeInstructions":
                steps += micro_steps(p)
        result = recipe(prop_value(first["name"]) if "name" in first else "",
                        prop_value(first["recipeYield"]) if "recipeYield" in first else None,
                        total, image, [line for line in lines if line], steps, url)
        if result:
            return result
    return None


def recipe_of(text, url):
    """A page's HTML → the recipe dict, or None."""
    root = htmlsel.parse(text)
    found = from_json_ld(root, url) or from_microdata(root, url)
    if found and not found["name"]:
        title = next((n for n in root.walk() if n.tag == "title"), None)
        found["name"] = title.inner_text(200) if title else ""
    return found


# ── offers ──────────────────────────────────────────────────────────────────
def money(value):
    if isinstance(value, bool) or value is None:
        return None
    try:
        found = float(value)
    except (TypeError, ValueError):
        return None
    return round(found, 2) if 0 <= found < 100000 else None


def offer_of(item):
    """One result of marktguru's offers/search → {title, store, price, was, until, url}, or None."""
    if not isinstance(item, dict):
        return None
    product = (item.get("product") or {}).get("name") if isinstance(item.get("product"), dict) else ""
    brand = (item.get("brand") or {}).get("name") if isinstance(item.get("brand"), dict) else ""
    title = str(product or item.get("description") or "").strip()
    if brand and brand.lower() not in title.lower():
        title = f"{brand} {title}".strip()
    price = money(item.get("price"))
    if not title or price is None:
        return None
    stores = [str(a.get("name") or "").strip() for a in item.get("advertisers") or [] if isinstance(a, dict)]
    dates = [d for d in item.get("validityDates") or [] if isinstance(d, dict) and d.get("to")]
    until = max(str(d["to"])[:10] for d in dates) if dates else ""
    was = money(item.get("oldPrice"))
    link = str(item.get("externalUrl") or "")
    return {"title": title[:200], "store": next((s for s in stores if s), "")[:80], "price": price,
            "was": was if was and was > price else None, "until": until if re.fullmatch(r"\d{4}-\d{2}-\d{2}", until) else "",
            "url": link if link.startswith("https://") else ""}


def offers_of(data):
    found, seen = [], set()
    for item in (data or {}).get("results") or [] if isinstance(data, dict) else []:
        offer = offer_of(item)
        if offer is None:
            continue
        key = item.get("id") or (offer["title"], offer["store"], offer["price"])
        if key in seen:
            continue
        seen.add(key)
        found.append(offer)
    return found


KEY_HEADER = re.compile(r"""x-apikey\s*['"]?\s*[:=]\s*['"]([^'"]{10,})['"]""", re.I)
KEY_PLAIN = re.compile(r"""apiKey['"]?\s*[:=]\s*['"]([^'"]{10,})['"]""", re.I)   # also JSON: "apiKey":"…"
KEY_B64 = re.compile(r"[A-Za-z0-9+/]{40,80}={0,2}")
SCRIPT = re.compile(r"""<script[^>]+src=["']([^"']+)["']""", re.I)


def key_candidates(text):
    """Where marktguru's web page keeps its API key (as udondan/marktguru's auth.ts looks for it)."""
    found = []
    for pattern in (KEY_HEADER, KEY_PLAIN):
        found += pattern.findall(text)
    found += [m for m in KEY_B64.findall(text) if 40 <= len(m) <= 60 and "=" in m]
    return list(dict.fromkeys(found))


def household_terms(db, now=None):
    """What to look for: the shop list, the low pantry, the coming week's plan, what was bought often."""
    from .sync import HOUSEHOLD
    now = time.time() if now is None else now
    rows = db.all("SELECT id, fields FROM sync_records WHERE owner=? AND col='kitchen' AND scope='household' AND deleted=0", HOUSEHOLD)
    records = {}
    for row in rows:
        try:
            records[row["id"]] = json.loads(row["fields"])
        except ValueError:
            continue
    terms = []

    def add(name):
        name = re.sub(r"\s+", " ", str(name or "")).strip()[:60]
        if name and name.lower() not in {t.lower() for t in terms}:
            terms.append(name)

    for rid, f in sorted(records.items()):
        if rid.startswith("it:") and not f.get("got"):
            add(f.get("name"))
    for rid, f in sorted(records.items()):
        if rid.startswith("pt:"):
            amount, pack = money(f.get("amount")), money(f.get("pack"))
            if pack and amount is not None and amount < pack / 4:
                add(f.get("name"))
    today = time.strftime("%Y-%m-%d", time.localtime(now))
    week = time.strftime("%Y-%m-%d", time.localtime(now + 7 * 86400))
    for rid, f in sorted(records.items()):
        if rid.startswith("pl:") and today <= rid[3:13] <= week:
            dish = records.get(str(f.get("recipe") or "")) or {}
            for part in dish.get("parts") or []:
                if isinstance(part, dict):
                    add(part.get("name"))
    counts = {}
    for rid, f in records.items():
        if rid.startswith("bon:") and (money(f.get("at")) or 0) / 1000 > now - 60 * 86400:
            for item in f.get("items") or []:
                if isinstance(item, dict) and item.get("name"):
                    name = str(item["name"]).strip()
                    counts[name] = counts.get(name, 0) + 1
    for name, n in sorted(counts.items(), key=lambda kv: (-kv[1], kv[0]))[:8]:
        if n >= 3:
            add(name)
    return terms[:MAX_TERMS]


def household_zip(db):
    from .sync import HOUSEHOLD
    raw = db.value("SELECT fields FROM sync_records WHERE owner=? AND col='kitchen' AND scope='household' AND id='settings' AND deleted=0", HOUSEHOLD)
    try:
        return str(json.loads(raw).get("zip") or "").strip() if raw else ""
    except (ValueError, AttributeError):
        return ""


class Offers:
    def __init__(self, state):
        self.dir = Path(state) / "kitchen"
        self.path = self.dir / "offers.json"
        self.data = self.load()
        self.locks = {}
        self.get = self.http_get          # (url, headers) → (status, text); the tests put a fake here

    def load(self):
        try:
            data = json.loads(self.path.read_text())
        except (OSError, ValueError):
            data = {}
        data.setdefault("key", "")
        data.setdefault("zips", {})
        return data

    def save(self):
        self.dir.mkdir(parents=True, exist_ok=True)
        temp = self.path.with_suffix(".tmp")
        with open(os.open(temp, os.O_WRONLY | os.O_CREAT | os.O_TRUNC, 0o600), "w") as out:
            json.dump(self.data, out, separators=(",", ":"))
        os.replace(temp, self.path)

    async def http_get(self, url, headers=None):
        async with session() as client:
            async with client.get(check_url(url), headers=headers or {}, allow_redirects=False) as response:
                raw = await response.content.read(MAX_BYTES)
                return response.status, raw.decode("utf-8", errors="replace")

    async def search(self, key, zip_code, term):
        url = f"{MARKTGURU_API}/offers/search?as=web&q={quote(term)}&limit={PER_TERM}&offset=0&zipCode={zip_code}"
        return await self.get(url, {"x-apikey": key, "Accept": "application/json"})

    async def find_key(self):
        """Reads the API key from marktguru's own web page and its scripts; tries each until one answers."""
        page = None
        for path in ("/", "/search?q=test"):
            status, text = await self.get(MARKTGURU + path)
            if status == 200:
                page = text
                break
        if page is None:
            raise RuntimeError("marktguru's page did not answer")
        candidates = key_candidates(page)
        for src in SCRIPT.findall(page)[:20]:
            src = "https:" + src if src.startswith("//") else urljoin(MARKTGURU + "/", src)
            try:
                status, text = await self.get(src)
            except (Blocked, aiohttp.ClientError, asyncio.TimeoutError):
                continue
            if status == 200:
                candidates += [c for c in key_candidates(text) if c not in candidates]
        for candidate in candidates:
            status, _ = await self.search(candidate, "10115", "milch")
            if status == 200:
                self.data["key"] = candidate
                return candidate
        raise RuntimeError("No marktguru key found")

    async def term(self, zip_code, term):
        key = self.data["key"] or await self.find_key()
        status, text = await self.search(key, zip_code, term)
        if status in (401, 403):
            key = await self.find_key()
            status, text = await self.search(key, zip_code, term)
        if status != 200:
            raise RuntimeError(f"marktguru answered HTTP {status}")
        return offers_of(json.loads(text))

    async def offers(self, zip_code, terms, now=None):
        """→ {updated, offers} for those terms (each asked at most every 6 h), or {error} (with the last good ones)."""
        now = time.time() if now is None else now
        lock = self.locks.setdefault(zip_code, asyncio.Lock())
        async with lock:
            place = self.data["zips"].setdefault(zip_code, {"terms": {}, "used": now})
            place["used"] = now
            error = ""
            changed = False
            for term in terms:
                kept = place["terms"].get(term.lower())
                if kept and now - kept["at"] < OFFERS_EVERY:
                    continue
                if error:
                    continue
                try:
                    found = await self.term(zip_code, term)
                except (Blocked, aiohttp.ClientError, asyncio.TimeoutError, OSError, ValueError, RuntimeError) as failure:
                    error = str(failure) or type(failure).__name__
                    continue
                place["terms"][term.lower()] = {"at": now, "offers": found}
                changed = True
            # what is no longer asked for goes after a day
            for name in [n for n, v in place["terms"].items() if now - v["at"] > 86400 and n not in {t.lower() for t in terms}]:
                del place["terms"][name]
            if len(self.data["zips"]) > KEEP_ZIPS:
                for old in sorted(self.data["zips"], key=lambda z: self.data["zips"][z].get("used", 0))[:-KEEP_ZIPS]:
                    del self.data["zips"][old]
            if changed or error:
                self.save()
            wanted = [place["terms"][t.lower()] for t in terms if t.lower() in place["terms"]]
            found, seen = [], set()
            for entry in wanted:
                for offer in entry["offers"]:
                    key = (offer["title"], offer["store"], offer["price"])
                    if key not in seen:
                        seen.add(key)
                        found.append(offer)
            out = {"updated": int(min((e["at"] for e in wanted), default=0) * 1000), "offers": found}
            if error:
                out["error"] = error[:200]
            return out


# ── HTTP ────────────────────────────────────────────────────────────────────
def member(request):
    from .calendar import member_of, signed_in
    return member_of(request, signed_in(request))


async def parse_url(request):
    member(request)
    data = await body(request)
    url = str(data.get("url") or "").strip()
    if not url or len(url) > 2000:
        raise ValueError("url is missing")
    try:
        final, status, text = await request.app["kitchen_fetch"](url)
    except Blocked:
        return {"error": "not_allowed"}
    except (aiohttp.ClientError, asyncio.TimeoutError, OSError, UnicodeError, ValueError):
        return {"error": "unreachable"}
    if status != 200:
        return {"error": "unreachable"}
    found = await asyncio.to_thread(recipe_of, text, final)
    return found or {"error": "no_recipe"}


async def get_offers(request):
    member(request)
    db = request.app["db"]
    zip_code = str(request.query.get("zip") or "").strip() or household_zip(db)
    if not ZIP.match(zip_code):
        raise ValueError("zip is a German postcode (5 digits)")
    if request.query.get("q"):
        terms = [t for t in (re.sub(r"\s+", " ", t).strip()[:60] for t in request.query["q"].split(",")) if t][:MAX_TERMS]
    else:
        terms = household_terms(db)
    terms = list(dict.fromkeys(terms))
    if not terms:
        return {"updated": 0, "offers": []}
    return await request.app["kitchen_offers"].offers(zip_code, terms)


def routes(app):
    app["kitchen_fetch"] = fetch
    app["kitchen_offers"] = Offers(app["config"].state)
    app.router.add_post("/api/kitchen/parse", parse_url)
    app.router.add_get("/api/kitchen/offers", get_offers)
