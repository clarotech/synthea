# Synthea<sup>TM</sup> Patient Generator ![Build Status](https://github.com/synthetichealth/synthea/workflows/.github/workflows/ci-build-test.yml/badge.svg?branch=master) [![codecov](https://codecov.io/gh/synthetichealth/synthea/branch/master/graph/badge.svg)](https://codecov.io/gh/synthetichealth/synthea)

Synthea<sup>TM</sup> is a Synthetic Patient Population Simulator. The goal is to output synthetic, realistic (but not real), patient data and associated health records in a variety of formats.

Read our [wiki](https://github.com/synthetichealth/synthea/wiki) and [Frequently Asked Questions](https://github.com/synthetichealth/synthea/wiki/Frequently-Asked-Questions) for more information.

Currently, Synthea<sup>TM</sup> features include:
- Birth to Death Lifecycle
- Configuration-based statistics and demographics (defaults with Massachusetts Census data)
- Modular Rule System
  - Drop in [Generic Modules](https://github.com/synthetichealth/synthea/wiki/Generic-Module-Framework)
  - Custom Java rules modules for additional capabilities
- Primary Care Encounters, Emergency Room Encounters, and Symptom-Driven Encounters
- Conditions, Allergies, Medications, Vaccinations, Observations/Vitals, Labs, Procedures, CarePlans
- Formats
  - HL7 FHIR (R4)
  - Bulk FHIR in ndjson format (set `exporter.fhir.bulk_data = true` to activate)
- Rendering Rules and Disease Modules with Graphviz

## Developer Quick Start

These instructions are intended for those wishing to examine the Synthea source code, extend it or build the code locally. Those just wishing to run Synthea should follow the [Basic Setup and Running](https://github.com/synthetichealth/synthea/wiki/Basic-Setup-and-Running) instructions instead.

### Installation

**System Requirements:**
Synthea<sup>TM</sup> requires Java JDK 11 or newer. We strongly recommend using a Long-Term Support (LTS) release of Java, 11 or 17, as issues may occur with more recent non-LTS versions.

To clone the Synthea<sup>TM</sup> repo, then build and run the test suite:
```
git clone https://github.com/synthetichealth/synthea.git
cd synthea
./gradlew build check test
```

### Changing the default properties


The default properties file values can be found at `src/main/resources/synthea.properties`.
By default, synthea does not generate Bulk FHIR (ndjson). You'll need to
adjust this file to activate these features.  See the [wiki](https://github.com/synthetichealth/synthea/wiki)
for more details, or use our [guided customizer tool](https://synthetichealth.github.io/spt/#/customizer).



### Generate Synthetic Patients
Generating the population one at a time...
```
./run_synthea
```

Command-line arguments may be provided to specify a state, city, population size, or seed for randomization.
```
run_synthea [-s seed] [-p populationSize] [state [city]]
```

Full usage info can be printed by passing the `-h` option.
```
$ ./run_synthea -h

> Task :run
Usage: run_synthea [options] [state [city]]
Options: [-s seed]
         [-cs clinicianSeed]
         [-p populationSize]
         [-r referenceDate as YYYYMMDD]
         [-g gender]
         [-a minAge-maxAge]
         [-o overflowPopulation]
         [-c localConfigFilePath]
         [-d localModulesDirPath]
         [-i initialPopulationSnapshotPath]
         [-u updatedPopulationSnapshotPath]
         [-t updateTimePeriodInDays]
         [-f fixedRecordPath]
         [-k keepMatchingPatientsPath]
         [--config*=value]
          * any setting from src/main/resources/synthea.properties

Examples:
run_synthea Massachusetts
run_synthea Alaska Juneau
run_synthea -s 12345
run_synthea -p 1000
run_synthea -s 987 Washington Seattle
run_synthea -s 21 -p 100 Utah "Salt Lake City"
run_synthea -g M -a 60-65
run_synthea -p 10 --exporter.fhir.export=true
run_synthea --exporter.baseDirectory="./output_tx/" Texas
```

Some settings can be changed in `./src/main/resources/synthea.properties`.

Synthea<sup>TM</sup> will output patient records in FHIR format in `./output`.

### Validate the UK Core output

`validate_ukcore.bat` (Windows) and `validate_ukcore.sh` (macOS/Linux) check the files
in `output/fhir-ukc` against UK Core with the official
[HL7 FHIR Validator](https://confluence.hl7.org/spaces/FHIR/pages/35718580/Using+the+FHIR+Validator).
They're separate from `run.bat`, so run them after generating patients:

```
run.bat -p 10 -s 42
validate_ukcore.bat               # full check, including SNOMED CT / dm+d codes
validate_ukcore.bat --no-tx       # structure and profiles only: faster, no terminology server
validate_ukcore.bat --help        # all options
```

- Needs Java 11+ and internet access. The first run downloads `validator_cli.jar` to
  `lib/validator/` (git-ignored) and the UK Core package to the FHIR package cache
  (`~/.fhir/packages`). Use `--update` to fetch the latest validator.
- The default package is `fhir.r4.ukcore.stu2#2.0.1`. Pick another with `--ig`, for
  example `--ig fhir.r4.ukcore.stu3.currentbuild`.
- Resources are checked against the profiles in their `meta.profile` (plus the base
  FHIR R4 spec). Resources that still declare US Core profiles are checked against
  US Core, not UK Core, until the exporter is changed (see `todo.md`).
- Terminology checks use the UK edition of SNOMED CT on tx.fhir.org (`--sct uk`).
- Reports go to `output/validation/`: `ukcore-report.html` to read, and
  `ukcore-results.json` (OperationOutcomes) for tools. `run.bat` deletes them with the
  rest of `output/`, so use `--report-dir` to keep them.
- Messages listed in `validate_ukcore_advisor.txt` are hidden. It currently hides the
  "CodeSystem could not be found" warnings for dm+d vaccine codes and language codes,
  which the validator can't check, and the `dom-6` "should have narrative" best-practice
  warning, because Synthea doesn't generate narrative. Add a line to hide another message
  (the file explains the format), use `--advisor FILE` for a different file, or
  `--no-advisor` to see everything.
- Exit code 0 means no errors (warnings and hints are allowed), 1 means validation
  errors, 2 means a setup problem such as no Java or no network. You can use this in CI.

### Synthea<sup>TM</sup> GraphViz
Generate graphical visualizations of Synthea<sup>TM</sup> rules and modules.
```
./gradlew graphviz
```

### Concepts and Attributes
Generate a list of concepts (used in the records) or attributes (variables on each patient).
```
./gradlew concepts
./gradlew attributes
```

# License

Copyright 2017-2025 The MITRE Corporation

Licensed under the Apache License, Version 2.0 (the "License");
you may not use this file except in compliance with the License.
You may obtain a copy of the License at

    http://www.apache.org/licenses/LICENSE-2.0

Unless required by applicable law or agreed to in writing, software
distributed under the License is distributed on an "AS IS" BASIS,
WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
See the License for the specific language governing permissions and
limitations under the License.
