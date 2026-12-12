"""The pure parts of meal_amounts_check.py.

    uv run --with pytest pytest scripts/test_meal_amounts_check.py   (with ANDROID_HOME set: the helpers look for adb)
"""
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).parent))

from meal_amounts_check import amount, matches, rows  # noqa: E402


def node(cls, text, bounds):
    return f'<node index="0" text="{text}" class="{cls}" content-desc="" bounds="{bounds}" />'


TEXT, EDIT = 'android.widget.TextView', 'android.widget.EditText'


def test_amount_reads_either_decimal_mark_and_refuses_the_rest():
    assert amount('18') == 18
    assert amount(' 0,7 ') == 0.7
    assert amount('10.6') == 10.6
    assert amount('') is None
    assert amount('needed') is None


def test_a_field_belongs_to_the_name_on_its_line():
    xml = ''.join([
        node(TEXT, 'Carbohydrates', '[60,500][400,560]'), node(EDIT, '110', '[410,490][650,570]'), node(TEXT, 'g', '[660,500][690,560]'),
        node(TEXT, 'Fat', '[60,600][400,660]'), node(EDIT, '', '[410,590][650,670]'),
        node(TEXT, 'Weight of the meal', '[60,800][400,860]'), node(EDIT, '500', '[410,790][650,870]'),
        node(EDIT, 'a note', '[60,900][1000,980]'),
    ])
    found = rows(xml)
    assert found['Carbohydrates'] == ('110', 530, 530)
    assert found['Fat'][0] == ''
    assert found['Weight of the meal'][0] == '500'
    assert set(found) == {'Carbohydrates', 'Fat', 'Weight of the meal'}


def test_a_folded_row_is_absent_and_the_per_100_row_is_not_taken_for_the_total():
    xml = ''.join([
        node(TEXT, 'Carbohydrates', '[60,500][400,560]'), node(EDIT, '25', '[410,490][650,570]'),
        node(TEXT, 'Carbohydrates per 100 g', '[60,900][400,1020]'), node(EDIT, '15', '[410,920][650,1000]'),
        node(TEXT, 'Protein per 100 g', '[60,1100][400,1160]'),
    ])
    found = rows(xml)
    assert found['Carbohydrates'][0] == '25'
    assert found['Carbohydrates per 100 g'][0] == '15'
    assert 'Protein per 100 g' not in found
    assert 'Fat per 100 g' not in found


def test_a_dump_with_no_bounds_or_no_nodes_gives_nothing():
    assert rows('') == {}
    assert rows('<node text="Fat" class="android.widget.TextView" />') == {}


def test_matches_compares_to_the_tenth_and_none_asks_for_an_empty_field():
    assert matches('10.8', 10.8) and matches('11', 11) and not matches('11', 10.8)
    assert matches('', None) and matches(' ', None) and not matches('0', None)
    assert not matches('', 5)


def test_a_row_named_with_a_no_break_space_is_found_by_its_plain_name():
    xml = node(TEXT, 'Fat per 100\u00a0g', '[60,600][400,660]') + node(EDIT, '0.4', '[410,590][650,670]')
    assert rows(xml)['Fat per 100 g'][0] == '0.4'
    xml = node(TEXT, 'Fat per 100&#160;g', '[60,600][400,660]') + node(EDIT, '0.4', '[410,590][650,670]')
    assert rows(xml)['Fat per 100 g'][0] == '0.4'


def test_an_empty_field_dumped_with_its_hint_reads_as_empty():
    xml = node(TEXT, 'Weight of the meal', '[60,800][400,860]') + node(EDIT, 'optional', '[410,790][650,870]')
    assert rows(xml)['Weight of the meal'][0] == ''
    xml = node(TEXT, 'Carbohydrates', '[60,500][400,560]') + node(EDIT, 'needed', '[410,490][650,570]')
    assert matches(rows(xml)['Carbohydrates'][0], None)
