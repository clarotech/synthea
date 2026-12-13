"""Generate uk_life_table.csv from the ONS National Life Tables for England.

Source: ONS "National life tables: England" reference tables
https://www.ons.gov.uk/peoplepopulationandcommunity/birthsdeathsandmarriages/lifeexpectancies/datasets/nationallifetablesenglandreferencetables
Download the .xlsx (e.g. nlte198020233.xlsx, the 2023-2025 edition) and pass its path.

Each sheet is a three-year period (e.g. "2023-2025") holding a males table and a females table
side by side, by single year of age 0-100. This script takes qx, the probability that a person
aged exactly x dies before age x+1, for both sexes and writes:

    age,male_qx,female_qx

LifecycleModule uses it for death by natural causes. The script reads the workbook's XML
directly, so it needs no third-party packages.

Usage (from the repo root):
    python scripts/uk/make_uk_life_table.py <nlte.xlsx> src/main/resources/uk_life_table.csv [sheet]

The sheet defaults to the latest period in the workbook.
"""
import re
import sys
import zipfile
import xml.etree.ElementTree as ET

NS = {"m": "http://schemas.openxmlformats.org/spreadsheetml/2006/main",
      "r": "http://schemas.openxmlformats.org/officeDocument/2006/relationships"}


def column_index(ref):
    n = 0
    for ch in re.match(r"[A-Z]+", ref).group(0):
        n = n * 26 + ord(ch) - 64
    return n - 1


def read_sheets(path):
    """Return the workbook's sheet names and a function that reads a sheet as rows of strings."""
    z = zipfile.ZipFile(path)
    shared = []
    if "xl/sharedStrings.xml" in z.namelist():
        for si in ET.fromstring(z.read("xl/sharedStrings.xml")).findall("m:si", NS):
            shared.append("".join(t.text or "" for t in si.iter("{%s}t" % NS["m"])))
    workbook = ET.fromstring(z.read("xl/workbook.xml"))
    rels = {r.get("Id"): r.get("Target")
            for r in ET.fromstring(z.read("xl/_rels/workbook.xml.rels"))}
    sheets = {s.get("name"): rels[s.get("{%s}id" % NS["r"])]
              for s in workbook.find("m:sheets", NS)}

    def rows(name):
        target = sheets[name].lstrip("/")
        if not target.startswith("xl/"):
            target = "xl/" + target
        for row in ET.fromstring(z.read(target)).iter("{%s}row" % NS["m"]):
            cells = {}
            for c in row.findall("m:c", NS):
                v = c.find("m:v", NS)
                if c.get("t") == "s" and v is not None:
                    value = shared[int(v.text)]
                elif c.get("t") == "inlineStr":
                    value = "".join(x.text or "" for x in c.iter("{%s}t" % NS["m"]))
                else:
                    value = v.text if v is not None else ""
                cells[column_index(c.get("r"))] = value.strip()
            width = max(cells) + 1 if cells else 0
            yield [cells.get(j, "") for j in range(width)]

    return list(sheets), rows


def life_table(rows):
    """Return {age: (male_qx, female_qx)} from a period sheet."""
    rows = iter(rows)
    for header in rows:
        if header.count("age") == 2 and header.count("qx") == 2:
            break
    else:
        raise SystemExit("no males/females header row with age and qx columns found")
    male_age, female_age = [i for i, h in enumerate(header) if h == "age"]
    male_qx, female_qx = [i for i, h in enumerate(header) if h == "qx"]

    table = {}
    for row in rows:
        if len(row) <= female_qx or not row[male_age].isdigit():
            continue
        age = int(row[male_age])
        if int(row[female_age]) != age:
            raise SystemExit(f"male and female ages differ on a row: {row}")
        table[age] = (float(row[male_qx]), float(row[female_qx]))
    return table


def main(xlsx_path, out_path, sheet=None):
    names, rows = read_sheets(xlsx_path)
    periods = sorted(n for n in names if re.fullmatch(r"\d{4}-\d{4}", n))
    sheet = sheet or periods[-1]
    table = life_table(rows(sheet))
    ages = sorted(table)
    if ages != list(range(ages[0], ages[-1] + 1)) or ages[0] != 0:
        raise SystemExit(f"ages are not a complete run from 0: {ages[0]}..{ages[-1]}")
    for age, (m, f) in table.items():
        if not (0 < m < 1 and 0 < f < 1):
            raise SystemExit(f"qx out of range at age {age}: {m}, {f}")

    with open(out_path, "w", encoding="utf-8", newline="\n") as out:
        out.write("age,male_qx,female_qx\n")
        for age in ages:
            m, f = table[age]
            out.write(f"{age},{m!r},{f!r}\n")
    print(f"wrote ages {ages[0]}-{ages[-1]} from sheet {sheet}")


if __name__ == "__main__":
    main(*sys.argv[1:4])
