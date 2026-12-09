"""Free text as an Automerge document (docs/mobile-apps.md, Teil A).

Every document of one id starts from the same first change on every device
(`genesis`: a fixed actor derived from the id, one text object at `text`,
time 0), so two devices that never met still share the object their edits
go into; edits made apart are merged character by character.

A local edit is found by comparing the text on disk with the document's:
line by line first (difflib), then each replaced block as one splice, so
two devices editing different lines never touch each other's.

Note on automerge 1.0.0rc1: `Document(actor)` crashes, so the actor is set
after; and `insert` with a longer string makes it one element, so text goes
in one character (code point) at a time.
"""
import difflib
import hashlib

from automerge._automerge import ROOT, Document, ObjType, ScalarType


def genesis(key):
    doc = Document()
    doc.set_actor(hashlib.sha256(b"pshell-sync|" + key.encode()).digest()[:16])
    with doc.transaction() as tx:
        tx.put_object(ROOT, "text", ObjType.Text)
    return doc


def splices(old, new):
    """(start, delete count, insert text) in the old text's coordinates,
    last first, so applying them in order keeps the earlier offsets right."""
    a, b = old.splitlines(keepends=True), new.splitlines(keepends=True)
    offsets, at = [], 0
    for line in a:
        offsets.append(at)
        at += len(line)
    offsets.append(at)
    found = []
    for tag, i1, i2, j1, j2 in difflib.SequenceMatcher(None, a, b, autojunk=False).get_opcodes():
        if tag == "equal":
            continue
        start, end = offsets[i1], offsets[i2]
        insert = "".join(b[j1:j2])
        # inside the block, only what really differs
        removed = old[start:end]
        prefix = 0
        while prefix < min(len(removed), len(insert)) and removed[prefix] == insert[prefix]:
            prefix += 1
        suffix = 0
        while (suffix < min(len(removed), len(insert)) - prefix
               and removed[len(removed) - 1 - suffix] == insert[len(insert) - 1 - suffix]):
            suffix += 1
        found.append((start + prefix, len(removed) - prefix - suffix, insert[prefix:len(insert) - suffix]))
    return list(reversed(found))


class TextDoc:
    def __init__(self, key, actor, saved=None):
        self.key = key
        self.doc = Document.load(saved) if saved else genesis(key)
        self.doc.set_actor(actor)
        self.obj = self.doc.get(ROOT, "text")[1]

    def text(self):
        return self.doc.text(self.obj)

    def heads(self):
        return self.doc.get_heads()

    def save(self):
        return self.doc.save()

    def set_text(self, new):
        """Makes the document say `new`; → whether anything changed."""
        old = self.text()
        if old == new:
            return False
        with self.doc.transaction() as tx:
            for start, count, insert in splices(old, new):
                for _ in range(count):
                    tx.delete(self.obj, start)
                # one character at a time: a longer string would become one element
                for offset, char in enumerate(insert):
                    tx.insert(self.obj, start + offset, ScalarType.Str, char)
        return True

    def changes_since(self, heads):
        """Binary changes made after `heads`, in an order that applies."""
        return [change.bytes for change in self.doc.get_changes(list(heads))]

    def apply(self, blobs):
        """Takes in changes or snapshots from elsewhere (repeats do nothing).
        Raises ValueError when one depends on something not here."""
        if not blobs:
            return False
        before = self.heads()
        try:
            other = Document.load(self.doc.save() + b"".join(blobs))
        except Exception as error:   # the binding raises plain exceptions
            raise ValueError(f"cannot apply: {error}") from None
        self.doc.merge(other)
        return self.heads() != before
