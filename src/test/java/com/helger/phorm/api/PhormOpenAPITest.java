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
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;
import org.junit.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.helger.base.location.SimpleLocation;
import com.helger.collection.commons.CommonsArrayList;
import com.helger.collection.commons.CommonsHashSet;
import com.helger.collection.commons.CommonsLinkedHashMap;
import com.helger.collection.commons.ICommonsOrderedMap;
import com.helger.collection.commons.ICommonsSet;
import com.helger.diagnostics.error.SingleError;
import com.helger.diagnostics.error.list.ErrorList;
import com.helger.io.file.SimpleFileIO;
import com.helger.io.resource.ClassPathResource;
import com.helger.json.IJson;
import com.helger.json.IJsonArray;
import com.helger.json.IJsonObject;
import com.helger.json.JsonObject;
import com.helger.json.serialize.JsonReader;
import com.helger.phive.api.EValidationType;
import com.helger.phive.api.artefact.ValidationArtefact;
import com.helger.phive.api.result.ValidationResult;
import com.helger.phive.api.result.ValidationResultList;
import com.helger.phive.api.validity.EExtendedValidity;
import com.helger.phive.result.CPhiveResult;
import com.helger.phive.result.PhiveResultCreator;
import com.networknt.schema.Error;
import com.networknt.schema.InputFormat;
import com.networknt.schema.Schema;
import com.networknt.schema.SchemaRegistry;
import com.networknt.schema.SpecificationVersion;

/**
 * Test class for class {@link PhormOpenAPI}. The real responses in
 * <code>src/test/resources/example-responses/*.json</code> are checked against the component
 * schemas of the OpenAPI document. Every object schema that is not part of an <code>allOf</code>
 * is checked with <code>"unevaluatedProperties": false</code>, so that every field of a response
 * must be described.
 *
 * @author Philip Helger
 */
public final class PhormOpenAPITest
{
  private static final Logger LOGGER = LoggerFactory.getLogger (PhormOpenAPITest.class);
  private static final File OAS_SCHEMA = new File ("src/test/resources/openapi/oas-3.1-schema-2022-10-07.json");
  private static final File EXAMPLE_RESPONSE_DIR = new File ("src/test/resources/example-responses/");
  private static final String REF = "$ref";
  private static final String REF_PREFIX_COMPONENT_SCHEMAS = "#/components/schemas/";

  @NonNull
  private static SchemaRegistry _createSchemaRegistry ()
  {
    return SchemaRegistry.withDefaultDialect (SpecificationVersion.DRAFT_2020_12);
  }

  private static void _collectAllRefsRecursive (@NonNull final IJson aJson, @NonNull final List <String> aTarget)
  {
    if (aJson instanceof final IJsonObject aObj)
    {
      for (final Map.Entry <String, IJson> aEntry : aObj)
        if (REF.equals (aEntry.getKey ()) && aEntry.getValue ().isValue ())
          aTarget.add (aEntry.getValue ().getAsValue ().getAsString ());
        else
          _collectAllRefsRecursive (aEntry.getValue (), aTarget);
    }
    else
      if (aJson instanceof final IJsonArray aArray)
        for (final IJson aChild : aArray)
          _collectAllRefsRecursive (aChild, aTarget);
  }

  @Nullable
  private static IJson _resolveLocalRef (@NonNull final IJsonObject aDoc, @NonNull final String sRef)
  {
    IJson aCur = aDoc;
    for (final String sToken : sRef.substring (2).split ("/"))
    {
      if (aCur == null || !aCur.isObject ())
        return null;
      aCur = aCur.getAsObject ().get (sToken.replace ("~1", "/").replace ("~0", "~"));
    }
    return aCur;
  }

  @Nullable
  private static IJsonObject _getObjectAtPath (@NonNull final IJsonObject aRoot, @NonNull final String sPath)
  {
    IJson aCur = aRoot;
    if (!sPath.isEmpty ())
      for (final String sToken : sPath.split ("/"))
      {
        if (aCur == null)
          return null;
        if (aCur.isArray ())
          aCur = aCur.getAsArray ().get (Integer.parseInt (sToken));
        else
          aCur = aCur.isObject () ? aCur.getAsObject ().get (sToken) : null;
      }
    return aCur == null ? null : aCur.getAsObject ();
  }

  /**
   * @return The names of all component schemas that are directly referenced from an
   *         <code>allOf</code>. They must not be strict, because the other parts of the
   *         <code>allOf</code> add properties.
   */
  @NonNull
  private static ICommonsSet <String> _getAllSchemasUsedInAllOf (@NonNull final IJsonObject aSchemas)
  {
    final ICommonsSet <String> ret = new CommonsHashSet <> ();
    final List <IJsonObject> aOpen = new CommonsArrayList <> ();
    for (final Map.Entry <String, IJson> aEntry : aSchemas)
      aOpen.add (aEntry.getValue ().getAsObject ());
    while (!aOpen.isEmpty ())
    {
      final IJsonObject aObj = aOpen.remove (0);
      for (final Map.Entry <String, IJson> aEntry : aObj)
      {
        final IJson aValue = aEntry.getValue ();
        if ("allOf".equals (aEntry.getKey ()) && aValue.isArray ())
        {
          for (final IJson aPart : aValue.getAsArray ())
          {
            final IJsonObject aPartObj = aPart.getAsObject ();
            final String sRef = aPartObj.getAsString (REF);
            if (sRef != null)
              ret.add (sRef.substring (REF_PREFIX_COMPONENT_SCHEMAS.length ()));
          }
        }
        if (aValue.isObject ())
          aOpen.add (aValue.getAsObject ());
        else
          if (aValue.isArray ())
            for (final IJson aChild : aValue.getAsArray ())
              if (aChild.isObject ())
                aOpen.add (aChild.getAsObject ());
      }
    }
    return ret;
  }

  /**
   * Create a JSON Schema that checks a JSON instance against one component schema of the OpenAPI
   * document.
   *
   * @param sSchemaName
   *        The component schema name.
   * @return The JSON Schema. Never <code>null</code>.
   */
  @NonNull
  private static Schema _getStrictComponentSchema (@NonNull final String sSchemaName)
  {
    final IJsonObject aSchemas = PhormOpenAPI.getDocument (true, null)
                                             .getAsObject ("components")
                                             .getAsObject ("schemas");
    assertNotNull ("Unknown component schema '" + sSchemaName + "'", aSchemas.get (sSchemaName));

    final ICommonsSet <String> aUsedInAllOf = _getAllSchemasUsedInAllOf (aSchemas);
    for (final Map.Entry <String, IJson> aEntry : aSchemas)
      if (!aUsedInAllOf.contains (aEntry.getKey ()))
      {
        final IJsonObject aSchema = aEntry.getValue ().getAsObject ();
        if ("object".equals (aSchema.getAsString ("type")) || aSchema.containsKey ("allOf"))
          aSchema.add ("unevaluatedProperties", false);
      }

    final IJsonObject aJsonSchema = new JsonObject ().add ("$schema", SpecificationVersion.DRAFT_2020_12.getDialectId ())
                                                     .add (REF, REF_PREFIX_COMPONENT_SCHEMAS + sSchemaName)
                                                     .add ("components", new JsonObject ().add ("schemas", aSchemas));
    return _createSchemaRegistry ().getSchema (aJsonSchema.getAsJsonString ());
  }

  private static void _assertValid (@NonNull final String sSchemaName,
                                    @NonNull final String sJson,
                                    @NonNull final String sContext)
  {
    final List <Error> aErrors = _getStrictComponentSchema (sSchemaName).validate (sJson, InputFormat.JSON);
    assertTrue (sContext + " is not valid according to '" + sSchemaName + "': " + aErrors, aErrors.isEmpty ());
  }

  @Test
  public void testComponentSchemasFromPhive ()
  {
    final IJsonObject aJsonSchema = JsonReader.builder ()
                                              .source (new ClassPathResource (CPhiveResult.JSON_SCHEMA_PATH))
                                              .readAsObject ();
    assertNotNull (aJsonSchema);
    final IJsonObject aSchemas = PhormOpenAPI.getAsComponentSchemas (aJsonSchema);

    // The root and each definition
    assertEquals (1 + aJsonSchema.getAsObject ("$defs").size (), aSchemas.size ());
    assertTrue (aSchemas.containsKey (PhormOpenAPI.SCHEMA_PHIVE_RESULT));
    for (final String sDefName : aJsonSchema.getAsObject ("$defs").keySet ())
      assertTrue (sDefName, aSchemas.containsKey (PhormOpenAPI.SCHEMA_PREFIX_PHIVE_RESULT_DEF + sDefName));

    // No JSON Schema document keywords remain
    final IJsonObject aRoot = aSchemas.getAsObject (PhormOpenAPI.SCHEMA_PHIVE_RESULT);
    assertNull (aRoot.get ("$schema"));
    assertNull (aRoot.get ("$id"));
    assertNull (aRoot.get ("$defs"));

    // All references point to component schemas
    final List <String> aRefs = new CommonsArrayList <> ();
    _collectAllRefsRecursive (aSchemas, aRefs);
    assertFalse (aRefs.isEmpty ());
    for (final String sRef : aRefs)
      assertTrue (sRef, aSchemas.containsKey (sRef.substring (REF_PREFIX_COMPONENT_SCHEMAS.length ())));
  }

  @Test
  public void testDocumentIsValidOpenAPI ()
  {
    final IJsonObject aDoc = PhormOpenAPI.getDocument (true, "http://localhost:8080/phorm");
    assertEquals ("3.1.0", aDoc.getAsString ("openapi"));
    assertNotNull (aDoc.getAsObject ("info").getAsString ("version"));
    assertEquals ("http://localhost:8080/phorm",
                  aDoc.getAsArray ("servers").getObjectAtIndex (0).getAsString ("url"));

    // Valid according to the official JSON Schema of OpenAPI 3.1
    final Schema aOASSchema = _createSchemaRegistry ().getSchema (SimpleFileIO.getFileAsString (OAS_SCHEMA,
                                                                                               StandardCharsets.UTF_8));
    final List <Error> aErrors = aOASSchema.validate (aDoc.getAsJsonString (), InputFormat.JSON);
    assertTrue (aErrors.toString (), aErrors.isEmpty ());

    // All local references can be resolved
    final List <String> aRefs = new CommonsArrayList <> ();
    _collectAllRefsRecursive (aDoc, aRefs);
    for (final String sRef : aRefs)
    {
      assertTrue ("Only local references are supported: " + sRef, sRef.startsWith ("#/"));
      assertNotNull ("Failed to resolve " + sRef, _resolveLocalRef (aDoc, sRef));
    }

    // All component schemas are valid JSON Schemas
    for (final String sSchemaName : aDoc.getAsObject ("components").getAsObject ("schemas").keySet ())
      assertNotNull (sSchemaName, _getStrictComponentSchema (sSchemaName));
  }

  @Test
  public void testAdminAPI ()
  {
    final IJsonObject aPathsWithAdmin = PhormOpenAPI.getDocument (true, null).getAsObject ("paths");
    assertTrue (aPathsWithAdmin.containsKey ("/api/admin/repositories"));
    assertTrue (aPathsWithAdmin.containsKey ("/api/admin/repositories/reload"));

    final IJsonObject aPathsWithoutAdmin = PhormOpenAPI.getDocument (false, null).getAsObject ("paths");
    assertEquals (aPathsWithAdmin.size () - 2, aPathsWithoutAdmin.size ());
    for (final String sPath : aPathsWithoutAdmin.keySet ())
      assertFalse (sPath, sPath.startsWith (PhormOpenAPI.PATH_PREFIX_ADMIN));

    // The cached document is not modified
    assertTrue (PhormOpenAPI.getDocument (true, null).getAsObject ("paths").containsKey ("/api/admin/repositories"));
    assertNull (PhormOpenAPI.getDocument (true, null).get ("servers"));
  }

  @Test
  public void testExampleResponses ()
  {
    // Ordered, so that the longer prefixes match first
    final ICommonsOrderedMap <String, String> aPrefixToSchema = new CommonsLinkedHashMap <> ();
    aPrefixToSchema.put ("validate-", "ValidateResponse");
    aPrefixToSchema.put ("dd_and_validate-", "DDAndValidateResponse");
    aPrefixToSchema.put ("hybrid_validate-", "HybridValidateResponse");
    aPrefixToSchema.put ("determinedoctype", "DocumentDetails");
    aPrefixToSchema.put ("get-version", "VersionResponse");
    aPrefixToSchema.put ("get-vesids", "VESIDListResponse");
    aPrefixToSchema.put ("admin-repositories-reload", "AdminReloadRepositoriesResponse");
    aPrefixToSchema.put ("admin-repositories", "AdminRepositoriesResponse");
    aPrefixToSchema.put ("ready", "ReadyResponse");
    aPrefixToSchema.put ("status", "StatusResponse");

    final File [] aFiles = EXAMPLE_RESPONSE_DIR.listFiles ( (d, n) -> n.endsWith (".json"));
    assertNotNull (aFiles);
    assertTrue (aFiles.length >= aPrefixToSchema.size ());
    for (final File f : aFiles)
    {
      String sSchemaName = null;
      for (final Map.Entry <String, String> aEntry : aPrefixToSchema.entrySet ())
        if (f.getName ().startsWith (aEntry.getKey ()))
        {
          sSchemaName = aEntry.getValue ();
          break;
        }
      if (sSchemaName == null)
        fail ("No schema is defined for the example response " + f.getName ());
      LOGGER.info (f.getName () + " -> " + sSchemaName);
      _assertValid (sSchemaName, SimpleFileIO.getFileAsString (f, StandardCharsets.UTF_8), f.getName ());
    }
  }

  @Test
  public void testUndescribedFieldsAreRejected ()
  {
    final File f = new File (EXAMPLE_RESPONSE_DIR, "validate-invalid-schematron.json");
    final Schema aSchema = _getStrictComponentSchema ("ValidateResponse");

    // At the top level, in a validation layer, in an item, in the VES
    final String [] aPaths = { "", "results/1", "results/1/items/0", "ves", "ves/status" };
    for (final String sPath : aPaths)
    {
      final IJsonObject aJson = JsonReader.builder ().source (f, StandardCharsets.UTF_8).readAsObject ();
      final IJsonObject aTarget = _getObjectAtPath (aJson, sPath);
      assertNotNull (sPath, aTarget);
      aTarget.add ("undescribed", "value");
      assertFalse ("Undescribed field at '" + sPath + "' was not detected",
                   aSchema.validate (aJson.getAsJsonString (), InputFormat.JSON).isEmpty ());
    }
  }

  @Test
  public void testCreatedResponses ()
  {
    // A result with all optional fields of an item and all kinds of layers
    final ValidationResultList aVRL = new ValidationResultList (null);
    final ErrorList aErrors = new ErrorList ();
    aErrors.add (SingleError.builderError ()
                            .errorID ("R001")
                            .errorFieldName ("/Invoice")
                            .errorLocation (new SimpleLocation ("in-memory", 3, 7))
                            .errorText ("Business process MUST be provided.")
                            .linkedException (new IllegalStateException ("oops"))
                            .build ());
    aErrors.add (SingleError.builderWarn ().dateTime (LocalDateTime.now ()).errorText ("Just a warning").build ());
    aVRL.add (new ValidationResult (new ValidationArtefact (EValidationType.XSD, new ClassPathResource ("a.xsd")),
                                    aErrors,
                                    EExtendedValidity.INVALID,
                                    Duration.ofMillis (2)));
    aVRL.add (ValidationResult.createNotApplicableResult (new ValidationArtefact (EValidationType.SCHEMATRON_XSLT2,
                                                                                  new ClassPathResource ("c.xslt")),
                                                          Duration.ZERO));
    aVRL.add (ValidationResult.createSkippedResult (new ValidationArtefact (EValidationType.SCHEMATRON_XSLT2,
                                                                            new ClassPathResource ("d.xslt"))));

    final IJsonObject aJson = new JsonObject ();
    CommonAPIInvoker.invoke (aJson, () -> {});
    PhormResultHelper.applyTo (aJson, new PhiveResultCreator ().create (aVRL, Locale.US));
    _assertValid ("ValidateResponse", aJson.getAsJsonString (), "Created validation response");

    // An unexpected exception in the hybrid validation
    final IJsonObject aExceptionJson = new JsonObject ();
    CommonAPIInvoker.invoke (aExceptionJson, () -> {
      throw new IllegalStateException ("Unexpected");
    });
    assertNotNull (aExceptionJson.getAsObject (CPhiveResult.EXCEPTION));
    _assertValid ("HybridValidateResponse", aExceptionJson.getAsJsonString (), "Created exception response");
  }
}
