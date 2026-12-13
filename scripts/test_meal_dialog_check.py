"""The pure parts of meal_dialog_check.py.

    uv run --with pytest --with pillow pytest scripts/test_meal_dialog_check.py   (with ANDROID_HOME set: the helpers look for adb)
"""
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).parent))

from meal_dialog_check import order, stale  # noqa: E402

BEFORE = [('Log a meal', 300, 400), ('Note', 100, 700), ('Estimate carbs', 540, 900), ('Carbohydrates', 200, 1000),
          ('Save meal', 540, 1100), ('Add weight, fat or protein ▸', 300, 1200)]


def test_order_reads_names_from_top_to_bottom():
    assert order(BEFORE, 'Note', 'Estimate carbs', 'Carbohydrates', 'Save meal', 'Add weight, fat')
    assert not order(BEFORE, 'Save meal', 'Estimate carbs')


def test_a_missing_name_is_no_order():
    assert not order(BEFORE, 'Note', 'Estimate again')


def test_a_name_matches_a_label_by_its_start_only():
    assert not order([('Tap Save meal', 1, 1), ('Note', 1, 2)], 'Save meal', 'Note')


def test_stale_needs_both_the_range_and_the_line():
    line = ('This estimate is from before you changed the note. Estimate again, or save it as it is.', 1, 2)
    assert stale([('from before', 1, 1), line])
    assert not stale([line])
    assert not stale([('from before', 1, 1)])
    assert not stale([('read as 26–30', 1, 1), ('⚠ Photo estimate. ', 1, 2)])
