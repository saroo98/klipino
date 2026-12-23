#!/usr/bin/env python3
"""Write the website's public address into every file that needs it in full.

    python website/tools/set-site-url.py                       # the default address below
    python website/tools/set-site-url.py https://example.org/  # any other address

Search engines and link previews need absolute addresses: the canonical link, the Open Graph and Twitter tags and
the structured data in index.html, the links in 404.html (which is served at any depth), sitemap.xml, robots.txt,
llms.txt and the web manifest. The address written there now is read from the canonical link in index.html and replaced
everywhere with the new one, so the canonical link is the one place it lives. Plain Python 3, nothing to install.
"""
import re
import sys
from pathlib import Path

DEFAULT = 'https://saroo98.github.io/klipino/'
SITE = Path(__file__).resolve().parent.parent
FILES = ['index.html', '404.html', 'sitemap.xml', 'robots.txt', 'site.webmanifest', 'llms.txt']
CANONICAL = re.compile(r'<link rel="canonical" href="([^"]+)">')


def main(argv):
    new = argv[1] if len(argv) > 1 else DEFAULT
    # No characters that would need escaping in HTML, XML or JSON.
    if not re.fullmatch(r'https?://[A-Za-z0-9.-]+(:\d+)?(/[A-Za-z0-9._~%!$()*+,;=:@/-]*)?', new):
        sys.exit('Give the full address of the site, such as https://example.org/klipino/')
    if not new.endswith('/'):
        new += '/'

    found = CANONICAL.search((SITE / 'index.html').read_text(encoding='utf-8'))
    if not found:
        sys.exit('index.html has no <link rel="canonical" href="..."> to read the current address from.')
    old = found.group(1)

    for name in FILES + sorted(SITE.glob('guides/**/index.html')):
        path = SITE / name
        text = path.read_bytes().decode('utf-8')
        count = text.count(old)
        if count and old != new:
            path.write_bytes(text.replace(old, new).encode('utf-8'))
        print('%-17s %d' % (path.relative_to(SITE), count))
    print('Already ' + new if old == new else old + ' -> ' + new)


if __name__ == '__main__':
    main(sys.argv)
