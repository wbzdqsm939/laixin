#!/usr/bin/env python3
"""核验并分发已经验收的 Inkwell 原包。默认只做本地检查；不编译、不重新签名。"""
import argparse
import hashlib
import json
import os
from pathlib import Path
import re
import shutil
import subprocess
import sys
import tempfile
import time
from dataclasses import dataclass
from zipfile import ZipFile, BadZipFile

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[2]
REPO = 'wbzdqsm939/laixin'
REPO_ID = 1497314790  # GitHub 仓库 ID，防止同名重建或转移后误发。
BASE = 'https://github.com/' + REPO
APP = 'io.github.wbzdqsm939.inkwell'
# 公开证书指纹，不读取签名库、密码或私钥。
CERT = 'b3f26dc55dca94774007a303929b934d98d16e1a642eb53caad4eb693e1dc17e'
SUPPORT = 'laixin/app/src/release/assets/support'


class Stop(Exception):
    pass


def require(value, message):
    if not value:
        raise Stop(message)


def sha256(path):
    with path.open('rb') as f:
        return hashlib.file_digest(f, 'sha256').hexdigest()


def local(*args):
    p = subprocess.run(args, cwd=ROOT, stdin=subprocess.DEVNULL, stdout=subprocess.PIPE,
                       stderr=subprocess.PIPE, timeout=90)
    require(p.returncode == 0, f'{Path(args[0]).name} 检查失败，请检查本地工具和源码版本。')
    return p.stdout.decode('utf-8', 'replace')


@dataclass(frozen=True)
class Plan:
    version: str
    code: int
    source: str
    size: int
    digest: str
    notes: str
    visibility: str = 'private'  # 历史清单仅允许私有发布。

    @property
    def scope(self):
        return '公开' if self.visibility == 'public' else '私有'

    @property
    def tag(self):
        return 'v' + self.version

    @property
    def title(self):
        return '来信 · Inkwell ' + self.tag

    @property
    def filename(self):
        return f'Inkwell-{self.tag}-arm64.apk'

    @classmethod
    def read(cls, version):
        require(re.fullmatch(r'[0-9]+\.[0-9]+\.[0-9]+', version), '版本号格式错误。')
        data = json.loads((HERE / f'{version}.json').read_text(encoding='utf-8'))
        source, digest = data['source'], data['sha256']
        require(data['version'] == version and re.fullmatch('[a-f0-9]{40}', source)
                and re.fullmatch('[a-f0-9]{64}', digest) and type(data['code']) is int
                and type(data['bytes']) is int and data['bytes'] > 0, '验收清单不完整。')
        visibility = data.get('visibility', 'private')
        require(visibility in ('private', 'public'), '清单中的仓库可见性无效。')
        changes = data['changes']
        require(isinstance(changes, list) and changes and all(isinstance(x, str) and x.strip() for x in changes),
                '缺少更新说明。')
        notes = '\n'.join([
            f"Android 8.0 及以上 · arm64-v8a · 版本 {version}（{data['code']}）", '',
            '### 本次更新', '', *['- ' + x for x in changes], '',
            '### 安装与核验', '',
            f'请下载附件 `Inkwell-v{version}-arm64.apk`，无需下载源码压缩包。', '',
            data['installation'], '', f'安装包 SHA-256：`{digest}`', '',
            f'[对应源码]({BASE}/tree/{source}/laixin) · [许可说明]({BASE}/blob/{source}/laixin/LICENSE)', '',
            '来信继承自橘瓣（OrangeChat），源自 RikkaHub。感谢上游作者与贡献者。',
        ])
        return cls(version, data['code'], source, data['bytes'], digest, notes, visibility=visibility)


def check_bytes(plan, path):
    require(path.is_file() and path.stat().st_size == plan.size, 'APK 不存在或大小与验收清单不符。')
    require(sha256(path) == plan.digest, 'APK 与验收原包的 SHA-256 不同。')


def check_identity(plan, badging, signature):
    header = next((s for s in badging.splitlines() if s.startswith('package: ')), '')
    for key, value in [('name', APP), ('versionName', plan.version), ('versionCode', str(plan.code))]:
        require(f"{key}='{value}'" in header.split(), f'APK 的 {key} 不符。')
    require("native-code: 'arm64-v8a'" in {s.strip() for s in badging.splitlines()}
            and re.search(r"(?m)^(?:minSdkVersion|sdkVersion):'26'", badging)
            and 'application-debuggable' not in badging, '系统版本、ABI 或调试标记不符。')
    signers = re.findall(r'(?m)^Signer #\d+ certificate SHA-256 digest: ([0-9a-fA-F]+)', signature)
    require([s.lower() for s in signers] == [CERT] and 'Number of signers: 1' in signature,
            '发布签名证书与验收基线不符。')


def check_local(plan, path):
    check_bytes(plan, path)
    src = local('git', 'show', f'{plan.source}:laixin/app/build.gradle.kts')
    for key, val in [('applicationId', f'"{APP}"'), ('versionName', f'"{plan.version}"'),
                     ('versionCode', str(plan.code))]:
        require(re.search(rf'(?m)^\s*{key}\s*=\s*{re.escape(val)}\s*$', src), '源码版本与清单不符。')
    require(not local('git', 'ls-tree', '-r', '--name-only', plan.source, '--', SUPPORT).strip()
            and not local('git', 'ls-files', '--', SUPPORT).strip(), '个人赞赏图不应进入 Git。')
    sdk = Path(os.environ.get('ANDROID_HOME') or os.environ.get('ANDROID_SDK_ROOT') or '/opt/android-sdk')
    candidates = [p for p in (sdk / 'build-tools').glob('*') if re.fullmatch(r'\d+\.\d+\.\d+', p.name)
                  and (p / 'aapt2').is_file() and (p / 'apksigner').is_file()]
    require(candidates, '未找到 Android SDK Build Tools。')
    tools = max(candidates, key=lambda p: tuple(map(int, p.name.split('.'))))
    sig = local(tools / 'apksigner', 'verify', '--verbose', '--print-certs', path)
    check_identity(plan, local(tools / 'aapt2', 'dump', 'badging', path), sig)
    with ZipFile(path) as z:
        for image in ('wechat.png', 'wechat-code.png'):
            name = 'assets/support/' + image
            original = ROOT / SUPPORT / image
            require(z.namelist().count(name) == 1 and original.is_file() and original.stat().st_size > 0
                    and z.read(name) == original.read_bytes(), '赞赏图缺失或与本地发布资源不一致。')
    print(f'原包核验通过：{plan.filename} · {plan.size:,} 字节 · 签名、版本、架构、两张赞赏图一致', flush=True)
    print('SHA-256:', plan.digest, flush=True)


class GitHub:
    """只通过已登录的官方 gh 访问指定仓库，不读取令牌，不回显原始响应或临时下载地址。"""
    def __init__(self):
        self.gh = shutil.which('gh')
        require(self.gh, '未找到 GitHub CLI。')
        self.env = dict(os.environ, GH_NO_UPDATE_NOTIFIER='1', GH_PROMPT_DISABLED='1',
                        GH_PAGER='cat', NO_COLOR='1')
        # 旧版 gh 设置 GH_HOST 后即使未登录，auth status 也可能返回 0。
        # 用真实的只读 API 验证登录，不向终端输出账户详情。
        for name in ('GH_HOST', 'GH_DEBUG', 'DEBUG', 'GH_FORCE_TTY'):
            self.env.pop(name, None)
        status = subprocess.run([self.gh, 'api', '--hostname', 'github.com', '--silent', 'user'], env=self.env,
                                stdin=subprocess.DEVNULL, stdout=subprocess.DEVNULL,
                                stderr=subprocess.PIPE, timeout=45)
        if status.returncode == 4 or b'HTTP 401' in status.stderr:
            raise Stop('尚未确认 GitHub 发布授权，请在自己的终端完成 GitHub 登录。')
        require(status.returncode == 0, 'GitHub 登录检查失败，请检查网络和授权。')

    def api(self, path='', *, method='GET', payload=None, upload=None, download=None):
        endpoint = f'repos/{REPO}{path}'
        cmd = [self.gh, 'api', '--hostname', 'github.com', '--method', method]
        body = b''
        if upload is not None:
            endpoint = 'https://uploads.github.com/' + endpoint
            cmd.extend(['--input', str(upload), '-H', 'Content-Type: application/vnd.android.package-archive'])
        elif payload is not None:
            body = json.dumps(payload, ensure_ascii=False).encode('utf-8')
            cmd.extend(['--input', '-', '-H', 'Content-Type: application/json'])
        if download is not None:
            cmd.extend(['-H', 'Accept: application/octet-stream'])
        cmd.append(endpoint)
        attempts = 3 if method == 'GET' else 1
        for turn in range(attempts):
            output = download.open('wb') if download is not None else subprocess.PIPE
            try:
                p = subprocess.run(cmd, env=self.env, cwd=ROOT, input=body, stdout=output,
                                   stderr=subprocess.PIPE, timeout=1800 if upload or download else 55)
            finally:
                if download is not None:
                    output.close()
            if p.returncode == 0:
                return None if download is not None else json.loads(p.stdout)
            status = re.search(rb'HTTP (\d{3})', p.stderr)
            code = status.group(1).decode() if status else '网络或授权异常'
            if code.startswith('4') or turn + 1 == attempts:
                raise Stop(f'GitHub {method} 请求失败（{code}）。不会覆盖附件，请稍后重试或检查权限。')
            time.sleep(2 ** turn)


def check_target(repo, plan):
    require(repo.get('full_name', '').lower() == REPO and repo.get('id') == REPO_ID,
            'GitHub 仓库名称或 ID 不匹配，请核对发布目标。')
    require(repo.get('default_branch') == 'main', '目标仓库默认分支不是 main。')
    require(plan.visibility in ('private', 'public') and repo.get('visibility') == plan.visibility
            and repo.get('private') is (plan.visibility == 'private'),
            f'仓库可见性与本版清单不符：本版只允许发布到{plan.scope}仓库。')
    require(not repo.get('archived') and not repo.get('disabled'), '目标仓库已归档或停用。')


def check_repo(gh, plan):
    repo = gh.api()
    check_target(repo, plan)
    require(repo.get('permissions', {}).get('push') is True, '当前 GitHub 账户无写入权限。')


def check_tag(gh, plan, must_exist=False):
    refs = gh.api('/git/matching-refs/tags/' + plan.tag)
    found = [r['object'] for r in refs if r['ref'] == 'refs/tags/' + plan.tag]
    if not found and not must_exist:
        return
    require(len(found) == 1 and found[0]['type'] == 'commit' and found[0]['sha'] == plan.source,
            '远端标签缺失或不指向验收源码，未强制改动标签。')


def find_release(gh, plan):
    matches = []
    page = 1
    while True:
        batch = gh.api(f'/releases?per_page=100&page={page}')
        require(isinstance(batch, list), '无法确认已有发行记录。')
        matches.extend(r for r in batch if r.get('tag_name') in (plan.tag, plan.version)
                       or r.get('name') == plan.title)
        if len(batch) < 100:
            break
        page += 1
    require(len(matches) <= 1, '同一版本存在多份记录，停止以避免重复发布。')
    return matches[0] if matches else None


def check_release(plan, rel, draft, asset_required=False):
    require(type(rel['id']) is int and rel['id'] > 0 and rel.get('draft') is draft
            and rel.get('prerelease') is False and rel.get('tag_name') == plan.tag
            and rel.get('name') == plan.title and rel.get('target_commitish') == plan.source
            and (rel.get('body') or '').replace('\r\n', '\n').strip() == plan.notes.strip(),
            '同名发行记录与验收计划不符，未覆盖已有记录。')
    assets = rel['assets']
    if not asset_required and draft and not assets:
        return None
    require(len(assets) == 1, '发行附件缺失或有其他附件，停止。')
    a = assets[0]
    require(a['name'] == plan.filename and a['state'] == 'uploaded' and a['size'] == plan.size
            and type(a['id']) is int and a['id'] > 0, '附件名称、状态或长度不符，不自动删除。')
    require(not a.get('digest') or a['digest'] == 'sha256:' + plan.digest, '远端附件摘要不符。')
    return a


def publish(gh, plan, apk, temp):
    check_repo(gh, plan)
    main = gh.api('/git/ref/heads/main')['object']['sha']
    require(re.fullmatch('[a-f0-9]{40}', main), '无法验证主分支。')
    local('git', 'merge-base', '--is-ancestor', plan.source, main)
    check_tag(gh, plan)
    rel = find_release(gh, plan)
    if rel is None:
        check_repo(gh, plan)
        print(f'在{plan.scope}仓库中创建发行草稿…', flush=True)
        rel = gh.api('/releases', method='POST', payload={
            'tag_name': plan.tag, 'target_commitish': plan.source, 'name': plan.title,
            'body': plan.notes, 'draft': True, 'prerelease': False,
        })
        require(rel.get('draft') is True, '未能确认草稿。')
    draft = rel['draft']
    require(type(draft) is bool, '发行状态未知。')
    asset = check_release(plan, rel, draft)
    rid = rel['id']
    path = f'/releases/{rid}'
    if asset is None:
        check_repo(gh, plan)
        require(check_release(plan, gh.api(path), True) is None, '草稿刚刚被修改，请重试。')
        check_bytes(plan, apk)
        print('上传已签名原包到草稿，请保持网络连接…', flush=True)
        gh.api(f'{path}/assets?name={plan.filename}', method='POST', upload=apk)
    rel = gh.api(path)
    asset = check_release(plan, rel, draft, True)
    require(rel['id'] == rid, '发行 ID 不符。')
    print('从 GitHub 下载附件，核验完整文件…', flush=True)
    copy = temp / 'download.apk'
    gh.api(f"/releases/assets/{asset['id']}", download=copy)
    check_bytes(plan, copy)
    if draft:
        check_repo(gh, plan)
        check_tag(gh, plan)
        latest = gh.api(path)
        require(latest['id'] == rid and check_release(plan, latest, True, True)['id'] == asset['id'],
                '回读期间草稿已被改动，停止。')
        print(f'回读一致，正在发布至{plan.scope}仓库…', flush=True)
        gh.api(path, method='PATCH', payload={'draft': False})
    final = gh.api('/releases/tags/' + plan.tag)
    current = check_release(plan, final, False, True)
    require(final['id'] == rid and current['id'] == asset['id'], '发布后的附件 ID 不符。')
    check_tag(gh, plan, must_exist=True)
    check_repo(gh, plan)
    require(current['browser_download_url'] == f'{BASE}/releases/download/{plan.tag}/{plan.filename}',
            '下载地址与计划不符。')
    url = f'{BASE}/releases/tag/{plan.tag}'
    print(f'已核验发行记录与原包，仓库为{plan.scope}。')
    print(url)
    print(current['browser_download_url'])
    return {'repository': REPO, 'private': plan.visibility == 'private', 'release': rid, 'tag': plan.tag,
            'source': plan.source, 'published_at': final.get('published_at'),
            'asset': current['id'], 'filename': current['name'], 'bytes': current['size'],
            'download_sha256': sha256(copy), 'release_url': url, 'apk_url': current['browser_download_url']}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('version')
    parser.add_argument('apk', type=Path)
    parser.add_argument('--publish', action='store_true', help='核验后按清单发布；默认不联网')
    parser.add_argument('--public', action='store_true', help='明确发布公开版；不会修改仓库可见性')
    parser.add_argument('--notes', action='store_true', help='同时预览发布说明')
    parser.add_argument('--receipt', action='store_true', help='核验成功后在原包旁另存发行回执')
    args = parser.parse_args()
    plan = Plan.read(args.version)
    if args.publish or args.public:
        require(args.public == (plan.visibility == 'public'),
                '公开清单发布须指定 --public，私有清单不得指定 --public。')
    require(args.apk.name == plan.filename, '请选择对应版本、名称未修改的验收原包。')
    check_local(plan, args.apk.resolve())
    print(f'发布目标：{REPO} · {plan.scope}仓库 · {plan.tag}', flush=True)
    if args.notes:
        print(plan.notes)
    if not args.publish:
        print('仅本地检查，未上传。')
        return
    gh = GitHub()
    with tempfile.TemporaryDirectory(prefix='inkwell-apk-') as tmp:
        dest = Path(tmp) / plan.filename
        shutil.copyfile(args.apk, dest)
        dest.chmod(0o400)
        check_bytes(plan, dest)
        result = publish(gh, plan, dest, Path(tmp))
        if args.receipt:
            receipt = args.apk.with_name(f'Inkwell-{plan.tag}-receipt.json')
            try:
                with receipt.open('x', encoding='utf-8') as f:
                    json.dump(result, f, ensure_ascii=False, indent=2)
                    f.write('\n')
            except FileExistsError:
                print('本地已有发行回执，未覆盖。')
            except OSError:
                print('远端已核验，本地回执写入失败。', file=sys.stderr)


if __name__ == '__main__':
    try:
        main()
    except Stop as e:
        sys.exit('停止：' + str(e))
    except (KeyError, ValueError, TypeError, OSError, BadZipFile, subprocess.TimeoutExpired) as e:
        sys.exit(f'未完成核验（{type(e).__name__}）。请检查清单、本地文件、网络和 GitHub 发行记录。')
