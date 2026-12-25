"""python3 -m unittest, in this folder."""

import asyncio
import os
import struct
import tempfile
import time
import unittest
from pathlib import Path

import hub as h
import walks


def masked(data: bytes, opcode: int = h.OP_BINARY, mask: bytes = b"\1\2\3\4") -> bytes:
    size = bytes([0x80 | len(data)]) if len(data) < 126 else b"\xfe" + struct.pack("!H", len(data)) if len(data) < 65536 else b"\xff" + struct.pack("!Q", len(data))
    return bytes([0x80 | opcode]) + size + mask + bytes(b ^ mask[i & 3] for i, b in enumerate(data))


class App:
    """The app's side of a connection."""

    @classmethod
    async def open(cls, port: int, path: str, *first: bytes, extra: str = "") -> "App":
        self = cls()
        self.reader, self.writer = await asyncio.open_connection("127.0.0.1", port, limit=1 << 20)
        self.writer.write(f"GET {path} HTTP/1.1\r\nHost: x\r\nUpgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Key: a\r\n"
                          f"Sec-WebSocket-Version: 13\r\n{extra}\r\n".encode())
        self.head = (await self.reader.readuntil(b"\r\n\r\n")).decode()
        for message in first:
            self.send(message)
        return self

    def send(self, data: bytes, opcode: int = h.OP_BINARY) -> None:
        self.writer.write(masked(data, opcode))

    async def any(self) -> tuple[int, bytes]:
        async with asyncio.timeout(3):
            first, size = await self.reader.readexactly(2)
            if size == 126:
                size = int.from_bytes(await self.reader.readexactly(2))
            elif size == 127:
                size = int.from_bytes(await self.reader.readexactly(8))
            return first & 15, await self.reader.readexactly(size)

    async def hear(self, kind: int) -> bytes:
        while True:
            opcode, data = await self.any()
            if opcode == h.OP_BINARY and data[0] == kind:
                return data[1:]

    async def silent(self, kind: int, seconds: float = 0.5) -> bool:
        try:
            async with asyncio.timeout(seconds):
                await self.hear(kind)
            return False
        except TimeoutError:
            return True


def move(x: float = 0, z: float = 0, how: int = 1, room: int = 9) -> bytes:
    return bytes([h.C_MOVE]) + h.MOVE.pack(x, 0, z, 0, how, room, 0, 50, 0, 50, 0)


HELLO = bytes([h.C_HELLO, h.VERSION])
HOST = bytes([h.R_HOST, h.VERSION])


def walk(number: int, room: int = 9, seconds: int = 60) -> walks.Walk:
    steps = [(i / 5, h.MOVE.pack(0, 0, i * 30.0, 0, 1, room, 9, 0, 0, 0, i * 10 % 65536)) for i in range(seconds * 5)]
    return walks.Walk(struct.pack("<I", number), b"\1\2", steps)


class HubTest(unittest.IsolatedAsyncioTestCase):
    async def asyncSetUp(self):
        self.hub = h.Hub(per_address=20)
        self.server = await h.start(self.hub, "127.0.0.1", 0)
        self.port = self.server.sockets[0].getsockname()[1]

    async def asyncTearDown(self):
        self.server.ticker.cancel()
        self.server.close()

    async def app(self, path="/rooms", *first, **more):
        app = await App.open(self.port, path, *first, **more)
        self.addCleanup(app.writer.close)
        return app

    async def test_two_see_each_other_only_in_one_room(self):
        a, b = await self.app("/rooms", HELLO), await self.app("/rooms", HELLO)
        one, two = await a.hear(h.S_WELCOME), await b.hear(h.S_WELCOME)
        self.assertNotEqual(one[:2], two[:2])  # their names
        a.send(move(5, 6))
        self.assertTrue(await b.silent(h.S_JOIN))
        b.send(move(1, 1))
        join = await b.hear(h.S_JOIN)
        self.assertEqual(join[2:], one[:2] + bytes([h.PLAYER]))
        state = await b.hear(h.S_STATE)
        self.assertEqual(state[:3], bytes([1]) + join[:2])
        self.assertEqual(h.MOVE.unpack(state[3:])[0], 5)
        await a.hear(h.S_JOIN)
        a.send(move(5, 6, room=10))
        self.assertEqual(await b.hear(h.S_LEAVE), join[:2])
        await a.hear(h.S_LEAVE)
        a.send(move(7, 6))
        await b.hear(h.S_JOIN)
        a.send(bytes([h.C_AWAY]))
        await b.hear(h.S_LEAVE)

    async def test_wrong_messages_end_it(self):
        nan = bytes([h.C_MOVE]) + struct.pack("<3f8x", float("nan"), 0, 0)
        for wrong in (nan, move(1e6), bytes([h.C_MOVE, 1]), bytes([99]), b"", move(how=0x40), bytes([h.C_MINE, 1])):
            a = await self.app("/rooms", HELLO)
            await a.hear(h.S_WELCOME)
            a.send(wrong)
            with self.assertRaises((asyncio.IncompleteReadError, ConnectionError)):
                while True:
                    await a.any()

    async def test_other_versions_browsers_and_crowds_are_refused(self):
        a = await self.app("/rooms", bytes([h.C_HELLO, 99]))
        self.assertEqual((await a.hear(h.S_REFUSED))[0], h.REFUSED_VERSION)
        self.assertIn("400", (await self.app("/rooms", extra="Origin: https://x\r\n")).head)
        self.hub.per_address = 0
        self.assertIn("429", (await self.app("/rooms")).head)

    async def test_a_walk_becomes_a_ghost_in_its_room_but_not_ones_own(self):
        self.hub.shelf.add(walk(1))
        self.hub.shelf.add(walk(2, room=10))
        a = await self.app("/rooms", HELLO, bytes([h.C_MINE]) + struct.pack("<I", 1), move(10, 50))
        h.GHOST_FIRST, before = 0.0, h.GHOST_FIRST
        try:
            self.assertTrue(await a.silent(h.S_JOIN))  # their own, and one in another room
            b = await self.app("/rooms", HELLO, move(10, 50))
            for player in self.hub.players.values():
                player.mine = set()
            self.hub.groups[0].next_ghost = 0
            while (await b.hear(h.S_JOIN))[4] != h.GHOST:
                pass
            await b.hear(h.S_STATE)
        finally:
            h.GHOST_FIRST = before

    async def together(self):
        host = await self.app("/coop", HOST)
        code = await host.hear(h.R_CODE)
        self.assertEqual(len(code), h.CODE_LETTERS)
        guest = await self.app("/coop", bytes([h.R_JOIN, h.VERSION]) + code.lower())
        self.assertEqual((await host.hear(h.R_TOGETHER), await guest.hear(h.R_TOGETHER)), (b"", b""))
        return host, guest, code

    async def test_coop_passes_everything_both_ways(self):
        host, guest, code = await self.together()
        picture = os.urandom(60000)
        host.send(picture)
        guest.send(b"pad")
        self.assertEqual((await guest.any())[1], picture)
        self.assertEqual((await host.any())[1], b"pad")
        third = await self.app("/coop", bytes([h.R_JOIN, h.VERSION]) + code)
        self.assertEqual((await third.hear(h.R_REFUSED))[0], h.REFUSED_CODE)
        guest.writer.close()
        self.assertEqual((await host.any())[0], h.OP_CLOSE)
        await asyncio.sleep(0.1)
        self.assertEqual(self.hub.tables, {})

    async def test_a_waiting_host_pings_and_may_leave(self):
        host = await self.app("/coop", HOST)
        await host.hear(h.R_CODE)
        host.send(b"", h.OP_PING)
        self.assertEqual((await host.any())[0], h.OP_PONG)
        host.writer.close()
        await asyncio.sleep(0.1)
        self.assertEqual(self.hub.tables, {})

    async def test_codes_cannot_be_guessed_at_length(self):
        for i in range(h.WRONG_CODES + 1):
            guest = await self.app("/coop", bytes([h.R_JOIN, h.VERSION]) + b"AAAAAA")
            why = (await guest.hear(h.R_REFUSED))[0]
        self.assertEqual(why, h.REFUSED_FULL)

    async def test_pictures_go_through_quickly(self):
        host, guest, _ = await self.together()
        picture, count = masked(os.urandom(40000), mask=b"\0\0\0\0"), 100  # three seconds of them
        began = time.monotonic()

        async def out():
            for _ in range(count):
                host.writer.write(picture)
                await host.writer.drain()

        sending = asyncio.create_task(out())
        for _ in range(count):
            self.assertEqual(len((await guest.any())[1]), 40000)
        await sending
        self.assertLess(time.monotonic() - began, 3)


class WalkTest(unittest.TestCase):
    def test_kept_on_the_disk(self):
        with tempfile.TemporaryDirectory() as folder:
            shelf = walks.Shelf(folder, 2)
            for n in range(3):
                shelf.add(walk(n))
                os.utime(shelf.path(walk(n)), (n, n)) if n else None
            shelf.add(walk(7, room=10))
            (Path(folder) / "x.walk").write_bytes(b"no")
            again = walks.Shelf(folder, 2)
            self.assertEqual([w.number for w in again.rooms[9]], [struct.pack("<I", n) for n in (1, 2)])
            self.assertEqual(again.rooms[9][0].steps[5][1], walk(1).steps[5][1])
            self.assertEqual(again.pick(10, set(), {struct.pack("<I", 7)}).number, struct.pack("<I", 7))
            self.assertIsNone(again.pick(11, set(), set()))

    def test_another_room_ends_a_walk_and_stands_are_short(self):
        r = walks.Recorder()
        place = lambda z, room=9: h.MOVE.pack(0, 0, z, 0, 1, room, 0, 0, 0, 0, 0)
        for i in range(200):
            self.assertTrue(r.add(i / 5, place(i * 30.0)))
        self.assertTrue(r.add(500, place(6030.0)))
        self.assertLess(r.steps[-1][0], 45)
        self.assertFalse(r.add(501, place(6060.0, 10)))
        self.assertIsNotNone(r.finish(b"\0\0"))
        self.assertIsNone(walks.Recorder().finish(b"\0\0"))


if __name__ == "__main__":
    unittest.main()
