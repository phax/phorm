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

import org.jspecify.annotations.NonNull;

import com.helger.annotation.concurrent.Immutable;
import com.helger.collection.commons.ICommonsList;
import com.helger.json.IJsonArray;
import com.helger.json.IJsonObject;
import com.helger.json.JsonArray;
import com.helger.phive.result.CPhiveResult;
import com.helger.phive.result.json.PhiveJsonCodec;
import com.helger.phive.result.json.PhiveJsonCodecV1;
import com.helger.phive.result.model.PhiveResult;
import com.helger.phive.result.model.PhiveResultItem;
import com.helger.phive.result.model.PhiveResultLayer;
import com.helger.phive.result.xml.PhiveXMLCodec;
import com.helger.phive.result.xml.PhiveXMLCodecV1;
import com.helger.xml.microdom.IMicroElement;
import com.helger.xml.microdom.IMicroNode;
import com.helger.xml.microdom.IMicroText;
import com.helger.xml.microdom.MicroElement;

/**
 * Write the phive validation results into the phorm responses. The content is the phive result
 * format 2.0, extended with the parts of the format 1.0 (phorm &lt; 3.1.0) that are needed by
 * existing clients:
 * <ul>
 * <li>The tri-state <code>success</code> of each validation layer - without it, phive 12 readers
 * ignore the layer</li>
 * <li>The structured error location is additionally contained as <code>errorLocationObj</code></li>
 * <li>The XML representation contains no namespace and is part of the response element, as
 * before</li>
 * </ul>
 * The validation layers are written with the format 1.0 codecs of phive ({@link PhiveJsonCodecV1}
 * / {@link PhiveXMLCodecV1}), extended with the format 2.0 error location.
 *
 * @author Philip Helger
 * @since 3.1.0
 */
@Immutable
public final class PhormResultHelper
{
  private PhormResultHelper ()
  {}

  @NonNull
  private static IJsonObject _getLayerAsJson (@NonNull final PhiveResultLayer aLayer)
  {
    final IJsonObject ret = PhiveJsonCodecV1.getAsJson (aLayer);
    final IJsonArray aItems = new JsonArray ();
    for (final PhiveResultItem aItem : aLayer.items ())
    {
      // Format 2.0 item, plus the error location of the format 1.0 at the end
      aItems.add (PhiveJsonCodec.getAsJson (aItem)
                                .addIfNotNull (CPhiveResult.V1_ERROR_LOCATION,
                                               PhiveJsonCodec.getAsJson (aItem.errorLocation ())));
    }
    // Replaces the items at the same position
    ret.add (CPhiveResult.ITEMS, aItems);
    return ret;
  }

  /**
   * Add the validation result to the JSON response.
   *
   * @param aTarget
   *        The response object to add to. May not be <code>null</code>.
   * @param aResult
   *        The result to add. May not be <code>null</code>.
   */
  public static void applyTo (@NonNull final IJsonObject aTarget, @NonNull final PhiveResult aResult)
  {
    PhiveJsonCodec.applyTo (aTarget, aResult);

    final IJsonArray aLayers = new JsonArray ();
    for (final PhiveResultLayer aLayer : aResult.results ())
      aLayers.add (_getLayerAsJson (aLayer));
    // Replaces the results at the same position
    aTarget.add (CPhiveResult.RESULTS, aLayers);
  }

  @NonNull
  private static IMicroElement _getLayerAsXML (@NonNull final PhiveResultLayer aLayer)
  {
    final IMicroElement ret = PhiveXMLCodecV1.getAsXML (aLayer, CPhiveResult.XML_RESULT);
    final ICommonsList <IMicroElement> aItemElements = ret.getAllChildElements (CPhiveResult.XML_ITEM);
    int nIndex = 0;
    for (final PhiveResultItem aItem : aLayer.items ())
    {
      final IMicroElement eItem = aItemElements.get (nIndex++);
      final IMicroElement eLocationV1 = eItem.getFirstChildElement (CPhiveResult.V1_ERROR_LOCATION);
      if (eLocationV1 != null)
      {
        // The error location of the format 2.0 directly after the one of the format 1.0
        eItem.insertAfter (PhiveXMLCodecV1.getAsXML (aItem.errorLocation (), CPhiveResult.ERROR_LOCATION),
                           eLocationV1);
      }
    }
    return ret;
  }

  @NonNull
  private static IMicroElement _getWithoutNamespaceRecursive (@NonNull final IMicroElement aSrc)
  {
    final IMicroElement ret = new MicroElement (aSrc.getLocalName ());
    final ICommonsList <IMicroNode> aChildren = aSrc.getAllChildren ();
    if (aChildren != null)
      for (final IMicroNode aChild : aChildren)
      {
        if (aChild instanceof final IMicroElement eChild)
          ret.addChild (_getWithoutNamespaceRecursive (eChild));
        else
          if (aChild instanceof final IMicroText aText)
            ret.addText (aText.getData ().toString ());
      }
    return ret;
  }

  /**
   * Add the validation result to the XML response. All elements are added without a namespace, as
   * in the format 1.0.
   *
   * @param aTarget
   *        The response element to add to. May not be <code>null</code>.
   * @param aResult
   *        The result to add. May not be <code>null</code>.
   */
  public static void applyTo (@NonNull final IMicroElement aTarget, @NonNull final PhiveResult aResult)
  {
    int nLayerIndex = 0;
    for (final IMicroElement eChild : PhiveXMLCodec.getAsXML (aResult).getAllChildElements ())
    {
      if (eChild.hasLocalName (CPhiveResult.XML_RESULT))
        aTarget.addChild (_getLayerAsXML (aResult.results ().get (nLayerIndex++)));
      else
        aTarget.addChild (_getWithoutNamespaceRecursive (eChild));
    }
  }
}
