# Plan: export openEHR compositions alongside UK Core FHIR

Goal: for some encounter types, build an openEHR composition from the encounter's data.
Any record entry used in a composition is **not** emitted as a FHIR resource.

## Most of the grouping already exists

Synthea stores the health record by encounter. `HealthRecord.Encounter` already holds its
own `conditions`, `observations`, `procedures`, `medications`, `immunizations`, `reports`,
`careplans`, `devices` and `imagingStudies`. `FhirR4Ukc.convertToFHIR`
(`FhirR4Ukc.java:281`) just walks those lists. So there's no need to search for linked
data. The real work is:

1. deciding which items each composition takes, and
2. keeping the FHIR bundle consistent once those items are removed.

## Design

### 1. Decide which items go into compositions before building either output

Add an `OpenEhrUkc` class that runs first and returns:

- the compositions it built, and
- the set of record entries it used.

```java
public static class Result {
  public final List<JsonObject> compositions = new ArrayList<>();
  // identity set: HealthRecord.Entry doesn't override equals()
  public final Set<HealthRecord.Entry> consumed =
      Collections.newSetFromMap(new IdentityHashMap<>());
}

public static Result convert(Person person, long stopTime) {
  Result r = new Result();
  for (Encounter enc : person.record.encounters) {
    CompositionRule rule = rulesFor(enc);   // by EncounterType and/or SNOMED code
    if (rule == null) continue;
    r.compositions.add(rule.build(person, enc, r.consumed)); // rule adds what it uses
  }
  return r;
}
```

Put the per-encounter rules in a table keyed by `EncounterType` or encounter code. Each
rule maps an encounter to a template (for example, wellness visit → vital signs and lab
results) and says which lists it takes from.

### 2. Give the FHIR exporter a filter

Add an overload:

```java
convertToFHIR(Person person, long stopTime, Predicate<HealthRecord.Entry> include)
```

Keep the existing signature, calling the overload with `include = e -> true`. Add
`if (!include.test(x)) continue;` to each loop in `FhirR4Ukc.java` lines 281–380. This
works because both exporters handle the same Java objects.

### 3. Wire both outputs together in `Exporter.java:268`

There's already an `exporter.fhir.use_openehr` block, but at the moment it only writes a
second copy of the UK Core bundle to `fhir-openehr`. Both `use_openehr` and `use_uk_core`
are `true` in `synthea.properties`, so every run currently writes the same bundle twice.
Replace that block with:

```java
OpenEhrUkc.Result ehr = OpenEhrUkc.convert(person, stopTime);
// write each ehr.compositions entry to openehr/
Bundle bundle = FhirR4Ukc.convertToFHIR(person, stopTime, e -> !ehr.consumed.contains(e));
// write bundle to fhir-ukc/
```

## The tricky part: references to removed items

When an item is left out of the FHIR bundle, anything that points to it breaks. The
exporter builds these links using `entry.fullUrl`, which is only filled in when the
resource is actually emitted. If an item is skipped, its `fullUrl` stays `null`, and you
get `Reference(null)` without any error. The places to check are:

- **DiagnosticReport → Observation** (`FhirR4Ukc.java:1982`). A report shares the same
  `Observation` objects as `encounter.observations`, and each observation points back to
  its report through `observation.report` (`HealthRecord.java:1459`). Take or leave a
  report and its observations together. Never split them.
- **Claim items → conditions and procedures** (`encounterClaim`, around lines 1024–1048).
- **CarePlan and Goal "addresses" → Condition**, and `findConditionResourceByCode`
  (line 2950).
- **MedicationRequest reason → Condition.**

For each one, choose a rule: either drop the reference, or point it at the composition.
For example, emit a FHIR `DocumentReference` or `Composition` stub whose identifier is the
openEHR composition UID, so FHIR consumers can still find the data. The simplest safe rule
is to null-check `fullUrl` everywhere it's used.

## Other decisions

- **Keep the FHIR `Encounter`.** Claims, the care team and practitioners all hang off it,
  and it gives the composition something to point back to. Leave it in the bundle even
  when everything inside it is used.
- **Conditions and medications that span encounters.** These are only listed under the
  encounter where they started. If a composition needs "current problems", read them from
  the person's record at that point in time. Don't take ownership of them, or other
  encounters will lose them.
- **openEHR format.** Nothing openEHR-related is in `build.gradle` yet. The quickest route
  is to build the FLAT (simplified) JSON as maps and serialise it with Gson. For
  canonical RM JSON with validation, add the EHRbase openEHR SDK or Archie. Either way,
  pick the templates (OPTs) first, because the field paths come from them.
- **Start with vitals and labs.** For example, wellness encounters → observations with
  `category` `vital-signs` or `laboratory`, plus their reports. That's enough to prove the
  filtering and references work before adding more templates.

## First steps

1. Add the `include` filter overload to `FhirR4Ukc.convertToFHIR`.
2. Add `OpenEhrUkc` with the `Result` class and the rule table.
3. Implement one vitals/labs template.
4. Add null-checks on `fullUrl` where FHIR resources reference each other.
5. Replace the `use_openehr` block in `Exporter.java`.
