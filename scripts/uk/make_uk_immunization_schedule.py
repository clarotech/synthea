"""Generate immunization_schedule.json for the UK routine immunisation programme.

Each entry has a dm+d vaccine code (AMP where dm+d has one), a SNOMED vaccination procedure
(exported as Extension-UKCore-VaccinationProcedure), a SNOMED route of administration (which
also decides the body site), the ages in months for each dose and the year it started. "changes" record later product, procedure and schedule changes; see
org.mitre.synthea.modules.Immunizations for the format.

Code displays are fetched from the SNOMED CT UK Edition (which includes dm+d) on the public
terminology server tx.fhir.org, so this script needs network access. Each code is checked to be
active, and each procedure to be in the UKCore-VaccinationProcedure value set
(<<127785005 OR <<713404003 OR <<1066171000000108). Rerunning it unchanged reproduces the
committed file unless a newer UK Edition has changed a display.

Usage (from the repo root):
    python scripts/uk/make_uk_immunization_schedule.py src/main/resources/immunization_schedule.json
"""
import json
import sys
import urllib.parse
import urllib.request

UK = "http://snomed.info/sct/83821000000107"
TX = "https://tx.fhir.org/r4/"
PROC_ECL = "<<127785005 OR <<713404003 OR <<1066171000000108"


def call(path, params):
    url = TX + path + "?" + urllib.parse.urlencode(params)
    req = urllib.request.Request(url, headers={"Accept": "application/fhir+json",
                                               "User-Agent": "fhir-client"})
    return json.load(urllib.request.urlopen(req, timeout=90))


_cache = {}


def display(code):
    if code not in _cache:
        d = call("CodeSystem/$lookup", {"system": "http://snomed.info/sct", "version": UK,
                                        "code": code, "property": "inactive",
                                        "displayLanguage": "en-GB"})
        params = d["parameter"]
        name = next(p["valueString"] for p in params if p["name"] == "display")
        for p in params:
            if p["name"] == "property" and p["part"][0]["valueCode"] == "inactive":
                assert p["part"][1].get("valueBoolean") is False, (code, "inactive")
        _cache[code] = name
    return _cache[code]


def in_procedure_valueset(code):
    d = call("ValueSet/$validate-code", {
        "url": "http://snomed.info/sct?fhir_vs=ecl/" + PROC_ECL,
        "system": "http://snomed.info/sct", "code": code,
        "system-version": "http://snomed.info/sct|" + UK})
    return next(p["valueBoolean"] for p in d["parameter"] if p["name"] == "result")


def vaccine(code):
    return {"system": "https://dmd.nhs.uk", "code": code, "display": display(code)}


def procedure(code):
    assert in_procedure_valueset(code), (code, "not in UKCore-VaccinationProcedure")
    return {"system": "http://snomed.info/sct", "code": code, "display": display(code)}


# SNOMED routes of administration, with the displays used by the UK Core route value set.
ROUTES = {
    "intramuscular": ("78421000", "Intramuscular"),
    "subcutaneous": ("34206005", "Subcutaneous"),
    "intradermal": ("372464004", "Intradermal"),
    "oral": ("26643006", "Oral"),
    "nasal": ("46713006", "Nasal"),
}


def route(name):
    code, name_display = ROUTES[name]
    return {"system": "http://snomed.info/sct", "code": code, "display": name_display}


def every_year(from_age, to_age):
    return [12 * a for a in range(from_age, to_age + 1)]


def schedule():
    s = {}

    s["dtp_infant"] = {
        "remark": "Infant primary course. Whole-cell DTP/Hib from 1992 (Hib added October 1992); "
                  "5-in-1 DTaP/IPV/Hib from 2004; 6-in-1 (adds hepatitis B) from August 2017; a "
                  "fourth 6-in-1 dose at 18 months from January 2026, replacing the Hib/MenC "
                  "booster. Earlier whole-cell DTP products are not in dm+d.",
        "code": vaccine("4689111000001105"),        # Act-HIB DTP
        "procedure": procedure("787436003"),
        "route": route("intramuscular"),
        "at_months": [2, 3, 4],
        "first_available": 1992,
        "changes": [
            {"from": 2004, "code": vaccine("8088811000001100"),   # Pediacel
             "procedure": procedure("312870000")},
            {"from": 2017, "code": vaccine("34765811000001105"),  # Infanrix Hexa
             "procedure": procedure("1162640003")},
            {"from": 2026, "born_from": 2024, "at_months": [2, 3, 4, 18]},
        ],
    }
    s["polio_oral"] = {
        "remark": "Oral polio vaccine: infant course, pre-school and school-leaving boosters. "
                  "Replaced by inactivated polio in combined vaccines in 2004.",
        "code": vaccine("4853711000001108"),        # OPV (GSK)
        "procedure": procedure("72093006"),
        "route": route("oral"),
        "at_months": [3, 5, 10, 54, 180],
        "first_available": 1962,
        "changes": [
            {"from": 1990, "at_months": [2, 3, 4, 48, 180]},
            {"from": 2004, "at_months": []},
        ],
    }
    s["bcg"] = {
        "remark": "Schools BCG programme at about 13 years, stopped in 2005 in favour of "
                  "targeted neonatal BCG (not modelled).",
        "code": vaccine("37240111000001101"),       # BCG Vaccine AJV
        "procedure": procedure("42284007"),
        "route": route("intradermal"),
        "at_months": [156],
        "first_available": 1953,
        "changes": [{"from": 2005, "at_months": []}],
    }
    s["measles"] = {
        "remark": "Single measles vaccine from 1968, replaced by MMR in 1988. No branded product "
                  "is in dm+d, so this uses the generic (VMP) code.",
        "code": vaccine("39718311000001108"),
        "procedure": procedure("47435007"),
        "route": route("subcutaneous"),
        "at_months": [13],
        "first_available": 1968,
        "changes": [{"from": 1988, "at_months": []}],
    }
    s["mmr"] = {
        "remark": "MMR from 1988; second dose at 3 years 4 months from 1996; MMRV (adds "
                  "varicella) at 12 and 18 months from January 2026.",
        "code": vaccine("4830211000001107"),        # M-M-R II
        "procedure": procedure("38598009"),
        "route": route("subcutaneous"),
        "at_months": [13],
        "first_available": 1988,
        "changes": [
            {"from": 1996, "at_months": [13, 40]},
            {"from": 2026, "born_from": 2025,
             "code": vaccine("45525711000001102"),            # Priorix Tetra
             "procedure": procedure("432636005"), "at_months": [12, 18]},
        ],
    }
    s["menc"] = {
        "remark": "Meningococcal C conjugate from November 1999; doses reduced in 2006 and 2013; "
                  "infant dose stopped in July 2016.",
        "code": vaccine("4793211000001106"),        # NeisVac-C
        "procedure": procedure("719596001"),
        "route": route("intramuscular"),
        "at_months": [2, 3, 4],
        "first_available": 1999,
        "changes": [
            {"from": 2006, "at_months": [3, 4]},
            {"from": 2013, "at_months": [3]},
            {"from": 2016, "at_months": []},
        ],
    }
    s["hib_menc"] = {
        "remark": "Hib/MenC booster at 1 year from 2006. Stopped for children born on or after "
                  "1 July 2024, who get a fourth 6-in-1 dose at 18 months instead.",
        "code": vaccine("9903711000001109"),        # Menitorix
        "procedure": procedure("428975001"),
        "route": route("intramuscular"),
        "at_months": [12],
        "first_available": 2006,
        "changes": [{"from": 2025, "at_months": []}],
    }
    s["pcv"] = {
        "remark": "Pneumococcal conjugate from September 2006 (PCV7); PCV13 from 2010; 1+1 "
                  "schedule from 2020; first dose moved to 16 weeks in July 2025.",
        "code": vaccine("10231211000001106"),       # Prevenar
        "procedure": procedure("1119368005"),
        "route": route("intramuscular"),
        "at_months": [2, 4, 13],
        "first_available": 2006,
        "changes": [
            {"from": 2010, "code": vaccine("16649411000001104"),  # Prevenar 13
             "procedure": procedure("1296904008")},
            {"from": 2020, "at_months": [3, 12]},
            {"from": 2025, "at_months": [4, 12]},
        ],
    }
    s["rotavirus"] = {
        "remark": "Rotavirus from July 2013 at 8 and 12 weeks. Not given after 24 weeks of age, "
                  "so there is no catch-up for older children.",
        "code": vaccine("34609911000001106"),       # Rotarix tube
        "procedure": procedure("415354003"),
        "route": route("oral"),
        "at_months": [2, 3],
        "max_age_months": 5,
        "first_available": 2013,
    }
    s["menb"] = {
        "remark": "Meningococcal B from September 2015; second dose moved from 16 to 12 weeks in "
                  "July 2025.",
        "code": vaccine("23584211000001109"),       # Bexsero
        "procedure": procedure("720537002"),
        "route": route("intramuscular"),
        "at_months": [2, 4, 12],
        "first_available": 2015,
        "changes": [{"from": 2025, "at_months": [2, 3, 12]}],
    }
    s["preschool_booster"] = {
        "remark": "Pre-school booster (dTaP/IPV, 4-in-1) at 3 years 4 months from 2004. The "
                  "earlier child-strength DT booster is not in dm+d.",
        "code": vaccine("8882411000001103"),        # Repevax
        "procedure": procedure("868273007"),
        "route": route("intramuscular"),
        "at_months": [40],
        "first_available": 2004,
    }
    s["teen_booster"] = {
        "remark": "School-leaving Td from 1994; Td/IPV (3-in-1) at 14 years from 2004.",
        "code": vaccine("2984011000001101"),        # Diftavax
        "procedure": procedure("73152006"),
        "route": route("intramuscular"),
        "at_months": [180],
        "first_available": 1994,
        "changes": [
            {"from": 2004, "code": vaccine("7374311000001101"),   # Revaxis
             "procedure": procedure("866186002"), "at_months": [168]},
        ],
    }
    s["menacwy"] = {
        "remark": "MenACWY at 14 years from August 2015.",
        "code": vaccine("20517811000001104"),       # Nimenrix
        "procedure": procedure("871874000"),
        "route": route("intramuscular"),
        "at_months": [168],
        "first_available": 2015,
    }
    s["hpv"] = {
        "remark": "HPV in Year 8 (about 12.5 years). Girls only from 2008 to 2019; Cervarix until "
                  "2012, then Gardasil, then Gardasil 9 from 2022; 3 doses, 2 from 2014, 1 from "
                  "September 2023.",
        "code": vaccine("12238911000001100"),       # Cervarix
        "procedure": procedure("717953009"),
        "route": route("intramuscular"),
        "at_months": [150, 151, 156],
        "first_available": 2008,
        "sex": "F",
        "changes": [
            {"from": 2012, "code": vaccine("10880211000001104"),  # Gardasil
             "procedure": procedure("734152003")},
            {"from": 2014, "at_months": [150, 156]},
            {"from": 2019, "sex": "any"},
            {"from": 2022, "code": vaccine("33493111000001108"),  # Gardasil 9
             "procedure": procedure("1209198003")},
            {"from": 2023, "at_months": [150]},
        ],
    }
    s["flu_child"] = {
        "remark": "Annual nasal (live attenuated) flu vaccine for children from 2 years, from "
                  "2013; modelled up to 15 years. Fluenz Tetra, then trivalent Fluenz from 2024.",
        "code": vaccine("27114211000001105"),       # Fluenz Tetra
        "procedure": procedure("787016008"),
        "route": route("nasal"),
        "at_months": every_year(2, 15),
        "max_age_months": 191,
        "first_available": 2013,
        "changes": [
            {"from": 2024, "code": vaccine("43208811000001106")},  # Fluenz (trivalent)
        ],
    }
    s["flu_adult"] = {
        "remark": "Annual flu vaccine from 65 years, from 2000. At-risk groups under 65 are not "
                  "modelled.",
        "code": vaccine("11278411000001109"),       # Influenza split virion (Pfizer)
        "procedure": procedure("86198006"),
        "route": route("intramuscular"),
        "at_months": every_year(65, 105),
        "first_available": 2000,
    }
    s["ppv23"] = {
        "remark": "Pneumococcal polysaccharide vaccine at 65 years from 2003.",
        "code": vaccine("36461211000001108"),       # Pneumovax 23
        "procedure": procedure("1119367000"),
        "route": route("intramuscular"),
        "at_months": [780],
        "first_available": 2003,
    }
    s["shingles"] = {
        "remark": "Shingles: Zostavax at 70 years from September 2013; Shingrix (2 doses) from "
                  "65 years from September 2023.",
        "code": vaccine("20110511000001107"),       # Zostavax
        "procedure": procedure("722215002"),
        "route": route("subcutaneous"),
        "at_months": [840],
        "first_available": 2013,
        "changes": [
            {"from": 2023, "code": vaccine("39655511000001105"),  # Shingrix
             "procedure": procedure("1389147007"), "route": route("intramuscular"),
             "at_months": [780, 786]},
        ],
    }
    s["rsv"] = {
        "remark": "RSV vaccine at 75 years from September 2024.",
        "code": vaccine("42605811000001109"),       # Abrysvo
        "procedure": procedure("1303503001"),
        "route": route("intramuscular"),
        "at_months": [900],
        "first_available": 2024,
    }
    return s


def main(out_path):
    s = schedule()
    with open(out_path, "w", encoding="utf-8", newline="\n") as f:
        f.write(json.dumps(s, indent=2, ensure_ascii=False) + "\n")
    print(f"wrote {len(s)} entries; {len(_cache)} codes checked")


if __name__ == "__main__":
    main(sys.argv[1])
