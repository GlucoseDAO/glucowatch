"""The pure parts of meal_afterwards_check.py.

    uv run --with pytest --with pillow pytest scripts/test_meal_afterwards_check.py   (with ANDROID_HOME set: the helpers look for adb)
"""
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).parent))

from meal_afterwards_check import drawn_meals, glucose_source, rise_line, similar_line  # noqa: E402


def test_drawn_meals_are_placed_on_the_screen():
    at, meals = drawn_meals('0\t310\n640\t820\t1765540000000\tCake 13:05\t28 g\n900\t820\t1765548000000\t15:20\t15 g\n')
    assert at == (0, 310)
    assert meals == [(640, 1130, 1765540000000, 'Cake 13:05', '28 g'), (900, 1130, 1765548000000, '15:20', '15 g')]


def test_a_chart_with_no_meal_or_no_file_draws_none():
    assert drawn_meals('0\t310\n') == ((0, 310), [])
    assert drawn_meals('cat: files/debug-chart-meals.tsv: No such file or directory') == (None, [])
    assert drawn_meals('') == (None, [])
    assert drawn_meals('0\t310\n640\t820\t1765540000000\t\t\n669\t820\t1765540300000')[1] == [(640, 1130, 1765540000000, '', ''), (669, 1130, 1765540300000, '', '')]


def test_rise_lines_are_told_apart():
    assert rise_line('Rose +46 mg/dL, peak 1 h 20 min after. Back to start after 2 h 40 min.') == 'rose'
    assert rise_line('Rose +2.6 mmol/L, peak 45 min after. Not back to start in the readings that followed.') == 'rose'
    assert rise_line('Rose +35 mg/dL, peak 1 h after. The next meal came before it was back to start.') == 'rose'
    assert rise_line('Up +29 mg/dL so far, peak 50 min after.') == 'so far'
    assert rise_line('Rose +35 mg/dL, peak 1 h after. The readings stop 1 h after the meal.') == 'stopped'
    assert rise_line('No rise so far, 50 min after the meal.') == 'no rise'
    assert rise_line('No rise in the 3 h after the meal.') == 'no rise'
    assert rise_line('No rise in the 1 h 10 min before the next meal.') == 'no rise'
    assert rise_line('The rise after this meal shows here from 30 minutes after it.') == 'too early'
    assert rise_line('No glucose readings after this meal, so its rise cannot be told.') == 'no readings'
    assert rise_line('Reading the glucose after this meal…') is None
    # A told rise names the source of its glucose at the end; a line without a rise names none.
    named = 'Rose +35 mg/dL, peak 1 h after. The next meal came before it was back to start. Glucose from Demo data (made-up).'
    assert rise_line(named) == 'rose' and glucose_source(named) == 'Demo data (made-up)'
    assert rise_line('No rise in the 3 h after the meal. Glucose from Nightscout.') == 'no rise'
    assert glucose_source('The rise after this meal shows here from 30 minutes after it.') is None
    assert rise_line('Rose 46 mg/dL, peak 1 h 20 min after.') is None


def test_similar_meals_need_as_many_rises_as_the_line_says():
    assert similar_line('Your last 3 meals named Cake: +55, +61, +49 mg/dL.') == ('Cake', [55.0, 61.0, 49.0])
    assert similar_line('Your last meal named Cake: +3.1 mmol/L.') == ('Cake', [3.1])
    assert similar_line('Your last 3 meals named Cake: +55, +61 mg/dL.') is None
    assert similar_line('Your last 3 cakes: +55, +61, +49 mg/dL.') is None
