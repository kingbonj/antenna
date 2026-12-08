"""Refresh the bundled Radio Browser directory. Uses only the Python standard library."""

from concurrent.futures import ThreadPoolExecutor
import ipaddress
import json
from pathlib import Path
import re
import urllib.parse
import urllib.request


API = "https://de1.api.radio-browser.info"
OUTPUT = Path(__file__).resolve().parents[1] / "app/src/main/res/raw/fallback_stations.json"
STATION_FIELDS = (
    "stationuuid", "changeuuid", "name", "url", "url_resolved", "homepage", "favicon",
    "tags", "country", "countrycode", "state", "language", "votes", "bitrate", "codec",
    "hls", "lastcheckok", "lastchangetime", "clicktimestamp", "clickcount", "clicktrend",
)


def fetch(endpoint, **params):
    request = urllib.request.Request(
        f"{API}/json/{endpoint}?{urllib.parse.urlencode(params)}",
        headers={"User-Agent": "Antenna/0.86 (bundled directory refresh)"},
    )
    with urllib.request.urlopen(request, timeout=20) as response:
        records = json.load(response)
    if not isinstance(records, list):
        raise ValueError(f"Radio Browser returned a non-list response for {endpoint}")
    return records


def public_stream(value):
    try:
        url = urllib.parse.urlsplit(value)
        host = url.hostname
        if url.scheme not in {"http", "https"} or not host or url.username is not None:
            return False
        try:
            return ipaddress.ip_address(host).is_global
        except ValueError:
            return "." in host and not host.rstrip(".").lower().endswith((".local", ".internal", ".localhost"))
    except (TypeError, ValueError):
        return False


def country_stations(country):
    return fetch(f"stations/bycountrycodeexact/{country}",
                 limit=12, order="votes", reverse="true", hidebroken="true")


def main():
    countries = fetch("countrycodes", hidebroken="true", order="stationcount", reverse="true", limit=75)
    codes = [row["name"] for row in countries if re.fullmatch(r"[A-Z]{2}", row.get("name", ""))]
    if len(codes) < 50:
        raise ValueError("The directory did not return enough countries")
    popular = fetch("stations/search", limit=300, order="clickcount", reverse="true", hidebroken="true")
    with ThreadPoolExecutor(max_workers=4) as executor:
        groups = [popular, *executor.map(country_stations, codes)]

    stations = {}
    for group in groups:
        for station in group:
            station_id = station.get("stationuuid")
            if not station_id or not station.get("name"):
                continue
            if not any(public_stream(station.get(field) or "") for field in ("url", "url_resolved")):
                continue
            record = {field: station[field] for field in STATION_FIELDS if field in station}
            for field in ("url", "url_resolved"):
                if not public_stream(record.get(field) or ""):
                    record[field] = ""
            stations.setdefault(station_id, record)

    coverage = {row.get("countrycode") for row in stations.values()} - {"", None}
    if len(stations) < 700 or len(coverage) < 50:
        raise ValueError("The downloaded catalog is too small to replace the bundled directory")
    ordered = sorted(stations.values(), key=lambda row: row["stationuuid"])
    content = "[\n" + ",\n".join(json.dumps(row, ensure_ascii=False, separators=(",", ":"))
                                  for row in ordered) + "\n]\n"
    temporary = OUTPUT.with_suffix(".json.tmp")
    temporary.write_text(content, encoding="utf-8", newline="\n")
    temporary.replace(OUTPUT)
    print(f"Saved {len(stations)} stations across {len(coverage)} countries or territories.")


if __name__ == "__main__":
    main()
