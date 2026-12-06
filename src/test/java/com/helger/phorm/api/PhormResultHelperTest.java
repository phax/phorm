/*
 * Copyright (C) 2022-2026 Philip Helger (www.helger.com)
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
package com.helger.phorm.api;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.io.StringReader;
import java.time.Duration;
import java.util.Locale;

import javax.xml.transform.stream.StreamSource;

import org.junit.Test;

import com.helger.base.location.SimpleLocation;
import com.helger.diagnostics.error.SingleError;
import com.helger.diagnostics.error.list.ErrorList;
import com.helger.diagnostics.error.list.IErrorList;
import com.helger.io.resource.ClassPathResource;
import com.helger.json.IJsonArray;
import com.helger.json.IJsonObject;
import com.helger.json.JsonObject;
import com.helger.phive.api.EValidationType;
import com.helger.phive.api.artefact.ValidationArtefact;
import com.helger.phive.api.result.ValidationResult;
import com.helger.phive.api.result.ValidationResultList;
import com.helger.phive.api.validity.EExtendedValidity;
import com.helger.phive.result.CPhiveResult;
import com.helger.phive.result.PhiveResultCreator;
import com.helger.phive.result.json.PhiveJsonHelper;
import com.helger.phive.result.model.PhiveResult;
import com.helger.xml.microdom.IMicroDocument;
import com.helger.xml.microdom.IMicroElement;
import com.helger.xml.microdom.IMicroNode;
import com.helger.xml.microdom.MicroDocument;
import com.helger.xml.microdom.serialize.MicroWriter;
import com.helger.xml.schema.XMLSchemaValidationHelper;

/**
 * Test class for class {@link PhormResultHelper}.
 *
 * @author Philip Helger
 */
public final class PhormResultHelperTest
{
  private static PhiveResult _createResult ()
  {
    final ValidationResultList aVRL = new ValidationResultList (null);
    final ErrorList aErrors = new ErrorList ();
    aErrors.add (SingleError.builderError ()
                            .errorID ("R001")
                            .errorLocation (new SimpleLocation ("in-memory", 3, 7))
                            .errorText ("Business process MUST be provided.")
                            .build ());
    aVRL.add (new ValidationResult (new ValidationArtefact (EValidationType.XSD, new ClassPathResource ("a.xsd")),
                                    new ErrorList (),
                                    EExtendedValidity.VALID,
                                    Duration.ofMillis (2)));
    aVRL.add (new ValidationResult (new ValidationArtefact (EValidationType.SCHEMATRON_XSLT2,
                                                            new ClassPathResource ("b.xslt")),
                                    aErrors,
                                    EExtendedValidity.INVALID,
                                    Duration.ofMillis (5)));
    aVRL.add (ValidationResult.createNotApplicableResult (new ValidationArtefact (EValidationType.SCHEMATRON_XSLT2,
                                                                                  new ClassPathResource ("c.xslt")),
                                                          Duration.ZERO));
    aVRL.add (ValidationResult.createSkippedResult (new ValidationArtefact (EValidationType.SCHEMATRON_XSLT2,
                                                                            new ClassPathResource ("d.xslt"))));
    return new PhiveResultCreator ().create (aVRL, Locale.US);
  }

  @Test
  public void testLayerSuccessV1 ()
  {
    assertEquals ("TRUE", PhormResultHelper.getLayerSuccessV1 (EExtendedValidity.VALID));
    assertEquals ("FALSE", PhormResultHelper.getLayerSuccessV1 (EExtendedValidity.INVALID));
    assertEquals ("UNDEFINED", PhormResultHelper.getLayerSuccessV1 (EExtendedValidity.SKIPPED));
    assertEquals ("UNDEFINED", PhormResultHelper.getLayerSuccessV1 (EExtendedValidity.NOT_APPLICABLE));
    assertEquals ("UNDEFINED", PhormResultHelper.getLayerSuccessV1 (EExtendedValidity.UNCLEAR));
    assertEquals ("UNDEFINED", PhormResultHelper.getLayerSuccessV1 (null));
  }

  @Test
  public void testJson ()
  {
    final IJsonObject aJson = new JsonObject ();
    PhormResultHelper.applyTo (aJson, _createResult ());

    // Format 2.0
    assertEquals (CPhiveResult.FORMAT_VERSION, aJson.getAsString (CPhiveResult.FORMAT_VERSION_NAME));
    assertEquals ("invalid", aJson.getAsString (CPhiveResult.VALIDITY));
    assertEquals (Boolean.FALSE, aJson.getAsBooleanObj (CPhiveResult.SUCCESS));

    final IJsonArray aLayers = aJson.getAsArray (CPhiveResult.RESULTS);
    assertNotNull (aLayers);
    assertEquals (4, aLayers.size ());
    // Format 1.0: the tri-state success of each layer is the first field
    assertEquals (CPhiveResult.SUCCESS, aLayers.getObjectAtIndex (0).keySet ().getFirstOrNull ());
    assertEquals ("TRUE", aLayers.getObjectAtIndex (0).getAsString (CPhiveResult.SUCCESS));
    assertEquals ("FALSE", aLayers.getObjectAtIndex (1).getAsString (CPhiveResult.SUCCESS));
    assertEquals ("UNDEFINED", aLayers.getObjectAtIndex (2).getAsString (CPhiveResult.SUCCESS));
    assertEquals ("not-applicable", aLayers.getObjectAtIndex (2).getAsString (CPhiveResult.VALIDITY));
    assertEquals ("UNDEFINED", aLayers.getObjectAtIndex (3).getAsString (CPhiveResult.SUCCESS));

    // The error location in both formats
    final IJsonObject aItem = aLayers.getObjectAtIndex (1).getAsArray (CPhiveResult.ITEMS).getObjectAtIndex (0);
    assertEquals (3, aItem.getAsObject (CPhiveResult.ERROR_LOCATION).getAsInt (CPhiveResult.LINE_NUM));
    assertEquals (3, aItem.getAsObject (PhormResultHelper.ERROR_LOCATION_OBJ_V1).getAsInt (CPhiveResult.LINE_NUM));
    assertEquals (7, aItem.getAsObject (PhormResultHelper.ERROR_LOCATION_OBJ_V1).getAsInt (CPhiveResult.COLUMN_NUM));

    // Still readable with phive 13
    final ValidationResultList aRead = PhiveJsonHelper.getAsValidationResultList (aJson);
    assertNotNull (aRead);
    assertEquals (4, aRead.size ());
    assertEquals (EExtendedValidity.INVALID, aRead.getOverallValidity ());
    assertEquals (3, aRead.getAllErrors ().getFirstOrNull ().getErrorLocation ().getLineNumber ());
  }

  @Test
  public void testXml ()
  {
    final IMicroDocument aDoc = new MicroDocument ();
    final IMicroElement eRoot = aDoc.addElement ("validationResults");
    eRoot.addElement ("invocationDateTime").addText ("2026-12-06T10:00:00Z");
    eRoot.addElement ("invocationDurationMillis").addText ("5");
    PhormResultHelper.applyTo (eRoot, _createResult ());

    // No namespace anywhere, as in the format 1.0
    for (final IMicroNode aNode : eRoot.getAllChildrenRecursive ())
      if (aNode instanceof final IMicroElement eNode)
        assertNull (eNode.getTagName (), eNode.getNamespaceURI ());

    final IMicroElement eLayer = eRoot.getAllChildElements ("result").get (1);
    assertEquals ("success", eLayer.getFirstChildElement ().getTagName ());
    assertEquals ("FALSE", eLayer.getFirstChildElement ().getTextContent ());
    final IMicroElement eItem = eLayer.getFirstChildElement ("item");
    assertEquals ("3", eItem.getFirstChildElement ("errorLocationObj").getFirstChildElement ("line").getTextContent ());
    assertEquals ("3", eItem.getFirstChildElement ("errorLocation").getFirstChildElement ("line").getTextContent ());
    assertEquals ("UNDEFINED",
                  eRoot.getAllChildElements ("result").get (2).getFirstChildElement ("success").getTextContent ());

    // Valid according to the published XML Schema
    final IErrorList aErrors = XMLSchemaValidationHelper.validate (new ClassPathResource ("schemas/phorm-validation-result.xsd"),
                                                                   new StreamSource (new StringReader (MicroWriter.getNodeAsString (aDoc))));
    assertTrue (aErrors.toString (), aErrors.containsNoError ());
  }

  @Test
  public void testExceptionAsXml ()
  {
    final IMicroElement e = PhormResultHelper.getExceptionAsXML (new IllegalStateException ("oops"),
                                                                 CPhiveResult.EXCEPTION);
    assertNull (e.getNamespaceURI ());
    assertEquals (IllegalStateException.class.getName (), e.getFirstChildElement ("class").getTextContent ());
    assertEquals ("oops", e.getFirstChildElement ("message").getTextContent ());
    assertNull (e.getFirstChildElement ("stackTrace").getNamespaceURI ());
  }
}
