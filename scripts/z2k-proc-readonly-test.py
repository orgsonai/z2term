#!/usr/bin/env python3
"""Run in a root z2k tab. Only read proc entries and inspect descriptor flags."""
import fcntl
import os
import unittest


class ProcDescriptors(unittest.TestCase):
    def check_read(self, path, extra=0):
        fd = os.open(path, os.O_RDONLY | extra)
        try:
            flags = fcntl.fcntl(fd, fcntl.F_GETFL)
            self.assertEqual(flags & os.O_ACCMODE, os.O_RDONLY, path)
            self.assertEqual(flags & os.O_NONBLOCK, extra & os.O_NONBLOCK)
            return os.read(fd, 16384)
        finally:
            os.close(fd)

    def test_status(self):
        for path in ("/proc/self/status", "/proc/thread-self/status",
                     f"/proc/{os.getpid()}/status", f"/proc/self/task/{os.getpid()}/status"):
            with self.subTest(path=path):
                data = self.check_read(path, os.O_NONBLOCK | os.O_NOFOLLOW)
                self.assertIn(b"Name:", data)
                uid = next(line for line in data.splitlines() if line.startswith(b"Uid:"))
                self.assertEqual(int(uid.split()[2]), os.geteuid())

    def test_loginuid(self):
        self.assertEqual(self.check_read("/proc/self/loginuid").strip(), b"0")

    def test_pci(self):
        path = "/proc/bus/pci/devices"
        try:
            self.check_read(path)
        except FileNotFoundError:
            self.skipTest("no PCI proc entry")

    def test_directory(self):
        with self.assertRaises(NotADirectoryError):
            self.check_read("/proc/self/status", os.O_DIRECTORY)


if __name__ == "__main__":
    unittest.main()
