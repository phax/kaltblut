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
import org.jspecify.annotations.Nullable;

import com.helger.annotation.concurrent.NotThreadSafe;
import com.helger.base.enforce.ValueEnforcer;
import com.helger.kaltblut.core.model.EZugferdCountry;
import com.helger.kaltblut.core.model.EZugferdFlavor;
import com.helger.kaltblut.core.source.HybridLimits;

/**
 * Mutable settings for {@link HybridValidator}. All settings default to values appropriate for a
 * generic, country-agnostic invoice.
 *
 * @author Philip Helger
 */
@NotThreadSafe
public final class HybridValidatorSettings
{
  private EZugferdCountry m_eCountry = EZugferdCountry.OTHER;
  private EZugferdFlavor m_eExpectedFlavor;
  private boolean m_bCheckPdfA3 = true;
  private boolean m_bApplyDeDowngrade = true;
  private boolean m_bReadXmlContext = false;
  private HybridLimits m_aLimits = HybridLimits.DEFAULTS;
  private LocalDate m_aReferenceDate;

  /**
   * @return the country context. Drives BR-HYBRID-DE-*, BR-HYBRID-FR-*, BR-FX-DE-*. Default is
   *         {@link EZugferdCountry#OTHER}.
   */
  @NonNull
  public EZugferdCountry getCountry ()
  {
    return m_eCountry;
  }

  @NonNull
  public HybridValidatorSettings setCountry (@NonNull final EZugferdCountry eCountry)
  {
    ValueEnforcer.notNull (eCountry, "Country");
    m_eCountry = eCountry;
    return this;
  }

  /**
   * @return the flavor the validator should require, or <code>null</code> to auto-detect from XMP.
   */
  @Nullable
  public EZugferdFlavor getExpectedFlavor ()
  {
    return m_eExpectedFlavor;
  }

  @NonNull
  public HybridValidatorSettings setExpectedFlavor (@Nullable final EZugferdFlavor eExpectedFlavor)
  {
    m_eExpectedFlavor = eExpectedFlavor;
    return this;
  }

  /**
   * @return whether to run PDF/A-3 validation via the {@link IPdfA3ValidatorSPI} SPI. Default
   *         <code>true</code>.
   */
  public boolean isCheckPdfA3 ()
  {
    return m_bCheckPdfA3;
  }

  @NonNull
  public HybridValidatorSettings setCheckPdfA3 (final boolean bCheckPdfA3)
  {
    m_bCheckPdfA3 = bCheckPdfA3;
    return this;
  }

  /**
   * @return whether to apply the <code>BR-FX-DE-03</code> downgrade for DE↔DE invoices. What is
   *         downgraded depends on the rule set of the reference date (see
   *         {@link #getReferenceDate()}): up to {@link EHybridRuleSet#ZUGFERD_2_3_2} the PDF/A-3
   *         errors become warnings if the invoice XML is extractable (the XML itself is not
   *         validated); from {@link EHybridRuleSet#ZUGFERD_2_6} the errors of BR-HYBRID-03 to -09,
   *         -14, -17 and -21 become warnings, while PDF/A-3 errors stay errors. Applies when
   *         {@link #getCountry()} is {@link EZugferdCountry#DE}; for an auto-detected country, the
   *         seller must be in DE and the buyer in DE or unknown. Default <code>true</code>.
   */
  public boolean isApplyDeDowngrade ()
  {
    return m_bApplyDeDowngrade;
  }

  @NonNull
  public HybridValidatorSettings setApplyDeDowngrade (final boolean bApplyDeDowngrade)
  {
    m_bApplyDeDowngrade = bApplyDeDowngrade;
    return this;
  }

  /**
   * @return whether to apply the <code>BR-FX-DE-03</code> downgrade.
   * @deprecated Use {@link #isApplyDeDowngrade()} instead, which also covers the 2.6 semantics.
   */
  @Deprecated (forRemoval = true, since = "1.0.1")
  public boolean isApplyDePdfADowngrade ()
  {
    return isApplyDeDowngrade ();
  }

  /**
   * @param bApplyDePdfADowngrade
   *        whether to apply the <code>BR-FX-DE-03</code> downgrade.
   * @return this for chaining
   * @deprecated Use {@link #setApplyDeDowngrade(boolean)} instead, which also covers the 2.6
   *             semantics.
   */
  @Deprecated (forRemoval = true, since = "1.0.1")
  @NonNull
  public HybridValidatorSettings setApplyDePdfADowngrade (final boolean bApplyDePdfADowngrade)
  {
    return setApplyDeDowngrade (bApplyDePdfADowngrade);
  }

  /**
   * @return the reference date that selects the BR-HYBRID-* rule set (see
   *         {@link EHybridRuleSet#getForDate(LocalDate)}), or <code>null</code> to use the current
   *         date at the time of validation. Default <code>null</code>.
   */
  @Nullable
  public LocalDate getReferenceDate ()
  {
    return m_aReferenceDate;
  }

  @NonNull
  public HybridValidatorSettings setReferenceDate (@Nullable final LocalDate aReferenceDate)
  {
    m_aReferenceDate = aReferenceDate;
    return this;
  }

  /**
   * @return the reference date to use: {@link #getReferenceDate()} if set, the current date
   *         otherwise. Never <code>null</code>.
   */
  @NonNull
  public LocalDate getEffectiveReferenceDate ()
  {
    return m_aReferenceDate != null ? m_aReferenceDate : LocalDate.now ();
  }

  /**
   * @return the BR-HYBRID-* rule set selected by {@link #getEffectiveReferenceDate()}. Never
   *         <code>null</code>.
   */
  @NonNull
  public EHybridRuleSet getEffectiveRuleSet ()
  {
    return EHybridRuleSet.getForDate (getEffectiveReferenceDate ());
  }

  /**
   * @return whether to auto-detect the country from the embedded invoice XML while
   *         {@link #getCountry()} is {@link EZugferdCountry#OTHER}. Default <code>false</code>.
   */
  public boolean isReadXmlContext ()
  {
    return m_bReadXmlContext;
  }

  @NonNull
  public HybridValidatorSettings setReadXmlContext (final boolean bReadXmlContext)
  {
    m_bReadXmlContext = bReadXmlContext;
    return this;
  }

  /**
   * @return the byte / count ceilings applied while reading the PDF and its attachments. Default is
   *         {@link HybridLimits#DEFAULTS}.
   */
  @NonNull
  public HybridLimits getLimits ()
  {
    return m_aLimits;
  }

  @NonNull
  public HybridValidatorSettings setLimits (@NonNull final HybridLimits aLimits)
  {
    ValueEnforcer.notNull (aLimits, "Limits");
    m_aLimits = aLimits;
    return this;
  }
}
