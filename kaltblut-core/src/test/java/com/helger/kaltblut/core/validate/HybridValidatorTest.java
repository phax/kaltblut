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
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.Map;
import java.util.function.UnaryOperator;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDEmbeddedFilesNameTreeNode;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.common.PDMetadata;
import org.apache.pdfbox.pdmodel.common.PDNameTreeNode;
import org.apache.pdfbox.pdmodel.common.PDStream;
import org.apache.pdfbox.pdmodel.common.filespecification.PDComplexFileSpecification;
import org.apache.pdfbox.pdmodel.common.filespecification.PDEmbeddedFile;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;
import org.junit.Test;

import com.helger.base.io.nonblocking.NonBlockingByteArrayInputStream;
import com.helger.base.io.nonblocking.NonBlockingByteArrayOutputStream;
import com.helger.base.io.stream.StreamHelper;
import com.helger.collection.commons.CommonsHashMap;
import com.helger.kaltblut.core.model.EZugferdCountry;
import com.helger.kaltblut.core.source.HybridSource;
import com.helger.kaltblut.testfiles.KaltblutTestFiles;

/**
 * Test class for class {@link HybridValidator}.
 *
 * @author Philip Helger
 */
public final class HybridValidatorTest
{
  /** A reference date that selects the 2.3.2 - 2.5.2 rule set. */
  private static final LocalDate DATE_2_5_2 = LocalDate.of (2026, 12, 1);
  /** A reference date that selects the 2.6 rule set. */
  private static final LocalDate DATE_2_6 = EHybridRuleSet.ZUGFERD_2_6.getEffectiveDate ();

  private static final String NS_FACTURX = "urn:factur-x:pdfa:CrossIndustryDocument:invoice:1p0#";
  private static final String NS_FACTURX_NO_INVOICE = "urn:factur-x:pdfa:CrossIndustryDocument:1p0#";

  /** Modifies a loaded PDF in a test. */
  @FunctionalInterface
  private interface IPdfModifier
  {
    void modify (@NonNull PDDocument aDoc) throws IOException;
  }

  @NonNull
  private static HybridValidator _newValidator (@NonNull final EZugferdCountry eCountry,
                                                @NonNull final LocalDate aReferenceDate)
  {
    final HybridValidator v = new HybridValidator ();
    v.getSettings ().setCountry (eCountry).setCheckPdfA3 (false).setReferenceDate (aReferenceDate);
    return v;
  }

  @NonNull
  private static HybridValidator _newValidator (@NonNull final EZugferdCountry eCountry)
  {
    return _newValidator (eCountry, DATE_2_5_2);
  }

  @NonNull
  private static byte [] _modify (@NonNull final String sClasspath, @NonNull final IPdfModifier aModifier) throws IOException
  {
    try (final PDDocument aDoc = Loader.loadPDF (HybridSource.fromClasspath (sClasspath).getBytes ());
         final NonBlockingByteArrayOutputStream aBAOS = new NonBlockingByteArrayOutputStream ())
    {
      aModifier.modify (aDoc);
      aDoc.save (aBAOS);
      return aBAOS.toByteArray ();
    }
  }

  private static void _collectNamesRecursive (@NonNull final PDNameTreeNode <PDComplexFileSpecification> aNode,
                                              @NonNull final Map <String, PDComplexFileSpecification> aOut) throws IOException
  {
    if (aNode.getKids () != null)
      for (final PDNameTreeNode <PDComplexFileSpecification> aKid : aNode.getKids ())
        _collectNamesRecursive (aKid, aOut);
    if (aNode.getNames () != null)
      aOut.putAll (aNode.getNames ());
  }

  /**
   * Add an embedded file (not registered in /AF) to the embedded-files name tree.
   */
  private static void _addAttachment (@NonNull final PDDocument aDoc,
                                      @NonNull final String sName,
                                      @Nullable final String sMimeType,
                                      @NonNull final byte [] aContent) throws IOException
  {
    final Map <String, PDComplexFileSpecification> aAll = new CommonsHashMap <> ();
    _collectNamesRecursive (aDoc.getDocumentCatalog ().getNames ().getEmbeddedFiles (), aAll);

    final PDEmbeddedFile aEF = new PDEmbeddedFile (aDoc, new NonBlockingByteArrayInputStream (aContent));
    if (sMimeType != null)
      aEF.setSubtype (sMimeType);
    final PDComplexFileSpecification aSpec = new PDComplexFileSpecification ();
    aSpec.setFile (sName);
    aSpec.setFileUnicode (sName);
    aSpec.setEmbeddedFile (aEF);
    aSpec.setEmbeddedFileUnicode (aEF);
    aAll.put (sName, aSpec);

    final PDEmbeddedFilesNameTreeNode aNewTree = new PDEmbeddedFilesNameTreeNode ();
    aNewTree.setNames (aAll);
    aDoc.getDocumentCatalog ().getNames ().setEmbeddedFiles (aNewTree);
  }

  /**
   * Replace the XMP extension schema namespace URI.
   */
  private static void _replaceXmpNamespace (@NonNull final PDDocument aDoc,
                                            @NonNull final String sOld,
                                            @NonNull final String sNew) throws IOException
  {
    final PDMetadata aOldMeta = aDoc.getDocumentCatalog ().getMetadata ();
    final String sXmp = new String (StreamHelper.getAllBytes (aOldMeta.createInputStream ()), StandardCharsets.UTF_8);
    final String sNewXmp = sXmp.replace (sOld, sNew);
    aDoc.getDocumentCatalog ()
        .setMetadata (new PDMetadata (aDoc,
                                      new NonBlockingByteArrayInputStream (sNewXmp.getBytes (StandardCharsets.UTF_8))));
  }

  private static int _countRule (@NonNull final HybridValidationResult aRes, @NonNull final String sRuleID)
  {
    int ret = 0;
    for (final HybridFinding aF : aRes.getAllFindings ())
      if (aF.getRuleID ().equals (sRuleID))
        ret++;
    return ret;
  }

  /**
   * Return the bytes of a minimal valid PDF (no XMP / no embedded files).
   */
  @NonNull
  private static byte [] _pdfWithoutInvoiceXml ()
  {
    final String sPdf = "%PDF-1.4\n" +
                        "1 0 obj<</Type/Catalog/Pages 2 0 R>>endobj\n" +
                        "2 0 obj<</Type/Pages/Kids[3 0 R]/Count 1>>endobj\n" +
                        "3 0 obj<</Type/Page/Parent 2 0 R/MediaBox[0 0 612 792]/Resources<<>>>>endobj\n" +
                        "xref\n" +
                        "0 4\n" +
                        "0000000000 65535 f \n" +
                        "0000000009 00000 n \n" +
                        "0000000052 00000 n \n" +
                        "0000000101 00000 n \n" +
                        "trailer<</Size 4/Root 1 0 R>>\n" +
                        "startxref\n" +
                        "173\n" +
                        "%%EOF\n";
    return sPdf.getBytes (StandardCharsets.US_ASCII);
  }

  private static void _rewriteEmbeddedXml (@NonNull final PDDocument aDoc,
                                           @NonNull final PDNameTreeNode <PDComplexFileSpecification> aNode,
                                           @NonNull final UnaryOperator <String> aXmlModifier,
                                           @Nullable final String sAFRelationship) throws IOException
  {
    if (aNode.getKids () != null)
      for (final PDNameTreeNode <PDComplexFileSpecification> aKid : aNode.getKids ())
        _rewriteEmbeddedXml (aDoc, aKid, aXmlModifier, sAFRelationship);
    if (aNode.getNames () == null)
      return;
    for (final Map.Entry <String, PDComplexFileSpecification> aEntry : aNode.getNames ().entrySet ())
    {
      final PDComplexFileSpecification aSpec = aEntry.getValue ();
      final PDEmbeddedFile aOld = aSpec.getEmbeddedFileUnicode () != null ? aSpec.getEmbeddedFileUnicode ()
                                                                          : aSpec.getEmbeddedFile ();
      final String sXml = aXmlModifier.apply (new String (StreamHelper.getAllBytes (aOld.createInputStream ()),
                                                          StandardCharsets.UTF_8));
      final PDEmbeddedFile aNew = new PDEmbeddedFile (aDoc,
                                                      new NonBlockingByteArrayInputStream (sXml.getBytes (StandardCharsets.UTF_8)));
      aNew.setSubtype (aOld.getSubtype ());
      aSpec.setEmbeddedFile (aNew);
      aSpec.setEmbeddedFileUnicode (aNew);
      if (sAFRelationship != null)
        aSpec.getCOSObject ().setName (COSName.getPDFName ("AFRelationship"), sAFRelationship);
    }
  }

  @NonNull
  private static String _modifyParties (@NonNull final String sOriginalXml,
                                        @Nullable final String sSellerVat,
                                        @Nullable final String sBuyerCountry)
  {
    String sXml = sOriginalXml;
    if (sSellerVat != null)
      sXml = sXml.replace (">DE123456789<", ">" + sSellerVat + "<");
    if (sBuyerCountry != null)
    {
      final int nBuyer = sXml.indexOf ("<ram:BuyerTradeParty>");
      final int nCountry = sXml.indexOf ("<ram:CountryID>DE</ram:CountryID>", nBuyer);
      sXml = sXml.substring (0, nCountry) +
             "<ram:CountryID>" +
             sBuyerCountry +
             "</ram:CountryID>" +
             sXml.substring (nCountry + "<ram:CountryID>DE</ram:CountryID>".length ());
    }
    return sXml;
  }

  @NonNull
  private static byte [] _sampleWith (@NonNull final String sClasspath,
                                      @NonNull final UnaryOperator <String> aXmlModifier,
                                      @Nullable final String sAFRelationship) throws IOException
  {
    try (final PDDocument aDoc = Loader.loadPDF (HybridSource.fromClasspath (sClasspath).getBytes ());
         final NonBlockingByteArrayOutputStream aBAOS = new NonBlockingByteArrayOutputStream ())
    {
      _rewriteEmbeddedXml (aDoc,
                           aDoc.getDocumentCatalog ().getNames ().getEmbeddedFiles (),
                           aXmlModifier,
                           sAFRelationship);
      aDoc.save (aBAOS);
      return aBAOS.toByteArray ();
    }
  }

  /**
   * Copy a sample and rewrite its embedded invoice XML (seller VAT ID, buyer postal country) and
   * /AFRelationship. The samples all have seller VAT DE123456789 and a DE buyer. An empty buyer
   * country makes the buyer country unknown.
   */
  @NonNull
  private static byte [] _sampleWith (@NonNull final String sClasspath,
                                      @Nullable final String sSellerVat,
                                      @Nullable final String sBuyerCountry,
                                      @Nullable final String sAFRelationship) throws IOException
  {
    return _sampleWith (sClasspath, x -> _modifyParties (x, sSellerVat, sBuyerCountry), sAFRelationship);
  }

  @NonNull
  private static HybridValidationResult _validateAuto (@NonNull final byte [] aPdf) throws IOException
  {
    final HybridValidator v = _newValidator (EZugferdCountry.OTHER);
    v.getSettings ().setReadXmlContext (true);
    return v.validate (HybridSource.fromBytes (aPdf));
  }

  @Test
  public void testRejectsNonHybridPdf () throws IOException
  {
    // A tiny hand-crafted PDF with no XMP / no embedded files must trigger BR-HYBRID-03.
    final HybridValidationResult aRes = _newValidator (EZugferdCountry.OTHER).validate (HybridSource.fromBytes (_pdfWithoutInvoiceXml ()));
    assertTrue ("Expected BR-HYBRID-03 fatal for non-hybrid PDF", aRes.hasErrorRule ("BR-HYBRID-03"));
  }

  @Test
  public void testValidLegacyInvoice_NoFatalFindings () throws IOException
  {
    final HybridValidationResult aRes = _newValidator (EZugferdCountry.DE).validate (HybridSource.fromClasspath (KaltblutTestFiles.ZF_2_0_1_EN16931));
    assertFalse ("Unexpected fatal findings: " + aRes.getFindings (EHybridSeverity.ERROR), aRes.hasError ());
    assertTrue (aRes.isValid ());
  }

  @Test
  public void testMinimumProfile_DE_TriggersBrHybridDe01 () throws IOException
  {
    final HybridValidationResult aRes = _newValidator (EZugferdCountry.DE).validate (HybridSource.fromClasspath (KaltblutTestFiles.ZF_2_3_MINIMUM));
    assertTrue ("BR-HYBRID-DE-01 must fire for MINIMUM in DE", aRes.hasErrorRule ("BR-HYBRID-DE-01"));
  }

  @Test
  public void testMinimumProfile_FR_DoesNotTriggerBrHybridDe01 () throws IOException
  {
    final HybridValidationResult aRes = _newValidator (EZugferdCountry.FR).validate (HybridSource.fromClasspath (KaltblutTestFiles.ZF_2_3_MINIMUM));
    assertFalse (aRes.hasRule ("BR-HYBRID-DE-01"));
  }

  @Test
  public void testBasicWlProfile_DE_TriggersBrHybridDe02 () throws IOException
  {
    final HybridValidationResult aRes = _newValidator (EZugferdCountry.DE).validate (HybridSource.fromClasspath (KaltblutTestFiles.ZF_2_4_BASIC_WL));
    assertTrue ("BR-HYBRID-DE-02 must fire for BASIC WL in DE", aRes.hasErrorRule ("BR-HYBRID-DE-02"));
  }

  @Test
  public void testXRechnungProfile_FR_TriggersBrHybridFr01 () throws IOException
  {
    final HybridValidationResult aRes = _newValidator (EZugferdCountry.FR).validate (HybridSource.fromClasspath (KaltblutTestFiles.ZF_2_2_XRECHNUNG));
    assertTrue ("BR-HYBRID-FR-01 must fire for XRECHNUNG in FR", aRes.hasErrorRule ("BR-HYBRID-FR-01"));
    // n/a in the AFRelationship matrix - only reported by BR-HYBRID-FR-01
    assertFalse (aRes.hasRule ("BR-HYBRID-11"));
  }

  @Test
  public void testXRechnungProfile_DE_DoesNotTriggerBrHybridFr01 () throws IOException
  {
    final HybridValidationResult aRes = _newValidator (EZugferdCountry.DE).validate (HybridSource.fromClasspath (KaltblutTestFiles.ZF_2_2_XRECHNUNG));
    assertFalse (aRes.hasRule ("BR-HYBRID-FR-01"));
  }

  @Test
  public void testXRechnungSample_HasVersionWarning () throws IOException
  {
    // The shipped 2.2 XRECHNUNG sample uses fx:Version="2.1" instead of "1.0", which should produce
    // BR-HYBRID-10 as a Warning (not Fatal).
    final HybridValidationResult aRes = _newValidator (EZugferdCountry.OTHER).validate (HybridSource.fromClasspath (KaltblutTestFiles.ZF_2_2_XRECHNUNG));
    final HybridFinding aF = aRes.findByRuleID ("BR-HYBRID-10");
    assertNotNull ("BR-HYBRID-10 must be reported when fx:Version != 1.0", aF);
    assertTrue (aF.getSeverity () == EHybridSeverity.WARNING);
  }

  @Test
  public void testReadXmlContext_AutoCountryDE () throws IOException
  {
    // Country is OTHER, so the seller country DE is taken from the embedded XML
    final HybridValidator v = _newValidator (EZugferdCountry.OTHER);
    v.getSettings ().setReadXmlContext (true);
    final HybridValidationResult aRes = v.validate (HybridSource.fromClasspath (KaltblutTestFiles.ZF_2_3_MINIMUM));
    assertTrue ("BR-HYBRID-DE-01 must fire for auto-detected DE", aRes.hasErrorRule ("BR-HYBRID-DE-01"));
    final HybridFinding aF = aRes.findByRuleID ("KALTBLUT-COUNTRY-AUTO");
    assertNotNull ("Auto-detected country must be reported", aF);
    assertEquals (EHybridSeverity.INFORMATION, aF.getSeverity ());
    // The MINIMUM sample has no buyer country
    assertTrue (aF.getMessage ().contains ("treated as DE"));
  }

  @Test
  public void testReadXmlContext_DisabledByDefault () throws IOException
  {
    // Carrier-only default path: the XML is not consulted, so the DE rules don't fire
    final HybridValidator v = _newValidator (EZugferdCountry.OTHER);
    assertFalse (v.getSettings ().isReadXmlContext ());
    final HybridValidationResult aRes = v.validate (HybridSource.fromClasspath (KaltblutTestFiles.ZF_2_3_MINIMUM));
    assertFalse (aRes.hasRule ("BR-HYBRID-DE-01"));
    assertFalse (aRes.hasRule ("KALTBLUT-COUNTRY-AUTO"));
  }

  @Test
  public void testReadXmlContext_ExplicitCountryWins () throws IOException
  {
    // The XML says DE, but the explicitly configured FR takes precedence
    final HybridValidator v = _newValidator (EZugferdCountry.FR);
    v.getSettings ().setReadXmlContext (true);
    final HybridValidationResult aRes = v.validate (HybridSource.fromClasspath (KaltblutTestFiles.ZF_2_3_MINIMUM));
    assertFalse (aRes.hasRule ("BR-HYBRID-DE-01"));
    assertFalse (aRes.hasRule ("KALTBLUT-COUNTRY-AUTO"));
  }

  @Test
  public void testReadXmlContext_NonHybridPdf () throws IOException
  {
    // No invoice XML: the country stays OTHER, which is reported, and validation continues normally
    final HybridValidator v = _newValidator (EZugferdCountry.OTHER);
    v.getSettings ().setReadXmlContext (true);
    final HybridValidationResult aRes = v.validate (HybridSource.fromBytes (_pdfWithoutInvoiceXml ()));
    assertTrue (aRes.hasErrorRule ("BR-HYBRID-03"));
    final HybridFinding aF = aRes.findByRuleID ("KALTBLUT-COUNTRY-AUTO");
    assertNotNull ("Failed auto-detection must be reported", aF);
    assertTrue (aF.getMessage ().contains ("could not be read"));
  }

  @Test
  public void testReadXmlContext_DeProfileRulesFollowBuyer () throws IOException
  {
    // DE↔DE: the specification rule BR-HYBRID-DE-02 applies
    HybridValidationResult aRes = _validateAuto (_sampleWith (KaltblutTestFiles.ZF_2_4_BASIC_WL, null, "DE", null));
    assertTrue (aRes.hasErrorRule ("BR-HYBRID-DE-02"));
    assertFalse (aRes.hasRule ("KALTBLUT-DE-02"));
    // DE to any other country: the non-standard KALTBLUT-DE-02 warning instead
    for (final String sBuyer : new String [] { "FR", "AT", "NO", "CH", "GB", "US" })
    {
      aRes = _validateAuto (_sampleWith (KaltblutTestFiles.ZF_2_4_BASIC_WL, null, sBuyer, null));
      assertFalse (sBuyer, aRes.hasRule ("BR-HYBRID-DE-02"));
      final HybridFinding aF = aRes.findByRuleID ("KALTBLUT-DE-02");
      assertNotNull (sBuyer, aF);
      assertEquals (sBuyer, EHybridSeverity.WARNING, aF.getSeverity ());
    }
    assertTrue (aRes.findByRuleID ("KALTBLUT-COUNTRY-AUTO").getMessage ().contains ("buyer is not in DE"));
  }

  @Test
  public void testReadXmlContext_DeAfMatrixRequiresDomestic () throws IOException
  {
    // EN 16931 with /AFRelationship Data: the DE matrix (expects Alternative) only applies DE↔DE
    assertTrue (_validateAuto (_sampleWith (KaltblutTestFiles.ZF_2_0_1_EN16931, null, null, "Data")).hasRule (
                                                                                                              "BR-HYBRID-11"));
    assertFalse (_validateAuto (_sampleWith (KaltblutTestFiles.ZF_2_0_1_EN16931, null, "FR", "Data")).hasRule (
                                                                                                               "BR-HYBRID-11"));
  }

  @Test
  public void testReadXmlContext_FrRulesRequireDomestic () throws IOException
  {
    // FR seller with XRECHNUNG: BR-HYBRID-FR-01 only applies FR↔FR
    assertTrue (_validateAuto (_sampleWith (KaltblutTestFiles.ZF_2_2_XRECHNUNG, "FR12345678901", "FR", null))
                                                                                                             .hasErrorRule ("BR-HYBRID-FR-01"));
    final HybridValidationResult aRes = _validateAuto (_sampleWith (KaltblutTestFiles.ZF_2_2_XRECHNUNG,
                                                                    "FR12345678901",
                                                                    null,
                                                                    null));
    assertFalse (aRes.hasRule ("BR-HYBRID-FR-01"));
    assertTrue (aRes.findByRuleID ("KALTBLUT-COUNTRY-AUTO").getMessage ().contains ("buyer is not in FR"));
    // An unknown buyer (empty country) counts as FR
    final HybridValidationResult aResUnknown = _validateAuto (_sampleWith (KaltblutTestFiles.ZF_2_2_XRECHNUNG,
                                                                           "FR12345678901",
                                                                           "",
                                                                           null));
    assertTrue (aResUnknown.hasErrorRule ("BR-HYBRID-FR-01"));
    assertTrue (aResUnknown.findByRuleID ("KALTBLUT-COUNTRY-AUTO").getMessage ().contains ("treated as FR"));
  }

  @Test
  public void testReadXmlContext_SellerNotDeOrFr () throws IOException
  {
    // Readable XML, but the seller is neither in DE nor in FR
    final HybridFinding aF = _validateAuto (_sampleWith (KaltblutTestFiles.ZF_2_0_1_EN16931, "ATU12345678", null, null))
                                                                                                                        .findByRuleID ("KALTBLUT-COUNTRY-AUTO");
    assertTrue (aF.getMessage ().startsWith ("No DE or FR"));
  }

  @Test
  public void testReadXmlContext_ArbitraryXml () throws IOException
  {
    // The invoice XML attachment of a real sample carries something else: the country stays OTHER,
    // the failed detection is reported and validation continues normally
    for (final String sXml : new String [] { "<?xml version='1.0'?><catalog><book id='1'>Title</book></catalog>",
                                             "<Invoice><ID>1</ID></Invoice>",
                                             "this is not XML at all",
                                             "<?xml version='1.0'?><!DOCTYPE x [<!ENTITY e SYSTEM 'file:///etc/passwd'>]><x>&e;</x>" })
    {
      final HybridValidationResult aRes = _validateAuto (_sampleWith (KaltblutTestFiles.ZF_2_3_MINIMUM,
                                                                      x -> sXml,
                                                                      null));
      assertFalse (sXml, aRes.hasRule ("BR-HYBRID-DE-01"));
      assertTrue (sXml, aRes.findByRuleID ("KALTBLUT-COUNTRY-AUTO").getMessage ().contains ("could not be read"));
    }
  }

  @Test
  public void testPdfA3SpiAbsentEmitsInformation () throws IOException
  {
    // kaltblut-core has no IPdfA3Validator on the classpath, so PDF/A-3 validation should produce
    // exactly one INFORMATION finding (rather than fatal-failing).
    final HybridValidator v = new HybridValidator ();
    v.getSettings ().setCountry (EZugferdCountry.OTHER).setCheckPdfA3 (true).setReferenceDate (DATE_2_5_2);
    final HybridValidationResult aRes = v.validate (HybridSource.fromClasspath (KaltblutTestFiles.ZF_2_0_1_EN16931));
    final HybridFinding aF = aRes.findByRuleID ("KALTBLUT-PDFA-SPI-MISSING");
    assertNotNull ("Without veraPDF on classpath the validator must record an SPI-missing INFO finding", aF);
    assertTrue (aF.getSeverity () == EHybridSeverity.INFORMATION);
  }

  @Test
  public void testXRechnung26_NoVersionWarning () throws IOException
  {
    // fx:Version "3.0" is the XRechnung version, which BR-HYBRID-10 excludes from 2.6 on
    final HybridValidationResult aRes = _newValidator (EZugferdCountry.DE, DATE_2_6).validate (HybridSource.fromClasspath (KaltblutTestFiles.ZF_2_6_XRECHNUNG));
    assertFalse (aRes.hasRule ("BR-HYBRID-10"));
    assertFalse ("Unexpected fatal findings: " + aRes.getFindings (EHybridSeverity.ERROR), aRes.hasError ());
    assertFalse ("Unexpected warnings: " + aRes.getFindings (EHybridSeverity.WARNING), aRes.hasWarning ());

    // Before 2.6 the rule text had no exception
    final HybridValidationResult aRes252 = _newValidator (EZugferdCountry.DE, DATE_2_5_2).validate (HybridSource.fromClasspath (KaltblutTestFiles.ZF_2_6_XRECHNUNG));
    assertEquals (EHybridSeverity.WARNING, aRes252.findByRuleID ("BR-HYBRID-10").getSeverity ());
  }

  @Test
  public void testAfRelationship_SeverityByReferenceDate () throws IOException
  {
    // EN 16931 in DE with /AFRelationship Data instead of Alternative
    final byte [] aPdf = _sampleWith (KaltblutTestFiles.ZF_2_0_1_EN16931, null, null, "Data");
    assertEquals (EHybridSeverity.WARNING,
                  _newValidator (EZugferdCountry.DE, DATE_2_5_2).validate (HybridSource.fromBytes (aPdf))
                                                                .findByRuleID ("BR-HYBRID-11")
                                                                .getSeverity ());
    assertEquals (EHybridSeverity.ERROR,
                  _newValidator (EZugferdCountry.DE, DATE_2_6).validate (HybridSource.fromBytes (aPdf))
                                                              .findByRuleID ("BR-HYBRID-11")
                                                              .getSeverity ());
  }

  @Test
  public void testBrHybrid04_UriWithoutInvoiceSegment () throws IOException
  {
    final byte [] aPdf = _modify (KaltblutTestFiles.ZF_2_6_XRECHNUNG,
                                  d -> _replaceXmpNamespace (d, NS_FACTURX, NS_FACTURX_NO_INVOICE));
    // Tolerated up to 2.5.2, as the rule text itself used that URI
    assertEquals (EHybridSeverity.WARNING,
                  _newValidator (EZugferdCountry.OTHER, DATE_2_5_2).validate (HybridSource.fromBytes (aPdf))
                                                                   .findByRuleID ("BR-HYBRID-04")
                                                                   .getSeverity ());
    // An error from 2.6, as the rule text was fixed
    assertEquals (EHybridSeverity.ERROR,
                  _newValidator (EZugferdCountry.OTHER, DATE_2_6).validate (HybridSource.fromBytes (aPdf))
                                                                 .findByRuleID ("BR-HYBRID-04")
                                                                 .getSeverity ());
    // BR-FX-DE-03 (2.6) downgrades BR-HYBRID-04 in DE↔DE
    assertEquals (EHybridSeverity.WARNING,
                  _newValidator (EZugferdCountry.DE, DATE_2_6).validate (HybridSource.fromBytes (aPdf))
                                                              .findByRuleID ("BR-HYBRID-04")
                                                              .getSeverity ());
    // ... unless disabled
    final HybridValidator v = _newValidator (EZugferdCountry.DE, DATE_2_6);
    v.getSettings ().setApplyDeDowngrade (false);
    assertTrue (v.validate (HybridSource.fromBytes (aPdf)).hasErrorRule ("BR-HYBRID-04"));
  }

  @Test
  public void testBrFxDe03_26_NonHybridPdf () throws IOException
  {
    final byte [] aPdf = _pdfWithoutInvoiceXml ();
    // Up to 2.5.2 BR-HYBRID-03 stays an error
    assertTrue (_newValidator (EZugferdCountry.DE, DATE_2_5_2).validate (HybridSource.fromBytes (aPdf))
                                                              .hasErrorRule ("BR-HYBRID-03"));
    // From 2.6 BR-HYBRID-03 is downgraded in DE↔DE, but the missing invoice XML (BR-HYBRID-12) is
    // not
    final HybridValidationResult aRes = _newValidator (EZugferdCountry.DE, DATE_2_6).validate (HybridSource.fromBytes (aPdf));
    assertEquals (EHybridSeverity.WARNING, aRes.findByRuleID ("BR-HYBRID-03").getSeverity ());
    assertTrue (aRes.hasErrorRule ("BR-HYBRID-12"));
    assertFalse (aRes.isValid ());
    // Outside DE BR-HYBRID-03 stays an error
    assertTrue (_newValidator (EZugferdCountry.FR, DATE_2_6).validate (HybridSource.fromBytes (aPdf))
                                                            .hasErrorRule ("BR-HYBRID-03"));
  }

  @Test
  public void testBrHybrid16_TwoPrimaryInvoiceFiles () throws IOException
  {
    // An XRECHNUNG PDF must not also contain a factur-x.xml
    final byte [] aPdf = _modify (KaltblutTestFiles.ZF_2_6_XRECHNUNG,
                                  d -> _addAttachment (d,
                                                       "factur-x.xml",
                                                       "text/xml",
                                                       "<rsm:CrossIndustryInvoice/>".getBytes (StandardCharsets.UTF_8)));
    assertTrue (_newValidator (EZugferdCountry.OTHER, DATE_2_6).validate (HybridSource.fromBytes (aPdf))
                                                               .hasErrorRule ("BR-HYBRID-16"));
    // The rule does not exist before 2.6
    assertFalse (_newValidator (EZugferdCountry.OTHER, DATE_2_5_2).validate (HybridSource.fromBytes (aPdf))
                                                                  .hasRule ("BR-HYBRID-16"));
  }

  @Test
  public void testBrHybrid19_AttachmentFormats () throws IOException
  {
    final byte [] aPng = { (byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1a, '\n', 0, 0, 0, 0x0d, 'I', 'H', 'D', 'R' };
    final byte [] aCsv = "a;b\n1;2\n".getBytes (StandardCharsets.US_ASCII);

    // Fine: permitted format with a matching MIME type
    byte [] aPdf = _modify (KaltblutTestFiles.ZF_2_6_XRECHNUNG, d -> {
      _addAttachment (d, "data.csv", "text/csv", aCsv);
      _addAttachment (d, "data.json", "application/json", "{\"a\":1}".getBytes (StandardCharsets.US_ASCII));
      _addAttachment (d, "note.xml", "application/xml", "<note/>".getBytes (StandardCharsets.US_ASCII));
    });
    assertFalse (_newValidator (EZugferdCountry.OTHER, DATE_2_6).validate (HybridSource.fromBytes (aPdf))
                                                                .hasRule ("BR-HYBRID-19"));

    // PNG is not a permitted format; a PDF that is none; a missing MIME type; a MIME type of no
    // permitted format
    aPdf = _modify (KaltblutTestFiles.ZF_2_6_XRECHNUNG, d -> {
      _addAttachment (d, "image.png", "image/png", aPng);
      _addAttachment (d, "fake.pdf", "application/pdf", aCsv);
      _addAttachment (d, "nomime.csv", null, aCsv);
      _addAttachment (d, "word.csv", "application/msword", aCsv);
    });
    final HybridValidationResult aRes = _newValidator (EZugferdCountry.OTHER, DATE_2_6).validate (HybridSource.fromBytes (aPdf));
    assertEquals (aRes.getAllFindings ().toString (), 4, _countRule (aRes, "BR-HYBRID-19"));
    for (final HybridFinding aF : aRes.getAllFindings ())
      if (aF.getRuleID ().equals ("BR-HYBRID-19"))
        assertEquals (EHybridSeverity.ERROR, aF.getSeverity ());
    // BR-FX-DE-03 does not downgrade BR-HYBRID-19
    assertEquals (4,
                  _countRule (_newValidator (EZugferdCountry.DE, DATE_2_6).validate (HybridSource.fromBytes (aPdf)),
                              "BR-HYBRID-19"));
    // The rule does not exist before 2.6
    assertFalse (_newValidator (EZugferdCountry.OTHER, DATE_2_5_2).validate (HybridSource.fromBytes (aPdf))
                                                                  .hasRule ("BR-HYBRID-19"));
  }

  @Test
  public void testBrHybrid20_UblAsPrimaryFile () throws IOException
  {
    // Rename the file specification of the invoice XML in /AF
    final byte [] aPdf = _modify (KaltblutTestFiles.ZF_2_6_XRECHNUNG, d -> {
      final COSArray aAF = (COSArray) d.getDocumentCatalog ().getCOSObject ().getDictionaryObject (COSName.getPDFName ("AF"));
      final PDComplexFileSpecification aSpec = new PDComplexFileSpecification ((COSDictionary) aAF.getObject (0));
      aSpec.setFile ("factur-xubl.xml");
      aSpec.setFileUnicode ("factur-xubl.xml");
    });
    assertTrue (_newValidator (EZugferdCountry.OTHER, DATE_2_6).validate (HybridSource.fromBytes (aPdf))
                                                               .hasErrorRule ("BR-HYBRID-20"));
    assertFalse (_newValidator (EZugferdCountry.OTHER, DATE_2_5_2).validate (HybridSource.fromBytes (aPdf))
                                                                  .hasRule ("BR-HYBRID-20"));
  }

  @Test
  public void testBrHybrid21_TextBasedPresentation () throws IOException
  {
    // All pages without content: no text at all
    byte [] aPdf = _modify (KaltblutTestFiles.ZF_2_6_XRECHNUNG, d -> {
      for (final PDPage aPage : d.getPages ())
        aPage.setContents (new PDStream (d));
    });
    HybridValidationResult aRes = _newValidator (EZugferdCountry.OTHER, DATE_2_6).validate (HybridSource.fromBytes (aPdf));
    assertTrue (aRes.hasErrorRule ("BR-HYBRID-21"));
    // BR-FX-DE-03 downgrades BR-HYBRID-21 in DE↔DE
    aRes = _newValidator (EZugferdCountry.DE, DATE_2_6).validate (HybridSource.fromBytes (aPdf));
    assertEquals (EHybridSeverity.WARNING, aRes.findByRuleID ("BR-HYBRID-21").getSeverity ());
    assertFalse (_newValidator (EZugferdCountry.OTHER, DATE_2_5_2).validate (HybridSource.fromBytes (aPdf))
                                                                  .hasRule ("BR-HYBRID-21"));

    // One additional empty page: a warning only
    aPdf = _modify (KaltblutTestFiles.ZF_2_6_XRECHNUNG, d -> d.addPage (new PDPage ()));
    aRes = _newValidator (EZugferdCountry.OTHER, DATE_2_6).validate (HybridSource.fromBytes (aPdf));
    final HybridFinding aF = aRes.findByRuleID ("BR-HYBRID-21");
    assertNotNull (aF);
    assertEquals (EHybridSeverity.WARNING, aF.getSeverity ());
  }
}
