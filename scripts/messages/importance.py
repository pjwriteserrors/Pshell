"""What counts as important mail (docs/messages-app.md "Important"): the
mailboxes' notify level "Important only" lets these through, on the PC and
on the phone (the Messages app reads `important` of a chat).

Important is a mail that came in, unread, and
- is from someone of a customer (customers.json), or
- was sent with high importance, or
- was addressed to one of the mailbox's own addresses (To, not only Cc or a
  list), is not an automatic one (out of office, notification) and not from a
  newsletter sender (newsletters.py found it with a List-Unsubscribe), and
  Outlook did not put it under "Other".

Pure functions over the daemon's dicts, so the tests need no mailbox.
"""

from __future__ import annotations

import json
from pathlib import Path

LEVELS = ("important", "all", "never")
DEFAULT = "important"


def domain(email):
    return str(email or "").rpartition("@")[2].lower()


def customer_people(customers, account=None, first=""):
    """{email: customer id} of the customers of `account` (all when None).
    `first`: the mailbox the customers made before each had one belong to."""
    found = {}
    for customer in customers or []:
        if not isinstance(customer, dict) or not customer.get("id"):
            continue
        if account is not None and (customer.get("account") or first) != account:
            continue
        for email in customer.get("people") or []:
            found[str(email).lower()] = str(customer["id"])
    return found


def load_customers(path):
    try:
        data = json.loads(Path(path).read_text())
    except (OSError, ValueError):
        return []
    return data if isinstance(data, list) else []


def newsletter_domains(senders):
    """{(account, domain)} of the newsletter senders found in the private mailboxes."""
    return {(str(sender.get("account") or ""), str(sender.get("domain") or "").lower())
            for sender in senders or [] if isinstance(sender, dict) and sender.get("domain")}


def is_newsletter(account, email, newsletters):
    host = domain(email)
    if not host:
        return False
    # a sender's domain or one below it ("news.shop.example" for "shop.example")
    return any(acc == account and (host == known or host.endswith("." + known)) for acc, known in newsletters)


def of_message(message, own, customers, newsletters):
    """Whether a mail that came in is important. `own`: the mailbox's own
    addresses (without the lists), `customers`: {email: id}."""
    if message.get("mine") or message.get("read"):
        return False
    sender = str((message.get("from") or {}).get("email") or "").lower()
    if sender in customers:
        return True
    if message.get("importance") == "high":
        return True
    if message.get("auto") or message.get("focused") is False:
        return False
    if is_newsletter(message.get("account", ""), sender, newsletters):
        return False
    to = {str(entry.get("email") or "").lower() for entry in message.get("to") or []}
    return bool(to & {address.lower() for address in own})


def of_chat(chat, customers, newsletters):
    """A chat (store.chats with `from`, `direct`) is important while it has an
    unread mail that is."""
    if not chat.get("unread") or chat.get("mine"):
        return False
    sender = str(chat.get("from") or "").lower()
    if sender in customers:
        return True
    if chat.get("importance") == "high":
        return True
    if chat.get("auto") or chat.get("focused") is False:
        return False
    if is_newsletter(chat.get("account", ""), sender, newsletters):
        return False
    return bool(chat.get("direct"))


def notifies(level, important):
    """Whether a mail of that importance is told under a mailbox's level."""
    level = level if level in LEVELS else DEFAULT
    return level == "all" or (level == "important" and important)
