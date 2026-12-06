"""python -m unittest discover -s scripts -p 'test_*.py'"""
import unittest

import release_prep as rp

NOTES = '**New**\n- A thing\n\n<details><summary>Français</summary>\n\n- Une chose\n</details>\n\n<details><summary>Deutsch</summary>x</details>\n'


class ChangelogTest(unittest.TestCase):
    def test_first_section(self):
        out = rp.changelog('', '1.9.1-beta1', NOTES, '2026-12-07')
        self.assertTrue(out.startswith(rp.HEADER))
        self.assertIn('## 1.9.1-beta1 (2026-12-07)\n\n**New**\n- A thing\n', out)
        self.assertNotIn('Français', out)
        self.assertNotIn('Une chose', out)

    def test_newest_first(self):
        one = rp.changelog('', '1.9.0', NOTES, '2026-12-06')
        two = rp.changelog(one, '1.9.1-beta1', NOTES, '2026-12-07')
        self.assertLess(two.index('## 1.9.1-beta1'), two.index('## 1.9.0'))
        self.assertEqual(two.count(rp.HEADER), 1)

    def test_same_version_refused(self):
        one = rp.changelog('', '1.9.0', NOTES, '2026-12-06')
        with self.assertRaises(SystemExit):
            rp.changelog(one, '1.9.0', NOTES, '2026-12-08')


class ReadmeTest(unittest.TestCase):
    EN = '> Latest stable version: **1.8.0** ([releases](x)). This page ...; what comes after 1.8.0 is first published as betas'
    FR = '> Dernière version stable : **1.8.0** ([versions](x)). Cette page ... ; ce qui arrive après la 1.8.0 sort d\'abord en bêtas'

    def test_english(self):
        out = rp.readme_en(self.EN, '1.9.0')
        self.assertIn('**1.9.0**', out)
        self.assertIn('after 1.9.0 is', out)
        self.assertNotIn('1.8.0', out)

    def test_french(self):
        out = rp.readme_fr(self.FR, '1.9.0')
        self.assertIn('**1.9.0**', out)
        self.assertIn('après la 1.9.0 sort', out)
        self.assertNotIn('1.8.0', out)

    def test_missing_line_refused(self):
        with self.assertRaises(SystemExit):
            rp.readme_en('nothing here', '1.9.0')


if __name__ == '__main__':
    unittest.main()
