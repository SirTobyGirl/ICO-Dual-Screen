"""together_peer.py guest|host FILE (--tcp PORT | --hub ws://127.0.0.1:18091 [--code ABCDEF]) [--pads WALK.pad] [--ticks N]

The other player, for tests with one device. As the guest it joins a game, plays Yorda from a pad script (none: hands off) and
writes all it hears to FILE. As the host it gives FILE's game to whoever joins, with the same buttons: when the device then reports
the same checks as the first time, it computes the same game twice. FILE holds game data: never into git."""
import argparse, asyncio, base64, os, pathlib, struct, time

HELLO, STATE, READY, GO, PAD, CHECK, BYE, CARD, AGAIN = range(1, 10)
ask = argparse.ArgumentParser()
ask.add_argument("side", choices=["guest", "host"])
ask.add_argument("file", type=pathlib.Path)
ask.add_argument("--tcp", type=int)
ask.add_argument("--hub")
ask.add_argument("--code", default="")
ask.add_argument("--pads", type=pathlib.Path)
ask.add_argument("--ticks", type=int, default=600)
ask.add_argument("--seconds", type=float, default=100)
a = ask.parse_args()


class Tcp:
    """A PC game (thor/native/thor_lock_pc.c)."""

    async def open(self):
        came = asyncio.Event()

        def there(reader, writer):
            self.reader, self.writer = reader, writer
            came.set()

        self.server = await asyncio.start_server(there, "127.0.0.1", a.tcp, limit=1 << 20)
        await came.wait()
        self.writer.write(b"\1")

    async def read(self):
        return await self.reader.readexactly(struct.unpack("<I", await self.reader.readexactly(4))[0])

    def write(self, data):
        self.writer.write(struct.pack("<I", len(data)) + data)


class Hub:
    """Through the server, as ThorTogether.java does it."""

    async def open(self):
        host, port = a.hub.removeprefix("ws://").split(":")
        self.reader, self.writer = await asyncio.open_connection(host, int(port), limit=1 << 20)
        key = base64.b64encode(os.urandom(16)).decode()
        self.writer.write(f"GET /coop HTTP/1.1\r\nHost: {host}\r\nUpgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Key: {key}\r\n"
                          "Sec-WebSocket-Version: 13\r\n\r\n".encode())
        assert b" 101 " in await self.reader.readuntil(b"\r\n\r\n")
        self.frame(b"\1\1" if a.side == "host" else b"\2\1" + a.code.encode())
        while (m := await self.any())[0] != 2:
            if m[0] == 5:
                raise SystemExit(f"refused: {m[1]}")
            print("code", m[1:].decode(), flush=True)
        asyncio.create_task(self.beat())
        if a.side == "host":  # a few pings, then the pads' lead as recorded
            self.frame(b"\3" + bytes([lead]))

    async def beat(self):
        while True:
            await asyncio.sleep(8)
            self.frame(b"", 9)

    def frame(self, data, opcode=2):
        size = bytes([0x80 | len(data)]) if len(data) < 126 else b"\xfe" + struct.pack("!H", len(data))
        self.writer.write(bytes([0x80 | opcode]) + size + b"\0\0\0\0" + data)

    async def any(self):
        while True:
            first, size = await self.reader.readexactly(2)
            if size == 126:
                size = int.from_bytes(await self.reader.readexactly(2))
            elif size == 127:
                size = int.from_bytes(await self.reader.readexactly(8))
            data = await self.reader.readexactly(size)
            if first & 15 == 8:
                raise ConnectionError("closed")
            if first & 15 == 2:
                return data

    async def read(self):
        while True:
            data = await self.any()
            if data[0] == 0:
                return data[1:]
            if data[0] == 1:
                self.frame(b"\2" + data[1:])

    def write(self, data):
        self.frame(b"\0" + data)


def script():
    frames, now = {}, None
    for line in a.pads.read_text().splitlines() if a.pads else ():
        if line and line[0] != "#":
            tick, buttons, lx, ly, rx, ry = line.split()
            frames[int(tick)] = struct.pack("<H4B", int(buttons, 16), int(lx), int(ly), int(rx), int(ry))
    keys = sorted(frames)

    def at(tick):
        import bisect
        i = bisect.bisect_right(keys, tick)
        return frames[keys[i - 1]] if i else bytes([0, 0, 128, 128, 128, 128])

    return at


async def guest(link):
    at, got, began, heard, mine, checks = script(), 0, time.monotonic(), [], [], 0
    link.write(bytes([HELLO, 1, 0]))
    try:
        while True:
            m = await link.read()
            heard.append(m)
            if m[0] == STATE:
                got += len(m) - 9
                if got == struct.unpack_from("<I", m, 1)[0]:
                    print(f"the state: {got} bytes in {time.monotonic() - began:.1f} s", flush=True)
                    link.write(bytes([READY]))
            elif m[0] == GO:
                first, ahead = struct.unpack_from("<IB", m, 1)
                print("playing from tick", first, "lead", ahead, flush=True)
            elif m[0] == PAD:
                tick = struct.unpack_from("<I", m, 1)[0]
                mine.append(struct.pack("<BI", PAD, tick) + at(tick - ahead))  # as a device reads its own pad
                link.write(mine[-1])
                if tick >= first + a.ticks:
                    break
            elif m[0] == CHECK:
                checks += 1
            elif m[0] in (BYE, AGAIN):
                print("the host says", "goodbye" if m[0] == BYE else "again")
                break
    finally:
        with a.file.open("wb") as f:
            for side, all_ in ((0, heard), (1, mine)):
                for m in all_:
                    f.write(struct.pack("<BI", side, len(m)) + m)
        print(f"kept {len(heard)} messages, {checks} checks, {len(mine)} pads", flush=True)
    link.write(bytes([BYE]))
    await asyncio.sleep(0.5)


async def host(link):
    pads = {struct.unpack_from("<I", m, 1)[0]: m for m in kept[0] if m[0] == PAD}
    theirs = {struct.unpack_from("<I", m, 1)[0]: m[5:] for m in kept[1]}
    checks = {struct.unpack_from("<I", m, 1)[0]: m[5:] for m in kept[0] if m[0] == CHECK}
    same = apart = other = 0
    for m in kept[0]:
        if m[0] in (HELLO, CARD, STATE):
            link.write(m)
            await link.writer.drain()
    end = max(pads)
    try:
        while True:
            m = await link.read()
            if m[0] == READY:
                print("the state is there and loaded", flush=True)
                link.write(next(m for m in kept[0] if m[0] == GO))
            elif m[0] == PAD:
                tick = struct.unpack_from("<I", m, 1)[0]
                other += theirs.get(tick, m[5:]) != m[5:]
                if tick in pads:
                    link.write(pads[tick])
                if tick >= end:
                    break
            elif m[0] == CHECK:
                tick = struct.unpack_from("<I", m, 1)[0]
                if tick in checks:
                    link.write(struct.pack("<BI", CHECK, tick) + checks[tick])
                    if checks[tick] == m[5:]:
                        same += 1
                    else:
                        apart += 1
                        print("not the same at tick", tick, flush=True)
            elif m[0] == BYE:
                print("the guest says goodbye")
                break
    finally:
        print(f"checks: {same} the same, {apart} not; {other} of the guest's pads were others than the first time", flush=True)
    link.write(bytes([BYE]))
    await asyncio.sleep(0.5)


kept = [[], []]
if a.side == "host":
    raw, at = a.file.read_bytes(), 0
    while at < len(raw):
        side, size = struct.unpack_from("<BI", raw, at)
        kept[side].append(raw[at + 5 : at + 5 + size])
        at += 5 + size
    lead = next(m for m in kept[0] if m[0] == GO)[5]


async def main():
    link = Tcp() if a.tcp else Hub()
    try:
        async with asyncio.timeout(a.seconds):
            await link.open()
            await (guest if a.side == "guest" else host)(link)
    except (TimeoutError, ConnectionError, asyncio.IncompleteReadError) as e:
        print("ended:", type(e).__name__, e)


asyncio.run(main())
