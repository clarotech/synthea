package org.mitre.synthea.modules;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class ImmunizationsTest {

  @Test
  public void testMaximumDoses() {
    // Shingrix is given as two doses.
    int doses = Immunizations.getMaximumDoses("39655511000001105");
    assertEquals(2, doses);
  }

  @Test
  public void testMaximumDosesNothing() {
    int doses = Immunizations.getMaximumDoses(null);
    assertEquals(1, doses);
  }
}
