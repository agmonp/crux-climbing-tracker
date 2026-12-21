"""A Hebrew Windows user name must not break the model, the video or the images."""
import shutil
from dataclasses import replace

import cv2
import numpy as np
import pytest

from climb_app.config import Config
from climb_app.pipeline import VideoProcessor


@pytest.mark.skipif(not Config().model_path.is_file(), reason='run setup_model.py first')
def test_full_analysis_in_a_hebrew_folder(tmp_path):
    folder = tmp_path / 'סרטוני טיפוס'
    folder.mkdir()
    model = folder / 'model.task'
    shutil.copyfile(Config().model_path, model)
    ascii_clip = tmp_path / 'clip.mp4'
    writer = cv2.VideoWriter(str(ascii_clip), cv2.VideoWriter_fourcc(*'mp4v'), 10, (96, 96))
    for _ in range(6):
        writer.write(np.full((96, 96, 3), 128, np.uint8))
    writer.release()
    clip = folder / 'טיפוס.mp4'
    shutil.move(ascii_clip, clip)
    output = folder / 'תוצאה'
    VideoProcessor(replace(Config(), model_path=model)).process(clip, output)
    for name in ('annotated.mp4', 'preview.mp4', 'poster.jpg', 'report.json', 'metrics.csv'):
        assert (output / name).stat().st_size > 0, name
