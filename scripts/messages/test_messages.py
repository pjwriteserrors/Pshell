#!/usr/bin/env python3
"""Tests for the mail daemon's parts that need no mailbox: what is written
becomes a mail, who it goes to, what counts as unread.

  python3 scripts/messages/test_messages.py
"""
import os
import sys
import tempfile
import unittest
from pathlib import Path

WORK = tempfile.mkdtemp(prefix="pshell-messages-test-")
os.environ["XDG_STATE_HOME"] = f"{WORK}/state"
os.environ["XDG_CACHE_HOME"] = f"{WORK}/cache"
os.environ["PSHELL_MESSAGES_DEMO"] = "1"

sys.path.insert(0, str(Path(__file__).resolve().parent))
import assist  # noqa: E402
import content  # noqa: E402
import daemon as service  # noqa: E402
import importance  # noqa: E402
import store as storage  # noqa: E402
import newsletters  # noqa: E402
from demo import Demo  # noqa: E402
from outlook import Outlook  # noqa: E402
from provider import Failure  # noqa: E402

QT = '''<!DOCTYPE HTML PUBLIC "-//W3C//DTD HTML 4.0//EN" "http://www.w3.org/TR/REC-html40/strict.dtd">
<html><head><meta name="qrichtext" content="1" /><meta charset="utf-8" /><style type="text/css">
p, li { white-space: pre-wrap; }
</style></head><body style=" font-family:'Adwaita Sans'; font-size:13px; font-weight:400; font-style:normal;">
<p style=" margin-top:0px; margin-bottom:0px;">Hello <span style=" font-weight:700;">Tom</span> &amp; all, see www.example.org</p>
<p style="-qt-paragraph-type:empty; margin-top:0px;"><br /></p>
<p style=" margin-top:0px;"><img src="file:///tmp/a b.png" width="200" /><span style=" font-style:italic; text-decoration: underline;">done</span></p></body></html>'''


def emit(*_args, **_fields):
    pass


class Written(unittest.TestCase):
    def test_editor(self):
        html, pictures = content.from_editor(QT, lambda path: 400)
        self.assertEqual(pictures, {"inline0@pshell": "/tmp/a b.png"})
        self.assertEqual(html, '<div>Hello <b>Tom</b> &amp; all, see <a href="https://www.example.org">www.example.org</a></div>'
                               '<div><br></div>'
                               '<div><img src="cid:inline0@pshell" width="400" style="max-width:100%"><i><u>done</u></i></div>')

    def test_editor_runs_nothing(self):
        html, pictures = content.from_editor('<p onclick="x()">a<script>alert(1)</script><img src="https://example.org/track.png"><a href="javascript:x()">b</a></p>')
        self.assertEqual(html, "<div>ab</div>")
        self.assertEqual(pictures, {})

    def test_plain(self):
        self.assertEqual(content.to_html("a <b>\n\nhttps://example.org"), '<div>a &lt;b&gt;</div><div>&nbsp;</div><div><a href="https://example.org">https://example.org</a></div>')


class Assistant(unittest.TestCase):
    """What is worked out for the model instead of asking it."""

    def hello(self, name, text="", signature="", email="a@example.org"):
        return assist.greeting({"to": [{"name": name, "email": email}], "thread": [{"email": email, "text": text, "signature": signature}]})

    def test_first_names(self):
        self.assertEqual(self.hello("Becker, Tom", "Kannst du das ansehen?"), "Hallo Tom,")
        self.assertEqual(self.hello("Dr. Anna Weber", "Passt.\nLG Anna"), "Hallo Anna,")
        self.assertEqual(self.hello("m.lang@example.org", "Danke!\nViele Grüße\nMira Lang"), "Hallo Mira,")
        self.assertEqual(self.hello("Tom Becker", "ok", "<div>Mit freundlichen Grüßen</div><div>Thomas Becker</div>"), "Hallo Thomas,")

    def test_no_first_name(self):
        self.assertEqual(self.hello("Papeterie Nord GmbH", "Ihre Bestellung"), "Hallo,")
        self.assertEqual(self.hello("Papeterie Nord", "Ihre Bestellung", email="service@papeterie.example"), "Hallo,")
        three = [{"name": name, "email": f"{name[0]}@example.org"} for name in ("Anna Weber", "Tom Becker", "Mira Lang")]
        self.assertEqual(assist.greeting({"to": three, "thread": []}), "Hallo zusammen,")
        self.assertEqual(assist.greeting({"to": three[:2], "thread": []}), "Hallo Anna und Tom,")

    def test_thanks_is_no_signature(self):
        self.assertEqual(self.hello("Anna Weber", "Danke Tom, das passt gut.\nViele Grüße\nAnna"), "Hallo Anna,")
        self.assertEqual(self.hello("Anna Weber", "Danke Tom, das passt."), "Hallo Anna,")
        self.assertEqual(assist.tail_cut("Der Fix ist live.\nDanke für deine Geduld.", "Philipp Jung"), "Der Fix ist live.\nDanke für deine Geduld.")

    def test_english(self):
        self.assertEqual(self.hello("Tom Becker", "Thanks for the offer, this is fine with us."), "Hello Tom,")

    def test_du_or_sie(self):
        self.assertEqual(assist.tone({"thread": [{"text": "Können Sie das bitte prüfen?"}]}), "sie")
        self.assertEqual(assist.tone({"thread": [{"text": "Kannst du das prüfen? Sie ist kaputt."}]}), "du")
        self.assertEqual(assist.tone({"thread": [{"text": "Could you check this for us? Thanks and regards"}]}), "en")

    def test_sie_is_greeted_by_surname(self):
        asked = {"email": "s@example.org", "text": "Sehr geehrter Herr Jung,\nkönnen Sie uns ein Angebot schicken?"}
        to = [{"name": "Dr. Sabine Hartmann", "email": "s@example.org"}]
        self.assertEqual(assist.greeting({"to": to, "thread": [asked]}), "Guten Tag Sabine Hartmann,")
        mine = {"mine": True, "text": "Hallo Frau Dr. Hartmann,\ngern."}
        self.assertEqual(assist.greeting({"to": to, "thread": [mine, asked]}), "Hallo Frau Hartmann,")
        self.assertEqual(assist.greeting({"to": [{"name": "Nordwind GmbH", "email": "info@example.org"}], "thread": [dict(asked, email="info@example.org")]}), "Guten Tag,")

    def test_no_regards_after_the_last_sentence(self):
        self.assertEqual(assist.tail_cut("Der Fix ist live.\n\nViele Grüße\nPhilipp Jung", "Philipp Jung"), "Der Fix ist live.")
        self.assertEqual(assist.small("Danke für den Hinweis."), "danke für den Hinweis.")
        self.assertEqual(assist.small("Ihnen vielen Dank."), "Ihnen vielen Dank.")
        self.assertEqual(assist.line("vielen Dank für Ihre Anfrage. Wir senden\ndas Angebot am Donnerstag."), "vielen Dank für Ihre Anfrage.")
        self.assertEqual(assist.line("Wenn z. B. noch etwas  fehlt, melde dich."), "Wenn z. B. noch etwas fehlt, melde dich.")


class Mailbox(unittest.TestCase):
    def setUp(self):
        self.store = storage.Store(Path(WORK) / f"{self.id()}.db")
        self.addCleanup(self.store.db.close)
        self.demo = Demo({"id": "demo", "kind": "demo", "address": "me@example.org"}, self.store, emit)
        self.demo.connect()

    def chat(self, key):
        chats, _people = self.store.chats({"demo": self.demo.own})
        return next(chat for chat in chats if chat["id"] == f"demo|{key}")

    def test_composed(self):
        html, pictures = self.demo.composed({"text": "Hi", "images": ["/tmp/one.png"]})
        self.assertIn("<div>Hi</div>", html)
        self.assertEqual(pictures, {"inline0@pshell": "/tmp/one.png"})
        html, pictures = self.demo.composed({"html": QT, "images": ["/tmp/two.png"]})
        self.assertEqual(list(pictures.values()), ["/tmp/a b.png", "/tmp/two.png"])
        self.assertEqual(self.demo.inline_images({"html": QT}), {"inline0@pshell": "/tmp/a b.png"})

    def test_unread(self):
        self.assertEqual(self.chat("relaunch")["unread"], 2)
        unread = [message["id"] for message in self.store.chat_messages("demo", "relaunch") if not message["read"]]
        self.demo.set_read(unread, True)
        self.assertEqual(self.chat("relaunch")["unread"], 0)
        # what lies in the trash counts for nothing
        self.demo.set_read(unread, False)
        self.demo.move(unread, "trash")
        self.assertEqual(self.chat("relaunch")["unread"], 0)

    def test_send_goes_to_who_was_picked(self):
        self.demo.send({"mode": "replyAll", "reply": "demo-4", "to": ["tom@studio.example"], "cc": [], "bcc": ["boss@example.org"], "text": "Only Tom"})
        sent = self.store.chat_messages("demo", "relaunch")[-1]
        self.assertEqual([entry["email"] for entry in sent["to"]], ["tom@studio.example"])
        self.assertEqual(sent["cc"], [])
        self.assertEqual([entry["email"] for entry in sent["bcc"]], ["boss@example.org"])
        self.assertTrue(sent["mine"])

    def test_preview_quotes_the_chain(self):
        mail = self.demo.preview({"mode": "replyAll", "reply": "demo-4", "to": ["tom@studio.example"], "text": "Fine"})
        self.assertTrue(mail["html"].startswith("<div>Fine</div>"))
        self.assertIn("Thursday 10:00 it is", mail["html"])
        self.assertIn("Could the kickoff move", mail["html"])
        self.assertEqual(mail["subject"], "Re: Relaunch offer")
        # nothing was sent
        self.assertEqual(len(self.store.chat_messages("demo", "relaunch")), 5)

    def test_follow_tells_what_changed(self):
        owner = service.Daemon.__new__(service.Daemon)
        owner.store, owner.opened, owner.told = self.store, "demo|lunch", None
        told = []
        owner.chat_event = lambda worker, key, tips=None: told.append(key)
        worker = type("Worker", (), {"account": {"id": "demo"}, "provider": self.demo})()
        owner.follow(worker)
        self.assertEqual(told, ["lunch"])
        owner.told = owner.mark(self.store.chat_messages("demo", "lunch"))
        owner.follow(worker)
        self.assertEqual(told, ["lunch"])
        self.demo.set_read(["demo-8"], True)
        owner.follow(worker)
        self.assertEqual(told, ["lunch", "lunch"])


class Graph(unittest.TestCase):
    """Outlook against a Graph that only writes down what it is asked."""

    def setUp(self):
        self.store = storage.Store(Path(WORK) / f"{self.id()}.db")
        self.addCleanup(self.store.db.close)
        self.outlook = Outlook({"id": "outlook", "kind": "outlook", "address": "me@example.org"}, self.store, emit)
        self.calls = []
        self.missing = set()

        def request(method, url, body=None, **_more):
            self.calls.append((method, url, body))
            if url == "/$batch":
                return {"responses": [{"id": entry["id"], "status": 404 if entry["url"].rsplit("/", 1)[-1] in self.missing else 200} for entry in body["requests"]]}
            if url.endswith("/createReplyAll") or url.endswith("/createForward"):
                return {"id": "draft", "body": {"content": "<html><body><div>quoted</div></body></html>"}, "toRecipients": [{"emailAddress": {"address": "anna@example.org"}}]}
            if method == "PATCH":
                return {"id": "draft", "subject": "Re: x", **body, "body": body["body"]}
            if method == "POST" and url == "/me/messages":
                return {"id": "draft", **body}
            return {}

        self.outlook.request = request

    def patched(self):
        return next(body for method, url, body in self.calls if method == "PATCH")

    def test_reply_to_who_was_picked(self):
        self.outlook.send({"mode": "replyAll", "reply": "m1", "to": ["tom@example.org"], "cc": [], "text": "Hi"})
        fields = self.patched()
        self.assertEqual(fields["toRecipients"], [{"emailAddress": {"address": "tom@example.org"}}])
        self.assertEqual(fields["ccRecipients"], [])
        self.assertEqual(fields["body"]["content"], "<html><body><div>Hi</div><div>quoted</div></body></html>")
        self.assertEqual(self.calls[-1][:2], ("POST", "/me/messages/draft/send"))

    def test_reply_keeps_outlooks_recipients(self):
        self.outlook.send({"mode": "replyAll", "reply": "m1", "text": "Hi"})
        self.assertEqual(set(self.patched()), {"body"})

    def test_preview_sends_nothing(self):
        mail = self.outlook.preview({"mode": "replyAll", "reply": "m1", "to": ["tom@example.org"], "cc": [], "text": "Hi"})
        self.assertEqual([entry["email"] for entry in mail["to"]], ["tom@example.org"])
        self.assertIn("quoted", mail["html"])
        self.assertFalse(any(url.endswith("/send") for _method, url, _body in self.calls))
        self.assertEqual(self.calls[-1][:2], ("DELETE", "/me/messages/draft"))

    def test_failed_send_leaves_no_draft(self):
        inner = self.outlook.request

        def request(method, url, body=None, **more):
            if url.endswith("/send"):
                raise Failure("Offline")
            return inner(method, url, body, **more)

        self.outlook.request = request
        with self.assertRaises(Failure):
            self.outlook.send({"mode": "new", "to": ["tom@example.org"], "subject": "x", "text": "Hi"})
        self.assertEqual(self.calls[-1][:2], ("DELETE", "/me/messages/draft"))

    def test_a_mail_that_is_gone_does_not_keep_the_others_unread(self):
        base = {"account": "outlook", "chat": "c", "mid": "", "date": 1.0, "folder": "inbox", "read": False, "mine": False}
        self.store.put([dict(base, id="here"), dict(base, id="gone")])
        self.missing = {"gone"}
        self.outlook.set_read(["here", "gone"], True)
        self.assertTrue(self.store.message("outlook", "here")["read"])
        self.assertIsNone(self.store.message("outlook", "gone"))


def head(sender, subject, date, leave, post=""):
    lines = [f"From: {sender}", f"Subject: {subject}", f"Date: {date}", f"List-Unsubscribe: {leave}"]
    return "\r\n".join(lines + ([f"List-Unsubscribe-Post: {post}"] if post else []) + ["", ""]).encode()


class Newsletters(unittest.TestCase):
    def test_senders_are_grouped_and_the_newest_mail_says_how_to_leave(self):
        senders = newsletters.group([
            head("Shop <news@mail.shop.example>", "Old", "Mon, 05 Jan 2026 10:00:00 +0000", "<mailto:out@shop.example?subject=bye>"),
            head("Shop <deals@shop.example>", "New", "Tue, 06 Jan 2026 10:00:00 +0000", "<https://shop.example/u?x=1>, <mailto:out@shop.example>", "List-Unsubscribe=One-Click"),
            head("Paper <a@paper.co.uk>", "Daily", "Tue, 06 Jan 2026 10:00:00 +0000", "<https://paper.co.uk/out>"),
            head("Tom <tom@example.org>", "Hi", "Tue, 06 Jan 2026 10:00:00 +0000", ""),
        ], "box")
        self.assertEqual([(sender["id"], sender["count"], sender["method"]) for sender in senders], [("box|shop.example", 2, "one-click"), ("box|paper.co.uk", 1, "page")])
        self.assertEqual((senders[0]["subject"], senders[0]["http"]), ("New", "https://shop.example/u?x=1"))

    def test_a_platform_many_send_through_is_told_apart_by_name(self):
        senders = newsletters.group([
            head("One <one@substack.com>", "a", "Tue, 06 Jan 2026 10:00:00 +0000", "<https://substack.com/1>"),
            head("Two <two@substack.com>", "b", "Tue, 06 Jan 2026 10:00:00 +0000", "<https://substack.com/2>"),
        ], "box")
        self.assertEqual(sorted(sender["id"] for sender in senders), ["box|substack.com|one", "box|substack.com|two"])

    def test_the_ways_out_are_tried_in_turn(self):
        tried = []

        class Web:
            def one_click(self, url):
                tried.append("one-click")
                raise OSError

            def page(self, url):
                tried.append("page")
                return False

        def post(address):
            tried.append("email")
            return True

        sender = {"http": "https://shop.example/u", "mailto": "mailto:out@shop.example", "oneClick": True}
        self.assertEqual(newsletters.leave(sender, Web(), post), {"status": "done", "method": "email", "url": "https://shop.example/u"})
        self.assertEqual(tried, ["one-click", "email"])
        self.assertEqual(newsletters.leave({"http": "https://shop.example/u"}, Web(), post)["status"], "needs-you")
        self.assertEqual(newsletters.mail_to("mailto:out@shop.example?subject=bye%20now"), ("out@shop.example", "bye now", "unsubscribe"))

    def test_only_public_addresses_are_spoken_to(self):
        for url in ("http://127.0.0.1/u", "http://192.168.1.1/u", "http://[::1]/u", "http://169.254.169.254/u", "file:///etc/passwd", "mailto:a@b.example"):
            self.assertFalse(newsletters.is_public(url), url)
        with self.assertRaises(newsletters.Blocked):
            newsletters.Web().request("http://localhost:1/u")

    def test_a_page_is_read_for_its_form(self):
        page = '<form action="/out" method="post"><input type="hidden" name="t" value="1"><input type="radio" name="what" value="some"><input type="radio" name="what" value="all"><button name="go" value="Abmelden">Abmelden</button></form>'
        self.assertEqual(newsletters.leave_form(page, "https://shop.example/u?x=1"), {"action": "https://shop.example/out", "method": "POST", "fields": {"t": "1", "what": "all", "go": "Abmelden"}})
        self.assertIsNone(newsletters.leave_form('<form action="/search"><input name="q"></form>', "https://shop.example/"))
        self.assertTrue(newsletters.confirmed("<p>Sie wurden erfolgreich abgemeldet.</p><script>unsubscribed</script>"))
        self.assertFalse(newsletters.confirmed("<p>Click to unsubscribe</p>"))

    def test_the_mailbox_of_work_is_left_out(self):
        events = []
        accounts = [{"id": "outlook", "kind": "outlook"}, {"id": "demo", "kind": "demo"}]
        desk = newsletters.Desk(lambda: accounts, None, lambda event, **fields: events.append(fields), demo=True)
        desk.found["senders"].append(dict(desk.found["senders"][0], id="outlook|shop.example", account="outlook"))
        self.assertEqual([account["id"] for account in desk.private()], ["demo"])
        desk.publish()
        self.assertEqual({sender["account"] for sender in events[-1]["senders"]}, {"demo"})
        desk.leave(["outlook|shop.example", "demo|quietpages.example"])
        self.assertEqual(list(desk.left), ["demo|quietpages.example"])


class Important(unittest.TestCase):
    """importance.py: what the notify level "Important only" lets through."""

    OWN = {"pj@codegiganten.de"}
    NEWS = {("gmail-1", "zalando.de")}

    def mail(self, **fields):
        mail = {"account": "outlook", "from": {"email": "lisa@mr.example"}, "to": [{"email": "pj@codegiganten.de"}],
                "read": False, "mine": False, "auto": False, "focused": True, "importance": "normal"}
        mail.update(fields)
        return mail

    def test_direct_mail_is_important(self):
        self.assertTrue(importance.of_message(self.mail(), self.OWN, {}, self.NEWS))

    def test_cc_list_auto_and_other_are_not(self):
        self.assertFalse(importance.of_message(self.mail(to=[{"email": "team@codegiganten.de"}]), self.OWN, {}, self.NEWS))
        self.assertFalse(importance.of_message(self.mail(auto=True), self.OWN, {}, self.NEWS))
        self.assertFalse(importance.of_message(self.mail(focused=False), self.OWN, {}, self.NEWS))
        self.assertFalse(importance.of_message(self.mail(read=True), self.OWN, {}, self.NEWS))
        self.assertFalse(importance.of_message(self.mail(mine=True), self.OWN, {}, self.NEWS))

    def test_newsletter_sender_is_not(self):
        mail = self.mail(account="gmail-1", **{"from": {"email": "info@news.zalando.de"}})
        self.assertFalse(importance.of_message(mail, self.OWN, {}, self.NEWS))
        self.assertTrue(importance.of_message(dict(mail, account="outlook"), self.OWN, {}, self.NEWS))

    def test_customers_and_high_importance_always_are(self):
        customers = importance.customer_people([{"id": "c1", "account": "outlook", "people": ["Lisa@MR.example"]},
                                                {"id": "c2", "account": "gmail-1", "people": ["x@y.example"]}], "outlook")
        self.assertEqual(customers, {"lisa@mr.example": "c1"})
        self.assertTrue(importance.of_message(self.mail(to=[], focused=False), self.OWN, customers, self.NEWS))
        self.assertTrue(importance.of_message(self.mail(to=[], importance="high"), self.OWN, {}, self.NEWS))
        # made before each had a mailbox: the first one's (work)
        self.assertEqual(importance.customer_people([{"id": "c1", "people": ["a@b.example"]}], "outlook", "outlook"), {"a@b.example": "c1"})

    def test_chat(self):
        chat = {"account": "outlook", "unread": 1, "mine": False, "from": "lisa@mr.example", "direct": True, "focused": True}
        self.assertTrue(importance.of_chat(chat, {}, self.NEWS))
        self.assertFalse(importance.of_chat(dict(chat, unread=0), {}, self.NEWS))
        self.assertFalse(importance.of_chat(dict(chat, direct=False), {}, self.NEWS))
        self.assertTrue(importance.of_chat(dict(chat, direct=False), {"lisa@mr.example": "c1"}, self.NEWS))

    def test_levels(self):
        self.assertTrue(importance.notifies("important", True))
        self.assertFalse(importance.notifies("important", False))
        self.assertTrue(importance.notifies("all", False))
        self.assertFalse(importance.notifies("never", True))
        self.assertTrue(importance.notifies("bogus", True))


class AppParts(unittest.TestCase):
    """What the Messages app reads of the daemon: chats with folders, who wrote, importance; the archive; aliases."""

    def setUp(self):
        self.store = storage.Store(Path(WORK) / f"{self.id()}.db")
        self.addCleanup(self.store.db.close)
        self.demo = Demo({"id": "demo", "kind": "demo", "address": "me@example.org"}, self.store, emit)
        self.demo.connect()

    def test_chats_tell_folders_and_the_last_sender(self):
        archived = []
        chats, _people = self.store.chats({"demo": self.demo.own}, archived=archived)
        relaunch = next(chat for chat in chats if chat["id"] == "demo|relaunch")
        self.assertIn("inbox", relaunch["folders"])
        self.assertEqual(relaunch["from"], "anna.weber@example.org")
        self.assertIn("direct", relaunch)
        self.assertEqual(archived, [])
        # archived: out of the chats, into the archive
        idents = [message["id"] for message in self.store.chat_messages("demo", "relaunch") if not message["mine"]]
        self.demo.move(idents, "archive")
        chats, _people = self.store.chats({"demo": self.demo.own}, archived=archived)
        self.assertNotIn("demo|relaunch", [chat["id"] for chat in chats])
        self.assertIn("demo|relaunch", [chat["id"] for chat in archived])
        self.assertTrue(all(isinstance(person, dict) for chat in archived for person in chat["people"]))

    def test_daemon_marks_important_and_customers(self):
        owner = service.Daemon.__new__(service.Daemon)
        owner.config = {"accounts": [{"id": "demo", "kind": "demo"}]}
        owner.news = newsletters.Desk(lambda: owner.config["accounts"], None, emit, demo=True)
        Path(service.CUSTOMERS).parent.mkdir(parents=True, exist_ok=True)
        Path(service.CUSTOMERS).write_text('[{"id": "c9", "name": "Studio", "account": "demo", "people": ["anna.weber@example.org"]}]')
        self.addCleanup(lambda: Path(service.CUSTOMERS).unlink(missing_ok=True))
        chats, _people = self.store.chats({"demo": self.demo.own})
        owner.mark_important(chats)
        relaunch = next(chat for chat in chats if chat["id"] == "demo|relaunch")
        self.assertTrue(relaunch["important"])
        self.assertEqual(relaunch["customer"], "c9")
        self.assertTrue(all(not chat["important"] for chat in chats if not chat["unread"]))

    def test_alias_is_sent_from_only_when_it_is_the_mailboxes(self):
        from imap import Imap
        box = Imap({"id": "imap-1", "kind": "imap", "address": "pj@example.org", "name": "PJ"}, self.store, emit)
        box.own |= {"hello@example.org"}
        mail, _everyone = box.compose({"mode": "new", "to": ["a@b.example"], "text": "Hi", "from": "hello@example.org"})
        self.assertIn("hello@example.org", mail["From"])
        mail, _everyone = box.compose({"mode": "new", "to": ["a@b.example"], "text": "Hi", "from": "stranger@evil.example"})
        self.assertIn("pj@example.org", mail["From"])

    def test_assist_follows_fast_or_the_default(self):
        models, shared = assist.models, assist.shared_default
        self.addCleanup(setattr, assist, "models", models)
        self.addCleanup(setattr, assist, "shared_default", shared)
        assist.models = lambda: [{"name": "qwen3:1.7b", "size": 1}, {"name": "gemma3:12b", "size": 2}]
        assist.shared_default = lambda: {"provider": "claude", "model": "sonnet"}
        good = assist.choose({"speed": "good"}, "write")
        self.assertEqual((good["provider"], good["model"], good.get("default")), ("claude", "sonnet", True))
        fast = assist.choose({"speed": "fast"}, "summarize")
        self.assertEqual(fast["model"], "qwen3:1.7b")
        self.assertNotIn("provider", fast)
        self.assertEqual(assist.choose({}, "frame")["model"], "qwen3:1.7b")
        self.assertEqual(assist.choose({"speed": "good"}, "frame")["provider"], "claude")
        self.assertEqual(assist.label("claude", "sonnet"), "Sonnet")
        self.assertEqual(assist.label("ollama", "qwen3:1.7b"), "qwen3:1.7b")
        assist.shared_default = lambda: None
        self.assertEqual(assist.choose({"speed": "good"}, "write")["model"], "qwen3:1.7b")


class PhoneFiles(unittest.TestCase):
    """Files the phone uploaded for a mail (MessagesTopic.qml `uploadTicket`)."""

    def setUp(self):
        self.store = storage.Store(Path(WORK) / f"{self.id()}.db")
        self.addCleanup(self.store.db.close)
        self.demo = Demo({"id": "demo", "kind": "demo", "address": "me@example.org"}, self.store, emit)
        self.demo.connect()
        self.worker = type("Worker", (), {"account": {"id": "demo"}, "provider": self.demo, "later": lambda *_args: None})()
        self.owner = service.Daemon.__new__(service.Daemon)
        self.folder = service.OUTGOING / self.id().rsplit(".", 1)[-1]
        self.folder.mkdir(parents=True, exist_ok=True)
        self.addCleanup(lambda: __import__("shutil").rmtree(self.folder, ignore_errors=True))

    def file(self, name, size):
        path = self.folder / name
        path.write_bytes(b"x" * size)
        return str(path)

    def sent(self, files):
        told = []
        original = service.emit
        service.emit = lambda kind, **fields: told.append((kind, fields))
        try:
            self.owner.send(self.worker, {"mode": "replyAll", "reply": "demo-4", "to": ["tom@studio.example"], "text": "Here", "files": files, "req": 7})
        finally:
            service.emit = original
        return told[-1][1]

    def test_uploads_are_found_by_their_folder(self):
        path = self.file("a.pdf", 10)
        self.assertEqual(service.uploaded(path), self.folder)
        self.assertIsNone(service.uploaded("/tmp/a.pdf"))
        self.assertIsNone(service.uploaded(str(service.OUTGOING / "loose.pdf")))
        self.assertIsNone(service.uploaded(str(self.folder / ".." / ".." / "x.pdf")))

    def test_sent_mail_clears_its_folder(self):
        answer = self.sent([self.file("a.pdf", 10), self.file("b.jpg", 20)])
        self.assertTrue(answer["ok"])
        self.assertFalse(self.folder.exists())

    def test_too_big_from_the_phone_is_not_sent(self):
        answer = self.sent([self.file("a.mp4", service.PHONE_LIMIT + 1)])
        self.assertFalse(answer["ok"])
        self.assertIn("too big", answer["error"])
        # kept for another try
        self.assertTrue(self.folder.exists())

    def test_files_of_the_pc_are_not_held_to_the_phones_limit(self):
        other = Path(WORK) / "big-of-the-pc.bin"
        other.write_bytes(b"x" * (service.PHONE_LIMIT + 1))
        service.Daemon.check_files(self.worker, {"files": [str(other)]})

    def test_old_folders_are_pruned(self):
        self.file("a.pdf", 10)
        fresh = service.OUTGOING / "fresh"
        fresh.mkdir(parents=True, exist_ok=True)
        self.addCleanup(lambda: __import__("shutil").rmtree(fresh, ignore_errors=True))
        old = __import__("time").time() - service.OUTGOING_LIFE - 60
        os.utime(self.folder, (old, old))
        service.prune_outgoing()
        self.assertFalse(self.folder.exists())
        self.assertTrue(fresh.exists())


if __name__ == "__main__":
    try:
        unittest.main()
    finally:
        import shutil
        shutil.rmtree(WORK, ignore_errors=True)
