"""Prepare a publication in the working tree: CHANGELOG section, and for an official version the README lines.

    python scripts/release_prep.py VERSION NOTES_FILE [--date YYYY-MM-DD]

The notes go into CHANGELOG.md in English only (the <details> translation blocks are left to the release page).
An official version (no "-beta") also updates "Latest stable version" in README.md and README.fr.md.
"""
import argparse
import datetime
import re
from pathlib import Path

CHANGELOG = Path('CHANGELOG.md')
HEADER = ('# Changelog\n\nEvery published version of MG4Dash, newest first. English notes; each release page '
          '(https://github.com/Skittle6938/MG4Dash/releases) also has them in the other languages.\n')
OFFICIAL = re.compile(r'\d+\.\d+\.\d+')


def english(notes):
    """The notes without their translation blocks."""
    text = re.sub(r'<details>.*?</details>', '', notes, flags=re.S)
    return re.sub(r'\n{3,}', '\n\n', text).strip()


def changelog(text, version, notes, date):
    if re.search(rf'^## {re.escape(version)} \(', text, flags=re.M):
        raise SystemExit(f'CHANGELOG.md already has {version}')
    body = text[len(HEADER):] if text.startswith(HEADER) else text
    body = body.lstrip('\n')
    section = f'## {version} ({date})\n\n{english(notes)}\n'
    return HEADER + '\n' + section + ('\n' + body if body else '')


def readme_en(text, version):
    text, n = re.subn(r'(Latest stable version: \*\*)[^*]+(\*\*)', rf'\g<1>{version}\g<2>', text)
    if n != 1:
        raise SystemExit('README.md: "Latest stable version" line not found')
    return re.sub(r'(what comes after )\d+\.\d+\.\d+( is)', rf'\g<1>{version}\g<2>', text)


def readme_fr(text, version):
    text, n = re.subn(r'(Dernière version stable : \*\*)[^*]+(\*\*)', rf'\g<1>{version}\g<2>', text)
    if n != 1:
        raise SystemExit('README.fr.md: "Dernière version stable" line not found')
    return re.sub(r'(ce qui arrive après la )\d+\.\d+\.\d+( sort)', rf'\g<1>{version}\g<2>', text)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('version')
    parser.add_argument('notes')
    parser.add_argument('--date', default=datetime.date.today().isoformat())
    args = parser.parse_args()
    notes = Path(args.notes).read_text(encoding='utf-8')
    old = CHANGELOG.read_text(encoding='utf-8') if CHANGELOG.exists() else ''
    CHANGELOG.write_text(changelog(old, args.version, notes, args.date), encoding='utf-8', newline='\n')
    if OFFICIAL.fullmatch(args.version):
        for path, edit in ((Path('README.md'), readme_en), (Path('README.fr.md'), readme_fr)):
            path.write_text(edit(path.read_text(encoding='utf-8'), args.version), encoding='utf-8', newline='\n')
    print(f'{args.version}: CHANGELOG.md' + (', README.md, README.fr.md' if OFFICIAL.fullmatch(args.version) else ''))


if __name__ == '__main__':
    main()
