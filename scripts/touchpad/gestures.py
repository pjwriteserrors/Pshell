"""Gestures on a touchpad's raw contacts (docs/touchpad.md), the ones niri
and libinput leave free:

    fingers4   tap, left, right, pinch-in, pinch-out   (up and down are niri's overview)
    fingers5   tap, left, right, up, down, pinch-in, pinch-out
    edge-left / edge-right / edge-top / edge-bottom    swipe (one finger in from that edge)
    corner-tl / corner-tr / corner-bl / corner-br      tap (one finger)

Frames come in millimetres from the pad's top left corner; contacts the
firmware marks as a palm do not count. Nothing here touches the device: the
daemon feeds frames in and gets (control, trigger) out.
"""

import math

TAP_TIME = 0.30  # s from the first finger down to the last up
TAP_TIME_MANY = 0.40
TAP_TRAVEL = 3.0  # mm a tapping finger may wander
SWIPE = 15.0  # mm the fingers' centre travels for a swipe
PINCH = 10.0  # mm the fingers' mean distance from their centre changes for a pinch
LEAD = 1.6  # one axis must lead the other this much
SETTLE = 0.06  # s all fingers have to be down before a swipe counts
EDGE = 4.0  # mm from the edge a swipe in has to start
EDGE_TRAVEL = 12.0  # mm inwards
EDGE_TIME = 0.7
CORNER = 12.0  # mm square in each corner

CONTROLS = {
    "fingers4": ["tap", "left", "right", "pinch-in", "pinch-out"],
    "fingers5": ["tap", "left", "right", "up", "down", "pinch-in", "pinch-out"],
    "edge-left": ["swipe"], "edge-right": ["swipe"], "edge-top": ["swipe"], "edge-bottom": ["swipe"],
    "corner-tl": ["tap"], "corner-tr": ["tap"], "corner-bl": ["tap"], "corner-br": ["tap"],
}


def centre(points):
    xs = [p[0] for p in points]
    ys = [p[1] for p in points]
    return sum(xs) / len(xs), sum(ys) / len(ys)


def spread(points):
    cx, cy = centre(points)
    return sum(math.hypot(x - cx, y - cy) for x, y in points) / len(points)


class Recognizer:
    def __init__(self, width, height):
        self.width = width
        self.height = height
        self.swipe = SWIPE
        self.repeat = set()  # (control, trigger) that go on firing while the fingers keep moving
        self.reset()

    def reset(self):
        self.active = False
        self.start = 0.0
        self.most = 0
        self.first = {}  # id -> (x, y) where it came down
        self.travel = {}  # id -> the farthest it went from there
        self.clicked = False
        self.fired = False
        self.base = None  # (t, n, centre, spread) when the current set of fingers was complete
        self.ids = frozenset()
        self.going = None  # the swipe that repeats

    def zone(self, x, y):
        """Where a single finger came down: a corner, an edge or nothing."""
        left, right = x <= CORNER, x >= self.width - CORNER
        top, bottom = y <= CORNER, y >= self.height - CORNER
        if (left or right) and (top or bottom):
            return f"corner-{'t' if top else 'b'}{'l' if left else 'r'}"
        if x <= EDGE:
            return "edge-left"
        if x >= self.width - EDGE:
            return "edge-right"
        if y <= EDGE:
            return "edge-top"
        if y >= self.height - EDGE:
            return "edge-bottom"
        return ""

    def feed(self, t, contacts, button=False):
        """One frame: contacts [{id, x, y, palm}] in mm. Returns
        [(control, trigger)] that happened with it."""
        out = []
        fingers = {c["id"]: (c["x"], c["y"]) for c in contacts if not c.get("palm")}
        n = len(fingers)
        if not self.active:
            if n == 0:
                return out
            self.active = True
            self.start = t
        if button:
            self.clicked = True
        for cid, (x, y) in fingers.items():
            if cid not in self.first:
                self.first[cid] = (x, y)
                self.travel[cid] = 0.0
            fx, fy = self.first[cid]
            self.travel[cid] = max(self.travel[cid], math.hypot(x - fx, y - fy))
        self.most = max(self.most, n)

        if n == 0:
            out += self.lifted(t)
            self.reset()
            return out
        ids = frozenset(fingers)
        points = list(fingers.values())
        if self.going and ids == self.ids and not self.clicked:
            hit = self.multi(n, points)
            if hit == self.going:
                self.base = (t, n, centre(points), spread(points))
                out.append(hit)
            return out
        if self.fired or self.clicked:
            return out

        if ids != self.ids:
            self.ids = ids
            self.base = (t, n, centre(points), spread(points)) if n == self.most else None
        if self.most == 1 and n == 1:
            hit = self.edge_swipe(t, next(iter(self.first.values())), points[0])
            if hit:
                out.append(hit)
        elif self.most >= 4 and n == self.most and self.base and t - self.base[0] >= SETTLE:
            hit = self.multi(n, points)
            if hit:
                out.append(hit)
                if hit in self.repeat and not hit[1].startswith("pinch"):
                    self.going = hit
                    self.base = (t, n, centre(points), spread(points))
        if out:
            self.fired = True
        return out

    def edge_swipe(self, t, down, now):
        zone = self.zone(*down)
        if not zone.startswith("edge-") or t - self.start > EDGE_TIME:
            return None
        dx, dy = now[0] - down[0], now[1] - down[1]
        inward = {"edge-left": dx, "edge-right": -dx, "edge-top": dy, "edge-bottom": -dy}[zone]
        across = abs(dy) if zone in ("edge-left", "edge-right") else abs(dx)
        if inward >= EDGE_TRAVEL and inward >= LEAD * across:
            return (zone, "swipe")
        return None

    def multi(self, n, points):
        _, _, (bx, by), bspread = self.base
        cx, cy = centre(points)
        dx, dy = cx - bx, cy - by
        moved = math.hypot(dx, dy)
        grown = spread(points) - bspread
        control = f"fingers{min(n, 5)}"
        if abs(grown) >= PINCH and abs(grown) > moved:
            return (control, "pinch-out" if grown > 0 else "pinch-in")
        if moved >= self.swipe:
            if abs(dx) >= LEAD * abs(dy):
                return (control, "right" if dx > 0 else "left")
            if abs(dy) >= LEAD * abs(dx):
                return (control, "down" if dy > 0 else "up")
        return None

    def lifted(self, t):
        if self.fired or self.clicked or not self.first:
            return []
        if max(self.travel.values()) > TAP_TRAVEL:
            return []
        took = t - self.start
        if self.most >= 4 and took <= TAP_TIME_MANY:
            return [(f"fingers{min(self.most, 5)}", "tap")]
        if self.most == 1 and took <= TAP_TIME:
            zone = self.zone(*next(iter(self.first.values())))
            if zone.startswith("corner-"):
                return [(zone, "tap")]
        return []
