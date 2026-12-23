The Klipino website: plain static files with no build step and no requests to other servers. Preview it by opening `index.html`, or run `python -m http.server` in this folder and visit http://localhost:8000/.
Deploy by copying the folder as it is to any static host. Links between the site's own files are relative, so it works from a sub-path such as a GitHub Pages project page; only the public address (below) is written in full. The guides link to their sources directly. Homepage links use `js/config.js`, and the links in `index.html` carry the same address in `href` for readers without JavaScript.

## Search engines and link previews

What the site has:

- In `index.html`: a title and description, the canonical address, `robots` (index, follow, large image previews), the referrer policy, the theme colour (the page is dark unless a visitor chooses Light; the choice is kept in the browser), Open Graph and Twitter card tags with `og.png` (1200 x 630), and structured data (JSON-LD) for the website, the app (`MobileApplication` with its package name and stable download address), its source code, the author and the questions (`FAQPage`).
- All text is in the HTML itself; the demo adds to it. Without JavaScript, the demo's place shows a screenshot and a sentence.
- `sitemap.xml` with the page and its screenshots, `robots.txt` pointing to it (standard crawlers check the host root, outside this project), `llms.txt` (a short plain-text summary with links into the page), `site.webmanifest` with icons (192, 512 and a maskable 512), `favicon.svg`, `favicon.ico`, `icon-32.png`, `apple-touch-icon.png`, a `404.html` in the site's style, and `.nojekyll` so GitHub Pages serves the files as they are when published from a branch (the Pages workflow does not need it).

Each article in `guides/` has a static HTML page. When adding one, include it in the guides index, sitemap and llms.txt. Keep the title, description, article data and canonical URL in sync. The public address is written in full in the guides, `index.html`, `404.html`, `sitemap.xml`, `robots.txt` and `llms.txt`. Change it only with the script, which reads the current address from the canonical link and replaces it everywhere:

```
python website/tools/set-site-url.py https://example.org/
```

Without an address it writes the default, `https://saroo98.github.io/klipino/`.

Keep the review date and app version tied to the evidence in each guide. When the Android version or app behaviour changes, check the affected examples and sources. Keep phone results separate from emulator and unit tests.

The Pages workflow adds a Markdown download to each guide. HTML is the source. To preview the downloads, run `python tools/ci/guide-markdown.py path/to/a/copy/of/website` from the repository root. The script edits that copy in place.

After publishing, check the sitemap in Google Search Console and Bing Webmaster Tools. Check which searches reach individual guides without the app name. Bing’s citation report measures references separately from clicks.

When the page changes, also update:

- `<lastmod>` in `sitemap.xml`;
- the `FAQPage` answers in the JSON-LD, which repeat the visible questions and answers word for word;
- for a new release, update the demo version in `js/config.js`. Keep the stable release asset named `Klipino.apk` so both download buttons keep working without a site change.

Search engines read `robots.txt` only at the root of a host. On a project page (`saroo98.github.io/klipino/`) they look for `saroo98.github.io/robots.txt` instead, so submit the sitemap to them directly. Tools that look for `llms.txt` at the root of a host miss this one in the same way; the page itself holds the same facts.
