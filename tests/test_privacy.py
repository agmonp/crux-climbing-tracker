"""CRUX promises that a clip never causes network traffic; keep that true."""
from pathlib import Path

import mediapipe


def test_mediapipe_build_has_no_usage_uploader():
    root = Path(mediapipe.__file__).parent
    binaries = [p for p in root.rglob('*') if p.suffix in ('.dll', '.pyd', '.so', '.dylib')]
    assert binaries
    for binary in binaries:
        assert b'PortableClearcutUploader' not in binary.read_bytes(), binary.name
