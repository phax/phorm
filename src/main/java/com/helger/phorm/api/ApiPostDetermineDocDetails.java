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

import java.io.IOException;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import org.jspecify.annotations.NonNull;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.w3c.dom.Document;

import com.helger.annotation.Nonempty;
import com.helger.base.io.stream.StreamHelper;
import com.helger.ddd.DocumentDetails;
import com.helger.http.header.specific.AcceptMimeTypeList;
import com.helger.json.IJsonObject;
import com.helger.json.serialize.JsonWriter;
import com.helger.json.serialize.JsonWriterSettings;
import com.helger.mime.CMimeType;
import com.helger.phorm.AppConfig;
import com.helger.phorm.AppVersion;
import com.helger.phorm.ddd.PhormDDD;
import com.helger.phorm.telemetry.CPhormTelemetry;
import com.helger.phorm.telemetry.PhormMetrics;
import com.helger.photon.api.IAPIDescriptor;
import com.helger.photon.app.PhotonUnifiedResponse;
import com.helger.servlet.request.RequestHelper;
import com.helger.telemetry.ETelemetrySpanKind;
import com.helger.telemetry.Telemetry;
import com.helger.telemetry.TelemetryAttributes;
import com.helger.web.scope.IRequestWebScopeWithoutResponse;
import com.helger.xml.microdom.IMicroDocument;
import com.helger.xml.microdom.IMicroElement;
import com.helger.xml.microdom.MicroDocument;
import com.helger.xml.microdom.serialize.MicroWriter;
import com.helger.xml.serialize.read.DOMReader;
import com.helger.xml.serialize.write.EXMLSerializeIndent;
import com.helger.xml.serialize.write.XMLWriterSettings;

/**
 * Determine the document type and return it
 *
 * @author Philip Helger
 */
public final class ApiPostDetermineDocDetails extends AbstractAPIInvoker
{
  private static final Logger LOGGER = LoggerFactory.getLogger (ApiPostDetermineDocDetails.class);
  private static final AtomicInteger COUNTER = new AtomicInteger (0);

  @Override
  @NonNull
  protected String getEndpointName ()
  {
    return "determinedoctype";
  }

  @Override
  public void invokeAPI (@NonNull final IAPIDescriptor aAPIDescriptor,
                         @NonNull @Nonempty final String sPath,
                         @NonNull final Map <String, String> aPathVariables,
                         @NonNull final IRequestWebScopeWithoutResponse aRequestScope,
                         @NonNull final PhotonUnifiedResponse aUnifiedResponse) throws IOException
  {
    aUnifiedResponse.disableCaching ();
    final String sLogPrefix = "[DETERMINE-" + AppVersion.getVersionNumber () + "-" + COUNTER.incrementAndGet () + "] ";

    if (!verifyAuthOrSetForbidden (aRequestScope, aUnifiedResponse, sLogPrefix))
      return;

    // Read the payload from request
    LOGGER.info (sLogPrefix + "Trying to read payload as XML");
    final byte [] aPayloadBytes = Telemetry.withSpanThrowing (CPhormTelemetry.SPAN_PAYLOAD_READ,
                                                              ETelemetrySpanKind.INTERNAL,
                                                              aSpan -> {
                                                                final byte [] aBytes = StreamHelper.getAllBytes (aRequestScope.getRequest ()
                                                                                                                              .getInputStream ());
                                                                final int nLen = aBytes == null ? 0 : aBytes.length;
                                                                aSpan.setAttribute (CPhormTelemetry.ATTR_PAYLOAD_SIZE_BYTES,
                                                                                    nLen)
                                                                     .setAttribute (CPhormTelemetry.ATTR_PAYLOAD_KIND,
                                                                                    "xml");
                                                                PhormMetrics.PAYLOAD_BYTES.record (nLen,
                                                                                                   TelemetryAttributes.builder ()
                                                                                                                      .put ("endpoint",
                                                                                                                            getEndpointName ())
                                                                                                                      .put ("kind",
                                                                                                                            "xml")
                                                                                                                      .build ());
                                                                return aBytes;
                                                              });

    // Read the payload as XML
    final Document aDoc = Telemetry.withSpan (CPhormTelemetry.SPAN_XML_PARSE, ETelemetrySpanKind.INTERNAL, aSpan -> {
      final Document aD = DOMReader.readXMLDOM (aPayloadBytes);
      if (aD != null && aD.getDocumentElement () != null)
      {
        aSpan.setAttribute (CPhormTelemetry.ATTR_XML_ROOT_LOCALNAME, aD.getDocumentElement ().getLocalName ())
             .setAttribute (CPhormTelemetry.ATTR_XML_ROOT_NAMESPACE, aD.getDocumentElement ().getNamespaceURI ());
      }
      return aD;
    });

    if (aDoc == null || aDoc.getDocumentElement () == null)
    {
      final String sErrorMsg = "Failed to read the message body as XML";
      LOGGER.error (sLogPrefix + sErrorMsg);
      aUnifiedResponse.text (sErrorMsg).createBadRequest ();
      return;
    }

    LOGGER.info (sLogPrefix + "Trying to determine payload type");
    final DocumentDetails aDD = PhormDDD.findDocumentDetails (aDoc.getDocumentElement (), null, null);
    if (aDD == null)
    {
      final String sErrorMsg = "Failed to determine the document types";
      LOGGER.error (sLogPrefix + sErrorMsg);
      // HTTP no content cannot have content
      aUnifiedResponse.createNoContent ();
      return;
    }

    final AcceptMimeTypeList aAcceptMimeTypes = RequestHelper.getAcceptMimeTypes (aRequestScope.getRequest ());
    if (aAcceptMimeTypes.explicitlySupportsMimeType (CMimeType.APPLICATION_XML))
    {
      // Provide response as XML
      final IMicroDocument aResultDoc = new MicroDocument ();
      final IMicroElement eRoot = aResultDoc.addElement ("documentDetails");
      aDD.appendToMicroElement (eRoot);

      if (AppConfig.isLogResponsePayload ())
      {
        LOGGER.info (sLogPrefix +
                     "Response XML is:\n" +
                     MicroWriter.getNodeAsString (aResultDoc,
                                                  new XMLWriterSettings ().setIndent (EXMLSerializeIndent.INDENT_AND_ALIGN)));
      }

      aUnifiedResponse.xml (aResultDoc);
    }
    else
    {
      final IJsonObject aJson = aDD.getAsJson ();

      if (AppConfig.isLogResponsePayload ())
      {
        LOGGER.info (sLogPrefix +
                     "Response JSON is:\n" +
                     new JsonWriter (JsonWriterSettings.DEFAULT_SETTINGS_FORMATTED).writeAsString (aJson));
      }

      aUnifiedResponse.json (aJson);
    }
  }
}
