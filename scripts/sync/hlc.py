"""Hybrid logical clocks for sync fields (docs/core.md "Sync"):
`"<ms, 15 digits>-<counter, 4 hex>-<node>"`, compared as text. A clock
never goes back, and after seeing a later one from elsewhere it goes on
from there, so a change made here after one read from pcore always wins."""
import threading
import time


class Clock:
    def __init__(self, node, last=None, wall=None):
        self.node = node
        self.wall = wall or (lambda: int(time.time() * 1000))
        self.ms, self.counter = 0, 0
        self.lock = threading.Lock()
        if last:
            self.observe(last)

    def now(self):
        with self.lock:
            wall = self.wall()
            if wall > self.ms:
                self.ms, self.counter = wall, 0
            else:
                self.counter += 1
                if self.counter > 0xFFFF:
                    self.ms, self.counter = self.ms + 1, 0
            return self.stamp()

    def stamp(self):
        return f"{self.ms:015d}-{self.counter:04x}-{self.node}"

    def observe(self, other):
        try:
            ms, counter, _ = str(other).split("-", 2)
            ms, counter = int(ms), int(counter, 16)
        except ValueError:
            return
        with self.lock:
            if (ms, counter) > (self.ms, self.counter):
                self.ms, self.counter = ms, counter
