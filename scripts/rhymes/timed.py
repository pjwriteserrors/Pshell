"""When each line starts, kept with the words they belong to.

song.json keeps `times` one per line by index; when the words change
elsewhere (the sync merges them character by character, the window merges
a save with what the sync wrote meanwhile) the line numbers move. So the
times are carried as `[[line text, time], …]` and matched to the lines of
the new words by their text: difflib on the lines, a matched line takes its
time, the others get none. Used by the sync's adapter (scripts/sync/adapters.py)
and by library.py.
"""

import difflib


def pairs(text, times):
    """[[line, time], …] for every line of `text` (missing times are None)."""
    lines = text.split("\n")
    times = list(times or [])[:len(lines)]
    return [[line, time] for line, time in zip(lines, times + [None] * (len(lines) - len(times)))]


def align_times(timed, text):
    """The times for the lines of `text`, from `timed` ([[line, time], …])."""
    old = [str(pair[0]) if isinstance(pair, (list, tuple)) and pair else "" for pair in timed or []]
    new = text.split("\n")
    times = [None] * len(new)
    matcher = difflib.SequenceMatcher(None, old, new, autojunk=False)
    for a, b, size in matcher.get_matching_blocks():
        for k in range(size):
            pair = timed[a + k]
            times[b + k] = pair[1] if len(pair) > 1 else None
    return times
