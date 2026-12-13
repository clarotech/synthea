package org.mitre.synthea.export;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.List;

import org.hl7.fhir.r4.model.Bundle;
import org.hl7.fhir.r4.model.Bundle.BundleEntryComponent;
import org.hl7.fhir.r4.model.CodeableConcept;
import org.hl7.fhir.r4.model.Patient;
import org.junit.BeforeClass;
import org.junit.Test;
import org.mitre.synthea.TestHelper;
import org.mitre.synthea.engine.Generator;
import org.mitre.synthea.modules.LifecycleModule;
import org.mitre.synthea.world.agents.Person;

/**
 * Checks that the UK Core exporter's Patient resources validate against UKCore-Patient,
 * using the UK Core package in src/test/resources/ukcore.
 */
public class FHIRR4UkcExporterTest {
  private static final int NUMBER_OF_PEOPLE = 25;
  private static List<Patient> patients;

  /**
   * Generate a small English population once and convert each person to UK Core.
   */
  @BeforeClass
  public static void generatePatients() {
    Generator.DEFAULT_STATE = "England";
    TestHelper.exportOff();
    Generator generator = new Generator(NUMBER_OF_PEOPLE, 42L, 42L);
    generator.options.overflow = false;
    patients = new ArrayList<>();
    for (int i = 0; i < NUMBER_OF_PEOPLE; i++) {
      Person person = generator.generatePerson(i);
      Bundle bundle = FhirR4Ukc.convertToFHIR(person, System.currentTimeMillis());
      for (BundleEntryComponent entry : bundle.getEntry()) {
        if (entry.getResource() instanceof Patient) {
          patients.add((Patient) entry.getResource());
        }
      }
    }
    assertEquals(NUMBER_OF_PEOPLE, patients.size());
  }

  @Test
  public void patientsAreValidUkCore() {
    UkCoreValidator validator = UkCoreValidator.get();
    List<String> errors = new ArrayList<>();
    for (Patient patient : patients) {
      for (String error : validator.errors(patient)) {
        errors.add(patient.getIdElement().getIdPart() + ": " + error);
      }
    }
    assertTrue("UKCore-Patient validation errors:\n" + String.join("\n", errors),
        errors.isEmpty());
  }

  @Test
  public void validatorRejectsAnInvalidPatient() {
    // Guards against the validator silently passing everything, e.g. if the UK Core
    // package stops loading.
    Patient patient = patients.get(0).copy();
    ((CodeableConcept) patient.getExtensionByUrl(
        "https://fhir.hl7.org.uk/StructureDefinition/Extension-UKCore-EthnicCategory")
        .getValue()).getCodingFirstRep().setCode("not-a-code");
    patient.getIdentifierFirstRep().setSystem(null);
    assertTrue(UkCoreValidator.get().errors(patient).size() > 0);
  }

  @Test
  public void patientsHaveValidNhsNumbers() {
    for (Patient patient : patients) {
      String nhsNumber = patient.getIdentifier().stream()
          .filter(id -> "https://fhir.nhs.uk/Id/nhs-number".equals(id.getSystem()))
          .findFirst().orElseThrow(AssertionError::new).getValue();
      assertTrue(nhsNumber, isValidNhsNumber(nhsNumber));
    }
  }

  @Test
  public void nhsNumberCheckDigit() {
    // Worked examples, checked by hand with weights 10..2
    assertEquals(9, LifecycleModule.calculateNHSNumberCheckDigit("943476591"));
    assertEquals(7, LifecycleModule.calculateNHSNumberCheckDigit("401023213"));
    assertEquals(9, LifecycleModule.calculateNHSNumberCheckDigit("900000000"));
    // No valid NHS number starts with these digits
    assertEquals(10, LifecycleModule.calculateNHSNumberCheckDigit("123456789"));
  }

  @Test
  public void patientsHaveUkPhoneNumbersAndLanguage() {
    for (Patient patient : patients) {
      String phone = patient.getTelecomFirstRep().getValue();
      assertTrue(phone, phone.matches("01632 960\\d{3}"));
      String language = patient.getCommunicationFirstRep().getLanguage().getCodingFirstRep()
          .getCode();
      assertTrue(language, !"en-US".equals(language));
    }
  }

  private static boolean isValidNhsNumber(String nhsNumber) {
    if (!nhsNumber.matches("\\d{10}")) {
      return false;
    }
    int sum = 0;
    for (int i = 0; i < 9; i++) {
      sum += (nhsNumber.charAt(i) - '0') * (10 - i);
    }
    int check = 11 - (sum % 11);
    if (check == 11) {
      check = 0;
    }
    return check != 10 && check == nhsNumber.charAt(9) - '0';
  }
}
