"""The pure parts of meal_compare_check.py.

    uv run --with pytest --with pillow pytest scripts/test_meal_compare_check.py   (with ANDROID_HOME set: the helpers look for adb)
"""
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).parent))

from meal_compare_check import answers, average, grams, mean  # noqa: E402

SCREEN = [('← Back', 100, 200), ('Same photo, 3 models', 800, 200), ('Which estimates count?', 400, 320),
          ('Food DINOv3 · phone', 400, 450), ('27 g\nscaled', 950, 452),
          ('qwen4-35b-a3b · online', 400, 600), ('30 g', 950, 600),
          ('kimi-k3.1-pro · online', 400, 750), ('no answer', 950, 750), ('⚠ openrouter.ai refused the key', 400, 820),
          ('Average of 2', 300, 950), ('28.5 g', 950, 950), ('Use average', 540, 1100)]


def test_grams_reads_whole_and_tenth_and_the_scaled_mark():
    assert grams('28.5 g') == 28.5
    assert grams('27 g\nscaled') == 27.0
    assert grams('no answer') is None
    assert grams('Average of 2') is None


def test_answers_pairs_each_model_with_the_value_at_its_height():
    assert [(name, value) for name, value, _, _ in answers(SCREEN)] == [
        ('Food DINOv3 · phone', 27.0), ('qwen4-35b-a3b · online', 30.0), ('kimi-k3.1-pro · online', None)]


def test_average_reads_the_box_and_not_a_row():
    assert average(SCREEN) == ('Average of 2', 28.5)
    assert average([('Tick at least one estimate', 300, 950)]) == ('Tick at least one estimate', None)
    assert average([('Use average', 1, 1)]) == (None, None)


def test_mean_is_to_a_tenth_as_the_app_shows_it():
    assert mean([27.0, 30.0]) == 28.5
    assert mean([30.0, 36.0, 27.0]) == 31.0
    assert mean([]) is None
