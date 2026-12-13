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
import com.helger.annotation.style.ReturnsMutableCopy;
import com.helger.collection.commons.ICommonsOrderedSet;
import com.helger.io.resource.ClassPathResource;
import com.helger.json.IJson;
import com.helger.json.IJsonArray;
import com.helger.json.IJsonObject;
import com.helger.json.JsonArray;
import com.helger.json.JsonObject;
import com.helger.json.serialize.JsonReader;
import com.helger.phive.result.CPhiveResult;
import com.helger.phorm.AppVersion;

/**
 * Creates the OpenAPI 3.1 document of phorm. The hand written template
 * {@value #TEMPLATE_PATH} is combined with the JSON Schema of the phive result format, that is
 * taken unchanged from phive-result ({@link CPhiveResult#JSON_SCHEMA_PATH}): the root schema
 * becomes the component schema {@value #SCHEMA_PHIVE_RESULT} and each of its <code>$defs</code>
 * becomes the component schema {@value #SCHEMA_PREFIX_PHIVE_RESULT_DEF}<code>&lt;name&gt;</code>.
 * So the served document is self-contained and always matches the phive version in use.
 *
 * @author Philip Helger
 * @since 3.1.1
 */
@Immutable
public final class PhormOpenAPI
{
  /** The class path of the hand written part of the OpenAPI document */
  public static final String TEMPLATE_PATH = "openapi/phorm-openapi.json";
  /** The component schema name of the phive result */
  public static final String SCHEMA_PHIVE_RESULT = "PhiveResult";
  /** The component schema name prefix of the definitions of the phive result */
  public static final String SCHEMA_PREFIX_PHIVE_RESULT_DEF = "PhiveResult_";
  /** The path prefix of the admin APIs */
  public static final String PATH_PREFIX_ADMIN = "/api/admin/";

  private static final String JSON_SCHEMA_REF = "$ref";
  private static final String JSON_SCHEMA_DEFS = "$defs";
  private static final String JSON_SCHEMA_SCHEMA = "$schema";
  private static final String JSON_SCHEMA_ID = "$id";
  private static final String REF_PREFIX_DEFS = "#/" + JSON_SCHEMA_DEFS + "/";
  private static final String REF_PREFIX_COMPONENT_SCHEMAS = "#/components/schemas/";

  private static final class SingletonHolder
  {
    // Must only be accessed as a clone
    static final IJsonObject DOCUMENT = createDocument ();
  }

  private PhormOpenAPI ()
  {}

  @NonNull
  private static IJsonObject _readJsonObject (@NonNull @Nonempty final String sClassPath)
  {
    final IJsonObject ret = JsonReader.builder ().source (new ClassPathResource (sClassPath)).readAsObject ();
    if (ret == null)
      throw new IllegalStateException ("Failed to read the JSON object from class path '" + sClassPath + "'");
    return ret;
  }

  @NonNull
  private static String _getRewrittenRef (@NonNull final String sRef)
  {
    if ("#".equals (sRef))
      return REF_PREFIX_COMPONENT_SCHEMAS + SCHEMA_PHIVE_RESULT;
    if (sRef.startsWith (REF_PREFIX_DEFS))
      return REF_PREFIX_COMPONENT_SCHEMAS + SCHEMA_PREFIX_PHIVE_RESULT_DEF + sRef.substring (REF_PREFIX_DEFS.length ());
    throw new IllegalStateException ("The phive result JSON Schema contains the unsupported reference '" + sRef + "'");
  }

  @NonNull
  private static IJson _getWithRewrittenRefsRecursive (@NonNull final IJson aJson)
  {
    if (aJson instanceof final IJsonObject aObj)
    {
      final IJsonObject ret = new JsonObject ();
      for (final Map.Entry <String, IJson> aEntry : aObj)
      {
        final String sKey = aEntry.getKey ();
        final IJson aValue = aEntry.getValue ();
        if (JSON_SCHEMA_DEFS.equals (sKey))
          throw new IllegalStateException ("The phive result JSON Schema contains nested definitions");
        if (JSON_SCHEMA_REF.equals (sKey) && aValue.isValue ())
          ret.add (sKey, _getRewrittenRef (aValue.getAsValue ().getAsString ()));
        else
          ret.add (sKey, _getWithRewrittenRefsRecursive (aValue));
      }
      return ret;
    }
    if (aJson instanceof final IJsonArray aArray)
    {
      final IJsonArray ret = new JsonArray ();
      for (final IJson aChild : aArray)
        ret.add (_getWithRewrittenRefsRecursive (aChild));
      return ret;
    }
    return aJson.getClone ();
  }

  /**
   * Convert the provided JSON Schema of the phive result into OpenAPI component schemas. All
   * references are adjusted accordingly.
   *
   * @param aJsonSchema
   *        The JSON Schema of the phive result. May not be <code>null</code>.
   * @return A JSON object from component schema name to schema, starting with
   *         {@value #SCHEMA_PHIVE_RESULT}. Never <code>null</code>.
   * @throws IllegalStateException
   *         If the JSON Schema has an unsupported structure
   */
  @NonNull
  @ReturnsMutableCopy
  public static IJsonObject getAsComponentSchemas (@NonNull final IJsonObject aJsonSchema)
  {
    final IJsonObject aRoot = new JsonObject ();
    IJsonObject aDefs = null;
    for (final Map.Entry <String, IJson> aEntry : aJsonSchema)
    {
      final String sKey = aEntry.getKey ();
      if (JSON_SCHEMA_DEFS.equals (sKey))
        aDefs = aEntry.getValue ().getAsObject ();
      else
        if (!JSON_SCHEMA_SCHEMA.equals (sKey) && !JSON_SCHEMA_ID.equals (sKey))
          aRoot.add (sKey, aEntry.getValue ());
    }

    final IJsonObject ret = new JsonObject ();
    ret.add (SCHEMA_PHIVE_RESULT, _getWithRewrittenRefsRecursive (aRoot));
    if (aDefs != null)
      for (final Map.Entry <String, IJson> aEntry : aDefs)
        ret.add (SCHEMA_PREFIX_PHIVE_RESULT_DEF + aEntry.getKey (), _getWithRewrittenRefsRecursive (aEntry.getValue ()));
    return ret;
  }

  /**
   * Create the complete OpenAPI document from the template and the phive result JSON Schema. This
   * is done once, use {@link #getDocument(boolean, String)} instead.
   *
   * @return The complete OpenAPI document with all paths. Never <code>null</code>.
   * @throws IllegalStateException
   *         If a resource is missing or has an unsupported structure
   */
  @NonNull
  @ReturnsMutableCopy
  static IJsonObject createDocument ()
  {
    final IJsonObject ret = _readJsonObject (TEMPLATE_PATH);

    // Same as /api/get/version - the micro version is not disclosed
    ret.getAsObject ("info").add ("version", AppVersion.BUILD_VERSION_PARSED.getAsStringMajorMinor ());

    final IJsonObject aSchemas = ret.getAsObject ("components").getAsObject ("schemas");
    for (final Map.Entry <String, IJson> aEntry : getAsComponentSchemas (_readJsonObject (CPhiveResult.JSON_SCHEMA_PATH)))
    {
      if (aSchemas.containsKey (aEntry.getKey ()))
        throw new IllegalStateException ("The OpenAPI template already contains the component schema '" +
                                         aEntry.getKey () +
                                         "'");
      aSchemas.add (aEntry.getKey (), aEntry.getValue ());
    }
    return ret;
  }

  /**
   * Get the OpenAPI document to be served.
   *
   * @param bIncludeAdminAPI
   *        <code>true</code> to include the paths of the admin API, <code>false</code> to remove
   *        them.
   * @param sServerURL
   *        The absolute URL of the phorm instance, without a trailing slash. May be
   *        <code>null</code> to omit the <code>servers</code>.
   * @return A new OpenAPI document. Never <code>null</code>.
   */
  @NonNull
  @ReturnsMutableCopy
  public static IJsonObject getDocument (final boolean bIncludeAdminAPI, @Nullable final String sServerURL)
  {
    final IJsonObject ret = SingletonHolder.DOCUMENT.getClone ();
    if (!bIncludeAdminAPI)
    {
      final IJsonObject aPaths = ret.getAsObject ("paths");
      final ICommonsOrderedSet <String> aAdminPaths = aPaths.keySet ().getAll (x -> x.startsWith (PATH_PREFIX_ADMIN));
      for (final String sPath : aAdminPaths)
        aPaths.removeKey (sPath);
    }
    if (sServerURL != null)
      ret.add ("servers", new JsonArray ().add (new JsonObject ().add ("url", sServerURL)));
    return ret;
  }
}
