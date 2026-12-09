/*
 * Copyright (C) 2026 Philip Helger (www.helger.com)
 * philip[at]helger[dot]com
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *         http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package com.helger.kaltblut.core.validate;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import java.time.LocalDate;

import org.junit.Test;

/**
 * Test class for class {@link EHybridRuleSet}.
 *
 * @author Philip Helger
 */
public final class EHybridRuleSetTest
{
  @Test
  public void testGetForDate ()
  {
    assertSame (EHybridRuleSet.ZUGFERD_2_3_2, EHybridRuleSet.getForDate (LocalDate.of (2014, 6, 1)));
    assertSame (EHybridRuleSet.ZUGFERD_2_3_2, EHybridRuleSet.getForDate (LocalDate.of (2026, 12, 8)));
    assertSame (EHybridRuleSet.ZUGFERD_2_3_2, EHybridRuleSet.getForDate (LocalDate.of (2027, 1, 3)));
    assertSame (EHybridRuleSet.ZUGFERD_2_6, EHybridRuleSet.getForDate (LocalDate.of (2027, 1, 4)));
    assertSame (EHybridRuleSet.ZUGFERD_2_6, EHybridRuleSet.getForDate (LocalDate.of (2030, 1, 1)));
  }

  @Test
  public void testBasics ()
  {
    assertEquals ("2.6", EHybridRuleSet.ZUGFERD_2_6.getID ());
    assertEquals ("1.10", EHybridRuleSet.ZUGFERD_2_6.getFacturXVersion ());
    assertEquals (LocalDate.of (2027, 1, 4), EHybridRuleSet.ZUGFERD_2_6.getEffectiveDate ());
    assertTrue (EHybridRuleSet.ZUGFERD_2_6.isAtLeast (EHybridRuleSet.ZUGFERD_2_3_2));
    assertTrue (EHybridRuleSet.ZUGFERD_2_6.isAtLeast (EHybridRuleSet.ZUGFERD_2_6));
    assertFalse (EHybridRuleSet.ZUGFERD_2_3_2.isAtLeast (EHybridRuleSet.ZUGFERD_2_6));
  }

  @Test
  public void testSettingsDefaultIsToday ()
  {
    final HybridValidatorSettings aSettings = new HybridValidatorSettings ();
    assertEquals (null, aSettings.getReferenceDate ());
    assertEquals (LocalDate.now (), aSettings.getEffectiveReferenceDate ());
    aSettings.setReferenceDate (LocalDate.of (2027, 1, 4));
    assertSame (EHybridRuleSet.ZUGFERD_2_6, aSettings.getEffectiveRuleSet ());
    aSettings.setReferenceDate (LocalDate.of (2026, 1, 4));
    assertSame (EHybridRuleSet.ZUGFERD_2_3_2, aSettings.getEffectiveRuleSet ());
  }
}
