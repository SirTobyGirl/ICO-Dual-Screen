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
        for wrong in (nan, move(1e6), bytes([h.C_MOVE, 1]), bytes([99]), b"", move(how=0x40), bytes([h.C_MINE, 1]), bytes([h.C_WISH]), bytes([h.C_WISH, 9])):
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
        await a.hear(h.S_WELCOME)
        await asyncio.sleep(0.05)
        player = next(iter(self.hub.players.values()))
        player.due = 0.0
        self.assertTrue(await a.silent(h.S_JOIN))  # their own, and one in another room
        player.mine, player.due = set(), 0.0
        self.assertEqual((await a.hear(h.S_JOIN))[4], h.GHOST)
        await a.hear(h.S_STATE)
        a.send(bytes([h.C_AWAY]))
        await a.hear(h.S_LEAVE)

    async def test_a_player_of_many_walks_gets_in(self):
        """More than 31 were longer than a short message, and the server hung up on them, for good."""
        a = await self.app("/rooms", HELLO, bytes([h.C_MINE]) + struct.pack("<I", 7) * 40, move())
        await a.hear(h.S_WELCOME)
        await asyncio.sleep(0.1)
        self.assertEqual(self.hub.online(), 1)
        b = await self.app("/rooms", HELLO, bytes([h.C_MINE]) + struct.pack("<I", 7) * 65)
        await b.hear(h.S_WELCOME)
        await asyncio.sleep(0.1)
        self.assertEqual(self.hub.online(), 1)  # no message without an end

    async def test_nobody_meets_the_walk_they_just_made(self):
        a = await self.app("/rooms", HELLO, move())
        await a.hear(h.S_WELCOME)
        await asyncio.sleep(0.05)
        player = next(iter(self.hub.players.values()))
        for step in walk(1).steps:
            player.recorder.steps.append(step)
        player.recorder.covered = 9000.0
        made = player.recorder.number
        a.send(move(room=10))
        a.send(move(room=9))
        await asyncio.sleep(0.1)
        self.assertEqual([w.number for w in self.hub.shelf.rooms[9]], [made])
        a.send(bytes([h.C_MINE]))  # what the app remembers is added to it
        await asyncio.sleep(0.05)
        player.due = 0.0
        self.assertTrue(await a.silent(h.S_JOIN))

    async def test_ghosts_come_one_by_one_and_each_player_waits(self):
        walks.WAIT_LEAST, before = 0.6, walks.WAIT_LEAST
        self.addCleanup(setattr, walks, "WAIT_LEAST", before)
        self.hub.shelf.stays[9] = [1, 1]
        for n in (1, 2):
            self.hub.shelf.add(walk(n))
        a = await self.app("/rooms", HELLO)
        came, began = [], time.monotonic()

        async def stand(seconds, app):
            for _ in range(int(seconds * 10)):
                app.send(move())
                await asyncio.sleep(0.1)

        standing = asyncio.create_task(stand(2.2, a))
        while len(came) < 2:
            if (await a.hear(h.S_JOIN))[4] == h.GHOST:
                came.append(time.monotonic() - began)
        self.assertGreater(came[0], 0.55)
        self.assertGreater(came[1] - came[0], 0.55)
        b = await self.app("/rooms", HELLO, move(5, 5))  # new here: sees the player, not that player's ghosts
        self.assertEqual((await b.hear(h.S_JOIN))[4], h.PLAYER)
        self.assertTrue(await b.silent(h.S_JOIN, 0.3))
        await standing

    async def wishing(self, wish: int, usual: int):
        """Somebody already in the room, and a player with that wish who comes in."""
        self.hub.shelf.stays[9] = [usual, usual]
        there = await self.app("/rooms", HELLO, move(1, 1))
        await there.hear(h.S_WELCOME)
        a = await self.app("/rooms", HELLO)
        self.assertEqual((await a.hear(h.S_WELCOME))[8:], bytes([h.KNOWS]))
        a.send(bytes([h.C_WISH, wish]))
        a.send(move(10, 50))
        await there.hear(h.S_JOIN)  # they are seen themselves, whatever they wish to see
        return a, there, next(p for p in self.hub.players.values() if p.wish == wish)

    async def test_without_spoilers_nobody_is_there_at_first(self):
        a, there, player = await self.wishing(h.NO_SPOILERS, 60)
        self.hub.shelf.add(walk(1))
        self.assertAlmostEqual(player.due, 60)  # not half of it
        there.send(move(3, 3))
        self.assertTrue(await a.silent(h.S_JOIN))
        player.been[9] = 61.0  # they had their time
        self.assertEqual((await a.hear(h.S_JOIN))[4], h.PLAYER)
        there.send(move(5, 5))
        await a.hear(h.S_STATE)
        a.send(move(room=10))
        await a.hear(h.S_LEAVE)
        a.send(move())  # back: no new wait
        self.assertEqual((await a.hear(h.S_JOIN))[4], h.PLAYER)
        self.assertEqual((await a.hear(h.S_JOIN))[4], h.GHOST)

    async def test_at_once_and_another_choice_later(self):
        self.hub.shelf.add(walk(1))
        a, there, player = await self.wishing(h.AT_ONCE, 60)
        self.assertEqual((await a.hear(h.S_JOIN))[4], h.PLAYER)
        self.assertEqual(player.due, h.SOON)
        for _ in range(14):
            a.send(move(10, 50))
            await asyncio.sleep(0.1)
        self.assertEqual((await a.hear(h.S_JOIN))[4], h.GHOST)
        a.send(bytes([h.C_WISH, h.NO_SPOILERS]))
        await a.hear(h.S_LEAVE)
        await a.hear(h.S_LEAVE)  # both go at once
        self.assertEqual((player.met, player.ghosts), (set(), {}))
        there.send(move(3, 3))
        self.assertTrue(await a.silent(h.S_JOIN))
        a.send(bytes([h.C_WISH, h.AT_ONCE]))
        self.assertEqual((await a.hear(h.S_JOIN))[4], h.PLAYER)

    async def test_players_may_be_the_exception(self):
        self.hub.shelf.add(walk(1))
        a, there, player = await self.wishing(h.LATE_GHOSTS, 60)
        self.assertEqual((await a.hear(h.S_JOIN))[4], h.PLAYER)  # at once
        self.assertAlmostEqual(player.due, 60)  # a ghost only later
        a.send(bytes([h.C_WISH, h.NO_SPOILERS]))
        await a.hear(h.S_LEAVE)
        a.send(bytes([h.C_WISH, h.LATE_GHOSTS]))
        self.assertEqual((await a.hear(h.S_JOIN))[4], h.PLAYER)
        a.send(bytes([h.C_WISH, h.AT_ONCE]))
        await asyncio.sleep(0.05)
        player.due = 0.0
        self.assertEqual((await a.hear(h.S_JOIN))[4], h.GHOST)
        a.send(bytes([h.C_WISH, h.LATE_GHOSTS]))
        await a.hear(h.S_LEAVE)
        self.assertEqual((len(player.met), player.ghosts), (1, {}))  # the ghost went, the player stays

    async def test_an_app_that_does_not_ask_meets_others_as_before(self):
        self.hub.shelf.stays[9] = [20, 20]
        one, two = await self.app("/rooms", HELLO, move()), await self.app("/rooms", HELLO)
        await one.hear(h.S_WELCOME)
        two.send(move(1, 1))
        self.assertEqual((await two.hear(h.S_JOIN))[4], h.PLAYER)
        self.assertEqual([p.due for p in self.hub.players.values()], [10.0, 10.0])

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
            at = walk(7).places[0]
            self.assertEqual(again.pick(10, set(), {struct.pack("<I", 7)}, at)[0].number, struct.pack("<I", 7))
            self.assertIsNone(again.pick(11, set(), set(), at))

    def test_the_wait_follows_the_room(self):
        with tempfile.TemporaryDirectory() as folder:
            shelf = walks.Shelf(folder)
            self.assertEqual(shelf.wait(9), walks.WAIT_LEAST)
            shelf.add(walk(1, seconds=61))
            self.assertAlmostEqual(shelf.wait(9), 30.4, 1)  # nobody has gone on yet: the longest walk
            for seconds in (15, 15):
                shelf.stayed(9, seconds)
            self.assertEqual(shelf.wait(9), 7.5)  # a room of 15 seconds: the ghost comes in time
            for seconds in (4, 5, 100, 1, 9999):  # run through, and one who went for tea; 1 is no stay
                shelf.stayed(9, seconds)
            self.assertEqual(shelf.stays[9], [15, 15, 4, 5, 100, 600])
            self.assertEqual(shelf.wait(9), walks.WAIT_MOST)  # not half of (15 + 100 + 600) / 3
            self.assertEqual(walks.Shelf(folder).stays, shelf.stays)
            (Path(folder) / "stays.json").write_text("[no")
            self.assertEqual(walks.Shelf(folder).stays, {})

    def test_a_ghost_passes_where_the_player_is(self):
        def along(number, height):  # 60 seconds, 150 units a second
            return walks.Walk(struct.pack("<I", number), b"\0\0", [(i / 5, h.MOVE.pack(0, height, i * 30.0, 0, 1, 5, 0, 0, 0, 0, 0)) for i in range(301)])

        shelf = walks.Shelf()
        shelf.put(along(1, 0.0))
        shelf.put(along(2, -5300.0))  # the same room's other floor
        for _ in range(20):
            self.assertEqual(shelf.pick(5, set(), set(), (0, 0, 6000))[0].number, struct.pack("<I", 1))
        self.assertIsNone(shelf.pick(5, set(), set(), (0, -2500, 6000)))  # between the floors: nobody
        self.assertIsNone(shelf.pick(5, set(), set(), (5000, 0, 6000)))  # the same floor, far off
        one, start = shelf.pick(5, set(), set(), (0, 0, 6000))
        self.assertAlmostEqual(one.steps[start][0], 40 - walks.LEAD, 0)  # on its way to them, not at the far door
        ghost = h.Ghost(b"\0\0", one, 1000.0, start)
        self.assertEqual(walks.PLACE.unpack_from(ghost.advance(1000.0))[2], one.places[start][2])
        self.assertFalse(ghost.done(1020.0))
        ghost.advance(1029.0)
        self.assertTrue(ghost.done(1031.0))
        _, start = shelf.pick(5, set(), set(), (0, 0, 9000))  # at its end: still some way to go
        self.assertGreaterEqual(60 - one.steps[start][0], walks.LEFT)
        self.assertEqual(shelf.pick(5, set(), set(), (0, 0, 0))[1], 0)

    def test_without_spoilers_the_slowest_comes_first_and_no_end_is_shown(self):
        shelf = walks.Shelf()
        for number, seconds in ((1, 70), (2, 120), (3, 90)):
            shelf.put(walk(number, seconds=seconds))
        at, seen = (0, 0, 3000), []
        for _ in range(3):
            one, start = shelf.pick(9, set(), set(seen), at, False)
            seen.append(one.number)
            ghost = h.Ghost(b"\0\0", one, 0.0, start, one.ending)
            last = walks.PLACE.unpack_from(ghost.advance(9999.0))
            self.assertAlmostEqual(one.places[-1][2] - last[2], walks.ENDING, delta=31)
            self.assertTrue(ghost.done(9999.0))
        self.assertEqual(seen, [struct.pack("<I", n) for n in (2, 3, 1)])
        self.assertIsNone(shelf.pick(9, set(), set(), (0, 0, 20000), False))  # only the end comes by here
        short = walk(4, seconds=9)  # never far from where it ends
        self.assertEqual(short.ending, 0)
        self.assertIsNone(short.begin((0, 0, 0), short.ending))

    def test_the_time_alone_has_bounds(self):
        shelf = walks.Shelf()
        self.assertEqual(shelf.alone(9), walks.WAIT_LEAST)
        shelf.stays[9] = [40, 100]
        self.assertEqual((shelf.alone(9), shelf.wait(9)), (100, walks.WAIT_MOST))
        shelf.stays[9] = [600]
        self.assertEqual(shelf.alone(9), walks.USUAL_MOST)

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
