"""Opt-in local two-node SSE probe. See the chat verification instructions."""
from concurrent.futures import ThreadPoolExecutor
import math
import os
import subprocess
import time


def counters(schema):
    # Read deltas only. No counter resets on the shared MySQL container.
    sql = f"""SELECT COALESCE(SUM(COUNT_STAR),0),
              (SELECT VARIABLE_VALUE FROM performance_schema.global_status WHERE VARIABLE_NAME='Bytes_sent')
              FROM performance_schema.events_statements_summary_by_digest
              WHERE SCHEMA_NAME='{schema}' AND DIGEST_TEXT LIKE 'SELECT%delivery_mode%JOIN%chat_session%'"""
    data = subprocess.check_output(["docker", "exec", os.environ["CHAT_TEST_SSE_LOAD"], "sh", "-c",
                                    'MYSQL_PWD="$MYSQL_ROOT_PASSWORD" exec mysql -uroot -BN -e "$1"', "sh", sql])
    return tuple(map(int, data.split()))


def percentiles(values):
    values = sorted(values)
    return [round(1000 * values[math.ceil(len(values) * n / 100) - 1], 1) for n in (50, 95, 99)]


def measure(a, b, owner, pause, api, request, frame, until, db_url, prefix):
    schema = db_url.split("/")[-1]
    for size, count in [(4, 1), (128, 4), (128, 12), (128, 24), (128, 28), (4, 1)]:
        pause.clear()
        session = api(a, prefix + "/sessions", owner, 201, {})["id"]
        run = api(a, prefix + "/sessions/" + session + "/runs", owner, 202,
                  {"text": "probe-short" if size == 4 else "probe-long", "clientRequestId": "load"})
        path = prefix + "/runs/" + run["runId"]
        until(lambda: api(a, path, owner, 200), lambda r: len(r["text"]) == size * 1024)
        # Reconnect with a recent cursor. Retain one full-replay client to measure queue overflow.
        opened = []
        resumed = max(0, size - 8)

        def read(i):
            # Stagger opens to isolate subscriber limits from the recovery-read rate limiter.
            time.sleep(i * .035)
            started = time.monotonic()
            cursor = 0 if i == 0 and count <= 24 else resumed
            with request(b, path + "/events", owner, accept="text/event-stream", cursor=cursor) as response:
                if response.status == 429:
                    opened.append(i)
                    return None
                assert response.status == 200, response.status
                first = None
                seq = cursor
                total = cursor * 1024
                while True:
                    event = frame(response)
                    if event is None:
                        if first is None:
                            opened.append(i)
                        return first, None
                    if event["event"] == "terminal":
                        assert event["data"]["status"] == "COMPLETED" and total == size * 1024 + 1
                        return first, time.monotonic() - released
                    if first is None:
                        first = time.monotonic() - started
                        opened.append(i)
                    seq += 1
                    assert int(event["id"]) == seq
                    total += len(event["data"]["text"])
                    if i % 4 == 3:
                        time.sleep(.02)

        with ThreadPoolExecutor(max_workers=count) as pool:
            start = counters(schema)
            jobs = [pool.submit(read, i) for i in range(count)]
            try:
                until(lambda: len(opened), lambda n: n == count, 5)
                time.sleep(6.4)
            finally:
                released = time.monotonic()
                pause.set()
            results = [job.result() for job in jobs]
            end = counters(schema)
        good = [r for r in results if r]
        assert good
        # An EOF without a terminal is a recovery, never a success. Check the authoritative snapshot.
        state = api(b, path, owner, 200)
        assert state["status"] == "COMPLETED" and state["text"] == "x" * (size * 1024) + "!"
        complete = [r for r in good if r[1] is not None]
        assert complete
        print(f"KiB={size} clients={count} terminal={len(complete)} eof={len(good)-len(complete)} rejected={count-len(good)} "
              f"db_selects={end[0]-start[0]} mysql_sent_bytes={end[1]-start[1]} "
              f"first_ms={percentiles(r[0] for r in good if r[0] is not None)} terminal_ms={percentiles(r[1] for r in complete)}", flush=True)
        assert len(complete) == len(good) == min(count, 24)
