"""Check linked shortcut intents, including when R8 has shortened resource paths."""

import argparse
import re
import subprocess


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument('archive', help='APK or linked resources .ap_')
    parser.add_argument('--aapt2', default='aapt2')
    parser.add_argument('--variant', choices=['debug', 'glassRelease', 'release'], required=True)
    args = parser.parse_args()

    def dump(*options):
        return subprocess.check_output([args.aapt2, 'dump', *options, args.archive], text=True)

    package = 'me.rerere.rikkahub.huadeng' + ('' if args.variant == 'release' else '.debug')
    if dump('packagename').strip() != package:
        raise SystemExit('Unexpected application ID')
    resource = re.search(r'\bxml/shortcuts\s+\(\) \(file\) (\S+)', dump('resources'))
    if not resource:
        raise SystemExit('Shortcut resource missing')
    tree = dump('xmltree', '--file', resource.group(1))
    intents = tree.split('E: intent ')[1:]
    if len(intents) != 4:
        raise SystemExit(f'Expected 4 intents, got {len(intents)}')
    for intent in intents:
        targets = re.findall(r':targetPackage(?:\([^)]*\))?="([^"]+)"', intent)
        if targets != [package]:
            raise SystemExit('Expected literal targetPackage ' + package + ': ' + intent)
    if '"me.rerere.rikkahub.action.DATA_RESCUE"' not in tree:
        raise SystemExit('Missing data rescue action')
    print(f'{args.variant}: {resource.group(1)}, 4 literal targets: {package}')


if __name__ == '__main__':
    main()
