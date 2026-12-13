#!/usr/bin/env bash
##########################################################################
#
#  Validate Synthea's UK Core FHIR output with the HL7 FHIR Validator
#
#  Usage:  ./validate_ukcore.sh [options] [folder]
#          ./validate_ukcore.sh --help
#
#  Exit codes: 0 = no errors, 1 = validation errors, 2 = setup problem
#
##########################################################################
set -u

ROOT="$(cd "$(dirname "$0")" && pwd)"
IG="fhir.r4.ukcore.stu2#2.0.1"
INPUT="$ROOT/output/fhir-ukc"
REPORT_DIR="$ROOT/output/validation"
TX=""
SCT="uk"
UPDATE=0
ADVISOR=""
if [ -f "$ROOT/validate_ukcore_advisor.txt" ]; then ADVISOR="$ROOT/validate_ukcore_advisor.txt"; fi
VALIDATOR_JAR="${VALIDATOR_JAR:-$ROOT/lib/validator/validator_cli.jar}"
VALIDATOR_JAVA_OPTS="${VALIDATOR_JAVA_OPTS:--Xmx4g}"
VALIDATOR_URL="https://github.com/hapifhir/org.hl7.fhir.core/releases/latest/download/validator_cli.jar"

usage() {
  cat <<EOF
Validate Synthea's UK Core FHIR output with the HL7 FHIR Validator.

Usage: $(basename "$0") [options] [folder]

  folder              Folder to validate, searched recursively for .json files.
                      Default: output/fhir-ukc

Options:
  --no-tx             Skip terminology checks (SNOMED CT, dm+d, value sets).
                      Much faster, and works offline once packages are cached.
  --ig PACKAGE        UK Core package to validate against.
                      Default: fhir.r4.ukcore.stu2#2.0.1
  --tx URL            Terminology server. Default: the validator's own (tx.fhir.org)
  --sct EDITION       SNOMED CT edition for terminology checks. Default: uk
  --report-dir DIR    Where to write the reports. Default: output/validation
  --advisor FILE      Validator advisor file listing messages to hide.
                      Default: validate_ukcore_advisor.txt, if present
  --no-advisor        Don't hide any messages
  --update            Download the latest validator again
  -h, --help          Show this help

Environment:
  VALIDATOR_JAR       Path to validator_cli.jar. Default: lib/validator/validator_cli.jar
                      It is downloaded from GitHub on first use.
  VALIDATOR_JAVA_OPTS Java options for the validator. Default: -Xmx4g

Exit codes: 0 = no errors, 1 = validation errors, 2 = setup problem

Examples:
  $(basename "$0")
  $(basename "$0") --no-tx
  $(basename "$0") --ig fhir.r4.ukcore.stu3.currentbuild output/fhir-ukc
EOF
}

fail() { echo "ERROR: $*" >&2; exit 2; }

need_value() { [ $# -ge 2 ] && [ -n "$2" ] || fail "$1 needs a value. Run '$(basename "$0") --help' for usage."; }

while [ $# -gt 0 ]; do
  case "$1" in
    -h|--help) usage; exit 0 ;;
    --no-tx) TX="n/a"; shift ;;
    --update) UPDATE=1; shift ;;
    --ig) need_value "$@"; IG="$2"; shift 2 ;;
    --tx) need_value "$@"; TX="$2"; shift 2 ;;
    --sct) need_value "$@"; SCT="$2"; shift 2 ;;
    --report-dir) need_value "$@"; REPORT_DIR="$2"; shift 2 ;;
    --advisor) need_value "$@"; ADVISOR="$2"; shift 2 ;;
    --no-advisor) ADVISOR=""; shift ;;
    -*) fail "unknown option $1. Run '$(basename "$0") --help' for usage." ;;
    *) INPUT="$1"; shift ;;
  esac
done

# ---- Checks ---------------------------------------------------------------
command -v java >/dev/null 2>&1 || fail "java was not found on the PATH. Install Java 11 or newer."
[ -d "$INPUT" ] || fail "folder not found: $INPUT
Generate some patients first, e.g. ./run_synthea -p 10"
if [ -n "$ADVISOR" ]; then
  [ -f "$ADVISOR" ] || fail "advisor file not found: $ADVISOR"
  ADVISOR="$(cd "$(dirname "$ADVISOR")" && pwd)/$(basename "$ADVISOR")"
fi

# ---- Download the validator if needed -------------------------------------
if [ "$UPDATE" = 1 ]; then rm -f "$VALIDATOR_JAR"; fi
if [ ! -f "$VALIDATOR_JAR" ]; then
  echo "Downloading the HL7 FHIR Validator to $VALIDATOR_JAR"
  mkdir -p "$(dirname "$VALIDATOR_JAR")"
  if command -v curl >/dev/null 2>&1; then
    curl -fL --retry 3 -o "$VALIDATOR_JAR.part" "$VALIDATOR_URL"
  else
    wget -O "$VALIDATOR_JAR.part" "$VALIDATOR_URL"
  fi
  if [ $? -ne 0 ] || [ ! -s "$VALIDATOR_JAR.part" ]; then
    rm -f "$VALIDATOR_JAR.part"
    fail "could not download $VALIDATOR_URL
Download validator_cli.jar yourself and set VALIDATOR_JAR to its path."
  fi
  mv -f "$VALIDATOR_JAR.part" "$VALIDATOR_JAR"
fi

# ---- Build the validator's argument file ----------------------------------
# The list of files can be very long, so the arguments go in a file that java
# reads with @file. In these files "#" starts a comment and "\" is an escape
# character, so every value is quoted and backslashes and quotes are escaped.
mkdir -p "$REPORT_DIR" || fail "could not create $REPORT_DIR"
REPORT_DIR="$(cd "$REPORT_DIR" && pwd)"
ARGS="$REPORT_DIR/validator-args.txt"
HTML="$REPORT_DIR/ukcore-report.html"
JSON="$REPORT_DIR/ukcore-results.json"

quote() { local s="${1//\\/\\\\}"; s="${s//\"/\\\"}"; printf '"%s"\n' "$s"; }

{
  echo "-jar";          quote "$VALIDATOR_JAR"
  echo "-version";      quote "4.0.1"
  echo "-ig";           quote "$IG"
  echo "-html-output";  quote "$HTML"
  echo "-output";       quote "$JSON"
  if [ "$TX" = "n/a" ]; then
    echo "-tx"; quote "n/a"
  else
    if [ -n "$TX" ]; then echo "-tx"; quote "$TX"; fi
    echo "-sct"; quote "$SCT"
  fi
  if [ -n "$ADVISOR" ]; then echo "-advisor-file"; quote "$ADVISOR"; fi
} > "$ARGS"

FILES=0
while IFS= read -r -d '' f; do
  quote "$f" >> "$ARGS"
  FILES=$((FILES + 1))
done < <(find "$INPUT" -type f -name '*.json' -print0 | sort -z)
[ "$FILES" -gt 0 ] || fail "no .json files found under $INPUT"

# ---- Validate -------------------------------------------------------------
echo "Validating $FILES file(s) under $INPUT"
echo "  against $IG (FHIR 4.0.1)"
if [ "$TX" = "n/a" ]; then
  echo "  terminology checks: off"
else
  echo "  terminology checks: on, SNOMED CT edition $SCT"
fi
if [ -n "$ADVISOR" ]; then
  echo "  hiding the messages listed in $ADVISOR"
else
  echo "  showing all messages"
fi
echo

# shellcheck disable=SC2086  # VALIDATOR_JAVA_OPTS may hold several options
rm -f "$HTML" "$JSON"
java $VALIDATOR_JAVA_OPTS "@$ARGS"
RESULT=$?

echo
if [ ! -f "$JSON" ]; then
  fail "the validator stopped before validating anything (exit code $RESULT). See its messages above.
It needs internet access to packages.fhir.org the first time it loads a package."
fi
echo "HTML report: $HTML"
echo "JSON report: $JSON"
if [ "$RESULT" -eq 0 ]; then
  echo "RESULT: no errors found."
  exit 0
fi
echo "RESULT: validation errors found (validator exit code $RESULT). See the reports above."
exit 1
