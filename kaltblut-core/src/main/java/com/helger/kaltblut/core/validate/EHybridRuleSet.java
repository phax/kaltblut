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

import java.time.LocalDate;

import org.jspecify.annotations.NonNull;

import com.helger.base.enforce.ValueEnforcer;
import com.helger.base.id.IHasID;

/**
 * The generation of the BR-HYBRID-* rule set that {@link HybridValidator} applies. The rule set is
 * selected by the reference date of the validation (see
 * {@link HybridValidatorSettings#getReferenceDate()}): the latest rule set whose effective date is
 * not after the reference date is used.
 *
 * @author Philip Helger
 */
public enum EHybridRuleSet implements IHasID <String>
{
  /**
   * The BR-HYBRID-* rules as first numbered in Factur-X 1.07.2 / ZUGFeRD 2.3.2 and published
   * unchanged up to Factur-X 1.09.2 / ZUGFeRD 2.5.2 (which only added BR-FX-DE-04). Also applied to
   * all earlier generations, which state the same requirements in prose.
   */
  ZUGFERD_2_3_2 ("2.3.2", "1.07.2", LocalDate.of (2024, 11, 15)),

  /**
   * The BR-HYBRID-* rules of Factur-X 1.10 / ZUGFeRD 2.6, effective from 2027-01-04: BR-HYBRID-11
   * and BR-HYBRID-14 become Fatal, BR-HYBRID-10 excludes XRECHNUNG and the legacy ZUGFeRD
   * convention, BR-HYBRID-16 to BR-HYBRID-22 are new, and BR-FX-DE-03 downgrades a list of
   * BR-HYBRID rules instead of the PDF/A-3 errors.
   */
  ZUGFERD_2_6 ("2.6", "1.10", LocalDate.of (2027, 1, 4));

  private final String m_sZugferdVersion;
  private final String m_sFacturXVersion;
  private final LocalDate m_aEffectiveDate;

  EHybridRuleSet (@NonNull final String sZugferdVersion,
                  @NonNull final String sFacturXVersion,
                  @NonNull final LocalDate aEffectiveDate)
  {
    m_sZugferdVersion = sZugferdVersion;
    m_sFacturXVersion = sFacturXVersion;
    m_aEffectiveDate = aEffectiveDate;
  }

  /**
   * @return the ZUGFeRD version that introduced this rule set, e.g. <code>2.6</code>. Never
   *         <code>null</code>.
   */
  @NonNull
  public String getID ()
  {
    return m_sZugferdVersion;
  }

  /**
   * @return the Factur-X version that introduced this rule set, e.g. <code>1.10</code>. Never
   *         <code>null</code>.
   */
  @NonNull
  public String getFacturXVersion ()
  {
    return m_sFacturXVersion;
  }

  /**
   * @return the date from which this rule set applies. Never <code>null</code>.
   */
  @NonNull
  public LocalDate getEffectiveDate ()
  {
    return m_aEffectiveDate;
  }

  /**
   * @param eOther
   *        the rule set to compare with. May not be <code>null</code>.
   * @return <code>true</code> if this rule set is the same as or newer than the given one.
   */
  public boolean isAtLeast (@NonNull final EHybridRuleSet eOther)
  {
    return compareTo (eOther) >= 0;
  }

  /**
   * Get the rule set that applies on the given reference date. Dates before the effective date of
   * the first rule set use the first rule set.
   *
   * @param aReferenceDate
   *        the reference date. May not be <code>null</code>.
   * @return the applicable rule set. Never <code>null</code>.
   */
  @NonNull
  public static EHybridRuleSet getForDate (@NonNull final LocalDate aReferenceDate)
  {
    ValueEnforcer.notNull (aReferenceDate, "ReferenceDate");

    final EHybridRuleSet [] aAll = values ();
    for (int i = aAll.length - 1; i > 0; i--)
      if (!aReferenceDate.isBefore (aAll[i].m_aEffectiveDate))
        return aAll[i];
    return aAll[0];
  }
}
