#!/usr/bin/env python3
"""
GeoNames import tool — Wave 30 / Spec 022.

Downloads cities15000.zip + countryInfo.txt + admin1CodesASCII.txt from
GeoNames.org and emits Liquibase-compatible CSVs to the given --out-dir.

Output CSVs (no header row — Liquibase loadData reads positionally):
  countries.csv     : iso2, iso3, name, continent, currency_code, phone_prefix
  admin1.csv        : country_iso2, code, name, ascii_name, geonames_id
  cities15000.csv   : geonames_id, country_iso2, admin1_code, name, ascii_name,
                      population, latitude, longitude

License: source data is © GeoNames, CC BY 4.0
(https://creativecommons.org/licenses/by/4.0/) — attribution required.
See ../tooling/GEONAMES-LICENSE.txt.

Usage:
    python3 tooling/geonames-import.py \
        --out-dir src/sboot/src/main/resources/db/data/geo/

    # force re-download even when local zips are cached:
    python3 tooling/geonames-import.py --out-dir <...> --force

Idempotent: caches downloaded zips in /tmp/geonames-cache/ and skips
download when the cache hits unless --force is set.

Stdlib only: urllib, zipfile, csv, argparse, pathlib. No external pip deps.
"""

from __future__ import annotations

import argparse
import csv
import io
import sys
import urllib.request
import zipfile
from pathlib import Path

GEONAMES_BASE = "https://download.geonames.org/export/dump"
CACHE_DIR = Path("/tmp/geonames-cache")

ASSETS = {
    "cities15000.zip": f"{GEONAMES_BASE}/cities15000.zip",
    "countryInfo.txt": f"{GEONAMES_BASE}/countryInfo.txt",
    "admin1CodesASCII.txt": f"{GEONAMES_BASE}/admin1CodesASCII.txt",
}


def fetch(name: str, url: str, force: bool) -> bytes:
    CACHE_DIR.mkdir(parents=True, exist_ok=True)
    cache_path = CACHE_DIR / name
    if cache_path.exists() and not force:
        print(f"[cache] {name} ({cache_path.stat().st_size} bytes)")
        return cache_path.read_bytes()
    print(f"[fetch] {url}")
    req = urllib.request.Request(url, headers={"User-Agent": "interviewme-geonames-importer/1.0"})
    with urllib.request.urlopen(req, timeout=60) as resp:
        data = resp.read()
    cache_path.write_bytes(data)
    print(f"[cache] wrote {cache_path} ({len(data)} bytes)")
    return data


def parse_country_info(raw: bytes) -> list[list[str]]:
    """countryInfo.txt is TSV with comments starting with '#'.

    Columns (positional): ISO, ISO3, ISO-Numeric, fips, Country, Capital,
    Area(in sq km), Population, Continent, tld, CurrencyCode, CurrencyName,
    Phone, Postal Code Format, Postal Code Regex, Languages, geonameid,
    neighbours, EquivalentFipsCode.

    We emit: iso2, iso3, name, continent, currency_code, phone_prefix.
    """
    rows: list[list[str]] = []
    for line in raw.decode("utf-8").splitlines():
        if not line or line.startswith("#"):
            continue
        parts = line.split("\t")
        if len(parts) < 13:
            continue
        iso2, iso3, _isoNum, _fips, name, _cap, _area, _pop, continent, _tld, currency, _curName, phone = parts[:13]
        if not iso2:
            continue
        rows.append([iso2, iso3, name, continent or "", currency or "", phone or ""])
    return rows


def parse_admin1(raw: bytes) -> list[list[str]]:
    """admin1CodesASCII.txt — TSV: code(=COUNTRY.code), name, ascii_name, geonameid.

    We split the COUNTRY.code prefix off and emit:
    country_iso2, code, name, ascii_name, geonames_id.
    """
    rows: list[list[str]] = []
    for line in raw.decode("utf-8").splitlines():
        if not line or line.startswith("#"):
            continue
        parts = line.split("\t")
        if len(parts) < 4:
            continue
        full_code, name, ascii_name, geonames_id = parts[:4]
        if "." not in full_code:
            continue
        country_iso2, code = full_code.split(".", 1)
        rows.append([country_iso2, code, name, ascii_name, geonames_id])
    return rows


def parse_cities15000(zip_bytes: bytes) -> list[list[str]]:
    """cities15000.txt is TSV inside cities15000.zip.

    Columns (positional): geonameid, name, asciiname, alternatenames, latitude,
    longitude, feature class, feature code, country code, cc2, admin1 code,
    admin2 code, admin3 code, admin4 code, population, elevation, dem,
    timezone, modification date.

    We emit: geonames_id, country_iso2, admin1_code, name, ascii_name,
    population, latitude, longitude.

    Filter: feature_class='P' (populated places) — should match all rows
    in cities15000 by definition, but defensive.
    """
    rows: list[list[str]] = []
    with zipfile.ZipFile(io.BytesIO(zip_bytes)) as zf:
        with zf.open("cities15000.txt") as f:
            for line in io.TextIOWrapper(f, encoding="utf-8"):
                parts = line.rstrip("\n").split("\t")
                if len(parts) < 15:
                    continue
                geonames_id = parts[0]
                name = parts[1]
                ascii_name = parts[2]
                lat = parts[4]
                lng = parts[5]
                feat_class = parts[6]
                country = parts[8]
                admin1 = parts[10]
                pop = parts[14]
                if feat_class != "P":
                    continue
                if not country:
                    continue
                rows.append([geonames_id, country, admin1 or "", name, ascii_name, pop or "0", lat or "", lng or ""])
    return rows


def write_csv(path: Path, rows: list[list[str]]) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    with path.open("w", encoding="utf-8", newline="") as f:
        w = csv.writer(f, quoting=csv.QUOTE_ALL)
        for r in rows:
            w.writerow(r)
    print(f"[write] {path} — {len(rows)} rows ({path.stat().st_size} bytes)")


def main(argv: list[str]) -> int:
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--out-dir", required=True, help="Target directory for CSVs (e.g. src/sboot/src/main/resources/db/data/geo/)")
    ap.add_argument("--force", action="store_true", help="Re-download even if cached")
    ns = ap.parse_args(argv)

    out_dir = Path(ns.out_dir)
    out_dir.mkdir(parents=True, exist_ok=True)

    countries_raw = fetch("countryInfo.txt", ASSETS["countryInfo.txt"], ns.force)
    admin1_raw = fetch("admin1CodesASCII.txt", ASSETS["admin1CodesASCII.txt"], ns.force)
    cities_raw = fetch("cities15000.zip", ASSETS["cities15000.zip"], ns.force)

    countries = parse_country_info(countries_raw)
    admin1 = parse_admin1(admin1_raw)
    cities = parse_cities15000(cities_raw)

    write_csv(out_dir / "countries.csv", countries)
    write_csv(out_dir / "admin1.csv", admin1)
    write_csv(out_dir / "cities15000.csv", cities)

    sao_paulo_seen = any(r[3] == "São Paulo" and r[1] == "BR" for r in cities)
    print(f"[verify] São Paulo, BR present in cities: {sao_paulo_seen}")

    print("[done]")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
