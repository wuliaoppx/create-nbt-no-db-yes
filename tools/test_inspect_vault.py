"""Run with python -B -m unittest discover -s tools."""
import contextlib
import gzip
import io
import os
from pathlib import Path
import shutil
import sys
import unittest
from unittest.mock import patch
import uuid

import inspect_vault


class InspectorTest(unittest.TestCase):
    def setUp(self):
        build = Path(__file__).resolve().parents[1] / 'build'
        directory = build / f'inspect-test-{uuid.uuid4().hex}'
        directory.mkdir(parents=True)
        self.addCleanup(self.cleanup_world, directory)
        self.world = directory / '世界🚂'
        self.folder = self.world / 'data' / 'cart_vault'
        self.folder.mkdir(parents=True)
        self.key = uuid.UUID('ffffffff-0000-0002-ffff-fffd00000004')
        self.path = self.folder / f'{self.key}.nbt'
        self.path.write_bytes(gzip.compress(b'\x0a\x00\x00\x00'))

    def cleanup_world(self, directory):
        self.assertEqual(directory.resolve().parent, (Path(__file__).resolve().parents[1] / 'build').resolve())
        self.assertTrue(directory.name.startswith('inspect-test-'))
        shutil.rmtree(directory)

    def inspect(self, *args, encoding='utf-8'):
        stdout, stderr = io.BytesIO(), io.StringIO()
        with io.TextIOWrapper(stdout, encoding=encoding, errors='strict', write_through=True) as stream:
            with contextlib.redirect_stdout(stream), contextlib.redirect_stderr(stderr), \
                    patch.object(sys, 'argv', ['inspect_vault', str(self.world), '--check', *args]):
                result = inspect_vault.main()
            return result, stdout.getvalue().decode(encoding), stderr.getvalue()

    def test_directory_stat_denied(self):
        with patch.object(Path, 'stat', side_effect=PermissionError('cannot inspect')):
            code, _, err = self.inspect()
            self.assertEqual(code, 1)
            self.assertIn('scan incomplete', err)

    def test_enumeration_denied(self):
        with patch('os.scandir', side_effect=PermissionError('cannot enumerate')):
            code, _, err = self.inspect()
            self.assertNotEqual(code, 0)
            self.assertIn('incomplete', err)
            self.assertEqual(self.inspect('--uuid', str(self.key))[0], 0)

    def test_empty_and_broken(self):
        for body in (gzip.compress(b'\x0a\x00\x05x'), gzip.compress(b'\x0a\0\0'), self.path.read_bytes()[:-1]):
            self.path.write_bytes(body)
            self.assertEqual(self.inspect()[0], 1)
        self.path.unlink()
        self.assertEqual(self.inspect()[0], 0)
        self.assertEqual(self.inspect('--uuid', str(self.key))[0], 1)

    def test_redirect_and_signed_uuid(self):
        before = self.path.read_bytes(), self.path.stat().st_mtime_ns
        for encoding in ('cp936', 'cp1252', 'utf-8'):
            code, text, err = self.inspect('--uuid', '-1,2,-3,4', '--uuid', '[I;-1,2,-3,4]', encoding=encoding)
            self.assertEqual((code, err), (0, ''))
            self.assertEqual(text.count(str(self.key)), 1)
        self.assertEqual(before, (self.path.read_bytes(), self.path.stat().st_mtime_ns))

    def test_noncanonical_name(self):
        upper = self.folder / f'{str(self.key).upper()}.nbt'
        self.path.rename(upper)
        # A noncanonical name works only if the actual lowercase lookup still resolves it.
        expected = 0 if self.path.is_file() else 1
        self.assertEqual(self.inspect()[0], expected)
        code, _, err = self.inspect('--uuid', str(self.key))
        self.assertEqual(code, expected)
        if os.name == 'nt' and expected == 0:
            self.assertIn('noncanonical case', err)
