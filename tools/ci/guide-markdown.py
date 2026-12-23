"""Add Markdown downloads to a deployment copy of the static guides."""
import re
import sys
from pathlib import Path
from urllib.parse import urljoin
from xml.etree import ElementTree


def markdown(node, url):
    tag = node.tag
    if tag == "nav":
        return ""
    if tag == "pre":
        return "```\n" + "".join(node.itertext()) + "\n```\n\n"
    if tag in ("ol", "ul"):
        return "".join(("1. " if tag == "ol" else "- ") + markdown(item, url).strip() + "\n"
                       for item in node) + "\n"
    if tag == "tr":
        cells = [markdown(cell, url).strip().replace("|", "\\|") for cell in node]
        return "| " + " | ".join(cells) + " |\n"
    if tag == "thead":
        return markdown(node[0], url) + "| --- " * len(node[0]) + "|\n"
    text = (node.text or "") + "".join(markdown(child, url) + (child.tail or "") for child in node)
    if tag == "a":
        target = urljoin(url, node.attrib["href"])
        image = node.find("img")
        if image is not None:
            return f"[{image.attrib['alt']}]({target})\n\n"
        return f"[{text}]({target})"
    if tag == "strong":
        return f"**{text}**"
    if tag == "code":
        return f"`{text}`"
    if tag in ("h1", "h2", "h3"):
        return "#" * int(tag[1]) + " " + text + "\n\n"
    if tag in ("p", "figcaption", "table"):
        return text.strip() + "\n\n"
    return text


def add_download(page):
    html = page.read_text(encoding="utf-8")
    canonical = re.search(r'<link rel="canonical" href="([^"]+)">', html)[1]
    article = re.search(r"<article>.*?</article>", html, re.S)[0]
    # The guide template uses HTML void images and boolean download attributes.
    article = re.sub(r"<img ([^>]+)>", r"<img \1/>", article).replace(" download>", ">")
    # Discard indentation between blocks, preserving inline spaces and code samples.
    root = ElementTree.fromstring(re.sub(r">\n\s*<", "><", article))
    text = markdown(root, canonical).strip()
    assert text.startswith("# ") and text.count("\n## ") == len(root.findall(".//h2")) > 0
    assert text.count("| --- ") == len(root.findall(".//thead/tr/th"))
    link = '<a href="guide.md" download="' + page.parent.name + '.md">Markdown</a>'
    footer = '<a href="#top">'
    assert html.count(footer) == 1 and 'href="guide.md"' not in html
    page.with_name("guide.md").write_text(text + f"\n\n[Original guide]({canonical})\n", encoding="utf-8")
    html = html.replace("</head>", '<link rel="alternate" type="text/markdown" href="guide.md">\n</head>')
    page.write_text(html.replace(footer, link + "\n  " + footer), encoding="utf-8")


if __name__ == "__main__":
    pages = sorted(Path(sys.argv[1]).glob("guides/*/index.html"))
    assert pages, "No guides found"
    for page in pages:
        add_download(page)
    print(f"Added {len(pages)} Markdown downloads")
