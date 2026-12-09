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
package com.helger.kaltblut.cli;

import java.io.File;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.concurrent.Callable;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.helger.kaltblut.core.model.EZugferdCountry;
import com.helger.kaltblut.core.source.HybridSource;
import com.helger.kaltblut.core.source.IHybridSource;
import com.helger.kaltblut.core.validate.EHybridRuleSet;
import com.helger.kaltblut.core.validate.HybridFinding;
import com.helger.kaltblut.core.validate.HybridValidator;
import com.helger.kaltblut.core.validate.HybridValidationLayer;
import com.helger.kaltblut.core.validate.HybridValidationResult;

import picocli.CommandLine.Command;
import picocli.CommandLine.Option;
import picocli.CommandLine.Parameters;

@Command (name = "validate",
          description = "Run BR-HYBRID-* business rules and (optionally) PDF/A-3 validation against each input PDF. " +
                        "Exit code is 0 if no ERROR findings are reported.")
public final class ValidateCommand implements Callable <Integer>
{
  private static final Logger LOGGER = LoggerFactory.getLogger (ValidateCommand.class);

  @Option (names = { "-c", "--country" },
           description = "Country context for country-specific rules: ${COMPLETION-CANDIDATES} (default: OTHER, or auto-detected with --read-xml-context).")
  // null = not given, so that an explicit OTHER can be told apart
  private EZugferdCountry m_eCountry;

  @Option (names = { "--no-pdfa" }, description = "Skip PDF/A-3 validation via the IPdfA3Validator SPI.")
  private boolean m_bNoPdfA;

  @Option (names = { "--no-de-downgrade", "--no-de-pdfa-downgrade" },
           description = "Disable the BR-FX-DE-03 error downgrade for DE↔DE invoices (up to ZUGFeRD 2.5.2: PDF/A-3 errors; " +
                         "from ZUGFeRD 2.6: BR-HYBRID-03 to -09, -14, -17 and -21). " +
                         "--no-de-pdfa-downgrade is the deprecated old name.")
  private boolean m_bNoDeDowngrade;

  @Option (names = { "--reference-date" },
           paramLabel = "YYYY-MM-DD",
           description = "The date that selects the BR-HYBRID rule set (ZUGFeRD 2.6 rules from 2027-01-04) (default: today).")
  private String m_sReferenceDate;

  @Option (names = { "--read-xml-context" },
           description = "Without --country, take the country from the embedded invoice XML. Ignored if --country is set (default: false).")
  private boolean m_bReadXmlContext;

  @Parameters (paramLabel = "PDF", description = "One or more PDF files to validate", arity = "1..*")
  private List <String> m_aFiles;

  @SuppressWarnings ("unused")
  private void _dummy ()
  {
    m_eCountry = null;
    m_sReferenceDate = null;
    m_aFiles = null;
  }

  @Override
  public Integer call ()
  {
    int nError = 0;
    int nWarn = 0;
    int nInfo = 0;
    int nErrorFiles = 0;
    if (m_bReadXmlContext && m_eCountry != null)
    {
      LOGGER.warn ("--read-xml-context is ignored because --country " + m_eCountry.getID () + " is set");
      m_bReadXmlContext = false;
    }
    LocalDate aReferenceDate = null;
    if (m_sReferenceDate != null)
    {
      try
      {
        aReferenceDate = LocalDate.parse (m_sReferenceDate);
      }
      catch (final DateTimeParseException ex)
      {
        LOGGER.error ("Invalid --reference-date '" +
                      CLIStringHelper.getConsoleSafe (m_sReferenceDate) +
                      "' - expected YYYY-MM-DD");
        return Integer.valueOf (1);
      }
    }
    final EHybridRuleSet eRuleSet = EHybridRuleSet.getForDate (aReferenceDate != null ? aReferenceDate
                                                                                      : LocalDate.now ());
    LOGGER.info ("Applying the BR-HYBRID rule set of ZUGFeRD " +
                 eRuleSet.getID () +
                 " / Factur-X " +
                 eRuleSet.getFacturXVersion () +
                 (aReferenceDate != null ? " for the reference date " + aReferenceDate : ""));
    for (final String sPath : m_aFiles)
    {
      final File aFile = new File (sPath).getAbsoluteFile ();
      if (!aFile.isFile () || !aFile.canRead ())
      {
        LOGGER.error ("Cannot read PDF '" + aFile.getAbsolutePath () + "'");
        nErrorFiles++;
        continue;
      }
      try
      {
        final IHybridSource aSource = HybridSource.fromFile (aFile);
        final HybridValidator aValidator = new HybridValidator ();
        aValidator.getSettings ().setCountry (m_eCountry != null ? m_eCountry : EZugferdCountry.OTHER);
        aValidator.getSettings ().setCheckPdfA3 (!m_bNoPdfA);
        aValidator.getSettings ().setApplyDeDowngrade (!m_bNoDeDowngrade);
        aValidator.getSettings ().setReferenceDate (aReferenceDate);
        aValidator.getSettings ().setReadXmlContext (m_bReadXmlContext);
        final HybridValidationResult aRes = aValidator.validate (aSource);
        System.out.println ("File: " + aFile.getName () + "  (" + aRes.getFindingCount () + " finding(s))");
        for (final HybridValidationLayer aLayer : aRes.getAllLayers ())
        {
          System.out.println ("  [" +
                              aLayer.getDisplayName () +
                              "]  " +
                              aLayer.getFindingCount () +
                              " finding(s) in " +
                              aLayer.getDuration ().toMillis () +
                              "ms");
          for (final HybridFinding aF : aLayer.getAllFindings ())
          {
            // A finding's message / location can embed attacker-controlled PDF strings; sanitize
            // before printing to prevent terminal escape / line injection.
            System.out.println ("    " + CLIStringHelper.getConsoleSafe (aF.toString ()));
            switch (aF.getSeverity ())
            {
              case ERROR -> nError++;
              case WARNING -> nWarn++;
              case INFORMATION -> nInfo++;
              default -> nInfo++;
            }
          }
        }
        if (aRes.hasError ())
          nErrorFiles++;
      }
      catch (final Exception ex)
      {
        LOGGER.error ("Failed to validate '" + aFile.getAbsolutePath () + "': " + ex.getMessage ());
        nErrorFiles++;
      }
    }
    LOGGER.info ("Total: " + nError + " error(s), " + nWarn + " warning(s), " + nInfo + " info.");
    return Integer.valueOf (nErrorFiles > 0 ? 1 : 0);
  }
}
