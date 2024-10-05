import os
import sys
import unittest
from collections import Counter
from datetime import date

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))

from commit_schedule import generate_schedule  # noqa: E402

START = date(2024, 10, 1)
END = date(2026, 12, 9)
SEED = 20241001


class ScheduleTest(unittest.TestCase):
    def setUp(self):
        self.entries = generate_schedule(START, END, SEED)

    def test_no_day_exceeds_five_commits(self):
        counts = Counter(e.date() for e in self.entries)
        self.assertTrue(counts)
        for day, n in counts.items():
            self.assertTrue(1 <= n <= 5, "%s has %d" % (day, n))

    def test_weekday_commits_are_after_7pm(self):
        for e in self.entries:
            if e.weekday() < 5:
                self.assertGreaterEqual(e.hour, 19, str(e))

    def test_weekends_dominate(self):
        half = generate_schedule(date(2024, 10, 1), date(2025, 3, 31), SEED)
        weekend = sum(1 for e in half if e.weekday() >= 5)
        self.assertGreater(weekend / float(len(half)), 0.5)

    def test_dates_never_go_backwards(self):
        self.assertEqual(self.entries, sorted(self.entries))

    def test_first_commit_is_2024_10_01(self):
        self.assertEqual(self.entries[0].date(), date(2024, 10, 1))

    def test_deterministic(self):
        self.assertEqual(self.entries, generate_schedule(START, END, SEED))


if __name__ == "__main__":
    unittest.main()
