package org.mitre.synthea.modules;

import com.google.gson.Gson;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Predicate;
import java.util.stream.Stream;

import org.mitre.synthea.helpers.Attributes;
import org.mitre.synthea.helpers.Attributes.Inventory;
import org.mitre.synthea.helpers.Utilities;
import org.mitre.synthea.world.agents.Person;
import org.mitre.synthea.world.concepts.HealthRecord;
import org.mitre.synthea.world.concepts.HealthRecord.Code;

/**
 * This is a complete, but fairly simplistic approach to synthesizing immunizations. It is encounter
 * driven; whenever an encounter occurs, the doctor checks for due immunizations and gives them. In
 * at least one case (HPV) this means that the immunization schedule isn't strictly followed since
 * the encounter schedule doesn't match the immunization schedule (e.g., 11yrs, 11yrs2mo, 11yrs6mo)
 * -- but in most cases they do line up. This module also assumes perfect doctors and compliant
 * patients. Every patient eventually receives every recommended immunization (unless they die
 * first). This module also does not implement any deviations or contraindications based on patient
 * conditions.
 *
 * <p>Each entry in immunization_schedule.json has a vaccine {@code code} (dm+d), an optional
 * SNOMED {@code procedure}, the {@code at_months} ages for each dose, an optional
 * {@code first_available} year, an optional {@code sex} ("M" or "F"; "any" or absent means
 * everyone), an optional {@code max_age_months}, past which no catch-up doses are given, and an
 * optional SNOMED {@code route} of administration, from which the body site is chosen (see
 * {@link #bodySite}).
 * An entry can also have {@code changes}: a list of overrides, each with a
 * {@code from} year, that apply from that year onwards in order. A change can swap the product
 * or procedure, change the ages, restrict or lift the sex, or stop the vaccine with an empty
 * {@code at_months}. A change with a {@code born_from} year applies only to people born in or
 * after that year. Doses given before a change still count towards the course.</p>
 */
public class Immunizations {
  /**
   * The key used to identify immunizations in the system.
   */
  public static final String IMMUNIZATIONS = "immunizations";

  @SuppressWarnings({ "unchecked", "rawtypes" })
  private static final Map<String, Map> immunizationSchedule = loadImmunizationSchedule();

  @SuppressWarnings("rawtypes")
  private static Map loadImmunizationSchedule() {
    String filename = "immunization_schedule.json";
    try {
      String json = Utilities.readResource(filename);
      Gson g = new Gson();
      return g.fromJson(json, HashMap.class);
    } catch (Exception e) {
      System.err.println("ERROR: unable to load json: " + filename);
      e.printStackTrace();
      throw new ExceptionInInitializerError(e);
    }
  }

  /**
   * Administer vaccines to the person at the state time according to the
   * required immunization schedule.
   * @param person - the person to vaccinate.
   * @param time - the current simulation time.
   */
  @SuppressWarnings({ "unchecked", "rawtypes" })
  public static void performEncounter(Person person, long time) {
    Map<String, List<Long>> immunizationsGiven;
    if (person.attributes.containsKey(IMMUNIZATIONS)) {
      immunizationsGiven = (Map<String, List<Long>>) person.attributes.get(IMMUNIZATIONS);
    } else {
      immunizationsGiven = new HashMap<String, List<Long>>();
      person.attributes.put(IMMUNIZATIONS, immunizationsGiven);
    }

    for (String immunization : immunizationSchedule.keySet()) {
      int series = immunizationDue(immunization, person, time, immunizationsGiven);
      if (series > 0) {
        List<Long> history = immunizationsGiven.get(immunization);
        history.add(time);
        HealthRecord.Immunization entry = person.record.immunization(time, immunization);
        Map schedule = scheduleAt(immunization, person, time);
        entry.codes.add(toCode((Map) schedule.get("code")));
        Map procedure = (Map) schedule.get("procedure");
        if (procedure != null) {
          entry.immProcedure = toCode(procedure);
        }
        Map route = (Map) schedule.get("route");
        if (route != null) {
          entry.route = toCode(route);
        }
        entry.bodySite = bodySite(entry.route, person.ageInMonths(time), entry.uuid);
        entry.series = series;
      }
    }
  }

  private static final String SNOMED = "http://snomed.info/sct";

  // SNOMED routes of administration
  private static final String ROUTE_INTRAMUSCULAR = "78421000";
  private static final String ROUTE_SUBCUTANEOUS = "34206005";
  private static final String ROUTE_INTRADERMAL = "372464004";
  private static final String ROUTE_ORAL = "26643006";
  private static final String ROUTE_NASAL = "46713006";

  /**
   * The intramuscular route of administration.
   *
   * @return a new Code for it
   */
  public static Code intramuscularRoute() {
    return new Code(SNOMED, ROUTE_INTRAMUSCULAR, "Intramuscular");
  }

  /**
   * The body site for a vaccine given by the given route, following UK Green Book practice:
   * injections in the thigh under 1 year and the upper arm from 1 year, left or right; oral and
   * nasal vaccines in the oral or nasal cavity; intradermal (BCG) in the left upper arm. The
   * buttock is not used. Left or right is chosen from the immunisation's UUID, so the simulation's
   * random numbers are unchanged.
   *
   * @param route the SNOMED route of administration, or null
   * @param ageInMonths the person's age when vaccinated
   * @param uuid the immunisation's UUID
   * @return the body site, or null if the route is unknown or has no fixed site
   */
  public static Code bodySite(Code route, int ageInMonths, UUID uuid) {
    if (route == null) {
      return null;
    }
    boolean left = (uuid.getLeastSignificantBits() & 1L) == 0;
    switch (route.code) {
      case ROUTE_INTRAMUSCULAR:
      case ROUTE_SUBCUTANEOUS:
        if (ageInMonths < 12) {
          return left ? new Code(SNOMED, "61396006", "Structure of left thigh")
              : new Code(SNOMED, "11207009", "Structure of right thigh");
        }
        return left ? new Code(SNOMED, "368208006", "Left upper arm structure")
            : new Code(SNOMED, "368209003", "Right upper arm structure");
      case ROUTE_INTRADERMAL:
        return new Code(SNOMED, "368208006", "Left upper arm structure");
      case ROUTE_ORAL:
        return new Code(SNOMED, "74262004", "Oral cavity structure");
      case ROUTE_NASAL:
        return new Code(SNOMED, "279549004", "Nasal cavity structure");
      default:
        return null;
    }
  }

  @SuppressWarnings("rawtypes")
  private static Code toCode(Map code) {
    return new Code(code.get("system").toString(), code.get("code").toString(),
        code.get("display").toString());
  }

  /**
   * Every version of a schedule entry: the entry itself, then the entry with each of its
   * {@code changes} applied cumulatively, in order.
   *
   * @param immunization the schedule key
   * @return the versions; each has a "from" year (the first has its first_available year)
   */
  @SuppressWarnings("rawtypes")
  private static List<Map> scheduleVersions(String immunization) {
    return SCHEDULE_VERSIONS.computeIfAbsent(immunization, Immunizations::buildScheduleVersions);
  }

  @SuppressWarnings("rawtypes")
  private static final Map<String, List<Map>> SCHEDULE_VERSIONS = new ConcurrentHashMap<>();

  @SuppressWarnings({ "rawtypes", "unchecked" })
  private static List<Map> buildScheduleVersions(String immunization) {
    Map base = new HashMap(immunizationSchedule.get(immunization));
    List<Map> changes = (List<Map>) base.remove("changes");
    base.put("from", base.getOrDefault("first_available", 1900.0));
    List<Map> versions = new ArrayList<>();
    versions.add(base);
    if (changes != null) {
      Map current = base;
      for (Map change : changes) {
        current = new HashMap(current);
        current.remove("born_from"); // applies only to the change that sets it
        current.putAll(change);
        versions.add(current);
      }
    }
    return versions;
  }

  /**
   * The schedule entry as it stood for this person at the given time, with any {@code changes}
   * up to then applied. A change with a {@code born_from} year applies only to people born in
   * or after that year, so it doesn't trigger catch-up doses for older children.
   *
   * @param immunization the schedule key
   * @param person the person
   * @param time the simulation time
   * @return the entry
   */
  @SuppressWarnings("rawtypes")
  static Map scheduleAt(String immunization, Person person, long time) {
    long birthdate = (long) person.attributes.get(Person.BIRTHDATE);
    Map result = null;
    for (Map version : scheduleVersions(immunization)) {
      int from = ((Number) version.get("from")).intValue();
      Number bornFrom = (Number) version.get("born_from");
      boolean applies = time >= Utilities.convertCalendarYearsToTime(from)
          && (bornFrom == null
              || birthdate >= Utilities.convertCalendarYearsToTime(bornFrom.intValue()));
      if (result == null || applies) {
        result = version;
      }
    }
    return result;
  }

  /**
   * Return whether or not the specified immunization is due.
   *
   * @param immunization The immunization to give
   * @param person The person to receive the immunization
   * @param time The time the immunization would be given
   * @param immunizationsGiven The history of immunizations
   * @return -1 if the immunization should not be given, otherwise a positive integer,
   *     where the value is the series. For example, 1 if this is the first time the
   *     vaccine was administered; 2 if this is the second time, et cetera.
   */
  @SuppressWarnings({ "rawtypes", "unchecked" })
  public static int immunizationDue(String immunization, Person person, long time,
      Map<String, List<Long>> immunizationsGiven) {
    int ageInMonths = person.ageInMonths(time);

    List<Long> history = null;
    if (immunizationsGiven.containsKey(immunization)) {
      history = immunizationsGiven.get(immunization);
    } else {
      history = new ArrayList<Long>();
      immunizationsGiven.put(immunization, history);
    }

    // Don't administer if the immunization wasn't historically available at the date of the
    // encounter
    Map schedule = immunizationSchedule.get(immunization);
    Number firstAvailable = (Number) schedule.getOrDefault("first_available", 1900);
    if (time < Utilities.convertCalendarYearsToTime(firstAvailable.intValue())) {
      return -1;
    }
    schedule = scheduleAt(immunization, person, time);

    // Don't administer if the vaccine is only for one sex and this person isn't that sex
    Object sex = schedule.get("sex");
    if (sex != null && !"any".equals(sex) && !sex.equals(person.attributes.get(Person.GENDER))) {
      return -1;
    }

    // Don't administer once the person is past the programme's upper age limit
    Number maxAge = (Number) schedule.get("max_age_months");
    if (maxAge != null && ageInMonths > maxAge.intValue()) {
      return -1;
    }

    // Don't administer if all recommended doses have already been given
    List atMonths = new ArrayList((List) schedule.get("at_months"));
    if (history.size() >= atMonths.size()) {
      return -1;
    }

    // See if the patient should receive a dose based on their current age and the recommended dose
    // ages;
    // we can't just see if greater than the recommended age for the next dose they haven't received
    // because i.e. we don't want to administer the HPV vaccine to someone who turns 90 in 2006 when
    // the
    // vaccine is released; we can't just use a simple test of, say, within 4 years after the
    // recommended
    // age for the next dose they haven't received because i.e. PCV13 is given to kids and seniors
    // but was
    // only available starting in 2010, so a senior in 2012 who has never received a dose should get
    // one,
    // but only one; what we do is:

    // 1) eliminate any recommended doses that are not within 4 years of the patient's age
    // at_months = at_months.reject { |am| age_in_months - am >= 48 }
    Predicate<Double> notWithinFourYears = p -> ((ageInMonths - p) >= 48);
    atMonths.removeIf(notWithinFourYears);
    if (atMonths.isEmpty()) {
      return -1;
    }

    // 2) eliminate recommended doses that were actually administered
    for (Long date : history) {
      int ageAtDate = person.ageInMonths(date);
      double recommendedAge = (double) atMonths.get(0);
      if (ageAtDate >= recommendedAge && ((ageAtDate - recommendedAge) < 48)) {
        atMonths.remove(0);
        if (atMonths.isEmpty()) {
          return -1;
        }
      }
    }

    // 3) see if there are any recommended doses remaining that this patient is old enough for
    if (!atMonths.isEmpty() && ageInMonths >= (double) atMonths.get(0)) {
      return history.size() + 1;
    }
    return -1;
  }

  /**
   * Get all of the Codes this module uses, for inventory purposes.
   *
   * @return Collection of all codes and concepts this module uses
   */
  @SuppressWarnings("rawtypes")
  public static Collection<Code> getAllCodes() {
    Map<String, Code> codes = new LinkedHashMap<>();
    for (String immunization : immunizationSchedule.keySet()) {
      for (Map version : scheduleVersions(immunization)) {
        Stream.of((Map) version.get("code"), (Map) version.get("procedure"))
            .filter(Objects::nonNull).map(Immunizations::toCode)
            .forEach(c -> codes.putIfAbsent(c.system + "|" + c.code, c));
      }
    }
    return new ArrayList<>(codes.values());
  }

  /**
   * Get the maximum number of vaccine doses for a particular code.
   * @param code The vaccine code.
   * @return The maximum number of doses to be administered.
   */
  @SuppressWarnings("rawtypes")
  public static int getMaximumDoses(String code) {
    int max = 0;
    for (String immunization : immunizationSchedule.keySet()) {
      for (Map version : scheduleVersions(immunization)) {
        Map icode = (Map) version.get("code");
        if (icode.get("code").equals(code)) {
          max = Math.max(max, ((List) version.get("at_months")).size());
        }
      }
    }
    return max > 0 ? max : 1;
  }

  /**
   * Populate the given attribute map with the list of attributes that this
   * module reads/writes with example values when appropriate.
   *
   * @param attributes Attribute map to populate.
   */
  public static void inventoryAttributes(Map<String,Inventory> attributes) {
    String m = Immunizations.class.getSimpleName();
    // Read & Write
    Attributes.inventory(attributes, m, IMMUNIZATIONS, true, true, "Map<String, List<Long>>");
  }
}
