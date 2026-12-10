"""Run with:  python -m unittest discover -s tests   (from tools/omr)"""
import unittest
import xml.etree.ElementTree as ET

from pianotrainer_omr.convert import measure_confidence, match_heads
from pianotrainer_omr.omrfile import Head
from pianotrainer_omr.score import check_measures, add_confidence, merge_movements, to_bytes

SCORE = """<score-partwise><part id="P1">
<measure number="1"><attributes><divisions>2</divisions><time><beats>3</beats><beat-type>4</beat-type></time></attributes>
<note><pitch><step>C</step><octave>4</octave></pitch><duration>2</duration><voice>1</voice></note></measure>
<measure number="2"><note><pitch><step>C</step><octave>4</octave></pitch><duration>6</duration><voice>1</voice></note></measure>
<measure number="3"><note><pitch><step>C</step><octave>4</octave></pitch><duration>4</duration><voice>1</voice></note>
<note><chord/><pitch><step>E</step><octave>4</octave></pitch><duration>4</duration><voice>1</voice></note></measure>
<measure number="4"><note><rest/><duration>2</duration><voice>1</voice></note></measure>
</part></score-partwise>"""


class ConverterTest(unittest.TestCase):
    def test_rhythm_check_allows_pickup_and_short_last_bar_only(self):
        checks = check_measures(ET.ElementTree(ET.fromstring(SCORE)))
        self.assertEqual([c.rhythm_ok for c in checks], [True, True, False, True])
        self.assertEqual(checks[2].pitched, 2)

    def test_confidence_drops_with_missing_and_misplaced_notes(self):
        perfect, r = measure_confidence(10, 10, 0, 0.95, True)
        self.assertGreater(perfect, 0.95); self.assertEqual(r, [])
        missing, r = measure_confidence(8, 10, 0, 0.95, True)
        self.assertLess(missing, 0.75); self.assertIn("found 8 of the 10", r[0])
        moved, r = measure_confidence(10, 10, 0, 0.95, True, misplaced=1)
        self.assertLess(moved, 0.75)
        bad_rhythm, _ = measure_confidence(10, 10, 0, 0.95, False)
        self.assertLess(bad_rhythm, 0.75)
        unverified, _ = measure_confidence(10, None, 0, 0.95, True)
        self.assertGreater(unverified, 0.75)

    def test_head_matching_is_strict_vertically(self):
        heads = [Head(1, 100, 100, 20, 16, 0.9, 0.9)]  # centre (110, 108)
        self.assertEqual(match_heads([(111, 109)], heads, 20), 1)
        self.assertEqual(match_heads([(110, 118)], heads, 20), 0)  # half a space lower: other pitch

    def test_confidence_written_into_each_measure(self):
        tree = ET.ElementTree(ET.fromstring(SCORE))
        add_confidence(tree, [0.5, 1.0, 0.2, 0.9])
        texts = [m.find("direction/direction-type/other-direction").text for m in tree.getroot().iter("measure")]
        self.assertEqual(texts[0], "omr-confidence 0.50")
        self.assertTrue(to_bytes(tree).startswith(b"<?xml"))

    def test_movements_are_joined(self):
        a = ET.ElementTree(ET.fromstring(SCORE)); b = ET.ElementTree(ET.fromstring(SCORE))
        self.assertEqual(len(merge_movements([a, b]).getroot().find("part").findall("measure")), 8)


if __name__ == "__main__":
    unittest.main()
