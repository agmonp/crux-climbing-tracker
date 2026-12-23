"""Write what the desktop version computes, so the Kotlin port can be tested against it.

Run from the repository root:  .venv/Scripts/python.exe android/tools/export_golden.py
"""
import base64
import gzip
import json
import sys
from concurrent.futures import ProcessPoolExecutor
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT))
OUT = ROOT / 'android/core/src/test/resources'


def export(name: str) -> str:
    import cv2
    from climb_app.config import Config
    from climb_app.kinematics import KinematicsEngine
    from climb_app.models import Observation
    from climb_app.pipeline import video_metadata
    from climb_app.route import RouteAnalyzer
    from climb_app.technique import TechniqueEngine
    from climbing_m1 import PoseEstimator, usable

    cfg, source = Config(), ROOT / f'samples/{name}-input.mp4'
    meta = video_metadata(source, cfg)
    factor = min(1.0, cfg.max_dimension / max(meta['width'], meta['height']))
    width, height = (max(2, round(meta[k] * factor) // 2 * 2) for k in ('width', 'height'))
    fps, route, rois = meta['fps'], RouteAnalyzer(cfg, width, height), []
    classify = route.classify_roi

    def spy(roi):
        found = classify(roi)
        rois.append({'w': roi.shape[1], 'h': roi.shape[0],
                     'bgr': base64.b64encode(roi.tobytes()).decode(),
                     'color': found[0] if found else None, 'confidence': found[1] if found else None})
        return found

    route.classify_roi = spy
    pose, observations, capture = PoseEstimator(cfg), [], cv2.VideoCapture(str(source))
    while True:
        ok, frame = capture.read()
        if not ok:
            break
        i = len(observations)
        frame = cv2.resize(frame, (width, height), interpolation=cv2.INTER_AREA)
        data, com = pose.estimate(frame, i, round(i * 1000 / fps)), None
        if data.landmarks and all(usable(data.landmarks[k], cfg) for k in (23, 24)):
            a, b = data.landmarks[23], data.landmarks[24]
            com = ((a.x + b.x) / 2, (a.y + b.y) / 2)
        observations.append(Observation(data, com, route.update(frame, data, fps)))
    pose.close()
    capture.release()
    metrics, summary = KinematicsEngine(cfg, fps, width, height).analyze(observations)
    technique, coaching = TechniqueEngine(cfg, fps, width, height).analyze(
        observations, metrics, route.events, summary)
    payload = {
        'name': name, 'fps': fps, 'width': width, 'height': height,
        'frames': [[round(v, 7) for p in o.pose.landmarks for v in (p.x, p.y, p.visibility, p.presence)]
                   for o in observations],
        'speed': [m.speed for m in metrics], 'jerk': [m.jerk for m in metrics],
        'com': [m.com for m in metrics], 'state': ''.join(m.state[0] for m in metrics),
        'summary': summary, 'technique': technique, 'coaching': coaching, 'rois': rois,
        'contacts': [[c.time_s, c.landmark, *c.position, c.color, c.hold_id] for c in route.events],
        'route': route.summary(),
    }
    OUT.mkdir(parents=True, exist_ok=True)
    (OUT / f'{name}.json.gz').write_bytes(gzip.compress(json.dumps(payload).encode(), mtime=0))
    return f"{name}: {len(observations)} frames, {len(rois)} color samples, {[c['code'] for c in coaching]}"


if __name__ == '__main__':
    with ProcessPoolExecutor(3) as pool:
        print(*pool.map(export, ('body-trajectory', 'warp-dynamic', 'warp-fixed')), sep='\n')
