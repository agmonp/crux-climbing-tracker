"""Build CRUX-Windows.zip: unzip, double-click CRUX.cmd, no Python installation.

    .venv\\Scripts\\python.exe setup_model.py
    .venv\\Scripts\\python.exe setup_samples.py
    .venv\\Scripts\\python.exe packaging\\build_portable.py

Only files tracked by Git are copied from the project, so local analyses under
data/ can never end up in a download.
"""
from __future__ import annotations

import hashlib
import io
import shutil
import subprocess
import sys
import zipfile
from pathlib import Path
from urllib.request import urlopen

ROOT = Path(__file__).resolve().parent.parent
DIST = ROOT / 'dist'
STAGE = DIST / 'CRUX'
PYTHON_VERSION = '3.11.9'
PYTHON_URL = f'https://www.python.org/ftp/python/{PYTHON_VERSION}/python-{PYTHON_VERSION}-embed-amd64.zip'
SKIP = ('tests/', 'research/', 'docs/', 'packaging/', '.github/', 'assets/crux-icon-source.png',
        'requirements-dev.txt', '.gitignore', 'install_desktop_shortcut.ps1')


def copy_app(target: Path) -> None:
    tracked = subprocess.run(['git', 'ls-files', '-z'], cwd=ROOT, check=True,
                             capture_output=True).stdout.decode('utf-8').split('\0')
    extra = ['models/pose_landmarker_full.task',
             *(f'samples/{p.name}' for p in (ROOT / 'samples').glob('*-input.mp4'))]
    for name in [n for n in tracked if n and not n.startswith(SKIP)] + extra:
        destination = target / name
        destination.parent.mkdir(parents=True, exist_ok=True)
        shutil.copyfile(ROOT / name, destination)
    shutil.copyfile(ROOT / 'install_desktop_shortcut.ps1', target / 'install_desktop_shortcut.ps1')


def build_python(target: Path) -> None:
    with urlopen(PYTHON_URL, timeout=120) as response:
        zipfile.ZipFile(io.BytesIO(response.read())).extractall(target)
    packages = target / 'Lib' / 'site-packages'
    subprocess.run([sys.executable, '-m', 'pip', 'install', '--quiet', '--no-compile',
                    '--disable-pip-version-check', '--target', str(packages),
                    '--only-binary=:all:', '--platform', 'win_amd64',
                    '--python-version', '3.11', '-r', str(ROOT / 'requirements.txt')], check=True)
    # The embeddable build ignores the script folder; list the app folder explicitly.
    (target / 'python311._pth').write_text(
        'python311.zip\n.\nLib/site-packages\n../app\nimport site\n', encoding='ascii')


def main() -> None:
    shutil.rmtree(STAGE, ignore_errors=True)
    STAGE.mkdir(parents=True)
    copy_app(STAGE / 'app')
    build_python(STAGE / 'python')
    for path in (ROOT / 'packaging' / 'portable').iterdir():
        text = path.read_text(encoding='utf-8').replace('\r\n', '\n').replace('\n', '\r\n')
        (STAGE / path.name).write_bytes(text.encode('utf-8-sig' if path.suffix == '.txt' else 'utf-8'))
    archive = DIST / 'CRUX-Windows.zip'
    archive.unlink(missing_ok=True)
    with zipfile.ZipFile(archive, 'w', zipfile.ZIP_DEFLATED, compresslevel=6) as z:
        for path in sorted(STAGE.rglob('*')):
            if path.is_file() and '__pycache__' not in path.parts:
                z.write(path, path.relative_to(DIST))
    digest = hashlib.sha256(archive.read_bytes()).hexdigest()
    (DIST / 'CRUX-Windows.zip.sha256').write_text(f'{digest}  {archive.name}\n', encoding='ascii')
    longest = max(len(str(p.relative_to(DIST))) for p in STAGE.rglob('*'))
    print(f'{archive}  {archive.stat().st_size/1e6:.0f} MB  sha256 {digest}  longest path {longest}')


if __name__ == '__main__':
    main()
