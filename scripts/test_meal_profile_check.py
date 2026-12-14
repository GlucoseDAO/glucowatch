"""The parts of meal_profile_check.py that read a screen or a clock, tested without an emulator.

    uv run --with pytest pytest scripts/test_meal_profile_check.py
"""
from datetime import datetime

from meal_profile_check import entry_rows, minutes_before


def test_entry_rows_pairs_a_title_with_the_amount_after_it():
    labels = ['Stored history', 'Meals', 'Original entries', 'Mon 14 Dec 2026',
              '12:34 · Pump · CareLink', '70 g', 'Pump entry',
              '12:30 · GlucoPhone · Photo', '37 g', 'Photo estimate',
              'Every entry is saved as it was written.']
    assert entry_rows(labels) == [('12:34', 'Pump · CareLink', 70), ('12:30', 'GlucoPhone · Photo', 37)]


def test_entry_rows_reads_meals_and_skips_a_title_without_an_amount():
    labels = ['12:30 · One meal', '70 g', '2 entries · close in time, a guess\nWhy 70 g?  ›', '09:00 · One meal', 'Show 14 days']
    assert entry_rows(labels) == [('12:30', 'One meal', 70)]
    assert entry_rows([]) == []


def test_minutes_before_counts_back_from_the_device_clock():
    now = datetime(2026, 12, 14, 12, 40, 30)
    assert minutes_before('12:34', now) == 10
    assert minutes_before('12:40', now) == 4


def test_minutes_before_takes_a_later_clock_for_yesterday():
    now = datetime(2026, 12, 14, 0, 5, 0)
    assert minutes_before('23:50', now) == 19
