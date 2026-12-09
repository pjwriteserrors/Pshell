#!/usr/bin/python3
"""Saving the window's words when the sync wrote others meanwhile: merged
line by line, the times following their lines.

    python3 scripts/rhymes/test_library.py
"""

import json
import os
import sys
import tempfile
import unittest
from pathlib import Path

HERE = os.path.dirname(os.path.abspath(__file__))
TEMP = tempfile.mkdtemp(prefix="rhymes-library-test-")
os.environ["PSHELL_LYRICS_DIR"] = os.path.join(TEMP, "lyrics")
sys.path.insert(0, HERE)

from library import Library, merge3  # noqa: E402
from timed import align_times, pairs  # noqa: E402


class Merge(unittest.TestCase):
    def test_changes_in_different_lines_are_both_taken(self):
        base = "one\ntwo\nthree\nfour"
        self.assertEqual(merge3(base, "ONE\ntwo\nthree\nfour", "one\ntwo\nthree\nFOUR"), "ONE\ntwo\nthree\nFOUR")
        self.assertEqual(merge3(base, "one\ntwo\nthree\nnew\nfour", "one\nthree\nfour"), "one\nthree\nnew\nfour")

    def test_the_same_line_changed_on_both_keeps_both(self):
        self.assertEqual(merge3("a\nb\nc", "a\nmine\nc", "a\ntheirs\nc"), "a\nmine\ntheirs\nc")
        self.assertEqual(merge3("a\nb\nc", "a\nsame\nc", "a\nsame\nc"), "a\nsame\nc")

    def test_one_side_unchanged(self):
        self.assertEqual(merge3("a\nb", "a\nb", "a\nb\nc"), "a\nb\nc")
        self.assertEqual(merge3("", "new words", ""), "new words")


class Times(unittest.TestCase):
    def test_times_follow_their_lines(self):
        timed = pairs("[Verse]\nfirst\nsecond", [None, 1.5, 3.0])
        self.assertEqual(timed, [["[Verse]", None], ["first", 1.5], ["second", 3.0]])
        self.assertEqual(align_times(timed, "[Intro]\nnew\n[Verse]\nfirst\nchanged\nsecond"), [None, None, None, 1.5, None, 3.0])
        self.assertEqual(align_times([], "a\nb"), [None, None])
        self.assertEqual(align_times(pairs("[Hook]", [{"ref": [1, 2]}]), "x\n[Hook]"), [None, {"ref": [1, 2]}])


class Save(unittest.TestCase):
    def setUp(self):
        self.lib = Library(Path(tempfile.mkdtemp(dir=TEMP)))
        self.song = self.lib.create("Merge Me")["id"]
        self.folder = self.lib.root / self.song
        self.lib.save(self.song, "first\nsecond\nthird", {"times": [1.0, 2.0, 3.0]})

    def test_words_from_the_sync_are_merged(self):
        # the sync put a line in at the top while the window changed the last one
        (self.folder / "lyrics.txt").write_text("[Intro]\nfirst\nsecond\nthird")
        answer = self.lib.save(self.song, "first\nsecond\nthird line", {"times": [1.0, 2.0, 3.5]}, base="first\nsecond\nthird")
        self.assertEqual(answer["merged"], "[Intro]\nfirst\nsecond\nthird line")
        self.assertEqual(answer["times"], [None, 1.0, 2.0, 3.5])
        self.assertEqual((self.folder / "lyrics.txt").read_text(), "[Intro]\nfirst\nsecond\nthird line")
        self.assertEqual(json.loads((self.folder / "song.json").read_text())["times"], [None, 1.0, 2.0, 3.5])

    def test_without_a_change_on_disk_nothing_is_merged(self):
        answer = self.lib.save(self.song, "first\nsecond", {"times": [1.0, 2.0]}, base="first\nsecond\nthird")
        self.assertNotIn("merged", answer)
        self.assertEqual((self.folder / "lyrics.txt").read_text(), "first\nsecond")
        # the disk says what the window says already: nothing to merge either
        answer = self.lib.save(self.song, "first\nsecond", {}, base="other")
        self.assertNotIn("merged", answer)

    def test_without_base_the_window_wins(self):
        (self.folder / "lyrics.txt").write_text("from elsewhere")
        self.lib.save(self.song, "mine", {})
        self.assertEqual((self.folder / "lyrics.txt").read_text(), "mine")


if __name__ == "__main__":
    unittest.main()
