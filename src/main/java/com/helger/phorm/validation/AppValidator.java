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
package com.helger.phorm.validation;

import java.io.File;
import java.time.OffsetDateTime;
import java.util.Comparator;
import java.util.Locale;

import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.helger.annotation.Nonnegative;
import com.helger.annotation.concurrent.GuardedBy;
import com.helger.annotation.style.ReturnsMutableCopy;
import com.helger.annotation.style.VisibleForTesting;
import com.helger.base.concurrent.SimpleReadWriteLock;
import com.helger.base.exception.InitializationException;
import com.helger.base.state.ESuccess;
import com.helger.base.string.StringHelper;
import com.helger.base.string.StringImplode;
import com.helger.collection.commons.CommonsArrayList;
import com.helger.collection.commons.CommonsLinkedHashMap;
import com.helger.collection.commons.ICommonsList;
import com.helger.collection.commons.ICommonsOrderedMap;
import com.helger.datetime.helper.PDTFactory;
import com.helger.diagnostics.error.SingleError;
import com.helger.diagnostics.error.list.ErrorList;
import com.helger.diver.api.coord.DVRCoordinate;
import com.helger.phive.api.execute.ValidationExecutionManager;
import com.helger.phive.api.executorset.IValidationExecutorSet;
import com.helger.phive.api.executorset.ValidationExecutorSetRegistry;
import com.helger.phive.api.result.ValidationResultList;
import com.helger.phive.api.validity.IValidityDeterminator;
import com.helger.phive.rules.all.PhiveRulesValidation;
import com.helger.phive.rules.all.legacy.PhiveRulesLegacyValidation;
import com.helger.phive.ves.engine.load.LoadedVES;
import com.helger.phive.xml.source.IValidationSourceXML;
import com.helger.phorm.AppConfig;
import com.helger.phorm.CApp;
import com.helger.phorm.repo.ExternalVES;
import com.helger.phorm.repo.ExternalVESLoader;
import com.helger.phorm.telemetry.CPhormTelemetry;
import com.helger.phorm.telemetry.PhormMetrics;
import com.helger.telemetry.ETelemetrySpanKind;
import com.helger.telemetry.Telemetry;
import com.helger.telemetry.TelemetryAttributes;

/**
 * Default validation repository
 *
 * @author Philip Helger
 */
public class AppValidator
{
  private static final Logger LOGGER = LoggerFactory.getLogger (AppValidator.class);

  /**
   * All built-in VES. They are only loaded on first access of this class: when they are registered
   * or when a requirement of an external VES can't be resolved within its repository. The JVM
   * guarantees that the class is initialised exactly once.
   */
  private static final class BuiltinVES
  {
    // Never changes after the static initialisation and has its own lock
    static final ValidationExecutorSetRegistry <IValidationSourceXML> BUILT_IN_VESREG = new ValidationExecutorSetRegistry <> ();
    static final int COUNT;
    static
    {
      LOGGER.info ("Loading all built-in VES");
      PhiveRulesValidation.initPhiveRules (BUILT_IN_VESREG);
      PhiveRulesLegacyValidation.initPhiveRulesLegacy (BUILT_IN_VESREG);
      COUNT = BUILT_IN_VESREG.getAll ().size ();
      LOGGER.info ("Finished loading " + COUNT + " built-in VES");
    }

    private BuiltinVES ()
    {}
  }

  private static final ValidationExecutorSetRegistry <IValidationSourceXML> VESREG = new ValidationExecutorSetRegistry <> ();
  private static final IValidityDeterminator <IValidationSourceXML> VD = IValidityDeterminator.createDefault ();
  // Guards the registry against lookups while the external VES are swapped
  private static final SimpleReadWriteLock RW_LOCK = new SimpleReadWriteLock ();
  // Key is the VESID, value is the repository ID
  @GuardedBy ("RW_LOCK")
  private static final ICommonsOrderedMap <DVRCoordinate, String> EXTERNAL_VESIDS = new CommonsLinkedHashMap <> ();
  @GuardedBy ("RW_LOCK")
  private static final ICommonsList <String> EXTERNAL_REPO_IDS = new CommonsArrayList <> ();
  @GuardedBy ("RW_LOCK")
  private static OffsetDateTime s_aExternalLoadDT;
  @GuardedBy ("RW_LOCK")
  private static boolean s_bBuiltinVESRegistered = false;
  static
  {
    if (AppConfig.isBuiltinRulesEnabled ())
      setBuiltinVESRegistered (true);
    else
      LOGGER.info ("The built-in VES are not registered, as configured. They are only loaded if an external VES requires one of them");
  }

  private AppValidator ()
  {}

  /**
   * Register or unregister all built-in VES. Registering loads them, if they are not yet loaded.
   * The built-in VES stay available for the resolution of requirements of external VES in any case.
   * Only allowed while no external VES are loaded, because their VESIDs are only checked against
   * the built-in VES that are registered at the time of loading.
   *
   * @param bRegistered
   *        <code>true</code> to register all built-in VES, <code>false</code> to unregister them.
   * @throws IllegalStateException
   *         if external VES are loaded
   * @since 3.0.1
   */
  @VisibleForTesting
  static void setBuiltinVESRegistered (final boolean bRegistered)
  {
    RW_LOCK.writeLocked (() -> {
      if (bRegistered == s_bBuiltinVESRegistered)
        return;
      if (EXTERNAL_VESIDS.isNotEmpty ())
        throw new IllegalStateException ("The registration of the built-in VES can't be changed while external VES are loaded");

      // Same instances, so no additional memory for the rules is needed
      for (final IValidationExecutorSet <IValidationSourceXML> aVES : BuiltinVES.BUILT_IN_VESREG.getAll ())
        if (bRegistered)
          VESREG.registerValidationExecutorSet (aVES);
        else
          VESREG.unregisterValidationExecutorSet (aVES.getID ());
      s_bBuiltinVESRegistered = bRegistered;
    });
  }

  /**
   * @return <code>true</code> if the built-in VES are registered and can be used for validation,
   *         <code>false</code> if they are only used to resolve the requirements of external VES.
   *         Configured via <code>phorm.builtinrules.enabled</code>.
   * @since 3.0.1
   */
  public static boolean isBuiltinVESRegistered ()
  {
    return RW_LOCK.readLockedBoolean (() -> s_bBuiltinVESRegistered);
  }

  @NonNull
  public static ICommonsList <IValidationExecutorSet <IValidationSourceXML>> getAllVES ()
  {
    return RW_LOCK.readLockedGet (VESREG::getAll);
  }

  @NonNull
  public static ICommonsList <IValidationExecutorSet <IValidationSourceXML>> getAllVESSorted ()
  {
    return getAllVES ().getSortedInline (Comparator.comparing (x -> x.getID ().getAsSingleID ()));
  }

  public static boolean containsVES (@NonNull final DVRCoordinate aVESID)
  {
    return getVESOrNull (aVESID) != null;
  }

  @Nullable
  public static IValidationExecutorSet <IValidationSourceXML> getVESOrNull (@NonNull final DVRCoordinate aVESID)
  {
    return RW_LOCK.readLockedGet (() -> VESREG.getOfID (aVESID));
  }

  @Nullable
  public static String getLatestVersion (@NonNull final DVRCoordinate aVESID)
  {
    final IValidationExecutorSet <IValidationSourceXML> aLatest = RW_LOCK.readLockedGet (() -> VESREG.getLatestVersion (aVESID.getGroupID (),
                                                                                                                        aVESID.getArtifactID (),
                                                                                                                        null));
    return aLatest == null ? null : aLatest.getID ().getVersionString ();
  }

  @NonNull
  public static IValidationExecutorSet <IValidationSourceXML> getVES (@NonNull final DVRCoordinate aVESID)
  {
    final IValidationExecutorSet <IValidationSourceXML> aVES = getVESOrNull (aVESID);
    if (aVES == null)
      throw new IllegalStateException ("Unexpected VESID " + aVESID.getAsSingleID ());
    return aVES;
  }

  /**
   * Get the ID of the external repository the provided VES was loaded from.
   *
   * @param aVESID
   *        The VESID to check. May not be <code>null</code>.
   * @return <code>null</code> if the VES is unknown or one of the built-in VES.
   * @since 3.0.0
   */
  @Nullable
  public static String getExternalRepositoryIDOfVES (@NonNull final DVRCoordinate aVESID)
  {
    return RW_LOCK.readLockedGet (() -> EXTERNAL_VESIDS.get (aVESID));
  }

  /**
   * @return A copy of all VESIDs loaded from external repositories, mapped to the ID of the
   *         repository they were loaded from. Never <code>null</code>.
   * @since 3.0.0
   */
  @NonNull
  @ReturnsMutableCopy
  public static ICommonsOrderedMap <DVRCoordinate, String> getAllExternalVESIDs ()
  {
    return RW_LOCK.readLockedGet (EXTERNAL_VESIDS::getClone);
  }

  /**
   * @return The number of registered built-in VES. <code>0</code> if the built-in VES are not
   *         registered.
   * @since 3.0.0
   * @see #isBuiltinVESRegistered()
   */
  @Nonnegative
  public static int getBuiltinVESCount ()
  {
    // Don't load the built-in VES only to count them
    return isBuiltinVESRegistered () ? BuiltinVES.COUNT : 0;
  }

  /**
   * @return The number of VES currently loaded from external repositories.
   * @since 3.0.0
   */
  @Nonnegative
  public static int getExternalVESCount ()
  {
    return RW_LOCK.readLockedInt (EXTERNAL_VESIDS::size);
  }

  /**
   * @return The IDs of all external repositories in the order of declaration. Never
   *         <code>null</code>.
   * @since 3.0.0
   */
  @NonNull
  @ReturnsMutableCopy
  public static ICommonsList <String> getAllExternalRepositoryIDs ()
  {
    return RW_LOCK.readLockedGet (EXTERNAL_REPO_IDS::getClone);
  }

  /**
   * @return The date and time when the external repositories were last loaded successfully.
   *         <code>null</code> if they were never loaded.
   * @since 3.0.0
   */
  @Nullable
  public static OffsetDateTime getExternalRepositoriesLoadDateTime ()
  {
    return RW_LOCK.readLockedGet (() -> s_aExternalLoadDT);
  }

  /**
   * Resolve a VES required by an external VES, that is not contained in the repository of the
   * external VES, against the built-in VES. External VES of other repositories are never used. The
   * built-in VES are loaded, if they are not yet loaded - also if they are not registered.
   *
   * @param aRequiredVES
   *        The requirement to resolve. May not be <code>null</code>.
   * @param aErrorList
   *        The error list. Not used, as the caller reports an unresolvable requirement.
   * @return <code>null</code> if no built-in VES matches. Pseudo versions are resolved against the
   *         built-in VES only.
   */
  @Nullable
  private static IValidationExecutorSet <IValidationSourceXML> _resolveBuiltinRequirement (final LoadedVES.@NonNull RequiredVES aRequiredVES,
                                                                                           @NonNull final ErrorList aErrorList)
  {
    final IValidationExecutorSet <IValidationSourceXML> ret = BuiltinVES.BUILT_IN_VESREG.getOfID (aRequiredVES.getRequiredVESID ());
    if (ret != null)
      LOGGER.info ("Resolved the required VESID '" +
                   aRequiredVES.getRequiredVESID ().getAsSingleID () +
                   "' to the built-in VES '" +
                   ret.getID ().getAsSingleID () +
                   "'");
    return ret;
  }

  @NonNull
  private static ESuccess _loadExternalRepositories (@Nullable final File aConfigFile,
                                                     @NonNull final ErrorList aErrorList)
  {
    final ICommonsList <String> aNewRepoIDs;
    final ICommonsList <ExternalVES> aNewVES;
    if (aConfigFile == null)
    {
      // No configuration file - all external VES are removed
      aNewRepoIDs = new CommonsArrayList <> ();
      aNewVES = new CommonsArrayList <> ();
    }
    else
    {
      LOGGER.info ("Loading external repositories from '" + aConfigFile.getAbsolutePath () + "'");
      final ExternalVESLoader.LoadResult aResult = ExternalVESLoader.load (aConfigFile,
                                                                           AppValidator::_resolveBuiltinRequirement,
                                                                           aErrorList);
      if (aResult == null)
        return ESuccess.FAILURE;
      aNewRepoIDs = aResult.getAllRepositoryIDs ();
      aNewVES = aResult.getAllVES ();
    }

    return RW_LOCK.writeLockedGet (() -> {
      // Everything registered that was not loaded externally is built-in
      for (final ExternalVES aExternalVES : aNewVES)
      {
        final DVRCoordinate aVESID = aExternalVES.getVES ().getID ();
        if (VESREG.getOfID (aVESID) != null && !EXTERNAL_VESIDS.containsKey (aVESID))
          aErrorList.add (SingleError.builderError ()
                                     .errorFieldName (aExternalVES.getRepositoryID ())
                                     .errorText ("The VESID '" +
                                                 aVESID.getAsSingleID () +
                                                 "' from repository '" +
                                                 aExternalVES.getRepositoryID () +
                                                 "' is already registered as a built-in VES")
                                     .build ());
      }
      if (aErrorList.containsAtLeastOneError ())
        return ESuccess.FAILURE;

      // Remove all previously loaded external VES
      for (final DVRCoordinate aVESID : EXTERNAL_VESIDS.keySet ())
        VESREG.unregisterValidationExecutorSet (aVESID);
      EXTERNAL_VESIDS.clear ();

      // Register the new ones
      for (final ExternalVES aExternalVES : aNewVES)
      {
        VESREG.registerValidationExecutorSet (aExternalVES.getVES ());
        EXTERNAL_VESIDS.put (aExternalVES.getVES ().getID (), aExternalVES.getRepositoryID ());
      }
      EXTERNAL_REPO_IDS.setAll (aNewRepoIDs);
      s_aExternalLoadDT = aConfigFile == null ? null : PDTFactory.getCurrentOffsetDateTimeUTC ();

      LOGGER.info ("Registered " + aNewVES.size () + " VES from " + aNewRepoIDs.size () + " external repositories");
      return ESuccess.SUCCESS;
    });
  }

  /**
   * Load all VES from the repositories of the provided configuration file and replace all
   * previously loaded external VES with them. The replacement is atomic: if any error occurs,
   * nothing is changed. A VESID that is already registered as a built-in VES is an error. A VES
   * required by an external VES is searched in the same repository first and then in the built-in
   * VES - also if the built-in VES are not registered.
   *
   * @param aConfigFile
   *        The repository configuration file. May be <code>null</code> to remove all external VES.
   * @param eTrigger
   *        The reason for loading. Only used for telemetry. May not be <code>null</code>.
   * @param aErrorList
   *        The error list to be filled. May not be <code>null</code>.
   * @return {@link ESuccess#SUCCESS} if the external VES were replaced.
   * @since 3.0.0
   */
  @NonNull
  public static ESuccess loadExternalRepositories (@Nullable final File aConfigFile,
                                                   @NonNull final ERepositoryLoadTrigger eTrigger,
                                                   @NonNull final ErrorList aErrorList)
  {
    return Telemetry.withSpan (CPhormTelemetry.SPAN_REPOSITORIES_LOAD, ETelemetrySpanKind.INTERNAL, aSpan -> {
      aSpan.setAttribute (CPhormTelemetry.ATTR_REPOSITORIES_TRIGGER, eTrigger.getID ());
      final int nErrorsBefore = aErrorList.getErrorCount ();
      final ESuccess eSuccess = _loadExternalRepositories (aConfigFile, aErrorList);
      final boolean bSuccess = eSuccess.isSuccess ();
      final int nErrors = aErrorList.getErrorCount () - nErrorsBefore;
      aSpan.setAttribute (CPhormTelemetry.ATTR_REPOSITORIES_SUCCESS, bSuccess)
           .setAttribute (CPhormTelemetry.ATTR_REPOSITORIES_ERRORS, nErrors);
      // The counts reflect the new state only on success
      if (bSuccess)
        aSpan.setAttribute (CPhormTelemetry.ATTR_REPOSITORIES_COUNT, getAllExternalRepositoryIDs ().size ())
             .setAttribute (CPhormTelemetry.ATTR_REPOSITORIES_VES_COUNT, getAllExternalVESIDs ().size ());
      else
        aSpan.setStatusError ("Failed to load the external repositories with " + nErrors + " error(s)");
      PhormMetrics.REPOSITORY_LOADS.add (1,
                                         TelemetryAttributes.builder ()
                                                            .put ("success", bSuccess)
                                                            .put ("trigger", eTrigger.getID ())
                                                            .build ());
      return eSuccess;
    });
  }

  /**
   * @return The repository configuration file from the configuration property
   *         <code>phorm.repositories.file</code>. <code>null</code> if the property is not set.
   * @since 3.0.0
   */
  @Nullable
  public static File getConfiguredRepositoriesFile ()
  {
    final String sFile = StringHelper.trim (AppConfig.getRepositoriesFile ());
    return StringHelper.isEmpty (sFile) ? null : new File (sFile);
  }

  /**
   * Load the external repositories from the provided configuration file.
   *
   * @param aConfigFile
   *        The repository configuration file. May be <code>null</code> if none is configured.
   * @throws InitializationException
   *         if loading failed, or if no configuration file is provided although the built-in VES
   *         are not registered.
   * @since 3.0.1
   */
  @VisibleForTesting
  static void initExternalRepositories (@Nullable final File aConfigFile)
  {
    if (aConfigFile == null)
    {
      if (!isBuiltinVESRegistered ())
        throw new InitializationException ("The built-in rules are disabled ('phorm.builtinrules.enabled' is 'false'), but no external repositories are configured ('phorm.repositories.file' is empty)");
      LOGGER.info ("No external repositories are configured");
      return;
    }

    final ErrorList aErrorList = new ErrorList ();
    if (loadExternalRepositories (aConfigFile, ERepositoryLoadTrigger.STARTUP, aErrorList).isFailure ())
      throw new InitializationException ("Failed to load the external repositories from '" +
                                         aConfigFile.getAbsolutePath () +
                                         "':\n  " +
                                         StringImplode.imploder ()
                                                      .source (aErrorList.getAllFailures (),
                                                               x -> x.getAsString (CApp.DEFAULT_LOCALE))
                                                      .separator ("\n  ")
                                                      .build ());
  }

  /**
   * Load the external repositories as configured in <code>phorm.repositories.file</code>. Called
   * once after the application startup by {@link AppValidatorReadiness}.
   *
   * @throws InitializationException
   *         if loading failed, or if no external repositories are configured although the built-in
   *         VES are not registered. Phorm does not become ready in that case.
   * @since 3.0.0
   */
  public static void initExternalRepositories ()
  {
    initExternalRepositories (getConfiguredRepositoriesFile ());
  }

  @NonNull
  public static ValidationResultList validate (@NonNull final IValidationExecutorSet <IValidationSourceXML> aVES,
                                               @NonNull final IValidationSourceXML aSrc,
                                               @NonNull final Locale aDisplayLocale,
                                               @NonNull final String sVia)
  {
    final String sVESID = aVES.getID ().getAsSingleID ();
    final String sVESName = aVES.getDisplayName ();
    // null for the built-in VES
    final String sRepoID = getExternalRepositoryIDOfVES (aVES.getID ());

    return Telemetry.withSpan (CPhormTelemetry.SPAN_PHIVE_VALIDATE, ETelemetrySpanKind.INTERNAL, aSpan -> {
      aSpan.setAttribute (CPhormTelemetry.ATTR_VESID, sVESID)
           .setAttribute (CPhormTelemetry.ATTR_VESID_NAME, sVESName)
           .setAttribute (CPhormTelemetry.ATTR_VESID_REPOSITORY, sRepoID);

      final ValidationResultList aVRL = new ValidationExecutionManager <> (VD, aVES).executeValidation (aSrc,
                                                                                                        aDisplayLocale);

      final int nErrors = aVRL.getAllErrors ().size ();
      final int nFailures = aVRL.getAllFailures ().size ();
      final int nWarnings = nFailures - nErrors;
      final boolean bValid = aVRL.getOverallValidity ().isValid ();
      final long nDurationMs = aVRL.hasValidationDuration () ? aVRL.getValidationDuration ().toMillis () : 0L;

      aSpan.setAttribute (CPhormTelemetry.ATTR_VALIDATION_LAYERS, aVRL.size ())
           .setAttribute (CPhormTelemetry.ATTR_VALIDATION_ERRORS, nErrors)
           .setAttribute (CPhormTelemetry.ATTR_VALIDATION_WARNINGS, nWarnings)
           .setAttribute (CPhormTelemetry.ATTR_VALIDATION_VALID, bValid)
           .setAttribute (CPhormTelemetry.ATTR_VALIDATION_DURATION_MS, nDurationMs);

      PhormMetrics.VALIDATION_RUNS.add (1,
                                        TelemetryAttributes.builder ()
                                                           .put ("vesid", sVESID)
                                                           .put ("valid", bValid)
                                                           .put ("via", sVia)
                                                           .put ("repository", sRepoID)
                                                           .build ());
      PhormMetrics.VALIDATION_DURATION.record (nDurationMs,
                                               TelemetryAttributes.builder ()
                                                                  .put ("vesid", sVESID)
                                                                  .put ("repository", sRepoID)
                                                                  .build ());
      if (nErrors > 0)
        PhormMetrics.VALIDATION_FINDINGS.add (nErrors,
                                              TelemetryAttributes.builder ()
                                                                 .put ("vesid", sVESID)
                                                                 .put ("severity", "error")
                                                                 .build ());
      if (nWarnings > 0)
        PhormMetrics.VALIDATION_FINDINGS.add (nWarnings,
                                              TelemetryAttributes.builder ()
                                                                 .put ("vesid", sVESID)
                                                                 .put ("severity", "warn")
                                                                 .build ());
      return aVRL;
    });
  }
}
