"""Rerun, delete and shutdown, against a temporary job folder and a fake processor."""
import time
from types import SimpleNamespace

import cv2
import numpy as np
import pytest
from fastapi.testclient import TestClient

from climb_app import server


@pytest.fixture
def client(tmp_path, monkeypatch):
    model = tmp_path / 'model.task'
    model.write_bytes(b'x')
    monkeypatch.setattr(server, 'DATA', tmp_path / 'jobs')
    monkeypatch.setattr(server, 'jobs', {})
    monkeypatch.setattr(server.Config, 'model_path', model)
    monkeypatch.setattr(server.Config.__init__, '__defaults__',
                        (model, *server.Config.__init__.__defaults__[1:]))

    class FakeProcessor:
        def __init__(self, config):
            pass

        def process(self, source, output, crop, progress, cancel):
            output.mkdir()  # Fails if the previous result was not cleared.
            (output / 'report.json').write_text('{}', encoding='utf-8')
            return SimpleNamespace(summary={}, warnings=[])

    monkeypatch.setattr(server, 'VideoProcessor', FakeProcessor)
    return TestClient(server.app)


@pytest.fixture
def job(client, tmp_path):
    path = tmp_path / 'clip.mp4'
    writer = cv2.VideoWriter(str(path), cv2.VideoWriter_fourcc(*'mp4v'), 10, (64, 64))
    for _ in range(5):
        writer.write(np.zeros((64, 64, 3), np.uint8))
    writer.release()
    with path.open('rb') as f:
        return client.post('/api/upload', files={'file': ('clip.mp4', f, 'video/mp4')}).json()


def run(client, job_id):
    assert client.post(f'/api/jobs/{job_id}/analyze', json={}).status_code == 202
    for _ in range(100):
        state = client.get(f'/api/jobs/{job_id}').json()
        if state['status'] not in ('queued', 'running') and job_id not in server.cancellations:
            return state
        time.sleep(0.02)
    raise AssertionError('analysis did not finish')


def test_completed_job_can_run_again(client, job):
    assert run(client, job['id'])['status'] == 'complete'
    second = run(client, job['id'])
    assert (second['status'], second['run'], second['error']) == ('complete', 2, None)


def test_delete_removes_files(client, job):
    folder = server.DATA / job['id']
    assert folder.is_dir()
    assert client.delete(f"/api/jobs/{job['id']}").status_code == 200
    assert not folder.exists()
    assert client.get(f"/api/jobs/{job['id']}").status_code == 404


def test_active_job_is_not_deleted(client, job):
    server.cancellations[job['id']] = object()
    try:
        assert client.delete(f"/api/jobs/{job['id']}").status_code == 409
    finally:
        server.cancellations.pop(job['id'])
    assert (server.DATA / job['id']).is_dir()


def test_cross_origin_shutdown_rejected(client):
    assert client.post('/api/shutdown', headers={'Origin': 'https://other.example'}).status_code == 403


def test_shutdown_only_when_managed(client, monkeypatch):
    assert client.post('/api/shutdown').status_code == 501
    fake = SimpleNamespace(should_exit=False)
    monkeypatch.setattr(server.app.state, 'server', fake, raising=False)
    assert client.post('/api/shutdown').status_code == 200
    assert fake.should_exit is True
