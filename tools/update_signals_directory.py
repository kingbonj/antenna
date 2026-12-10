"""Build the Signals directory from CC0 catalogs and publisher feeds."""

import argparse
import concurrent.futures
import json
from pathlib import Path
import re
import urllib.parse
import urllib.request
import xml.etree.ElementTree as ET


DIRECTORY = Path("app/src/main/assets/signals_directory.json")
PUBLISHER_FEEDS = Path(__file__).with_name("signals_publisher_feeds.json")
DIRECTORY_LIMIT = 512 * 1024
FEED_LIMIT = 3 * 1024 * 1024


def directory_rows(path):
    for feed in json.loads(path.read_text(encoding="utf-8")):
        yield feed["url"], feed["title"], feed["site"], feed["topic"]


def plenary_feeds(source):
    paths = sorted(source.glob("recommended/without_category/*.opml"))
    paths += sorted(source.glob("countries/without_category/*.opml"))
    if not paths:
        raise ValueError(f"No Plenary OPML files in {source}")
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
            yield (
                outline.get("xmlUrl", ""),
                outline.get("title") or outline.get("text", ""),
                outline.get("htmlUrl", ""),
                topic,
            )


def streamsphere_feeds(source):
    paths = sorted(source.glob("recommended/*.json")) + sorted(source.glob("countries/*.json"))
    if not paths:
        raise ValueError(f"No StreamSphere bundles in {source}")
    for path in paths:
        bundle = json.loads(path.read_text(encoding="utf-8-sig"))
        for feed in bundle["feeds"]:
            yield feed["url"], feed.get("title") or feed.get("text", ""), "", bundle.get("title") or path.stem


def tidings_feeds(source):
    catalog = json.loads((source / "data/feeds.json").read_text(encoding="utf-8-sig"))
    for feed in catalog["feeds"]:
        if feed["kind"] == "article":
            yield feed["feed_url"], feed["title"], feed.get("site_url", ""), feed["category"]


def merge_feeds(entries, rows):
    for url, title, site, topic in rows:
        url = url.strip()
        try:
            parsed = urllib.parse.urlsplit(url)
            port = parsed.port
        except ValueError:
            continue
        if parsed.scheme not in {"http", "https"} or not parsed.hostname or parsed.username is not None:
            continue
        default_port = 443 if parsed.scheme == "https" else 80
        # Match HTTP/HTTPS variants while keeping distinct paths and query strings.
        key = (parsed.hostname, None if port == default_port else port, parsed.path or "/", parsed.query)
        candidate = dict(
            url=parsed._replace(fragment="").geturl(),
            title=title.strip() or parsed.hostname,
            site=site.strip(),
            topic=topic.strip(),
        )
        existing = entries.setdefault(key, candidate)
        if existing is not candidate:
            topics = {topic.casefold(): topic for topic in existing["topic"].split(", ") if topic}
            for topic in candidate["topic"].split(", "):
                if topic:
                    topics.setdefault(topic.casefold(), topic)
            existing["topic"] = ", ".join(topics.values())
            if not existing["site"] and candidate["site"]:
                existing["site"] = candidate["site"]


def active(entry):
    request = urllib.request.Request(entry["url"], headers={"User-Agent": "Antenna Signals directory/1.0"})
    try:
        with urllib.request.urlopen(request, timeout=7) as response:
            body = response.read(FEED_LIMIT + 1)
        if len(body) > FEED_LIMIT:
            return False
        if body.removeprefix(b"\xef\xbb\xbf").lstrip().startswith(b"{"):
            document = json.loads(body)
            version = document.get("version")
            items = document.get("items")
            return (
                isinstance(version, str)
                and version.startswith("https://jsonfeed.org/version/1")
                and isinstance(items, list)
                and bool(items)
            )
        root = ET.fromstring(body)
        name = root.tag.rsplit("}", 1)[-1].lower()
        if name == "rss":
            return root.find("./{*}channel/{*}item") is not None
        if name == "rdf":
            return root.find("./{*}item") is not None
        return name == "feed" and root.find("./{*}entry") is not None
    except (ValueError, OSError, ET.ParseError):
        return False


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("source", nargs="?", type=Path, help="Path to a checkout of the Plenary catalog")
    parser.add_argument("--streamsphere", type=Path, help="Path to a checkout of the StreamSphere catalog")
    parser.add_argument("--tidings", type=Path, help="Path to a checkout of the Tidings catalog")
    parser.add_argument("--extend", action="store_true", help="Keep published URLs and validate only new feeds")
    parser.add_argument("--validate", action="store_true")
    args = parser.parse_args()
    if not args.extend and args.source is None:
        parser.error("a Plenary checkout is required for a full rebuild")

    entries = {}
    if args.extend:
        merge_feeds(entries, directory_rows(DIRECTORY))
    retained = len(entries)
    merge_feeds(entries, directory_rows(PUBLISHER_FEEDS))
    if args.source:
        merge_feeds(entries, plenary_feeds(args.source))
    if args.streamsphere:
        merge_feeds(entries, streamsphere_feeds(args.streamsphere))
    if args.tidings:
        merge_feeds(entries, tidings_feeds(args.tidings))

    entries = list(entries.values())
    new_entries = entries[retained:]
    if args.validate:
        with concurrent.futures.ThreadPoolExecutor(max_workers=24) as pool:
            working = [entry for entry, valid in zip(new_entries, pool.map(active, new_entries)) if valid]
        print(f"Validated {len(working)} of {len(new_entries)} candidate feeds with entries")
        entries = entries[:retained] + working
    if len(entries) < 100:
        raise SystemExit(f"Directory too small ({len(entries)} feeds). Keeping the existing file.")
    entries.sort(key=lambda entry: (entry["title"].casefold(), entry["url"]))
    payload = (json.dumps(entries, ensure_ascii=False, indent=2) + "\n").encode("utf-8")
    if len(payload) >= DIRECTORY_LIMIT:
        raise SystemExit(f"Directory exceeds Android's download limit ({len(payload)} bytes). Keeping the existing file.")
    DIRECTORY.parent.mkdir(parents=True, exist_ok=True)
    staging = DIRECTORY.with_suffix(".tmp")
    staging.write_bytes(payload)
    staging.replace(DIRECTORY)
    print(f"Wrote {len(entries)} feeds ({len(payload)} bytes)")


if __name__ == "__main__":
    main()
