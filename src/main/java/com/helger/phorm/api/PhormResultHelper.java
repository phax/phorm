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

import java.util.Map;

import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

import com.helger.annotation.Nonempty;
import com.helger.annotation.concurrent.Immutable;
import com.helger.collection.commons.ICommonsList;
import com.helger.json.IJson;
import com.helger.json.IJsonArray;
import com.helger.json.IJsonObject;
import com.helger.json.JsonArray;
import com.helger.json.JsonObject;
import com.helger.phive.api.validity.EExtendedValidity;
import com.helger.phive.result.CPhiveResult;
import com.helger.phive.result.PhiveResultCreator;
import com.helger.phive.result.json.PhiveJsonCodec;
import com.helger.phive.result.model.PhiveResult;
import com.helger.phive.result.model.PhiveResultLayer;
import com.helger.phive.result.xml.PhiveXMLCodec;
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
 *
 * @author Philip Helger
 * @since 3.1.0
 */
@Immutable
public final class PhormResultHelper
{
  /** Per layer success of the format 1.0: the layer is valid */
  public static final String LAYER_SUCCESS_TRUE = "TRUE";
  /** Per layer success of the format 1.0: the layer is invalid */
  public static final String LAYER_SUCCESS_FALSE = "FALSE";
  /** Per layer success of the format 1.0: anything else (e.g. skipped or not applicable) */
  public static final String LAYER_SUCCESS_UNDEFINED = "UNDEFINED";
  /** The name of the structured error location in the format 1.0 */
  public static final String ERROR_LOCATION_OBJ_V1 = "errorLocationObj";

  private PhormResultHelper ()
  {}

  /**
   * @param eValidity
   *        The validity of a layer. May be <code>null</code>.
   * @return The tri-state success of the format 1.0 for the provided validity. Not applicable,
   *         unclear and unknown validities are "undefined", which phive 12 readers handle as
   *         skipped. Never <code>null</code>.
   */
  @NonNull
  @Nonempty
  public static String getLayerSuccessV1 (@Nullable final EExtendedValidity eValidity)
  {
    if (eValidity != null)
    {
      if (eValidity.isValid ())
        return LAYER_SUCCESS_TRUE;
      if (eValidity.isInvalid ())
        return LAYER_SUCCESS_FALSE;
    }
    return LAYER_SUCCESS_UNDEFINED;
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
    {
      // The success is the first field of a layer, as in the format 1.0
      final IJsonObject aLayerJson = new JsonObject ().add (CPhiveResult.SUCCESS,
                                                            getLayerSuccessV1 (aLayer.validity ()));
      for (final Map.Entry <String, IJson> aEntry : PhiveJsonCodec.getAsJson (aLayer))
        aLayerJson.add (aEntry.getKey (), aEntry.getValue ());

      final IJsonArray aItems = aLayerJson.getAsArray (CPhiveResult.ITEMS);
      if (aItems != null)
        for (final IJson aItem : aItems)
          if (aItem.isObject ())
          {
            final IJsonObject aItemJson = aItem.getAsObject ();
            final IJsonObject aLocation = aItemJson.getAsObject (CPhiveResult.ERROR_LOCATION);
            if (aLocation != null)
              aItemJson.add (ERROR_LOCATION_OBJ_V1, aLocation.getClone ());
          }
      aLayers.add (aLayerJson);
    }
    // Replaces the results at the same position
    aTarget.add (CPhiveResult.RESULTS, aLayers);
  }

  private static void _copyChildrenWithoutNamespaceRecursive (@NonNull final IMicroElement aSrc,
                                                               @NonNull final IMicroElement aDst)
  {
    if (aSrc.hasLocalName (CPhiveResult.XML_RESULT))
    {
      // The success is the first element of a layer, as in the format 1.0
      final IMicroElement eValidity = aSrc.getFirstChildElement (CPhiveResult.XML_NAMESPACE_URI,
                                                                 CPhiveResult.VALIDITY);
      final EExtendedValidity eLayerValidity = eValidity == null ? null
                                                                 : EExtendedValidity.getFromIDOrNull (eValidity.getTextContent ());
      aDst.addElement (CPhiveResult.SUCCESS).addText (getLayerSuccessV1 (eLayerValidity));
    }

    final ICommonsList <IMicroNode> aChildren = aSrc.getAllChildren ();
    if (aChildren != null)
      for (final IMicroNode aChild : aChildren)
      {
        if (aChild instanceof final IMicroElement eChild)
        {
          if (aSrc.hasLocalName (CPhiveResult.XML_ITEM) && eChild.hasLocalName (CPhiveResult.ERROR_LOCATION))
          {
            // Same position as in the format 1.0
            final IMicroElement eLocationV1 = aDst.addElement (ERROR_LOCATION_OBJ_V1);
            _copyChildrenWithoutNamespaceRecursive (eChild, eLocationV1);
          }
          final IMicroElement eDstChild = aDst.addElement (eChild.getLocalName ());
          _copyChildrenWithoutNamespaceRecursive (eChild, eDstChild);
        }
        else
          if (aChild instanceof final IMicroText aText)
            aDst.addText (aText.getData ().toString ());
      }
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
    _copyChildrenWithoutNamespaceRecursive (PhiveXMLCodec.getAsXML (aResult), aTarget);
  }

  /**
   * @param t
   *        The exception to convert. May not be <code>null</code>.
   * @param sElementName
   *        The name of the element to create. May neither be <code>null</code> nor empty.
   * @return The exception as XML element without a namespace. Never <code>null</code>.
   */
  @NonNull
  public static IMicroElement getExceptionAsXML (@NonNull final Throwable t, @NonNull @Nonempty final String sElementName)
  {
    final IMicroElement ret = new MicroElement (sElementName);
    _copyChildrenWithoutNamespaceRecursive (PhiveXMLCodec.getAsXML (PhiveResultCreator.createException (t),
                                                                    sElementName),
                                            ret);
    return ret;
  }
}
