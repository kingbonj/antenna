"""Build the public Signals directory from the CC0 Plenary OPML catalog."""

import argparse
import concurrent.futures
import json
from pathlib import Path
import re
import urllib.error
import urllib.parse
import urllib.request
import xml.etree.ElementTree as ET


def collect(source):
    entries = {}
    paths = sorted(source.glob("recommended/without_category/*.opml"))
    paths += sorted(source.glob("countries/without_category/*.opml"))
    for path in paths:
        topic = path.stem.replace("_", " ")
        xml = path.read_text(encoding="utf-8-sig")
        xml = re.sub(r"&(?!#\d+;|#x[0-9a-fA-F]+;|amp;|lt;|gt;|apos;|quot;)", "&amp;", xml)
        try:
            root = ET.fromstring(xml)
        except ET.ParseError:
            print(f"Skipping malformed catalog file: {path.name}")
            continue
        for outline in root.iter("outline"):
            url = outline.get("xmlUrl", "").strip()
            parsed = urllib.parse.urlsplit(url)
            if parsed.scheme not in {"http", "https"} or not parsed.hostname or parsed.username:
                continue
            title = (outline.get("title") or outline.get("text") or parsed.hostname).strip()
            existing = entries.get(url)
            if existing:
                if topic.lower() not in existing["topic"].lower().split(", "):
                    existing["topic"] += ", " + topic
                continue
            entries[url] = dict(url=url, title=title, site=outline.get("htmlUrl", ""), topic=topic)
    return list(entries.values())


def active(entry):
    request = urllib.request.Request(entry["url"], headers={"User-Agent": "Antenna Signals directory/1.0"})
    try:
        with urllib.request.urlopen(request, timeout=7) as response:
            prefix = response.read(16384)
            return bool(re.search(rb"<(?:rss|feed|rdf:RDF)\b|https://jsonfeed\.org/version/", prefix, re.I))
    except (ValueError, OSError, urllib.error.URLError):
        return False


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("source", type=Path)
    parser.add_argument("--validate", action="store_true")
    args = parser.parse_args()
    entries = collect(args.source)
    if args.validate:
        with concurrent.futures.ThreadPoolExecutor(max_workers=24) as pool:
            entries = [entry for entry, valid in zip(entries, pool.map(active, entries)) if valid]
    if len(entries) < 100:
        raise SystemExit(f"Directory too small ({len(entries)} feeds). Keeping the existing file.")
    entries.sort(key=lambda entry: (entry["title"].casefold(), entry["url"]))
    target = Path("app/src/main/assets/signals_directory.json")
    target.parent.mkdir(parents=True, exist_ok=True)
    staging = target.with_suffix(".tmp")
    staging.write_text(json.dumps(entries, ensure_ascii=False, indent=2) + "\n", encoding="utf-8", newline="\n")
    staging.replace(target)
    print(f"Wrote {len(entries)} feeds")


if __name__ == "__main__":
    main()
