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

import java.io.IOException;
import java.time.Duration;
import java.time.LocalDate;
import java.util.ServiceLoader;
import java.util.Set;

import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.helger.annotation.concurrent.NotThreadSafe;
import com.helger.base.enforce.ValueEnforcer;
import com.helger.base.timing.StopWatch;
import com.helger.collection.commons.CommonsArrayList;
import com.helger.collection.commons.ICommonsList;
import com.helger.kaltblut.core.inspect.HybridXmlContextReader;
import com.helger.kaltblut.core.model.EAFRelationship;
import com.helger.kaltblut.core.model.EZugferdCountry;
import com.helger.kaltblut.core.model.EZugferdFlavor;
import com.helger.kaltblut.core.model.EZugferdProfile;
import com.helger.kaltblut.core.model.HybridAttachment;
import com.helger.kaltblut.core.model.HybridMetadata;
import com.helger.kaltblut.core.model.HybridXmlContext;
import com.helger.kaltblut.core.pdfbox.HybridDocument;
import com.helger.kaltblut.core.source.IHybridSource;
import com.helger.telemetry.ETelemetrySpanKind;
import com.helger.telemetry.ITelemetrySpan;
import com.helger.telemetry.Telemetry;

/**
 * Tier 3 validation: applies the BR-HYBRID-* business rules and (when configured) PDF/A-3
 * validation via the {@link IPdfA3ValidatorSPI} SPI.
 * <p>
 * The rule set is selected by the reference date of the settings (see {@link EHybridRuleSet}): the
 * rules as first numbered in Factur-X 1.07.2 / ZUGFeRD 2.3.2 (unchanged up to 2.5.2), or the
 * reworked rules of Factur-X 1.10 / ZUGFeRD 2.6 from 2027-01-04. Earlier spec versions express the
 * same requirements in prose; this validator applies the rules uniformly.
 *
 * @author Philip Helger
 */
@NotThreadSafe
public final class HybridValidator
{
  // ---- HybridDocumentFilename code list ----
  private static final String FN_FACTUR_X = "factur-x.xml";
  private static final String FN_XRECHNUNG = "xrechnung.xml";
  private static final String FN_ZUGFERD_LOWER = "zugferd-invoice.xml";
  private static final String FN_ZUGFERD_MIXED = "ZUGFeRD-invoice.xml";

  // ---- Reserved names of complementary invoice representations (§6.4, BR-HYBRID-20) ----
  private static final String FN_UBL = "factur-xubl.xml";
  private static final String FN_EDIFACT = "factur-xedifact.edi";

  /**
   * The rules that BR-FX-DE-03 downgrades from error to warning for DE↔DE invoices from
   * {@link EHybridRuleSet#ZUGFERD_2_6} on.
   */
  private static final Set <String> BR_FX_DE_03_RULES = Set.of ("BR-HYBRID-03",
                                                                "BR-HYBRID-04",
                                                                "BR-HYBRID-05",
                                                                "BR-HYBRID-06",
                                                                "BR-HYBRID-07",
                                                                "BR-HYBRID-08",
                                                                "BR-HYBRID-09",
                                                                "BR-HYBRID-14",
                                                                "BR-HYBRID-17",
                                                                "BR-HYBRID-21");

  private static final String LOCATION_EMBEDDED_FILES = "/Names/EmbeddedFiles";

  private static final Logger LOGGER = LoggerFactory.getLogger (HybridValidator.class);

  private final HybridValidatorSettings m_aSettings = new HybridValidatorSettings ();

  /**
   * The country that gates the country-specific rules, plus the information how it was determined.
   */
  private static final class CountryResolution
  {
    private final EZugferdCountry m_eCountry;
    private final boolean m_bDeCrossBorder;
    private final HybridFinding m_aFinding;

    CountryResolution (@NonNull final EZugferdCountry eCountry,
                       final boolean bDeCrossBorder,
                       @Nullable final HybridFinding aFinding)
    {
      m_eCountry = eCountry;
      m_bDeCrossBorder = bDeCrossBorder;
      m_aFinding = aFinding;
    }

    /**
     * @return the country for the country-specific rules. Never <code>null</code>.
     */
    @NonNull
    EZugferdCountry getCountry ()
    {
      return m_eCountry;
    }

    /**
     * @return <code>true</code> for a DE seller with a buyer known to be outside DE.
     */
    boolean isDeCrossBorder ()
    {
      return m_bDeCrossBorder;
    }

    /**
     * @return the <code>KALTBLUT-COUNTRY-AUTO</code> finding, or <code>null</code> if the country
     *         was not auto-detected.
     */
    @Nullable
    HybridFinding getFinding ()
    {
      return m_aFinding;
    }
  }

  /**
   * Check the profile × country AFRelationship matrix from {@code docs/comparison.md} §5.
   *
   * @param eSeverity
   *        the severity of a violation (BR-HYBRID-11 is a warning up to 2.5.2 and an error from 2.6).
   * @return a {@link HybridFinding} if the matrix is violated, or {@code null} if the relationship
   *         is acceptable.
   */
  @Nullable
  private static HybridFinding _checkAfRelationshipMatrix (@NonNull final EZugferdProfile eProfile,
                                                           @NonNull final EAFRelationship eRel,
                                                           @NonNull final EZugferdCountry eCountry,
                                                           @NonNull final EHybridSeverity eSeverity)
  {
    if (eProfile == EZugferdProfile.MINIMUM || eProfile == EZugferdProfile.BASIC_WL)
    {
      // Both FR and DE require Data
      if (eRel != EAFRelationship.DATA)
        return new HybridFinding ("BR-HYBRID-11",
                                  eSeverity,
                                  "Profile " +
                                                           eProfile.getID () +
                                                           " expects /AFRelationship 'Data' (got '" +
                                                           eRel.getID () +
                                                           "').",
                                  "/Catalog/AF");
      return null;
    }
    // For BASIC, EN 16931, EXTENDED, COMFORT, XRECHNUNG
    if (eCountry == EZugferdCountry.DE)
    {
      if (eRel != EAFRelationship.ALTERNATIVE)
        return new HybridFinding ("BR-HYBRID-11",
                                  eSeverity,
                                  "Profile " +
                                                           eProfile.getID () +
                                                           " in DE↔DE expects /AFRelationship 'Alternative' (got '" +
                                                           eRel.getID () +
                                                           "').",
                                  "/Catalog/AF");
      return null;
    }
    if (eCountry == EZugferdCountry.FR)
    {
      // XRECHNUNG is n/a in FR - that is reported by BR-HYBRID-FR-01, not by the matrix
      if (eProfile == EZugferdProfile.XRECHNUNG)
        return null;

      if (eRel != EAFRelationship.ALTERNATIVE && eRel != EAFRelationship.SOURCE && eRel != EAFRelationship.DATA)
        return new HybridFinding ("BR-HYBRID-11",
                                  eSeverity,
                                  "Profile " +
                                                           eProfile.getID () +
                                                           " in FR↔FR expects /AFRelationship 'Alternative', 'Source' or 'Data' (got '" +
                                                           eRel.getID () +
                                                           "').",
                                  "/Catalog/AF");
      return null;
    }
    // Country OTHER: any of A/S/D is acceptable for these profiles.
    if (eRel != EAFRelationship.ALTERNATIVE && eRel != EAFRelationship.SOURCE && eRel != EAFRelationship.DATA)
      return new HybridFinding ("BR-HYBRID-11",
                                eSeverity,
                                "Profile " +
                                                         eProfile.getID () +
                                                         " expects /AFRelationship 'Alternative', 'Source' or 'Data' (got '" +
                                                         eRel.getID () +
                                                         "').",
                                "/Catalog/AF");
    return null;
  }

  private static boolean _isInFilenameCodelist (@NonNull final String sName)
  {
    // Code list values per the spec versions covered. We accept ZUGFeRD 1.0's mixed case too.
    return FN_FACTUR_X.equals (sName) ||
           FN_XRECHNUNG.equals (sName) ||
           FN_ZUGFERD_LOWER.equals (sName) ||
           FN_ZUGFERD_MIXED.equals (sName);
  }

  @NonNull
  private static ICommonsList <HybridFinding> _runPdfA3 (@NonNull final IHybridSource aSource) throws IOException
  {
    final ServiceLoader <IPdfA3ValidatorSPI> aLoader = ServiceLoader.load (IPdfA3ValidatorSPI.class);
    IPdfA3ValidatorSPI aValidator = null;
    for (final IPdfA3ValidatorSPI aCandidate : aLoader)
    {
      aValidator = aCandidate;
      break;
    }
    if (aValidator == null)
    {
      final ICommonsList <HybridFinding> aOut = new CommonsArrayList <> ();
      aOut.add (new HybridFinding ("KALTBLUT-PDFA-SPI-MISSING",
                                   EHybridSeverity.INFORMATION,
                                   "No IPdfA3Validator implementation is registered. PDF/A-3 conformance was not checked. " +
                                                                "Add kaltblut-verapdf to the classpath to enable veraPDF-based validation.",
                                   null));
      return aOut;
    }
    LOGGER.debug ("Running PDF/A-3 validator: " + aValidator.getClass ().getName ());
    return aValidator.validatePdfA3 (aSource);
  }

  /**
   * Apply the BR-HYBRID-* rules that exist in all rule sets, with the severities and scopes of the
   * given rule set.
   */
  private static void _applyBrHybrid (@NonNull final ICommonsList <HybridFinding> aOut,
                                      @NonNull final HybridMetadata aMeta,
                                      @NonNull final EZugferdCountry eCountry,
                                      final boolean bDeCrossBorder,
                                      @NonNull final EHybridRuleSet eRuleSet)
  {
    final EZugferdFlavor eFlavor = aMeta.getFlavor ();
    final boolean bRules26 = eRuleSet.isAtLeast (EHybridRuleSet.ZUGFERD_2_6);

    // BR-HYBRID-01 (Information) – informational
    aOut.add (new HybridFinding ("BR-HYBRID-01",
                                 EHybridSeverity.INFORMATION,
                                 "Hybrid document = machine-readable XML + human-readable PDF envelope.",
                                 null));

    // BR-HYBRID-03 (Fatal): a PDF/A extension schema following the prescribed structure must be
    // present.
    if (eFlavor == null)
    {
      aOut.add (new HybridFinding ("BR-HYBRID-03",
                                   EHybridSeverity.ERROR,
                                   "No recognised ZUGFeRD / Factur-X XMP extension schema was found. " +
                                                          "The PDF does not appear to be a hybrid invoice.",
                                   null));
      // From 2.6 BR-FX-DE-03 downgrades BR-HYBRID-03 in DE↔DE, but not BR-HYBRID-12 - so the
      // extractability must be reported separately, or a PDF without any invoice XML would pass.
      if (bRules26 && aMeta.getEmbeddedFileName () == null)
        aOut.add (new HybridFinding ("BR-HYBRID-12",
                                     EHybridSeverity.ERROR,
                                     "No associated invoice file was found on /Catalog/AF. The XML cannot be reliably extracted.",
                                     "/Catalog/AF"));
      // Without a flavor we cannot meaningfully check the rest of the BR-HYBRID set.
      return;
    }

    // BR-HYBRID-04 (Fatal): URI must be the prescribed namespace.
    // Accept the four URIs that historically appear in real-world files.
    final String sURI = aMeta.getNamespaceURI ();
    if (eFlavor == EZugferdFlavor.FACTURX_BR_HYBRID_04)
    {
      if (bRules26)
        aOut.add (new HybridFinding ("BR-HYBRID-04",
                                     EHybridSeverity.ERROR,
                                     "Namespace URI '" +
                                                            sURI +
                                                            "' lacks the ':invoice' segment. BR-HYBRID-04 and §6.3.1 require '" +
                                                            EZugferdFlavor.FACTURX_PRIMARY.getNamespaceURI () +
                                                            "'.",
                                     "/Metadata"));
      else
        aOut.add (new HybridFinding ("BR-HYBRID-04",
                                     EHybridSeverity.WARNING,
                                     "Namespace URI '" +
                                                              sURI +
                                                              "' matches the BR-HYBRID-04 wording but disagrees with §6.3.1 (missing ':invoice' segment). " +
                                                              "Treat as a known irregularity.",
                                     "/Metadata"));
    }

    // BR-HYBRID-05 (Fatal): namespace prefix MUST be fx (except for the ZUGFeRD legacy schemas
    // where 'zf' is correct).
    // The prefix is not currently parsed out (we identify by URI). Skipped as a separate rule –
    // BR-HYBRID-03 covers
    // recognition.

    // BR-HYBRID-06 (Fatal): DocumentType from the HybridDocumentType code list. Only 'INVOICE' is
    // defined.
    final String sDocType = aMeta.getXmpDocumentType ();
    if (sDocType == null)
      aOut.add (new HybridFinding ("BR-HYBRID-06",
                                   EHybridSeverity.ERROR,
                                   "XMP DocumentType is missing. Expected 'INVOICE'.",
                                   "/Metadata"));
    else
      if (!"INVOICE".equals (sDocType))
        aOut.add (new HybridFinding ("BR-HYBRID-06",
                                     EHybridSeverity.ERROR,
                                     "XMP DocumentType '" +
                                                            sDocType +
                                                            "' is not from the HybridDocumentType code list (expected 'INVOICE').",
                                     "/Metadata"));

    // BR-HYBRID-07 (Fatal): ConformanceLevel from the HybridConformanceType code list.
    final EZugferdProfile eProfile = aMeta.getProfile ();
    final String sRawProfile = aMeta.getRawProfile ();
    if (sRawProfile == null)
      aOut.add (new HybridFinding ("BR-HYBRID-07",
                                   EHybridSeverity.ERROR,
                                   "XMP ConformanceLevel is missing.",
                                   "/Metadata"));
    else
      if (eProfile == null)
        aOut.add (new HybridFinding ("BR-HYBRID-07",
                                     EHybridSeverity.ERROR,
                                     "XMP ConformanceLevel '" +
                                                            sRawProfile +
                                                            "' is not from the HybridConformanceType code list.",
                                     "/Metadata"));

    // BR-HYBRID-08 (Fatal): DocumentFileName from HybridDocumentFilename code list.
    final String sXmpFileName = aMeta.getXmpDocumentFileName ();
    if (sXmpFileName == null)
      aOut.add (new HybridFinding ("BR-HYBRID-08",
                                   EHybridSeverity.ERROR,
                                   "XMP DocumentFileName is missing.",
                                   "/Metadata"));
    else
      if (!_isInFilenameCodelist (sXmpFileName))
        aOut.add (new HybridFinding ("BR-HYBRID-08",
                                     EHybridSeverity.ERROR,
                                     "XMP DocumentFileName '" +
                                                            sXmpFileName +
                                                            "' is not from the HybridDocumentFilename code list.",
                                     "/Metadata"));

    // BR-HYBRID-09 (Fatal): Version from HybridDocumentVersion codelist.
    // BR-HYBRID-10 (Warning): Version SHOULD be 1.0. From 2.6 only for the Factur-X metadata
    // convention and not for XRECHNUNG, whose fx:Version is the XRechnung version (e.g. 3.0).
    final String sVersion = aMeta.getXmpVersion ();
    if (sVersion == null)
      aOut.add (new HybridFinding ("BR-HYBRID-09", EHybridSeverity.ERROR, "XMP Version is missing.", "/Metadata"));
    else
      if (!"1.0".equals (sVersion))
      {
        final boolean bVersionRuleApplies = !bRules26 ||
                                            ((eFlavor == EZugferdFlavor.FACTURX_PRIMARY ||
                                              eFlavor == EZugferdFlavor.FACTURX_BR_HYBRID_04) &&
                                             eProfile != EZugferdProfile.XRECHNUNG);
        if (bVersionRuleApplies)
          aOut.add (new HybridFinding ("BR-HYBRID-10",
                                       EHybridSeverity.WARNING,
                                       "XMP Version '" + sVersion + "' is not '1.0'.",
                                       "/Metadata"));
      }

    // BR-HYBRID-11 (Warning up to 2.5.2, Fatal from 2.6): /AFRelationship must follow the profile ×
    // country matrix.
    final EHybridSeverity eSeverityRel = bRules26 ? EHybridSeverity.ERROR : EHybridSeverity.WARNING;
    final EAFRelationship eRel = aMeta.getAFRelationship ();
    if (eRel == null && aMeta.getEmbeddedFileName () != null)
    {
      final String sRawRel = aMeta.getRawAFRelationship ();
      aOut.add (new HybridFinding ("BR-HYBRID-11",
                                   eSeverityRel,
                                   sRawRel == null ? "/AFRelationship is missing on the embedded invoice file specification."
                                                   : "/AFRelationship '" +
                                                     sRawRel +
                                                     "' on the embedded invoice file specification is not a known value.",
                                   "/Catalog/AF"));
    }
    else
      if (eProfile != null && eRel != null)
      {
        final HybridFinding aRel = _checkAfRelationshipMatrix (eProfile, eRel, eCountry, eSeverityRel);
        if (aRel != null)
          aOut.add (aRel);
      }

    // BR-HYBRID-12 (Fatal): embedding method must allow extraction. We've already opened the doc
    // and
    // know whether the AF entry is reachable.
    if (aMeta.getEmbeddedFileName () == null)
      aOut.add (new HybridFinding ("BR-HYBRID-12",
                                   EHybridSeverity.ERROR,
                                   "No associated invoice file was found on /Catalog/AF. The XML cannot be reliably extracted.",
                                   "/Catalog/AF"));

    // BR-HYBRID-13 (Fatal): embedded file name from HybridDocumentFilename code list.
    final String sEmbName = aMeta.getEmbeddedFileName ();
    if (sEmbName != null && !_isInFilenameCodelist (sEmbName))
      aOut.add (new HybridFinding ("BR-HYBRID-13",
                                   EHybridSeverity.ERROR,
                                   "Embedded file name '" +
                                                          sEmbName +
                                                          "' is not from the HybridDocumentFilename code list.",
                                   "/Catalog/AF"));

    // BR-HYBRID-14 (Warning up to 2.5.2, Fatal from 2.6): embedded file name must match
    // fx:DocumentFileName.
    if (sEmbName != null && sXmpFileName != null && !sEmbName.equals (sXmpFileName))
      aOut.add (new HybridFinding ("BR-HYBRID-14",
                                   bRules26 ? EHybridSeverity.ERROR : EHybridSeverity.WARNING,
                                   "Embedded file name '" +
                                                            sEmbName +
                                                            "' does not match XMP DocumentFileName '" +
                                                            sXmpFileName +
                                                            "'.",
                                   "/Catalog/AF"));

    // BR-HYBRID-15 (Warning): fx:ConformanceLevel SHOULD match the embedded XML profile.
    // Without parsing the XML's BT-24 we cannot cross-check; surface as INFORMATION when raw is
    // present.
    if (eProfile != null)
      aOut.add (new HybridFinding ("BR-HYBRID-15",
                                   EHybridSeverity.INFORMATION,
                                   "fx:ConformanceLevel reports '" +
                                                                eProfile.getID () +
                                                                "'. XML profile cross-check is not performed.",
                                   "/Metadata"));

    // BR-HYBRID-DE-01 / DE-02 (Fatal): MINIMUM and BASIC WL must not be used DE↔DE.
    if (eCountry == EZugferdCountry.DE)
    {
      if (eProfile == EZugferdProfile.MINIMUM)
        aOut.add (new HybridFinding ("BR-HYBRID-DE-01",
                                     EHybridSeverity.ERROR,
                                     "MINIMUM profile is not permitted for DE↔DE invoices.",
                                     null));
      if (eProfile == EZugferdProfile.BASIC_WL)
        aOut.add (new HybridFinding ("BR-HYBRID-DE-02",
                                     EHybridSeverity.ERROR,
                                     "BASIC WL profile is not permitted for DE↔DE invoices.",
                                     null));
    }
    // KALTBLUT-DE-01 / DE-02 (Warning, non-standard - not part of the specification): the same for
    // a DE seller with a buyer outside DE. Only a warning, because a receiver (C3) cannot enforce
    // it.
    if (bDeCrossBorder)
    {
      if (eProfile == EZugferdProfile.MINIMUM)
        aOut.add (new HybridFinding ("KALTBLUT-DE-01",
                                     EHybridSeverity.WARNING,
                                     "MINIMUM profile should not be used for invoices from DE to other countries (non-standard Kaltblut check).",
                                     null));
      if (eProfile == EZugferdProfile.BASIC_WL)
        aOut.add (new HybridFinding ("KALTBLUT-DE-02",
                                     EHybridSeverity.WARNING,
                                     "BASIC WL profile should not be used for invoices from DE to other countries (non-standard Kaltblut check).",
                                     null));
    }
    // BR-HYBRID-FR-01 (Fatal): XRECHNUNG must not be used FR↔FR.
    if (eCountry == EZugferdCountry.FR && eProfile == EZugferdProfile.XRECHNUNG)
      aOut.add (new HybridFinding ("BR-HYBRID-FR-01",
                                   EHybridSeverity.ERROR,
                                   "XRECHNUNG reference profile is not permitted for FR↔FR invoices.",
                                   null));
  }

  /**
   * Check one additional (non-invoice) attachment against BR-HYBRID-19: permitted format, declared
   * MIME type present, permitted and matching the actual content.
   *
   * @return the finding, or <code>null</code> if the attachment is fine.
   */
  @Nullable
  private static HybridFinding _checkAttachmentFormat (@NonNull final HybridAttachment aAtt)
  {
    final String sName = aAtt.getName ();
    final String sMime = aAtt.getMimeType ();
    final EHybridAttachmentFormat eDetected = EHybridAttachmentFormat.detectOrNull (aAtt.getBytes ());
    if (eDetected == null)
      return new HybridFinding ("BR-HYBRID-19",
                                EHybridSeverity.ERROR,
                                "The content of attachment '" +
                                                       sName +
                                                       "' is not one of the permitted formats PDF, TXT, GIF, TIFF, JPG, CSV, XML, JSON, XLS, XLSX and ODS.",
                                LOCATION_EMBEDDED_FILES);
    if (sMime == null)
      return new HybridFinding ("BR-HYBRID-19",
                                EHybridSeverity.ERROR,
                                "Attachment '" + sName + "' declares no MIME type (/Subtype).",
                                LOCATION_EMBEDDED_FILES);

    final EHybridAttachmentFormat eDeclared = EHybridAttachmentFormat.getFromMimeTypeOrNull (sMime);
    if (eDeclared == null)
      return new HybridFinding ("BR-HYBRID-19",
                                EHybridSeverity.ERROR,
                                "Attachment '" +
                                                       sName +
                                                       "' declares the MIME type '" +
                                                       sMime +
                                                       "', which is not the MIME type of a permitted format.",
                                LOCATION_EMBEDDED_FILES);
    if (!eDeclared.isMatchingContent (eDetected))
      return new HybridFinding ("BR-HYBRID-19",
                                EHybridSeverity.ERROR,
                                "Attachment '" +
                                                       sName +
                                                       "' declares the MIME type '" +
                                                       sMime +
                                                       "' (" +
                                                       eDeclared.getDisplayName () +
                                                       "), but its content is " +
                                                       eDetected.getDisplayName () +
                                                       " ('" +
                                                       eDetected.getPrimaryMimeType () +
                                                       "').",
                                LOCATION_EMBEDDED_FILES);
    return null;
  }

  /**
   * Apply the BR-HYBRID-* rules that were introduced with {@link EHybridRuleSet#ZUGFERD_2_6} and
   * that can be checked on the PDF carrier: BR-HYBRID-16, -19, -20 and -21 (heuristic).
   * BR-HYBRID-17, -18 and -22 are semantic and not checked.
   */
  private static void _applyBrHybrid26 (@NonNull final ICommonsList <HybridFinding> aOut,
                                        @NonNull final HybridMetadata aMeta,
                                        @NonNull final ICommonsList <HybridAttachment> aAttachments,
                                        @NonNull final HybridDocument aDoc)
  {
    if (aMeta.getFlavor () == null)
    {
      // Not a hybrid invoice - already reported by BR-HYBRID-03
      return;
    }

    // BR-HYBRID-16 (Fatal): exactly one primary structured invoice XML file. More than one embedded
    // file with a name of the HybridDocumentFilename code list (e.g. factur-x.xml and
    // xrechnung.xml) is a violation. None at all is reported by BR-HYBRID-12.
    final ICommonsList <String> aPrimaryNames = new CommonsArrayList <> ();
    for (final HybridAttachment aAtt : aAttachments)
      if (_isInFilenameCodelist (aAtt.getName ()))
        aPrimaryNames.add (aAtt.getName ());
    if (aPrimaryNames.size () > 1)
    {
      final StringBuilder aNames = new StringBuilder ();
      for (final String sName : aPrimaryNames)
      {
        if (aNames.length () > 0)
          aNames.append (", ");
        aNames.append ('\'').append (sName).append ('\'');
      }
      aOut.add (new HybridFinding ("BR-HYBRID-16",
                                   EHybridSeverity.ERROR,
                                   "The PDF embeds " +
                                                          aPrimaryNames.size () +
                                                          " primary invoice XML files (" +
                                                          aNames +
                                                          "), but exactly one is permitted.",
                                   LOCATION_EMBEDDED_FILES));
    }

    // BR-HYBRID-19 (Fatal): each additional attachment must use a permitted format, and its
    // declared MIME type must correspond to its actual content.
    for (final HybridAttachment aAtt : aAttachments)
      if (!aAtt.isInvoiceXml ())
      {
        final HybridFinding aFinding = _checkAttachmentFormat (aAtt);
        if (aFinding != null)
          aOut.add (aFinding);
      }

    // BR-HYBRID-20 (Fatal): a complementary UBL or EDIFACT representation must not be identified as
    // the primary invoice XML file.
    final String sXmpFileName = aMeta.getXmpDocumentFileName ();
    final String sEmbName = aMeta.getEmbeddedFileName ();
    for (final String sReserved : new String [] { FN_UBL, FN_EDIFACT })
      if (sReserved.equals (sXmpFileName) || sReserved.equals (sEmbName))
        aOut.add (new HybridFinding ("BR-HYBRID-20",
                                     EHybridSeverity.ERROR,
                                     "'" +
                                                            sReserved +
                                                            "' is reserved for a complementary invoice representation and must not be identified as the primary invoice XML file.",
                                     "/Metadata"));

    // BR-HYBRID-21 (Fatal): the presentation must be text-based. Heuristic: a PDF without any
    // extractable text is an error, single pages without text are a warning (they may e.g. show
    // a supporting document).
    try
    {
      final int nPageCount = aDoc.getPageCount ();
      final ICommonsList <Integer> aPagesWithoutText = aDoc.getAllPageNumbersWithoutText ();
      if (nPageCount > 0 && aPagesWithoutText.size () == nPageCount)
        aOut.add (new HybridFinding ("BR-HYBRID-21",
                                     EHybridSeverity.ERROR,
                                     "The PDF contains no extractable text on any page. The invoice must be presented as text, not only as raster images.",
                                     null));
      else
        if (aPagesWithoutText.isNotEmpty ())
        {
          final StringBuilder aPages = new StringBuilder ();
          for (final Integer aPage : aPagesWithoutText)
          {
            if (aPages.length () > 0)
              aPages.append (", ");
            aPages.append (aPage.intValue ());
          }
          aOut.add (new HybridFinding ("BR-HYBRID-21",
                                       EHybridSeverity.WARNING,
                                       "Page(s) " +
                                                                aPages +
                                                                " of " +
                                                                nPageCount +
                                                                " contain no extractable text. Invoice business information must not be provided exclusively as raster images.",
                                       null));
        }
    }
    catch (final IOException ex)
    {
      LOGGER.warn ("Failed to extract the text of the PDF for BR-HYBRID-21", ex);
      aOut.add (new HybridFinding ("BR-HYBRID-21",
                                   EHybridSeverity.INFORMATION,
                                   "The text of the PDF could not be extracted, so the text-based presentation was not checked.",
                                   null));
    }
  }

  /**
   * BR-FX-DE-03 from {@link EHybridRuleSet#ZUGFERD_2_6} on: for DE↔DE invoices, the errors of the
   * rules in {@link #BR_FX_DE_03_RULES} are reported as warnings. Modifies the list in place.
   */
  private static void _applyBrFxDe03Downgrade (@NonNull final ICommonsList <HybridFinding> aFindings)
  {
    for (int i = 0; i < aFindings.size (); i++)
    {
      final HybridFinding aF = aFindings.get (i);
      if (aF.getSeverity () == EHybridSeverity.ERROR && BR_FX_DE_03_RULES.contains (aF.getRuleID ()))
        aFindings.set (i, aF.withSeverity (EHybridSeverity.WARNING));
    }
  }

  /**
   * Determine the country for the country-specific rules. The XML context is only read if enabled
   * and no country is configured.
   *
   * @param aInvoiceXml
   *        the invoice XML attachment of the already opened document. May be <code>null</code>.
   * @return the resolution; never <code>null</code>.
   */
  @NonNull
  private CountryResolution _resolveCountry (@Nullable final HybridAttachment aInvoiceXml)
  {
    if (m_aSettings.getCountry () != EZugferdCountry.OTHER || !m_aSettings.isReadXmlContext ())
      return new CountryResolution (m_aSettings.getCountry (), false, null);

    // Reuse the bytes of the already opened document - don't re-open the PDF
    final HybridXmlContext aCtx = aInvoiceXml == null ? HybridXmlContext.EMPTY
                                                      : HybridXmlContextReader.readXmlContext (aInvoiceXml);
    if (LOGGER.isDebugEnabled ())
      LOGGER.debug ("Resolved XML context " + aCtx);

    final EZugferdCountry eSeller = aCtx.getResolvedSellerCountry ();
    final EZugferdCountry eBuyer = aCtx.getResolvedBuyerCountry ();
    // An unknown buyer counts as domestic.
    // An explicit country never knows the buyer either.
    final boolean bBuyerUnknown = aCtx.getBuyerCountryCode () == null;
    final boolean bDomestic = eSeller != EZugferdCountry.OTHER && (bBuyerUnknown || eBuyer == eSeller);

    String sMsg;
    if (aCtx.getSyntax () == null)
      sMsg = "The embedded invoice XML could not be read for country auto-detection (missing, unparsable or unsupported syntax).";
    else
      if (eSeller == EZugferdCountry.OTHER)
        sMsg = "No DE or FR seller country was auto-detected from the embedded invoice XML.";
      else
      {
        final String sSeller = eSeller.getID ();
        sMsg = "Country '" + sSeller + "' was auto-detected from the embedded invoice XML.";
        if (bBuyerUnknown)
          sMsg += " The buyer country is unknown and treated as " + sSeller + ".";
        else
          if (!bDomestic)
            sMsg += " The " +
                    sSeller +
                    "↔" +
                    sSeller +
                    " rules are skipped because the buyer is not in " +
                    sSeller +
                    ".";
      }

    return new CountryResolution (
                                  // The country rules only apply domestically (DE↔DE, FR↔FR)
                                  bDomestic ? eSeller : EZugferdCountry.OTHER,
                                  // DE seller with a buyer known to be outside DE
                                  eSeller == EZugferdCountry.DE && !bDomestic,
                                  new HybridFinding ("KALTBLUT-COUNTRY-AUTO", EHybridSeverity.INFORMATION, sMsg, null));
  }

  /** @return the mutable settings object backing this validator. */
  @NonNull
  public HybridValidatorSettings getSettings ()
  {
    return m_aSettings;
  }

  /**
   * Validate the given source.
   *
   * @param aSource
   *        the source.
   * @return the aggregated result.
   * @throws IOException
   *         on I/O failure.
   */
  @NonNull
  public HybridValidationResult validate (@NonNull final IHybridSource aSource) throws IOException
  {
    ValueEnforcer.notNull (aSource, "Source");

    return Telemetry.withSpanThrowing ("kaltblut.validate", ETelemetrySpanKind.INTERNAL, aSpanValidate -> {
      if (aSource.getName () != null)
        aSpanValidate.setAttribute ("kaltblut.source.name", aSource.getName ());
      aSpanValidate.setAttribute ("kaltblut.country", m_aSettings.getCountry ().getID ());
      aSpanValidate.setAttribute ("kaltblut.check.pdfa3", m_aSettings.isCheckPdfA3 ());
      final LocalDate aReferenceDate = m_aSettings.getEffectiveReferenceDate ();
      final EHybridRuleSet eRuleSet = EHybridRuleSet.getForDate (aReferenceDate);
      final boolean bRules26 = eRuleSet.isAtLeast (EHybridRuleSet.ZUGFERD_2_6);
      aSpanValidate.setAttribute ("kaltblut.reference_date", aReferenceDate.toString ());
      aSpanValidate.setAttribute ("kaltblut.ruleset", eRuleSet.getID ());
      if (LOGGER.isDebugEnabled ())
        LOGGER.debug ("Applying the BR-HYBRID rule set of ZUGFeRD " +
                      eRuleSet.getID () +
                      " for the reference date " +
                      aReferenceDate);

      final ICommonsList <HybridValidationLayer> aLayers = new CommonsArrayList <> ();

      // Layer 1: BR-HYBRID business rules
      final ICommonsList <HybridFinding> aBrHybridFindings = new CommonsArrayList <> ();
      boolean bXmlExtractable = false;
      boolean bDomesticDE = m_aSettings.getCountry () == EZugferdCountry.DE;
      final StopWatch aSwBrHybrid = StopWatch.createdStarted ();
      // Manual span (not withSpan) so that bXmlExtractable and bDomesticDE can escape to the PDF/A
      // downgrade logic.
      // The nested source.read / pdf.open / xmp.parse / attachments spans attach under this one.
      try (final ITelemetrySpan aSpanBr = Telemetry.startSpan ("kaltblut.validate.brhybrid",
                                                               ETelemetrySpanKind.INTERNAL))
      {
        try (final HybridDocument aDoc = HybridDocument.open (aSource, m_aSettings.getLimits ()))
        {
          final HybridMetadata aMeta = aDoc.readMetadata ();
          final ICommonsList <HybridAttachment> aAttachments = aDoc.listAttachments ();
          HybridAttachment aInvoiceXml = null;
          for (final HybridAttachment aAtt : aAttachments)
            if (aAtt.isInvoiceXml () && aAtt.getSize () > 0)
            {
              aInvoiceXml = aAtt;
              break;
            }
          bXmlExtractable = aInvoiceXml != null;

          final CountryResolution aCountry = _resolveCountry (aInvoiceXml);
          if (aCountry.getFinding () != null)
            aBrHybridFindings.add (aCountry.getFinding ());
          final EZugferdCountry eCountry = aCountry.getCountry ();
          bDomesticDE = eCountry == EZugferdCountry.DE;
          aSpanValidate.setAttribute ("kaltblut.country.effective", eCountry.getID ());
          aSpanBr.setAttribute ("kaltblut.country.effective", eCountry.getID ());
          _applyBrHybrid (aBrHybridFindings, aMeta, eCountry, aCountry.isDeCrossBorder (), eRuleSet);
          if (bRules26)
          {
            _applyBrHybrid26 (aBrHybridFindings, aMeta, aAttachments, aDoc);
            // BR-FX-DE-03 (2.6): in DE↔DE, the listed BR-HYBRID errors are reported as warnings.
            if (m_aSettings.isApplyDeDowngrade () && bDomesticDE)
              _applyBrFxDe03Downgrade (aBrHybridFindings);
          }
        }
        aSpanBr.setAttribute ("kaltblut.findings.count", aBrHybridFindings.size ());
        aSpanBr.setStatusOk ();
      }
      aSwBrHybrid.stop ();
      aLayers.add (new HybridValidationLayer (EHybridValidationLayerKind.BR_HYBRID,
                                              Duration.ofMillis (aSwBrHybrid.getMillis ()),
                                              aBrHybridFindings));

      // Layer 2: PDF/A-3 (optional)
      if (m_aSettings.isCheckPdfA3 ())
      {
        final StopWatch aSwPdfA = StopWatch.createdStarted ();
        ICommonsList <HybridFinding> aPdfAFindings = _runPdfA3 (aSource);
        // BR-FX-DE-03 up to 2.5.2: in DE↔DE, PDF/A errors are downgraded if the XML is extractable.
        // Whether the XML is valid is out of scope (see phive-rules-zugferd).
        // An auto-detected DE requires both seller and buyer to be in DE.
        // From 2.6 BR-HYBRID-02 (PDF/A-3) is no longer part of the downgrade.
        if (!bRules26 &&
            m_aSettings.isApplyDeDowngrade () &&
            bDomesticDE &&
            bXmlExtractable &&
            aPdfAFindings != null &&
            !aPdfAFindings.isEmpty ())
        {
          final ICommonsList <HybridFinding> aDowngraded = new CommonsArrayList <> ();
          for (final HybridFinding aF : aPdfAFindings)
            aDowngraded.add (aF.getSeverity () == EHybridSeverity.ERROR ? aF.withSeverity (EHybridSeverity.WARNING)
                                                                        : aF);
          aPdfAFindings = aDowngraded;
        }
        aSwPdfA.stop ();
        aLayers.add (new HybridValidationLayer (EHybridValidationLayerKind.PDF_A3,
                                                Duration.ofMillis (aSwPdfA.getMillis ()),
                                                aPdfAFindings));
      }

      final HybridValidationResult aResult = new HybridValidationResult (aLayers);

      aSpanValidate.setAttribute ("kaltblut.findings.total", aResult.getFindingCount ());
      aSpanValidate.setStatusOk ();
      return aResult;
    });
  }
}
