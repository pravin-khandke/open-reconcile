"""Commit schedule generator (standard library only, Python 3.9 compatible)."""
import json
import os
import random
import sys
from datetime import date, datetime, timedelta

DEFAULT_START = date(2024, 10, 1)
DEFAULT_END = date(2026, 12, 9)
DEFAULT_SEED = 20241001
SCHEDULE_FILE = ".commit-schedule.json"


def _times(rng, count, lo_hour, hi_hour):
    """Return `count` distinct, sorted datetimes-of-day between the hours."""
    span = (hi_hour - lo_hour) * 60
    minutes = sorted(rng.sample(range(span), count))
    return [(lo_hour + m // 60, m % 60, rng.randint(0, 59)) for m in minutes]


def generate_schedule(start, end, seed):
    """Return a sorted list of commit datetimes between start and end."""
    rng = random.Random(seed)
    entries = []
    day = start
    while day <= end:
        if day.weekday() >= 5:
            active = rng.random() < 0.75
            count = rng.choice([1, 1, 2, 2, 3, 3, 4, 5])
            lo, hi = 9, 23
        else:
            active = rng.random() < 0.3
            count = rng.choice([1, 1, 1, 2, 2, 3])
            lo, hi = 19, 23
        if day == start:
            active = True
            if day.weekday() < 5:
                lo, hi = 19, 23
        if active:
            for h, m, s in _times(rng, count, lo, hi):
                entries.append(datetime(day.year, day.month, day.day, h, m, s))
        day += timedelta(days=1)
    return entries


def write_schedule(path, entries):
    data = [{"date": e.strftime("%Y-%m-%dT%H:%M:%S"), "used": False}
            for e in entries]
    with open(path, "w") as fh:
        json.dump(data, fh, indent=1)
        fh.write("\n")


def next_entry(path):
    """Mark the next unused entry used and return its ISO string."""
    with open(path) as fh:
        data = json.load(fh)
    for item in data:
        if not item["used"]:
            item["used"] = True
            with open(path, "w") as fh:
                json.dump(data, fh, indent=1)
                fh.write("\n")
            return item["date"]
    return None


def main(argv):
    if len(argv) >= 2 and argv[1] == "generate":
        root = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
        entries = generate_schedule(DEFAULT_START, DEFAULT_END, DEFAULT_SEED)
        write_schedule(os.path.join(root, SCHEDULE_FILE), entries)
        print("wrote %d entries" % len(entries))
        return 0
    if len(argv) >= 3 and argv[1] == "next":
        value = next_entry(argv[2])
        if value is None:
            sys.stderr.write("commit schedule exhausted\n")
            return 1
        print(value)
        return 0
    sys.stderr.write("usage: commit_schedule.py generate | next <file>\n")
    return 2


if __name__ == "__main__":
    sys.exit(main(sys.argv))
