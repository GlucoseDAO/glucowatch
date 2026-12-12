"""The pure parts of food_models_check.py.

    uv run --with pytest --with pillow pytest scripts/test_food_models_check.py   (with ANDROID_HOME set: the helpers look for adb)
"""
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).parent))

from food_models_check import megabytes_of, model_rows  # noqa: E402

SCREEN = [('Estimates from', 300, 900), ('My model · on this phone', 400, 980), ('qwen4-35b-a3b · online, openrouter.ai', 400, 1060),
          ('From GlucoseDao, to run on this phone:', 400, 1140),
          ('food-photo-nutrition-dinov2', 400, 1220), ('331 MB · cc-by-4.0 · too large for this app, 200 MB at most', 400, 1260),
          ('food-photo-nutrition-finetuned, 84 MB · apache-2.0 · tap to download', 400, 1380),
          ('↓ food-photo-nutrition-finetuned', 400, 1360), ('84 MB · apache-2.0 · tap to download', 400, 1400),
          ('↓ food-photo-nutrition-dinov2-small', 400, 1500), ('Downloading: 12.3 of 84.4 MB', 400, 1540), ('Tap to stop', 400, 1580)]


def test_megabytes_of_reads_only_a_download_line():
    assert megabytes_of('Downloading: 12.3 of 84.4 MB') == (12.3, 84.4)
    assert megabytes_of('Downloading: 3 of 84 MB') == (3.0, 84.0)
    assert megabytes_of('Downloading: 12.3 MB') is None
    assert megabytes_of('84 MB · apache-2.0 · tap to download') is None


def test_model_rows_pairs_each_published_model_with_its_line():
    assert model_rows(SCREEN) == {
        'food-photo-nutrition-dinov2': '331 MB · cc-by-4.0 · too large for this app, 200 MB at most',
        'food-photo-nutrition-finetuned': '84 MB · apache-2.0 · tap to download',
        'food-photo-nutrition-dinov2-small': 'Downloading: 12.3 of 84.4 MB',
    }


def test_model_rows_leaves_out_what_is_on_the_phone():
    assert 'My model · on this phone' not in model_rows(SCREEN)
    assert model_rows(SCREEN[:3]) == {}
