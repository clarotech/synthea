package org.mitre.synthea.export;

import ca.uhn.fhir.context.FhirContext;
import ca.uhn.fhir.context.support.DefaultProfileValidationSupport;
import ca.uhn.fhir.validation.FhirValidator;
import ca.uhn.fhir.validation.ResultSeverityEnum;
import ca.uhn.fhir.validation.SingleValidationMessage;
import ca.uhn.fhir.validation.ValidationResult;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import org.hl7.fhir.common.hapi.validation.support.CommonCodeSystemsTerminologyService;
import org.hl7.fhir.common.hapi.validation.support.InMemoryTerminologyServerValidationSupport;
import org.hl7.fhir.common.hapi.validation.support.NpmPackageValidationSupport;
import org.hl7.fhir.common.hapi.validation.support.SnapshotGeneratingValidationSupport;
import org.hl7.fhir.common.hapi.validation.support.ValidationSupportChain;
import org.hl7.fhir.common.hapi.validation.validator.FhirInstanceValidator;
import org.hl7.fhir.instance.model.api.IBaseResource;

/**
 * Validates resources against the UK Core implementation guide, using HAPI's instance
 * validator and the UK Core NPM package in src/test/resources/ukcore.
 *
 * <p>This is a local, offline check: there is no terminology server, so SNOMED CT and
 * other large code systems are not checked. Use the HL7 validator_cli for a full check.
 *
 * <p>It can also be run on a folder of exported bundles:
 * {@code java -cp <test classpath> org.mitre.synthea.export.UkCoreValidator
 * output/fhir-ukc Patient}
 */
public class UkCoreValidator {
  public static final String UK_CORE_PACKAGE =
      "classpath:ukcore/fhir.r4.ukcore.stu3.currentbuild-0.27.0-pre-release.tgz";

  private static UkCoreValidator instance;

  private final FhirValidator validator;

  private UkCoreValidator() {
    FhirContext ctx = FhirR4Ukc.getContext();
    NpmPackageValidationSupport ukCore = new NpmPackageValidationSupport(ctx);
    try {
      ukCore.loadPackageFromClasspath(UK_CORE_PACKAGE);
    } catch (IOException e) {
      throw new RuntimeException("Could not load the UK Core package " + UK_CORE_PACKAGE, e);
    }
    ValidationSupportChain chain = new ValidationSupportChain(
        ukCore,
        new DefaultProfileValidationSupport(ctx),
        new SnapshotGeneratingValidationSupport(ctx),
        new CommonCodeSystemsTerminologyService(ctx),
        new InMemoryTerminologyServerValidationSupport(ctx));
    FhirInstanceValidator instanceValidator = new FhirInstanceValidator(chain);
    instanceValidator.setErrorForUnknownProfiles(true);
    validator = ctx.newValidator().registerValidatorModule(instanceValidator);
  }

  /**
   * Get the shared validator. Loading the UK Core package takes a few seconds, so it is
   * done once.
   * @return the validator
   */
  public static synchronized UkCoreValidator get() {
    if (instance == null) {
      instance = new UkCoreValidator();
    }
    return instance;
  }

  /**
   * Validate one resource against the profiles in its meta.profile.
   * @param resource the resource
   * @return the validation result
   */
  public ValidationResult validate(IBaseResource resource) {
    return validator.validateWithResult(resource);
  }

  /**
   * Validate the given resource and return only its errors (and fatal errors).
   * @param resource the resource
   * @return error messages, formatted as "location - message"
   */
  public List<String> errors(IBaseResource resource) {
    List<String> errors = new ArrayList<>();
    for (SingleValidationMessage m : validate(resource).getMessages()) {
      if (m.getSeverity() == ResultSeverityEnum.ERROR
          || m.getSeverity() == ResultSeverityEnum.FATAL) {
        errors.add(m.getLocationString() + " - " + m.getMessage());
      }
    }
    return errors;
  }

  /**
   * Validate the resources of the given types in every bundle in a folder, and print a
   * summary of distinct messages by severity.
   * @param args folder, then optional resource types (default: all)
   * @throws Exception on read errors
   */
  public static void main(String[] args) throws Exception {
    File dir = new File(args[0]);
    List<String> types = new ArrayList<>();
    for (int i = 1; i < args.length; i++) {
      types.add(args[i]);
    }
    UkCoreValidator v = get();
    Map<String, Integer> counts = new TreeMap<>();
    int validated = 0;
    File[] files = dir.isDirectory() ? dir.listFiles((d, n) -> n.endsWith(".json"))
        : new File[] { dir };
    for (File f : files) {
      String json = new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
      JsonObject parsed = JsonParser.parseString(json).getAsJsonObject();
      List<JsonObject> resources = new ArrayList<>();
      if ("Bundle".equals(parsed.get("resourceType").getAsString())) {
        for (JsonElement e : parsed.getAsJsonArray("entry")) {
          resources.add(e.getAsJsonObject().getAsJsonObject("resource"));
        }
      } else {
        resources.add(parsed);
      }
      for (JsonObject r : resources) {
        String type = r.get("resourceType").getAsString();
        if (!types.isEmpty() && !types.contains(type)) {
          continue;
        }
        validated++;
        // validate the JSON text, not a parsed copy, so parser leniency can't hide problems
        for (SingleValidationMessage m : v.validator.validateWithResult(r.toString())
            .getMessages()) {
          String location = m.getLocationString().replaceAll("\\[\\d+\\]", "[n]");
          String key = m.getSeverity() + " | " + type + " | " + location + " | "
              + m.getMessage();
          counts.merge(key, 1, Integer::sum);
        }
      }
    }
    System.out.println("Validated " + validated + " resources from " + files.length
        + " files");
    for (Map.Entry<String, Integer> e : counts.entrySet()) {
      System.out.println(e.getValue() + "x " + e.getKey());
    }
  }
}
