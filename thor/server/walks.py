"""Walks of players who have left, kept to be shown to others as ghosts, each within one room. No address or account is in them.

From Colossus-Dual-Screen's server (the same author), by rooms instead of one large land.
"""

from __future__ import annotations

import json
import math
import os
import random
import struct
import sys
from pathlib import Path

KEEP = 24  # the newest walks of a room: some rooms have parts far from each other, each wants a few
LONGEST = 180.0  # seconds of one walk
PAUSE = 3.0  # a longer stand becomes this
SHORTEST = 8.0  # seconds, and
NEAREST = 1500.0  # units covered (100 are about a metre): less is not worth showing
STILL = 4.0  # units: less between two moves is standing
JUMP = 1500.0  # further between two moves is a load, not walking
VISITS = 30  # stays in a room that are remembered, the newest
VISIT_SHORTEST, VISIT_LONGEST = 3.0, 600.0  # seconds: less is no stay, more counts as this
WAIT = 0.5  # of a room's usual stay, before a ghost comes
WAIT_LEAST, WAIT_MOST = 5.0, 45.0  # seconds
NEAR, LEVEL = 1500.0, 400.0  # units across and up or down: a walk that comes no closer to a player is not one they would see
LEAD = 8.0  # seconds before its closest a ghost begins
APART = 400.0  # units: nor does it begin nearer than this, if the walk has such a place
LEFT = 5.0  # seconds of walk there must be from there
USUAL_MOST = 300.0  # seconds: the longest a player waits who wants no spoilers
ENDING = 1500.0  # units: this last stretch of a walk, which mostly leads to the way out, is not shown to them
MAGIC = b"IDW1"
HEAD = struct.Struct("<4s4s2sH")  # magic, number, name, steps
STEP = struct.Struct("<H24s")  # milliseconds since the last one, a move
PLACE = struct.Struct("<3f2xB")  # how a move begins: the place, and further on the room


def room_of(move: bytes) -> int:
    return PLACE.unpack_from(move)[3]


class Walk:
    def __init__(self, number: bytes, name: bytes, steps: list[tuple[float, bytes]]):
        self.number, self.name = number, name
        self.steps = steps  # when, in seconds from the start, and the move
        self.room = room_of(steps[0][1])
        self.places = [PLACE.unpack_from(move)[:3] for _, move in steps]
        self.ending = self.before_the_end()

    def before_the_end(self) -> int:
        """How many steps there are until the player was near the place the walk ends at, for good. 0: they never were far from it."""
        x, y, z = self.places[-1]
        for i in range(len(self.places), 0, -1):
            a, b, c = self.places[i - 1]
            if math.hypot(a - x, c - z) > ENDING or abs(b - y) > LEVEL:
                return i
        return 0

    def begin(self, at: tuple[float, float, float], until: int | None = None) -> int | None:
        """The step to begin with, of the first "until" ones, so that somebody at this place sees it pass; None when it stays too far away. Rooms with one number can
        have parts that don't see each other: the warehouse's two floors are 50 metres apart."""
        far = [math.hypot(x - at[0], z - at[2]) if abs(y - at[1]) <= LEVEL else math.inf for x, y, z in self.places[:until]]
        if not far:
            return None
        last = self.steps[len(far) - 1][0]
        near = [i for i, d in enumerate(far) if d <= NEAR]
        if not near:
            return None
        closest = min(near, key=far.__getitem__)
        start = closest
        while start and (self.steps[closest][0] - self.steps[start][0] < LEAD or far[start] < APART or last - self.steps[start][0] < LEFT):
            start -= 1
        return start

    def pack(self) -> bytes:
        out, last = [HEAD.pack(MAGIC, self.number, self.name, len(self.steps))], 0
        for at, move in self.steps:
            now = round(at * 1000)
            out.append(STEP.pack(min(now - last, 65535), move))
            last = now
        return b"".join(out)

    @classmethod
    def unpack(cls, data: bytes) -> "Walk":
        magic, number, name, count = HEAD.unpack_from(data)
        if magic != MAGIC or not count or len(data) != HEAD.size + count * STEP.size:
            raise ValueError("not a walk")
        steps, now = [], 0
        for wait, move in STEP.iter_unpack(data[HEAD.size :]):
            now += wait
            steps.append((now / 1000, move))
        return cls(number, name, steps)


class Recorder:
    """One player's walk while it happens."""

    def __init__(self) -> None:
        self.number = os.urandom(4)
        self.steps: list[tuple[float, bytes]] = []
        self.last = 0.0
        self.covered = 0.0

    def add(self, now: float, move: bytes) -> bool:
        """False when the walk ended before this move: another room, a load, or long enough. The caller then starts another."""
        if self.steps:
            at, before = self.steps[-1]
            at += min(now - self.last, PAUSE)
            a, b = PLACE.unpack_from(before), PLACE.unpack_from(move)
            step = sum((p - q) ** 2 for p, q in zip(a[:3], b[:3])) ** 0.5
            if a[3] != b[3] or step > JUMP or at > LONGEST:
                return False
            if step < STILL:
                return True  # the clock stands still too: a stand counts when it ends
            self.covered += step
            self.steps.append((at, move))
        else:
            self.steps.append((0.0, move))
        self.last = now
        return True

    def finish(self, name: bytes) -> Walk | None:
        if not self.steps or self.steps[-1][0] < SHORTEST or self.covered < NEAREST:
            return None
        return Walk(self.number, name, self.steps)


class Shelf:
    """The newest walks of each room, in memory and, with a folder, on the disk too."""

    def __init__(self, folder: str = "", keep: int = KEEP):
        self.folder = Path(folder) if folder else None
        self.keep = keep
        self.rooms: dict[int, list[Walk]] = {}  # the oldest first
        self.stays: dict[int, list[int]] = {}  # how long players took until they went on to another room, in seconds; not whose
        if self.folder:
            self.folder.mkdir(parents=True, exist_ok=True)
            for path in sorted(self.folder.glob("*.walk"), key=lambda p: p.stat().st_mtime):
                try:
                    self.put(Walk.unpack(path.read_bytes()))
                except (OSError, ValueError, struct.error):
                    print(f"left out a damaged walk: {path.name}", file=sys.stderr, flush=True)
            try:
                self.stays = {int(room): [int(s) for s in some][-VISITS:] for room, some in json.loads((self.folder / "stays.json").read_text()).items()}
            except FileNotFoundError:
                pass
            except (OSError, ValueError, TypeError, AttributeError):
                print("left out damaged stays", file=sys.stderr, flush=True)

    def path(self, walk: Walk) -> Path:
        return self.folder / f"{walk.number.hex()}.walk"

    def put(self, walk: Walk) -> None:
        walks = self.rooms.setdefault(walk.room, [])
        walks.append(walk)
        while len(walks) > self.keep:
            gone = walks.pop(0)
            if self.folder:
                self.path(gone).unlink(missing_ok=True)

    def add(self, walk: Walk) -> None:
        if self.folder:
            try:
                part = self.path(walk).with_suffix(".part")
                part.write_bytes(walk.pack())
                part.replace(self.path(walk))
            except OSError as error:
                print(f"a walk was not kept: {error}", file=sys.stderr, flush=True)
        self.put(walk)

    def stayed(self, room: int, seconds: float) -> None:
        """Somebody went on to another room after so long."""
        if seconds < VISIT_SHORTEST:
            return
        self.stays[room] = [*self.stays.get(room, ()), round(min(seconds, VISIT_LONGEST))][-VISITS:]
        if self.folder:
            try:
                part = self.folder / "stays.part"
                part.write_text(json.dumps(self.stays))
                part.replace(self.folder / "stays.json")
            except OSError as error:
                print(f"a stay was not kept: {error}", file=sys.stderr, flush=True)

    def wait(self, room: int) -> float:
        """Seconds a player has the room to themselves before a ghost comes, and between two ghosts: half the usual stay, so that a ghost
        doesn't show the way at once, but still comes while most are there. Before anyone has gone on from there: the longest kept walk."""
        return min(WAIT_MOST, max(WAIT_LEAST, WAIT * self.usual(room)))

    def usual(self, room: int) -> float:
        """The seconds players take in a room: the average of the longer half, as many only run through a room they know."""
        stays = sorted(self.stays.get(room, ()))
        longer = stays[len(stays) // 2 :] or [max((w.steps[-1][0] for w in self.rooms.get(room, ())), default=0.0)]
        return sum(longer) / len(longer)

    def alone(self, room: int) -> float:
        """Seconds a player who wants no spoilers has the room to themselves, from ghosts and from others who are there."""
        return min(USUAL_MOST, max(WAIT_LEAST, self.usual(room)))

    def pick(self, room: int, never: set[bytes], rather_not: set[bytes], at: tuple[float, float, float],
             spoilers: bool = True) -> tuple[Walk, int] | None:
        """A walk that passes the player's place, and the step to begin with. Without spoilers the slowest comes first, as whoever took long
        gives the least away, and none is shown to its end."""
        there = [(w, start) for w in self.rooms.get(room, ())
                 if w.number not in never and (start := w.begin(at, None if spoilers else w.ending)) is not None]
        new = [one for one in there if one[0].number not in rather_not] or there
        if not new:
            return None
        return random.choice(new) if spoilers else max(new, key=lambda one: one[0].steps[-1][0])
