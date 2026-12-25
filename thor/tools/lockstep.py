"""lockstep.py PORT [--delay MS] [--jitter MS] [--seconds N]: stands between two PC games played together (thor/native/thor_lock_pc.c)
and carries their messages, each held back as long as a connection would. Prints what went over it."""
import argparse, asyncio, random, struct, time

ask = argparse.ArgumentParser()
ask.add_argument("port", type=int)
ask.add_argument("--delay", type=float, default=0, help="milliseconds one way")
ask.add_argument("--jitter", type=float, default=0, help="up to so many more, anew for each message; the order stays")
ask.add_argument("--spoil", type=int, default=0, help="change the buttons in this pad message of the first game: the games must notice")
ask.add_argument("--leave", type=int, default=0, help="end the connection after so many pad messages of the first game")
ask.add_argument("--seconds", type=float, default=40)
a = ask.parse_args()
there, sent, kinds = [], [0, 0], [{}, {}]


async def carry(side):
    reader, writer = there[side][0], there[1 - side][1]
    waiting = asyncio.Queue()

    async def out():
        while True:
            at, data = await waiting.get()
            await asyncio.sleep(max(0, at - time.monotonic()))
            writer.write(data)
            await writer.drain()

    task, last = asyncio.create_task(out()), 0
    try:
        while True:
            head = await reader.readexactly(4)
            body = await reader.readexactly(struct.unpack("<I", head)[0])
            sent[side] += len(body)
            kinds[side][body[0]] = kinds[side].get(body[0], 0) + 1
            if side == 0 and body[0] == 5 and kinds[0][5] == a.spoil:
                body = body[:7] + bytes([255 - body[7]]) + body[8:]
            if a.leave and side == 0 and kinds[0].get(5, 0) >= a.leave:
                break
            last = max(last, time.monotonic() + (a.delay + random.random() * a.jitter) / 1000)
            waiting.put_nowait((last, head + body))
    except (asyncio.IncompleteReadError, ConnectionError):
        pass
    await asyncio.sleep(0.3)
    task.cancel()
    writer.close()


async def main():
    both = asyncio.Event()

    def came(reader, writer):
        there.append((reader, writer))
        if len(there) == 2:
            both.set()

    async with await asyncio.start_server(came, "127.0.0.1", a.port, limit=1 << 20):
        try:
            async with asyncio.timeout(a.seconds):
                await both.wait()
                for _, writer in there:
                    writer.write(b"\1")
                await asyncio.gather(carry(0), carry(1))
        except TimeoutError:
            pass
    print("carried", sent, "bytes; messages by kind", kinds)


asyncio.run(main())
