"""Parser tests for update_plmn.py: python3 -m unittest discover -s tools"""

import unittest

from update_plmn import clean, rows

PAGE = """
==== [[Italy]] – IT ====
{| {{MNC}}
|-
| 222 || 01 || TIM || [[Telecom Italia]] || Operational || LTE ||
|-
| 222 || 99 || Wind Tre || Wind Tre S.p.A. || Operational || LTE
| <ref name=x/>
|}

==== [[Monaco]] – MC ====
{| {{MNC}}
! MCC !! MNC !! Brand !! Operator !! Status
|-
| 212 || 10 || Monaco Telecom || Monaco Telecom || Operational || LTE ||
|}

==== [[Australia]] – AU/CC/CX ====
{| {{MNC}}
|-
| 505 || 01 || Telstra || Telstra Corporation Limited || Operational || LTE ||
|}

==== [[Jersey]] (United Kingdom) – JE ====
{| {{MNC}}
|-
| 234 || 50 || JT || JT Group Limited || Operational || LTE ||
|-
| 234 || 51 || || Old Co. || Not operational || GSM ||
|}
"""


class RowsTest(unittest.TestCase):
    def test_a_country_keeps_its_last_and_only_rows(self):
        got = {(m + n): (iso, brand) for iso, m, n, brand, _, _ in rows(PAGE)}
        self.assertEqual(("IT", "Wind Tre"), got["22299"])
        self.assertEqual(("MC", "Monaco Telecom"), got["21210"])
        self.assertEqual(("JE", "JT"), got["23450"])
        self.assertEqual(("AU", "Telstra"), got["50501"])

    def test_header_rows_and_status_are_carried(self):
        statuses = {m + n: status for _, m, n, _, _, status in rows(PAGE)}
        self.assertEqual("Not operational", statuses["23451"])
        self.assertNotIn("MCCMNC", statuses)

    def test_clean_strips_nested_templates_links_and_attributes(self):
        self.assertEqual("au", clean("{{a|{{b}}}}au"))
        self.assertEqual("NTT DoCoMo, Inc.", clean("[[NTT DoCoMo]], Inc.<ref>x</ref>"))
        self.assertEqual("Telcel", clean('style="background:#eee" | [[Telcel]]'))


if __name__ == "__main__":
    unittest.main()
