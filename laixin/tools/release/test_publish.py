"""离线发布测试。伪造的 GitHub 只在内存和临时目录中存放模拟附件。"""
import contextlib
import copy
import dataclasses
import hashlib
import io
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch

import publish as r


class FakeHub:
    def __init__(self, plan):
        self.plan = plan
        self.repo = {'full_name': r.REPO, 'id': r.REPO_ID, 'default_branch': 'main',
                     'private': True, 'visibility': 'private', 'permissions': {'push': True}}
        self.record = None
        self.data = b''
        self.tag_sha = None
        self.corrupt = False
        self.drift = False
        self.events = []

    def api(self, path='', *, method='GET', payload=None, upload=None, download=None):
        if path == '':
            return dict(self.repo)
        if path == '/git/ref/heads/main':
            return {'object': {'sha': self.plan.source}}
        if path == '/git/matching-refs/tags/' + self.plan.tag:
            if not self.tag_sha:
                return []
            return [{'ref': 'refs/tags/' + self.plan.tag, 'object': {'type': 'commit', 'sha': self.tag_sha}}]
        if path == '/releases?per_page=100&page=1':
            return [copy.deepcopy(self.record)] if self.record else []
        if method == 'POST' and path == '/releases' and payload['draft'] and not self.record:
            self.events.append('draft')
            self.record = dict(payload, id=42, assets=[])
        elif method == 'POST' and path == '/releases/42/assets?name=' + self.plan.filename:
            assert self.record['draft'] and not self.record['assets']
            self.events.append('upload')
            self.data = upload.read_bytes()
            self.record['assets'].append({'id': 909, 'state': 'uploaded', 'size': len(self.data),
                                           'name': self.plan.filename, 'digest': 'sha256:' + self.plan.digest,
                                           'browser_download_url': f'{r.BASE}/releases/download/{self.plan.tag}/{self.plan.filename}'})
        elif method == 'GET' and path == '/releases/assets/909':
            self.events.append('download')
            download.write_bytes(b'x' * len(self.data) if self.corrupt else self.data)
            if self.drift:
                self.repo['private'] = not self.repo['private']
                self.repo['visibility'] = 'private' if self.repo['private'] else 'public'
            return
        elif path == '/releases/42' and method == 'PATCH':
            assert self.record['draft'] and payload == {'draft': False}
            self.record['draft'] = False
            self.tag_sha = self.plan.source
            self.events.append('publish')
        elif method != 'GET' or path not in ('/releases/42', '/releases/tags/' + self.plan.tag):
            raise AssertionError((method, path))
        return copy.deepcopy(self.record)


class ReleaseTest(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.temp = Path(tmp.name)
        data = b'\0sample\xff'
        self.plan = dataclasses.replace(r.Plan.read('2.5.14'), size=len(data), digest=hashlib.sha256(data).hexdigest())
        self.apk = self.temp / self.plan.filename
        self.apk.write_bytes(data)
        self.gh = FakeHub(self.plan)

    def run_release(self):
        with contextlib.redirect_stdout(io.StringIO()), patch.object(r, 'local', return_value=''):
            return r.publish(self.gh, self.plan, self.apk, self.temp)

    def public_fixture(self):
        self.plan = dataclasses.replace(self.plan, visibility='public')
        self.gh = FakeHub(self.plan)
        self.gh.repo.update(private=False, visibility='public')

    def test_public_publish_and_read_only_retry(self):
        self.public_fixture()
        result = self.run_release()
        self.assertIs(result['private'], False)
        self.assertEqual(result['download_sha256'], self.plan.digest)
        self.assertEqual(self.gh.events, ['draft', 'upload', 'download', 'publish'])
        self.gh.events.clear()
        self.assertEqual(result, self.run_release())
        self.assertEqual(self.gh.events, ['download'])

    def test_public_target_mismatch_blocks_any_write(self):
        for override in ({'id': r.REPO_ID + 1}, {'full_name': 'someone/laixin'}, {'disabled': True},
                         {'private': True, 'visibility': 'private'}, {'visibility': None}, {'private': True},
                         {'default_branch': 'other'}, {'permissions': {'push': False}}, {'archived': True}):
            with self.subTest(override=override):
                self.public_fixture()
                self.gh.repo.update(override)
                with self.assertRaises(r.Stop):
                    self.run_release()
                self.assertEqual(self.gh.events, [])

    def test_legacy_manifest_never_publishes_publicly(self):
        self.gh.repo.update(private=False, visibility='public')
        with self.assertRaises(r.Stop):
            self.run_release()
        self.assertEqual(self.gh.events, [])

    def test_public_to_private_during_download_leaves_draft(self):
        self.public_fixture()
        self.gh.drift = True
        with self.assertRaises(r.Stop):
            self.run_release()
        self.assertTrue(self.gh.record['draft'])
        self.assertEqual(self.gh.events, ['draft', 'upload', 'download'])

    def test_wrong_cli_scope_rejected_before_login(self):
        for version, flags in [('2.5.15', []), ('2.5.14', ['--public'])]:
            plan = r.Plan.read(version)
            argv = ['publish.py', version, plan.filename, '--publish', *flags]
            with self.subTest(version=version), patch.object(r.sys, 'argv', argv), patch.object(r, 'GitHub') as gh:
                with self.assertRaisesRegex(r.Stop, '--public'):
                    r.main()
                gh.assert_not_called()

    def test_first_publish(self):
        self.run_release()
        self.assertEqual(self.gh.events, ['draft', 'upload', 'download', 'publish'])
        self.assertEqual(self.gh.data, self.apk.read_bytes())
        self.assertEqual(self.gh.tag_sha, self.plan.source)

    def test_retry_after_publish_is_read_only(self):
        self.run_release()
        self.gh.events.clear()
        self.run_release()
        self.assertEqual(self.gh.events, ['download'])

    def test_bad_download_keeps_draft_and_retry_reuses_it(self):
        self.gh.corrupt = True
        with self.assertRaises(r.Stop):
            self.run_release()
        self.assertTrue(self.gh.record['draft'])
        self.gh.corrupt = False
        self.run_release()
        self.assertEqual(self.gh.events, ['draft', 'upload', 'download', 'download', 'publish'])

    def test_wrong_repository_or_permissions(self):
        for overrides in ({'private': False}, {'visibility': 'public'}, {'archived': True},
                          {'full_name': 'someone/fork'}, {'permissions': {'push': False}}):
            with self.subTest(overrides=overrides), self.assertRaises(r.Stop):
                self.gh = FakeHub(self.plan)
                self.gh.repo.update(overrides)
                self.run_release()
            self.assertEqual(self.gh.events, [])

    def test_becomes_public(self):
        self.gh.drift = True
        with self.assertRaises(r.Stop):
            self.run_release()
        self.assertTrue(self.gh.record['draft'])

    def test_conflicting_tag(self):
        self.gh.tag_sha = 'a' * 40
        with self.assertRaises(r.Stop):
            self.run_release()
        self.assertEqual(self.gh.events, [])

    def test_no_overwrite(self):
        self.run_release()
        base = self.gh.record
        for changes in ({'name': 'another.apk'}, {'digest': 'sha256:' + '0' * 64}, {'size': 1}, {'state': 'starter'}):
            self.gh.record = copy.deepcopy(base)
            self.gh.record['assets'][0].update(changes)
            self.gh.events.clear()
            with self.subTest(changes=changes), self.assertRaises(r.Stop):
                self.run_release()
            self.assertEqual(self.gh.events, [])

    def test_wrong_package_version_or_certificate(self):
        badging = (f"package: name='{r.APP}' versionCode='197' versionName='2.5.14'\n"
                   "minSdkVersion:'26'\nnative-code: 'arm64-v8a'\n")
        sig = f'Number of signers: 1\nSigner #1 certificate SHA-256 digest: {r.CERT}\n'
        r.check_identity(self.plan, badging, sig)
        for src, dest in [(r.APP, 'other.app'), ('197', '196'), ('2.5.14', '2.5.13'),
                          ('arm64-v8a', 'x86'), ('26', '27')]:
            with self.subTest(src=src), self.assertRaises(r.Stop):
                r.check_identity(self.plan, badging.replace(src, dest), sig)
        with self.assertRaises(r.Stop):
            r.check_identity(self.plan, badging, sig.replace(r.CERT, '1' * 64))

    def test_wrong_digest_and_size(self):
        for content in (b'\0sample\x01', b'x'):
            self.apk.write_bytes(content)
            with self.assertRaises(r.Stop):
                r.check_bytes(self.plan, self.apk)

    def test_no_cli_login_blocks_requests(self):
        with patch.object(r.shutil, 'which', return_value='/mock/gh'), patch.object(r.subprocess, 'run') as proc, \
                patch.dict(r.os.environ, {'GH_HOST': 'github.com', 'GH_DEBUG': 'api'}):
            proc.return_value.returncode = 4
            with self.assertRaisesRegex(r.Stop, '发布授权'):
                r.GitHub()
            self.assertEqual(proc.call_count, 1)
            self.assertEqual(proc.call_args.args[0][1:], ['api', '--hostname', 'github.com', '--silent', 'user'])
            self.assertNotIn('GH_HOST', proc.call_args.kwargs['env'])
            self.assertNotIn('GH_DEBUG', proc.call_args.kwargs['env'])

    def test_unauthorized_http_blocks_upload(self):
        with patch.object(r.shutil, 'which', return_value='/mock/gh'), patch.object(r.subprocess, 'run') as proc:
            proc.return_value.returncode = 1
            proc.return_value.stderr = b'HTTP 401'
            with self.assertRaisesRegex(r.Stop, '发布授权'):
                r.GitHub()
            self.assertEqual(proc.call_count, 1)

    def test_default_never_starts_github(self):
        with patch.object(r.sys, 'argv', ['publish.py', self.plan.version, str(self.apk)]), \
                patch.object(r, 'check_local'), patch.object(r, 'GitHub') as client, \
                contextlib.redirect_stdout(io.StringIO()):
            r.main()
            client.assert_not_called()

    def test_new_upload_is_only_the_file(self):
        with patch.object(r.shutil, 'which', return_value='/mock/gh'), patch.object(r.subprocess, 'run') as proc:
            proc.return_value.returncode = 0
            proc.return_value.stdout = b'{}'
            gh = r.GitHub()
            gh.api('/releases/42/assets?name=' + self.plan.filename, method='POST', upload=self.apk)
            cmd = proc.call_args.args[0]
            self.assertEqual(cmd[-1], f'https://uploads.github.com/repos/{r.REPO}/releases/42/assets?name={self.plan.filename}')
            self.assertEqual(cmd[cmd.index('--input') + 1], str(self.apk))
            self.assertNotIn('--clobber', cmd)


if __name__ == '__main__':
    unittest.main()
