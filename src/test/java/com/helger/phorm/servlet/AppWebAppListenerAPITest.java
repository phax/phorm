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
package com.helger.phorm.servlet;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;

import java.util.Locale;

import org.jspecify.annotations.NonNull;
import org.junit.Test;

import com.helger.collection.commons.CommonsTreeSet;
import com.helger.collection.commons.ICommonsSortedSet;
import com.helger.json.IJsonObject;
import com.helger.phorm.api.PhormOpenAPI;
import com.helger.photon.api.APIRegistry;
import com.helger.photon.api.IAPIDescriptor;

/**
 * Test that the registered APIs and the OpenAPI document match.
 *
 * @author Philip Helger
 */
public final class AppWebAppListenerAPITest
{
  private static final String API_PATH_PREFIX = "/api";

  @NonNull
  private static ICommonsSortedSet <String> _getAllAPIPaths (@NonNull final IJsonObject aPaths)
  {
    final ICommonsSortedSet <String> ret = new CommonsTreeSet <> ();
    for (final String sPath : aPaths.keySet ())
      if (sPath.startsWith (API_PATH_PREFIX + "/"))
        ret.add (sPath);
    return ret;
  }

  private static void _checkAPIs (final boolean bAdminAPI)
  {
    final APIRegistry aRegistry = new APIRegistry ();
    AppWebAppListener.registerAPIs (aRegistry, bAdminAPI);

    final IJsonObject aPaths = PhormOpenAPI.getDocument (bAdminAPI, null).getAsObject ("paths");

    // Every registered API is described with the correct HTTP method
    final ICommonsSortedSet <String> aRegisteredPaths = new CommonsTreeSet <> ();
    for (final IAPIDescriptor aDescriptor : aRegistry.getAllAPIDescriptors ())
    {
      final String sPath = API_PATH_PREFIX + aDescriptor.getAPIPath ().getPath ();
      aRegisteredPaths.add (sPath);

      final IJsonObject aPathItem = aPaths.getAsObject (sPath);
      assertNotNull ("The API '" + sPath + "' is not described", aPathItem);
      final String sMethod = aDescriptor.getHttpMethod ().getName ().toLowerCase (Locale.ROOT);
      assertNotNull ("The API '" + sPath + "' is not described for " + sMethod, aPathItem.getAsObject (sMethod));
      assertEquals ("The API '" + sPath + "' must have exactly one operation", 1, aPathItem.size ());
    }

    // Every described API is registered
    final ICommonsSortedSet <String> aDescribedPaths = _getAllAPIPaths (aPaths);
    assertEquals (aDescribedPaths, aRegisteredPaths);
  }

  @Test
  public void testWithAdminAPI ()
  {
    _checkAPIs (true);
  }

  @Test
  public void testWithoutAdminAPI ()
  {
    _checkAPIs (false);
  }
}
