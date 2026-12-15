#!/usr/bin/env python3
"""Regenerate app/src/main/assets/plmn.json from Wikipedia's mobile network code lists.

The output is committed, so a build never reaches the network and the same source always gives the
same APK. Rerun this when a carrier the app shows as a bare number has appeared on Wikipedia.

The data is © Wikipedia contributors under CC BY-SA 4.0; the JSON carries that notice itself.
"""

import datetime
from collections import Counter
import json
import pathlib
import re
import sys
import urllib.parse
import urllib.request

PAGES = [
    "Mobile network codes in ITU region 2xx (Europe)",
    "Mobile network codes in ITU region 3xx (North America)",
    "Mobile network codes in ITU region 4xx (Asia)",
    "Mobile network codes in ITU region 5xx (Oceania)",
    "Mobile network codes in ITU region 6xx (Africa)",
    "Mobile network codes in ITU region 7xx (South America)",
]
OUT = pathlib.Path(__file__).resolve().parent.parent / "app/src/main/assets/plmn.json"
USER_AGENT = "CellScope-plmn-table/1.0 (https://github.com/satotek/cellscope)"

# "==== [[Japan]] – JP ====": the ISO code after the dash, once the heading is cleaned, is what the
# app needs. Anchored at the end so a dash inside a country's name cannot be taken for it. Shared
# numbering lists several ("AU/CC/CX"); the first is the main country.
HEADING = re.compile(r"^=+\s*(.*?)\s*=+\s*$")
ISO = re.compile(r"[–—-]\s*([A-Z]{2})(?:\s*/\s*[A-Z]{2})*\s*$")


def page_url(title: str) -> str:
    return "https://en.wikipedia.org/wiki/" + urllib.parse.quote(title.replace(" ", "_"))


def fetch(title: str) -> str:
    url = "https://en.wikipedia.org/w/index.php?" + urllib.parse.urlencode({"title": title, "action": "raw"})
    req = urllib.request.Request(url, headers={"User-Agent": USER_AGENT})
    with urllib.request.urlopen(req, timeout=60) as r:
        return r.read().decode("utf-8")


def clean(cell: str) -> str:
    s = re.sub(r"<ref[^>]*/>", "", cell)
    s = re.sub(r"<ref[^>]*>.*?</ref>", "", s, flags=re.S)
    s = re.sub(r"<[^>]+>", "", s)
    # Templates nest ({{a|{{b}}}}); strip innermost first until none are left.
    while True:
        stripped = re.sub(r"\{\{[^{}]*\}\}", "", s)
        if stripped == s:
            break
        s = stripped
    s = re.sub(r"\[\[(?:[^|\]]*\|)?([^\]]*)\]\]", r"\1", s)
    s = re.sub(r"\[https?://\S+\s+([^\]]*)\]", r"\1", s)
    s = re.sub(r"\[https?://\S+\]", "", s)
    s = s.replace("'''", "").replace("''", "").replace("&nbsp;", " ")
    # Cell-level attributes such as 'style="…" | value'.
    if "|" in s:
        s = s.split("|")[-1]
    return re.sub(r"\s+", " ", s).strip()


def heading_iso(line: str) -> str | None:
    m = HEADING.match(line)
    if not m:
        return None
    found = ISO.search(clean(m.group(1)))
    return found.group(1) if found else ""


def rows(text: str):
    """Yields (iso, mcc, mnc, brand, operator, status) for every table row on a page.

    Read line by line with the table state kept, so a heading between two tables only takes effect
    once the row before it is complete: the last row of a country keeps that country's code.
    """
    iso = ""
    in_table = False
    cells: list[str] | None = None

    def finish():
        nonlocal cells
        row, cells = cells, None
        if not row:
            return None
        row = [clean(c) for c in row]
        if len(row) < 5 or not re.fullmatch(r"\d{3}", row[0]) or not re.fullmatch(r"\d{2,3}", row[1]):
            return None
        return iso, row[0], row[1], row[2], row[3], row[4]

    for line in text.splitlines():
        stripped = line.strip()
        heading = heading_iso(stripped)
        if heading is not None or stripped.startswith("{|") or stripped.startswith("|}") or stripped.startswith("|-"):
            done = finish()
            if done:
                yield done
            if heading is not None:
                iso = heading
            elif stripped.startswith("{|"):
                in_table = True
            elif stripped.startswith("|}"):
                in_table = False
            else:
                cells = []
            continue
        if not in_table or cells is None:
            continue
        if stripped.startswith("!"):
            # Header row; never data.
            cells = None
        elif stripped.startswith("|"):
            # removeprefix, not lstrip: "|| x" is an empty first cell, not a missing one.
            cells.extend(stripped.removeprefix("|").split("||"))
        elif cells:
            # A cell's text continued on the next line.
            cells[-1] += " " + stripped
    done = finish()
    if done:
        yield done


def main() -> int:
    candidates = {}
    for title in PAGES:
        for iso, mcc, mnc, brand, operator, status in rows(fetch(title)):
            if status.lower().startswith("not operational") or status.lower() == "returned spare":
                continue
            name = brand or operator
            if not name:
                continue
            candidates.setdefault((mcc, mnc), []).append((iso or "", name))
    # Territories repeat their parent's codes (310-260 is listed under Puerto Rico and the US Virgin
    # Islands as well as the US). The country that holds most of an MCC is the one to name.
    home = {}
    for (mcc, _), entries in candidates.items():
        for iso, _ in entries:
            if iso:
                home.setdefault(mcc, Counter())[iso] += 1
    table = {}
    for (mcc, mnc), entries in candidates.items():
        top = home[mcc].most_common(1)[0][0] if mcc in home else ""
        table[mcc + mnc] = list(next((e for e in entries if e[0] == top), entries[0]))
    if len(table) < 1000:
        print(f"only {len(table)} entries parsed; the page layout has probably changed", file=sys.stderr)
        return 1
    doc = {
        "source": "Wikipedia, \"Mobile network codes in ITU region 2xx–7xx\"",
        "sources": [page_url(t) for t in PAGES],
        "changes": "Extracted MCC, MNC, country and brand (operator where no brand is given) from the tables; "
        "dropped codes not in operation; one country kept per code.",
        "license": "CC BY-SA 4.0 (https://creativecommons.org/licenses/by-sa/4.0/)",
        "copyright": "© Wikipedia contributors",
        "retrieved": datetime.date.today().isoformat(),
        "plmn": dict(sorted(table.items())),
    }
    OUT.write_text(json.dumps(doc, ensure_ascii=False, separators=(",", ":")) + "\n", encoding="utf-8")
    print(f"{len(table)} PLMNs -> {OUT}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
