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

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.zip.CRC32;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import org.jspecify.annotations.NonNull;
import org.junit.Test;

import com.helger.base.io.nonblocking.NonBlockingByteArrayOutputStream;

/**
 * Test class for class {@link EHybridAttachmentFormat}.
 *
 * @author Philip Helger
 */
public final class EHybridAttachmentFormatTest
{
  @NonNull
  private static byte [] _ascii (@NonNull final String s)
  {
    return s.getBytes (StandardCharsets.US_ASCII);
  }

  @NonNull
  private static byte [] _zip (@NonNull final String sFirstEntry, @NonNull final byte [] aFirstContent) throws IOException
  {
    try (final NonBlockingByteArrayOutputStream aBAOS = new NonBlockingByteArrayOutputStream ())
    {
      try (final ZipOutputStream aZOS = new ZipOutputStream (aBAOS))
      {
        // Stored, like the "mimetype" entry of an ODF document
        final ZipEntry aEntry = new ZipEntry (sFirstEntry);
        aEntry.setMethod (ZipEntry.STORED);
        aEntry.setSize (aFirstContent.length);
        final CRC32 aCRC = new CRC32 ();
        aCRC.update (aFirstContent);
        aEntry.setCrc (aCRC.getValue ());
        aZOS.putNextEntry (aEntry);
        aZOS.write (aFirstContent);
        aZOS.closeEntry ();
        aZOS.putNextEntry (new ZipEntry ("content.xml"));
        aZOS.write (_ascii ("<x/>"));
        aZOS.closeEntry ();
      }
      return aBAOS.toByteArray ();
    }
  }

  @Test
  public void testDetect () throws IOException
  {
    assertSame (EHybridAttachmentFormat.PDF, EHybridAttachmentFormat.detectOrNull (_ascii ("%PDF-1.7\n...")));
    assertSame (EHybridAttachmentFormat.GIF, EHybridAttachmentFormat.detectOrNull (_ascii ("GIF89a......")));
    assertSame (EHybridAttachmentFormat.TIFF,
                EHybridAttachmentFormat.detectOrNull (new byte [] { 'I', 'I', 0x2a, 0x00, 8, 0, 0, 0 }));
    assertSame (EHybridAttachmentFormat.JPG,
                EHybridAttachmentFormat.detectOrNull (new byte [] { (byte) 0xff, (byte) 0xd8, (byte) 0xff, (byte) 0xe0 }));
    assertSame (EHybridAttachmentFormat.XLS,
                EHybridAttachmentFormat.detectOrNull (new byte [] { (byte) 0xd0,
                                                                    (byte) 0xcf,
                                                                    0x11,
                                                                    (byte) 0xe0,
                                                                    (byte) 0xa1,
                                                                    (byte) 0xb1,
                                                                    0x1a,
                                                                    (byte) 0xe1,
                                                                    0 }));
    assertSame (EHybridAttachmentFormat.XLSX,
                EHybridAttachmentFormat.detectOrNull (_zip ("xl/workbook.xml", _ascii ("<workbook/>"))));
    assertSame (EHybridAttachmentFormat.ODS,
                EHybridAttachmentFormat.detectOrNull (_zip ("mimetype",
                                                            _ascii ("application/vnd.oasis.opendocument.spreadsheet"))));
    // A text document (ODT) is no permitted format
    assertNull (EHybridAttachmentFormat.detectOrNull (_zip ("mimetype", _ascii ("application/vnd.oasis.opendocument.text"))));
    assertSame (EHybridAttachmentFormat.XML,
                EHybridAttachmentFormat.detectOrNull ("﻿  <?xml version='1.0'?><a/>".getBytes (StandardCharsets.UTF_8)));
    assertSame (EHybridAttachmentFormat.JSON, EHybridAttachmentFormat.detectOrNull (_ascii ("\n[1,2]")));
    assertSame (EHybridAttachmentFormat.TXT, EHybridAttachmentFormat.detectOrNull (_ascii ("a;b\n1;2\n")));
    assertSame (EHybridAttachmentFormat.TXT, EHybridAttachmentFormat.detectOrNull (new byte [0]));
    // PNG is not permitted
    assertNull (EHybridAttachmentFormat.detectOrNull (new byte [] { (byte) 0x89,
                                                                    'P',
                                                                    'N',
                                                                    'G',
                                                                    '\r',
                                                                    '\n',
                                                                    0x1a,
                                                                    '\n',
                                                                    0,
                                                                    0,
                                                                    0,
                                                                    0x0d }));
  }

  @Test
  public void testMimeType ()
  {
    assertSame (EHybridAttachmentFormat.XML, EHybridAttachmentFormat.getFromMimeTypeOrNull ("text/xml"));
    assertSame (EHybridAttachmentFormat.XML, EHybridAttachmentFormat.getFromMimeTypeOrNull ("Application/XML"));
    assertSame (EHybridAttachmentFormat.CSV, EHybridAttachmentFormat.getFromMimeTypeOrNull ("text/csv; charset=UTF-8"));
    assertNull (EHybridAttachmentFormat.getFromMimeTypeOrNull ("image/png"));
    assertNull (EHybridAttachmentFormat.getFromMimeTypeOrNull (null));
  }

  @Test
  public void testMatchingContent ()
  {
    assertTrue (EHybridAttachmentFormat.CSV.isMatchingContent (EHybridAttachmentFormat.TXT));
    assertTrue (EHybridAttachmentFormat.TXT.isMatchingContent (EHybridAttachmentFormat.XML));
    assertTrue (EHybridAttachmentFormat.XML.isMatchingContent (EHybridAttachmentFormat.XML));
    assertFalse (EHybridAttachmentFormat.XML.isMatchingContent (EHybridAttachmentFormat.TXT));
    assertFalse (EHybridAttachmentFormat.PDF.isMatchingContent (EHybridAttachmentFormat.TXT));
    assertFalse (EHybridAttachmentFormat.XLSX.isMatchingContent (EHybridAttachmentFormat.ODS));
  }
}
