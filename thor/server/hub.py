#!/usr/bin/env python3
"""The server for ICO Dual Screen: others in the same room, and the two-player game between two who are not on one network.

Python 3.11+, standard library only. One port, meant for the loopback behind a web server that adds TLS. PROTOCOL.md has the
messages. Of the ghosts only walks are stored, without whose they were (walks.py), and nothing a player sends is passed on
unchecked: a message has a fixed size and every field a range. There is no text at all; names are two numbers the app turns
into words. Co-op is passed on as it is, between two who share a code, and never stored.

From Colossus-Dual-Screen's and Chronicle2-Dual-Screen's servers (the same author).
"""

from __future__ import annotations

import asyncio
import base64
import hashlib
import json
import math
import os
import random
import secrets
import struct
import sys
import time
from collections import Counter, deque

from walks import KEEP, PLACE, Recorder, Shelf, Walk, room_of

VERSION = 1
CAPACITY = 8  # players and ghosts in one group
CROWD = 6  # players a group gets
GHOSTS = 4  # at most, however empty the group is
TICK = 0.2  # seconds between states
AGAIN = 3.0  # seconds until a ghost is looked for again where no walk passes
HELLO_SECONDS = 5  # to say who you are after connecting
SILENT_SECONDS = 25  # without a message, then the player is gone
LONGEST_MESSAGE = 1 + 4 * 64  # bytes: the numbers of 64 own walks; the app keeps 40
RATE, BURST = 15.0, 40.0  # messages a second, and how many at once
MAX_UNSENT = 64 * 1024  # bytes waiting for a slow player before they are dropped
MAX_COORDINATE = 60_000.0
WORDS = 32  # in each of the app's two lists for names
NAMES = [bytes([a, n]) for a in range(WORDS) for n in range(WORDS)]
PRESENT = 1.0  # seconds between two moves that still count as being in the room: a pause does not

C_HELLO, C_MOVE, C_MINE, C_AWAY, C_WISH = 1, 2, 3, 4, 5  # from the app
S_WELCOME, S_JOIN, S_LEAVE, S_STATE, S_REFUSED = 1, 2, 3, 4, 5  # to the app
REFUSED_VERSION, REFUSED_FULL, REFUSED_CODE = 1, 2, 3
PLAYER, GHOST = 0, 1  # what a join is of
UNASKED, NO_SPOILERS, AT_ONCE, LATE_GHOSTS = 0, 1, 2, 3  # how a player wants to meet others; an app that doesn't ask gets the first
SPOILER_FREE = (NO_SPOILERS, LATE_GHOSTS)  # ghosts come late; with the second, players who are there are seen at once all the same
KNOWS = 1  # at the end of a welcome: this server takes C_WISH, which an older one hangs up on
SOON, NEXT = 1.0, 5.0  # seconds until the first ghost for those who want them at once, and between two
MOVE = struct.Struct("<3fBBBB3hH")  # place, turn (256 a full one), how, room, speed, Yorda from him, the clock (50 a second)
HOW = 0x03  # the bits of "how" there are: Yorda is there, hand in hand
ID = struct.Struct("<H")

CODE = "ABCDEFGHJKMNPQRSTVWXYZ23456789"  # none that look alike
CODE_LETTERS = 6
WRONG_CODES, WRONG_SECONDS = 10, 60.0  # guesses an address has in that time
RELAY_PIECE = 64 * 1024  # the largest co-op frame
RELAY_UNSENT = 256 * 1024  # bytes waiting for one side before the other is made to wait
RELAY_RATE = 2_500_000.0  # bytes a second one side may send: the game's state comes over at that, what is pressed needs next to nothing
R_HOST, R_JOIN = 1, 2  # from the app, first
R_CODE, R_TOGETHER, R_REFUSED = 1, 2, 5  # to the app; after "together" what each side sends goes to the other

GUID = b"258EAFA5-E914-47DA-95CA-C5AB0DC85B11"
OP_MORE, OP_BINARY, OP_CLOSE, OP_PING, OP_PONG = 0, 2, 8, 9, 10


class Bad(Exception):
    """The other side does not speak the protocol: the connection ends."""


def frame(payload: bytes, opcode: int = OP_BINARY) -> bytes:
    if len(payload) < 126:
        return struct.pack("!BB", 0x80 | opcode, len(payload)) + payload
    if len(payload) < 65536:
        return struct.pack("!BBH", 0x80 | opcode, 126, len(payload)) + payload
    return struct.pack("!BBQ", 0x80 | opcode, 127, len(payload)) + payload


async def read_frame(reader: asyncio.StreamReader, largest: int = 125) -> tuple[int, bytes]:
    """One client frame: whole and masked."""
    first, second = await reader.readexactly(2)
    size = second & 0x7F
    if not first & 0x80 or first & 0x70 or not second & 0x80:
        raise Bad("frame")
    if size == 126:
        size = int.from_bytes(await reader.readexactly(2))
    elif size == 127:
        size = int.from_bytes(await reader.readexactly(8))
    if size > largest:
        raise Bad("too long")
    mask = await reader.readexactly(4)
    data = await reader.readexactly(size)
    if size and mask != b"\0\0\0\0":  # one large number each: quick enough for pictures
        key = (mask * (size // 4 + 1))[:size]
        data = (int.from_bytes(data) ^ int.from_bytes(key)).to_bytes(size)
    return first & 0x0F, data


def check_move(data: bytes) -> bytes:
    if len(data) != MOVE.size:
        raise Bad("move")
    x, y, z, _, how, *_ = MOVE.unpack(data)
    if not all(math.isfinite(v) and abs(v) < MAX_COORDINATE for v in (x, y, z)) or how & ~HOW:
        raise Bad("move")
    return data


class Player:
    def __init__(self, writer: asyncio.StreamWriter):
        self.writer = writer
        self.id = b"\0\0"  # nobody else online has it
        self.name = b"\0\0"
        self.move: bytes | None = None  # None: not in a room just now
        self.moved = False
        self.group: Group | None = None
        self.recorder = Recorder()
        self.mine: set[bytes] = set()  # the numbers of their own walks, never shown to them
        self.room = -1
        self.stay = 0.0  # seconds in this room, scenes and pauses left out
        self.seen_at = 0.0  # the last move came then
        self.due = 0.0  # the stay at which the next ghost comes
        self.ghosts: dict[bytes, Ghost] = {}  # everybody has their own: how long they have been there differs
        self.shown: deque[bytes] = deque(maxlen=CAPACITY)
        self.wish = UNASKED
        self.been: Counter[int] = Counter()  # seconds in each room since connecting, for SPOILER_FREE: coming back is no new start
        self.met: set[bytes] = set()  # who in the group has been shown to them

    def first(self, shelf: Shelf) -> float:
        """The stay at which the first ghost comes, in the room they are in."""
        if self.wish in SPOILER_FREE:
            return max(0.0, shelf.alone(self.room) - self.been[self.room])
        return SOON if self.wish == AT_ONCE else shelf.wait(self.room)

    def open(self, shelf: Shelf) -> bool:
        """Whether they may see others who are there now."""
        return self.wish != NO_SPOILERS or self.been[self.room] >= shelf.alone(self.room)

    def meet(self, other: Player) -> None:
        if other is self or other.id in self.met:
            return
        self.met.add(other.id)
        self.send(other.card())
        if other.move:
            self.send(bytes([S_STATE, 1]) + other.id + other.move)

    def part(self, number: bytes) -> None:
        if number in self.met:
            self.met.remove(number)
            self.send(bytes([S_LEAVE]) + number)

    def wishes(self, wish: int, shelf: Shelf) -> None:
        """Another choice holds from now on: what it would not have shown goes."""
        if wish == self.wish:
            return
        self.wish = wish
        if self.room >= 0:
            self.due = self.stay + self.first(shelf)
        if not self.open(shelf):
            for number in list(self.met):
                self.part(number)
        if wish in SPOILER_FREE and self.been[self.room] < shelf.alone(self.room):
            for number in list(self.ghosts):
                self.dismiss(number)

    def send(self, payload: bytes) -> None:
        transport = self.writer.transport
        if transport.is_closing():
            return
        if transport.get_write_buffer_size() > MAX_UNSENT:
            transport.abort()  # too slow to keep up
            return
        self.writer.write(frame(payload))

    def card(self) -> bytes:
        return bytes([S_JOIN]) + self.id + self.name + bytes([PLAYER])

    def dismiss(self, number: bytes) -> None:
        del self.ghosts[number]
        self.send(bytes([S_LEAVE]) + number)

    def haunt(self, shelf: Shelf, now: float, number) -> None:
        """Ghosts come one by one, each after the player had the room to themselves for a while (Shelf.wait)."""
        for ghost in list(self.ghosts.values()):
            if ghost.done(now) or ghost.walk.number in self.mine:
                self.dismiss(ghost.id)
            elif move := ghost.advance(now):
                self.send(bytes([S_STATE, 1]) + ghost.id + move)
        room = min(GHOSTS, CAPACITY - len(self.group.players)) if self.group else 0
        while len(self.ghosts) > room:
            self.dismiss(next(iter(self.ghosts)))
        if len(self.ghosts) < room and self.stay >= self.due:
            here = {g.walk.number for g in self.ghosts.values()}
            if not (one := shelf.pick(self.room, here | self.mine, set(self.shown), PLACE.unpack_from(self.move)[:3],
                                         self.wish not in SPOILER_FREE)):
                self.due = self.stay + AGAIN  # nobody came by here: perhaps where they go next
            else:
                self.due = self.stay + (NEXT if self.wish == AT_ONCE else shelf.wait(self.room))
                walk, start = one
                ghost = Ghost(number(), walk, now, start, walk.ending if self.wish in SPOILER_FREE else None)
                self.ghosts[ghost.id] = ghost
                self.shown.append(walk.number)
                self.send(ghost.card())


class Ghost:
    """A walk being shown."""

    def __init__(self, number: bytes, walk: Walk, now: float, start: int = 0, end: int | None = None):
        self.id, self.walk, self.began, self.at = number, walk, now - walk.steps[start][0], start
        self.end = len(walk.steps) if end is None else end  # the steps that are shown
        self.move: bytes | None = None

    def card(self) -> bytes:
        return bytes([S_JOIN]) + self.id + self.walk.name + bytes([GHOST])

    def advance(self, now: float) -> bytes | None:
        before = self.at
        while self.at < self.end and self.walk.steps[self.at][0] <= now - self.began:
            self.at += 1
        if self.at == before:
            return None
        self.move = self.walk.steps[self.at - 1][1]
        return self.move

    def done(self, now: float) -> bool:
        return self.at == self.end and now - self.began > self.walk.steps[self.end - 1][0] + 1.0


class Group:
    """Those in one room who see each other, each as soon as they may (Player.open)."""

    def __init__(self, room: int) -> None:
        self.room = room
        self.players: dict[bytes, Player] = {}

    def add(self, player: Player, shelf: Shelf) -> None:
        self.players[player.id] = player
        player.group = self
        self.introduce(shelf)

    def introduce(self, shelf: Shelf) -> None:
        for player in self.players.values():
            if len(player.met) < len(self.players) - 1 and player.open(shelf):
                for other in self.players.values():
                    player.meet(other)

    def remove(self, player: Player) -> None:
        del self.players[player.id]
        player.group = None
        for other in self.players.values():
            other.part(player.id)
            player.part(other.id)
        for ghost in list(player.ghosts):
            player.dismiss(ghost)

    def tick(self, shelf: Shelf) -> None:
        self.introduce(shelf)
        moved = [p for p in self.players.values() if p.moved and p.move]
        for player in self.players.values() if moved else ():
            if others := [p for p in moved if p.id in player.met]:
                player.send(bytes([S_STATE, len(others)]) + b"".join(p.id + p.move for p in others))
        for player in moved:
            player.moved = False


class Table:
    """A co-op game waiting for its second player, or with both."""

    def __init__(self, reader: asyncio.StreamReader, writer: asyncio.StreamWriter):
        self.reader, self.writer = reader, writer
        self.guest: asyncio.Future = asyncio.get_running_loop().create_future()  # the guest's reader and writer
        self.over = asyncio.Event()


class Hub:
    def __init__(self, max_players: int = 200, per_address: int = 4, trust_proxy: bool = False, walks: str = "",
                 keep_walks: int = KEEP, own_ghosts: bool = False, max_tables: int = 10):
        self.max_players, self.per_address, self.trust_proxy = max_players, per_address, trust_proxy
        self.shelf = Shelf(walks, keep_walks)
        self.own_ghosts = own_ghosts  # to test alone: players meet their own ghosts too
        self.groups: list[Group] = []
        self.players: dict[bytes, Player] = {}
        self.last_id = 0
        self.tables: dict[str, Table] = {}
        self.max_tables = max_tables
        self.addresses: Counter[str] = Counter()  # who is connected now, in memory only
        self.wrong: dict[str, deque[float]] = {}  # guesses at a code, lately
        self.stumbled = ""

    def online(self) -> int:
        return len(self.players)

    def number(self) -> bytes:
        """One that nobody has: they come round again after 65536, and a ghost is long gone by then."""
        while True:
            self.last_id = (self.last_id + 1) & 0xFFFF
            if (new := ID.pack(self.last_id)) not in self.players:
                return new

    def enter(self, player: Player, room: int) -> None:
        """The fullest group in that room that is no crowd yet, so that few players still meet; a new one when there is none."""
        self.leave(player)
        quiet = [g for g in self.groups if g.room == room and len(g.players) < CROWD]
        group = max(quiet, key=lambda g: len(g.players)) if quiet else Group(room)
        if not quiet:
            self.groups.append(group)
        group.add(player, self.shelf)

    def leave(self, player: Player) -> None:
        if group := player.group:
            group.remove(player)
            if not group.players:
                self.groups.remove(group)

    def welcome(self, player: Player) -> None:
        player.send(bytes([S_WELCOME]) + player.name + struct.pack("<H", min(self.online(), 65535)) + player.recorder.number + bytes([KNOWS]))

    def keep(self, player: Player) -> None:
        if walk := player.recorder.finish(player.name):
            self.shelf.add(walk)
            if not self.own_ghosts:
                player.mine.add(walk.number)  # they may well come back to this room
        player.recorder = Recorder()

    async def ticks(self) -> None:
        while True:
            await asyncio.sleep(TICK)
            for group in list(self.groups):
                try:
                    group.tick(self.shelf)
                    for player in list(group.players.values()):
                        player.haunt(self.shelf, time.monotonic(), self.number)
                except Exception as error:  # one group must not stop the others, nor itself for good
                    if self.stumbled != repr(error):
                        self.stumbled = repr(error)
                        print(f"a group failed: {error!r}", file=sys.stderr, flush=True)

    # ---- connections ----

    async def serve(self, reader: asyncio.StreamReader, writer: asyncio.StreamWriter) -> None:
        address = ""
        try:
            async with asyncio.timeout(HELLO_SECONDS):
                method, path, headers = await self.read_request(reader)
            if self.trust_proxy:
                address = headers.get("x-forwarded-for", "").rpartition(",")[2].strip()[:64]
            address = address or writer.get_extra_info("peername")[0]
            if path == "/status" and method == "GET":
                self.answer(writer, "200 OK", {"online": self.online(), "coop": len(self.tables), "version": VERSION})
            elif path in ("/rooms", "/coop") and method == "GET":
                await self.open(reader, writer, headers, address, self.play if path == "/rooms" else self.relay)
            else:
                self.answer(writer, "404 Not Found", {"error": "nothing here"})
        except (Bad, TimeoutError, ConnectionError, asyncio.IncompleteReadError, asyncio.LimitOverrunError):
            pass  # gone, too slow, or not the app
        except Exception as error:  # one player must not end the hub for the rest
            print(f"failed: {error!r}", file=sys.stderr, flush=True)
        finally:
            writer.close()

    @staticmethod
    async def read_request(reader: asyncio.StreamReader) -> tuple[str, str, dict[str, str]]:
        head = (await reader.readuntil(b"\r\n\r\n")).decode("latin-1")
        first, *lines = head.split("\r\n")
        parts = first.split(" ")
        if len(parts) != 3:
            raise Bad("request")
        headers = {}
        for line in lines:
            name, colon, value = line.partition(":")
            if colon:
                headers[name.strip().lower()] = value.strip()
        return parts[0], parts[1], headers

    @staticmethod
    def answer(writer: asyncio.StreamWriter, status: str, fields: dict) -> None:
        body = json.dumps(fields).encode()
        writer.write(f"HTTP/1.1 {status}\r\nContent-Type: application/json\r\nContent-Length: {len(body)}\r\n"
                     "Cache-Control: no-store\r\nConnection: close\r\n\r\n".encode() + body)

    async def open(self, reader, writer, headers: dict[str, str], address: str, then) -> None:
        key = headers.get("sec-websocket-key", "")
        # A browser always names the page it comes from; the app has none. So a web page cannot use its visitors.
        if headers.get("upgrade", "").lower() != "websocket" or headers.get("sec-websocket-version") != "13" or not key or "origin" in headers:
            return self.answer(writer, "400 Bad Request", {"error": "not the app"})
        if self.addresses[address] >= self.per_address:
            return self.answer(writer, "429 Too Many Requests", {"error": "too many connections"})
        self.addresses[address] += 1
        try:
            accept = base64.b64encode(hashlib.sha1(key.encode("latin-1") + GUID).digest()).decode()
            writer.write(f"HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Accept: {accept}\r\n\r\n".encode())
            async with asyncio.timeout(HELLO_SECONDS):
                opcode, data = await read_frame(reader)
            if opcode != OP_BINARY or len(data) < 2:
                raise Bad("hello")
            if data[1] != VERSION:
                return self.refuse(writer, S_REFUSED, REFUSED_VERSION)
            await then(reader, writer, data, address)
        finally:
            self.addresses[address] -= 1
            if self.addresses[address] <= 0:
                del self.addresses[address]

    @staticmethod
    def refuse(writer: asyncio.StreamWriter, kind: int, why: int) -> None:
        writer.write(frame(bytes([kind, why, VERSION])) + frame(b"", OP_CLOSE))

    # ---- the rooms ----

    async def play(self, reader, writer, hello: bytes, address: str) -> None:
        if hello[0] != C_HELLO or len(hello) != 2:
            raise Bad("hello")
        if self.online() >= self.max_players:
            return self.refuse(writer, S_REFUSED, REFUSED_FULL)
        player = Player(writer)
        player.id = self.number()
        taken = {p.name for p in self.players.values()}
        player.name = random.choice([n for n in NAMES if n not in taken] or NAMES)
        self.players[player.id] = player
        self.welcome(player)
        try:
            await self.listen(reader, writer, player)
        finally:
            self.leave(player)
            del self.players[player.id]
            self.keep(player)

    async def listen(self, reader, writer, player: Player) -> None:
        allowance, last = BURST, time.monotonic()
        while True:
            async with asyncio.timeout(SILENT_SECONDS):
                opcode, data = await read_frame(reader, LONGEST_MESSAGE)
            now = time.monotonic()
            allowance, last = min(BURST, allowance + (now - last) * RATE) - 1, now
            if allowance < 0:
                raise Bad("too many messages")
            if opcode == OP_CLOSE:
                writer.write(frame(b"", OP_CLOSE))
                return
            if opcode == OP_PING:
                writer.write(frame(data, OP_PONG))
                continue
            if opcode == OP_PONG:
                continue
            if opcode != OP_BINARY or not data:
                raise Bad("message")
            kind, rest = data[0], data[1:]
            if kind == C_MOVE:
                move = check_move(rest)
                player.moved = player.moved or move != player.move
                player.move = move
                if room_of(move) != player.room:
                    if player.room >= 0:
                        self.shelf.stayed(player.room, player.stay)
                    player.room, player.stay = room_of(move), 0.0
                    player.due = player.first(self.shelf)
                elif now - player.seen_at <= PRESENT:
                    player.stay += now - player.seen_at
                    player.been[player.room] += now - player.seen_at
                player.seen_at = now
                if player.group is None or player.group.room != room_of(move):
                    self.enter(player, room_of(move))
                if not player.recorder.add(now, move):
                    self.keep(player)
                    player.recorder.add(now, move)
                    self.welcome(player)
            elif kind == C_AWAY and not rest:  # a scene, the title, a game together: nobody sees them, and the walk is over
                if player.move is not None:
                    player.move = None
                    player.moved = False
                    self.leave(player)
                    self.keep(player)
                    self.welcome(player)
            elif kind == C_MINE:
                if len(rest) % 4:
                    raise Bad("mine")
                if not self.own_ghosts:
                    player.mine |= {rest[i : i + 4] for i in range(0, len(rest), 4)}
            elif kind == C_WISH:
                if len(rest) != 1 or rest[0] not in (NO_SPOILERS, AT_ONCE, LATE_GHOSTS):
                    raise Bad("wish")
                player.wishes(rest[0], self.shelf)
            else:
                raise Bad("message")

    # ---- co-op ----

    async def relay(self, reader, writer, hello: bytes, address: str) -> None:
        if hello[0] == R_HOST and len(hello) == 2:
            if len(self.tables) >= self.max_tables:
                return self.refuse(writer, R_REFUSED, REFUSED_FULL)
            code = next(c for _ in range(1000) if (c := "".join(secrets.choice(CODE) for _ in range(CODE_LETTERS))) not in self.tables)
            table = self.tables[code] = Table(reader, writer)
            try:
                writer.write(frame(bytes([R_CODE]) + code.encode()))
                guest_reader, guest_writer = await self.wait_for_guest(table)
                for side in (writer, guest_writer):
                    side.write(frame(bytes([R_TOGETHER])))
                    side.transport.set_write_buffer_limits(RELAY_UNSENT)
                await self.both_ways((reader, writer), (guest_reader, guest_writer))
            finally:
                self.tables.pop(code, None)
                table.over.set()
        elif hello[0] == R_JOIN and len(hello) == 2 + CODE_LETTERS:
            now, tries = time.monotonic(), self.wrong.setdefault(address, deque(maxlen=WRONG_CODES))
            if len(tries) == WRONG_CODES and now - tries[0] < WRONG_SECONDS:
                return self.refuse(writer, R_REFUSED, REFUSED_FULL)
            table = self.tables.get(hello[2:].decode("latin-1").upper())
            if table is None or table.guest.done():
                tries.append(now)
                if len(self.wrong) > 1000:
                    self.wrong = {who: t for who, t in self.wrong.items() if t and now - t[-1] < WRONG_SECONDS}
                return self.refuse(writer, R_REFUSED, REFUSED_CODE)
            if not tries:
                del self.wrong[address]
            table.guest.set_result((reader, writer))
            await table.over.wait()
        else:
            raise Bad("co-op")

    @staticmethod
    async def wait_for_guest(table: Table):
        """The host only pings while it waits; anything else from it, or its leaving, ends the table."""
        while not table.guest.done():
            first = asyncio.ensure_future(table.reader.readexactly(1))
            try:
                await asyncio.wait({first, table.guest}, timeout=SILENT_SECONDS, return_when=asyncio.FIRST_COMPLETED)
                if not first.done():
                    if table.guest.done():
                        break
                    raise Bad("silent")
                if first.result() != bytes([0x80 | OP_PING]):
                    raise Bad("too early")
                size = (await table.reader.readexactly(1))[0] & 0x7F
                if size > 125:
                    raise Bad("ping")
                await table.reader.readexactly(4 + size)
                table.writer.write(frame(b"", OP_PONG))
            finally:
                if not first.done():
                    first.cancel()
                    await asyncio.gather(first, return_exceptions=True)
        return table.guest.result()

    @staticmethod
    async def both_ways(host, guest) -> None:
        async def carry(source, target) -> None:
            due = 0.0
            while True:
                async with asyncio.timeout(SILENT_SECONDS):
                    opcode, data = await read_frame(source[0], RELAY_PIECE)
                if opcode == OP_BINARY:
                    due = max(due, time.monotonic() - 1.0) + len(data) / RELAY_RATE
                    if (early := due - time.monotonic()) > 0:
                        await asyncio.sleep(early)
                    target[1].write(frame(data))
                    async with asyncio.timeout(SILENT_SECONDS):
                        await target[1].drain()  # a slow side slows the other, as on a network without a server
                elif opcode == OP_PING:
                    source[1].write(frame(data, OP_PONG))
                elif opcode != OP_PONG:
                    return

        ways = [asyncio.create_task(carry(host, guest)), asyncio.create_task(carry(guest, host))]
        try:
            await asyncio.wait(ways, return_when=asyncio.FIRST_COMPLETED)
        finally:
            for way in ways:
                way.cancel()
            await asyncio.gather(*ways, return_exceptions=True)
            for side in (host, guest):
                if not side[1].transport.is_closing():
                    side[1].write(frame(b"", OP_CLOSE))


async def start(hub: Hub, host: str, port: int) -> asyncio.Server:
    server = await asyncio.start_server(hub.serve, host, port, limit=2 * RELAY_PIECE)
    server.ticker = asyncio.create_task(hub.ticks())  # kept: a task nobody holds can be collected
    return server


async def main() -> None:
    env = os.environ.get
    hub = Hub(int(env("HUB_MAX_PLAYERS", "200")), int(env("HUB_PER_ADDRESS", "4")), env("HUB_TRUST_PROXY") == "1", env("HUB_WALKS", ""),
              int(env("HUB_KEEP_WALKS", str(KEEP))), env("HUB_OWN_GHOSTS") == "1", int(env("HUB_MAX_COOP", "10")))
    server = await start(hub, env("HUB_HOST", "127.0.0.1"), int(env("HUB_PORT", "18091")))
    print("hub on http://{}:{}".format(*server.sockets[0].getsockname()), flush=True)
    async with server:
        await server.serve_forever()


if __name__ == "__main__":
    try:
        asyncio.run(main())
    except KeyboardInterrupt:
        pass
