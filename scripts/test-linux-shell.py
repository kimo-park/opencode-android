#!/usr/bin/env python3
"""Host-only argument/environment tests; does not exercise Android or PRoot."""
import json
import os
from pathlib import Path
import subprocess
import tempfile
import unittest

SOURCE = Path(__file__).resolve().parents[1] / 'app/src/main/cpp/linux_shell.c'

class ShellBridgeTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.temp = tempfile.TemporaryDirectory()
        cls.base = Path(cls.temp.name)
        cls.binary = cls.base / 'bridge'
        subprocess.run(['gcc', '-std=c11', '-Wall', '-Wextra', '-Werror', str(SOURCE), '-o', str(cls.binary)], check=True)
        for name in ('rootfs', 'tmp', 'workspace', 'other', 'shared'):
            (cls.base / name).mkdir()
        cls.proot = cls.base / 'fake-proot'
        cls.proot.write_text('#!/usr/bin/python3\nimport os,sys,json\nprint(json.dumps({"args":sys.argv[1:],"loader":os.getenv("PROOT_LOADER"),"password":os.getenv("OPENCODE_PASSWORD"),"home":os.getenv("HOME"),"shell":os.getenv("SHELL"),"xdg":os.getenv("XDG_DATA_HOME")}))\n')
        cls.proot.chmod(0o700)
        cls.loader = cls.base / 'loader'
        cls.loader.touch()
        cls.env = dict(os.environ, OC_LINUX_PROOT=str(cls.proot), OC_LINUX_LOADER=str(cls.loader),
                       OC_LINUX_ROOTFS=str(cls.base/'rootfs'), OC_LINUX_TMP=str(cls.base/'tmp'),
                       OC_LINUX_WORKSPACE=str(cls.base/'workspace'), OPENCODE_PASSWORD='test-secret',
                       SHELL='/host/shell', XDG_DATA_HOME='/host/data')

    @classmethod
    def tearDownClass(cls): cls.temp.cleanup()

    def test_forwarding_and_environment(self):
        cmd = "printf '%s' 'a; b'"
        p = subprocess.run([str(self.binary), '-c', cmd], cwd=self.base/'workspace', env=self.env, capture_output=True, text=True)
        self.assertEqual(p.returncode, 0, p.stderr)
        result = json.loads(p.stdout)
        self.assertEqual(result['args'][-3:], ['/bin/bash', '-c', cmd])
        self.assertIn('--bind=' + str(self.base/'workspace') + ':' + str(self.base/'workspace'), result['args'])
        self.assertEqual(result['loader'], str(self.loader))
        self.assertEqual(result['home'], '/root')
        self.assertEqual(result['shell'], '/bin/bash')
        self.assertIsNone(result['xdg'])
        self.assertIsNone(result['password'])

    def test_optional_dns_bind_and_invalid_path(self):
        dns = self.base/'resolv.conf'
        dns.write_text('nameserver 192.0.2.1\n')
        env = dict(self.env, OC_LINUX_DNS=str(dns))
        p = subprocess.run([str(self.binary), '-c', 'true'], cwd=self.base/'workspace', env=env, capture_output=True, text=True)
        self.assertEqual(p.returncode, 0, p.stderr)
        self.assertIn('--bind=' + str(dns) + ':/etc/resolv.conf', json.loads(p.stdout)['args'])
        env['OC_LINUX_DNS'] = str(self.base/'not-present')
        p = subprocess.run([str(self.binary)], cwd=self.base/'workspace', env=env, capture_output=True, text=True)
        self.assertEqual(p.returncode, 126)

    def test_workspace_and_required_paths(self):
        p = subprocess.run([str(self.binary), '-c', 'true'], cwd=self.base/'other', env=self.env, capture_output=True, text=True)
        self.assertEqual(p.returncode, 126)
        self.assertIn('outside', p.stderr)
        env = dict(self.env, OC_LINUX_ROOTFS='relative')
        p = subprocess.run([str(self.binary)], cwd=self.base/'workspace', env=env, capture_output=True, text=True)
        self.assertEqual(p.returncode, 126)

    def test_optional_shared_workspace_and_boundaries(self):
        shared = self.base/'shared'
        project = shared/'project'
        project.mkdir(exist_ok=True)
        env = dict(self.env, OC_LINUX_SHARED=str(shared))
        p = subprocess.run([str(self.binary), '-c', 'true'], cwd=project, env=env, capture_output=True, text=True)
        self.assertEqual(p.returncode, 0, p.stderr)
        self.assertIn('--bind=' + str(shared) + ':' + str(shared), json.loads(p.stdout)['args'])
        alias = self.base/'shared-alias'
        alias.symlink_to(shared, target_is_directory=True)
        alias_env = dict(env, OC_LINUX_SHARED=str(alias))
        p = subprocess.run([str(self.binary)], cwd=alias/'project', env=alias_env, capture_output=True, text=True)
        self.assertEqual(p.returncode, 0, p.stderr)
        self.assertIn('--bind=' + str(shared) + ':' + str(alias), json.loads(p.stdout)['args'])
        p = subprocess.run([str(self.binary)], cwd=self.base/'other', env=env, capture_output=True, text=True)
        self.assertEqual(p.returncode, 126)
        env['OC_LINUX_SHARED'] = '/'
        p = subprocess.run([str(self.binary)], cwd=self.base/'workspace', env=env, capture_output=True, text=True)
        self.assertEqual(p.returncode, 126)
        escape = shared/'escape'
        escape.symlink_to(self.base/'other', target_is_directory=True)
        env['OC_LINUX_SHARED'] = str(shared)
        p = subprocess.run([str(self.binary)], cwd=escape, env=env, capture_output=True, text=True)
        self.assertEqual(p.returncode, 126)

    def test_canonical_path_blocks_symlink_escape(self):
        link = self.base/'workspace'/'escape'
        link.symlink_to(self.base/'other', target_is_directory=True)
        p = subprocess.run([str(self.binary)], cwd=link, env=self.env, capture_output=True, text=True)
        self.assertEqual(p.returncode, 126)

if __name__ == '__main__': unittest.main()
