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

import java.time.OffsetDateTime;

import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.bridge.SLF4JBridgeHandler;

import com.helger.annotation.style.VisibleForTesting;
import com.helger.base.CGlobal;
import com.helger.base.exception.InitializationException;
import com.helger.base.string.StringHelper;
import com.helger.commons.vendor.VendorInfo;
import com.helger.datetime.helper.PDTFactory;
import com.helger.phorm.AppConfig;
import com.helger.phorm.AppErrorHandler;
import com.helger.phorm.AppMetaManager;
import com.helger.phorm.AppSecurity;
import com.helger.phorm.CApp;
import com.helger.phorm.api.ApiGetAdminRepositories;
import com.helger.phorm.api.ApiGetAllVESIDs;
import com.helger.phorm.api.ApiGetOpenAPI;
import com.helger.phorm.api.ApiGetVersion;
import com.helger.phorm.api.ApiPostAdminReloadRepositories;
import com.helger.phorm.api.ApiPostDetermineDocDetails;
import com.helger.phorm.api.ApiPostDetermineDocTypeAndValidate;
import com.helger.phorm.api.ApiPostHybridValidate;
import com.helger.phorm.api.ApiPostValidate;
import com.helger.phorm.telemetry.PhormMetrics;
import com.helger.phorm.validation.AppValidatorReadiness;
import com.helger.photon.api.APIDescriptor;
import com.helger.photon.api.APIPath;
import com.helger.photon.api.IAPIRegistry;
import com.helger.photon.audit.DoNothingAuditManager;
import com.helger.photon.audit.IAuditManager;
import com.helger.photon.core.locale.ILocaleManager;
import com.helger.photon.core.servlet.WebAppListener;
import com.helger.photon.security.mgr.PhotonSecurityManager;
import com.helger.photon.security.mgr.PhotonSecurityManager.FactoryXML;
import com.helger.scope.singleton.SingletonHelper;
import com.helger.xservlet.requesttrack.RequestTrackerSettings;

import io.opentelemetry.api.GlobalOpenTelemetry;
import io.opentelemetry.sdk.OpenTelemetrySdk;
import io.opentelemetry.sdk.autoconfigure.AutoConfiguredOpenTelemetrySdk;
import jakarta.servlet.ServletContext;

/**
 * Callbacks for the application server
 *
 * @author Philip Helger
 */
public final class AppWebAppListener extends WebAppListener
{
  private static final Logger LOGGER = LoggerFactory.getLogger (AppWebAppListener.class);

  private static OffsetDateTime s_aStartupDateTime;
  private static OpenTelemetrySdk s_aOtelSdk;

  @Nullable
  public static OffsetDateTime getStartupDateTime ()
  {
    return s_aStartupDateTime;
  }

  public AppWebAppListener ()
  {
    setHandleStatisticsOnEnd (false);
  }

  @Override
  protected String getInitParameterDebug (@NonNull final ServletContext aSC)
  {
    return AppConfig.getGlobalDebug ();
  }

  @Override
  protected String getInitParameterProduction (@NonNull final ServletContext aSC)
  {
    return AppConfig.getGlobalProduction ();
  }

  @Override
  protected String getDataPath (@NonNull final ServletContext aSC)
  {
    return AppConfig.getDataPath ();
  }

  @Override
  protected boolean shouldCheckFileAccess (@NonNull final ServletContext aSC)
  {
    return AppConfig.isCheckFileAccess ();
  }

  @Override
  protected String getInitParameterNoStartupInfo (@NonNull final ServletContext aSC)
  {
    return "true";
  }

  @Override
  protected void initGlobalSettings ()
  {
    s_aStartupDateTime = PDTFactory.getCurrentOffsetDateTimeUTC ();

    // Internal stuff:
    VendorInfo.setInceptionYear (2022);

    // Avoid startup error logs
    SingletonHelper.setDebugConsistency (false);

    // Logging: JUL to SLF4J
    SLF4JBridgeHandler.removeHandlersForRootLogger ();
    SLF4JBridgeHandler.install ();

    // Request tracker
    RequestTrackerSettings.setLongRunningRequestsCheckEnabled (true);
    RequestTrackerSettings.setLongRunningRequestCheckIntervalMilliseconds (10 * CGlobal.MILLISECONDS_PER_SECOND);
    RequestTrackerSettings.setParallelRunningRequestsCheckEnabled (true);

    // Check configuration
    // This property is by default in the "private-application.properties" file
    if (StringHelper.isEmpty (AppConfig.getAPIRequiredToken ()))
      throw new InitializationException ("The configuration property 'phorm.api.requiredtoken' is not set or empty. This is a required configuration.");

    // OpenTelemetry SDK init. Without this, no OpenTelemetry instance is registered globally and
    // every Telemetry.* call is a cheap no-op all the way down.
    if (AppConfig.isTelemetryEnabled ())
    {
      LOGGER.info ("Initialising OpenTelemetry SDK via autoconfigure");
      // Deliberately built without "setResultAsGlobal ()" and registered in a separate step below.
      // That method registers from inside "build ()" and throws if a global instance is already
      // present - realistically when this application runs with the OpenTelemetry Java agent -
      // which would abort the startup and leak the SDK that was just built, because the exception
      // leaves no handle to close it. Shutdown is ours in beforeContextDestroyed, hence
      // "disableShutdownHook ()".
      final OpenTelemetrySdk aSdk = AutoConfiguredOpenTelemetrySdk.builder ()
                                                                  .disableShutdownHook ()
                                                                  .build ()
                                                                  .getOpenTelemetrySdk ();
      try
      {
        GlobalOpenTelemetry.set (aSdk);
        // Only what we registered ourselves may be shut down by us later
        s_aOtelSdk = aSdk;
        LOGGER.info ("Successfully installed the OpenTelemetry SDK: " + aSdk.getClass ().getName ());
      }
      catch (final IllegalStateException ex)
      {
        LOGGER.warn ("An OpenTelemetry instance is already registered globally - keeping it and shutting down the SDK that was created here. " +
                     "If this application runs with the OpenTelemetry Java agent, set 'phorm.telemetry.enabled=false' and let the agent do the instrumentation.",
                     ex);
        aSdk.close ();
      }

      // Touch the metrics holder so the observable gauge gets registered with the meter provider.
      // This must stay AFTER the registration above: an instrument is bound to the meter it was
      // created from, so an instrument created before a global instance exists stays a no-op for
      // the lifetime of the JVM - that binding is not re-resolved later
      PhormMetrics.init ();
    }
    else
    {
      LOGGER.info ("OpenTelemetry SDK is disabled (set 'phorm.telemetry.enabled=true' to enable)");
    }
  }

  @Override
  protected void beforeContextDestroyed (@NonNull final ServletContext aSC)
  {
    if (s_aOtelSdk != null)
    {
      LOGGER.info ("Shutting down OpenTelemetry SDK");
      try
      {
        s_aOtelSdk.close ();
      }
      catch (final RuntimeException ex)
      {
        LOGGER.warn ("Error shutting down OpenTelemetry SDK: " + ex.getMessage ());
      }
      s_aOtelSdk = null;
    }
  }

  @Override
  protected void initLocales (@NonNull final ILocaleManager aLocaleMgr)
  {
    aLocaleMgr.registerLocale (CApp.DEFAULT_LOCALE);
    aLocaleMgr.setDefaultLocale (CApp.DEFAULT_LOCALE);
  }

  @Override
  protected void initSecurity ()
  {
    PhotonSecurityManager.setFactory (new FactoryXML ()
    {
      @Override
      public IAuditManager createAuditMgr ()
      {
        // Phorm is a stateless validation service - avoid writing audit files
        return new DoNothingAuditManager ();
      }
    });
    // Set all security related stuff
    AppSecurity.init ();
  }

  @Override
  protected void initManagers ()
  {
    AppErrorHandler.doSetup ();
    AppMetaManager.getInstance ();

    // Load all built-in VES and the external repositories without delaying the startup - "/ready"
    // reports when it is done
    AppValidatorReadiness.startLoadingInBackground ();
  }

  /**
   * Register all APIs. Every API registered here must be described in the OpenAPI document (see
   * {@link com.helger.phorm.api.PhormOpenAPI}).
   *
   * @param aAPIRegistry
   *        The registry to register to. May not be <code>null</code>.
   * @param bAdminAPI
   *        <code>true</code> to also register the admin API.
   */
  @VisibleForTesting
  static void registerAPIs (@NonNull final IAPIRegistry aAPIRegistry, final boolean bAdminAPI)
  {
    aAPIRegistry.registerAPI (new APIDescriptor (APIPath.post ("/validate/{vesid}"), ApiPostValidate.class));
    aAPIRegistry.registerAPI (new APIDescriptor (APIPath.post ("/dd_and_validate"),
                                                 ApiPostDetermineDocTypeAndValidate.class));
    aAPIRegistry.registerAPI (new APIDescriptor (APIPath.post ("/hybrid_validate"), ApiPostHybridValidate.class));
    aAPIRegistry.registerAPI (new APIDescriptor (APIPath.get ("/get/vesids"), ApiGetAllVESIDs.class));
    aAPIRegistry.registerAPI (new APIDescriptor (APIPath.get ("/get/version"), ApiGetVersion.class));
    aAPIRegistry.registerAPI (new APIDescriptor (APIPath.post ("/determinedoctype"), ApiPostDetermineDocDetails.class));
    aAPIRegistry.registerAPI (new APIDescriptor (APIPath.get ("/openapi.json"), ApiGetOpenAPI.class));

    if (bAdminAPI)
    {
      aAPIRegistry.registerAPI (new APIDescriptor (APIPath.get ("/admin/repositories"), ApiGetAdminRepositories.class));
      aAPIRegistry.registerAPI (new APIDescriptor (APIPath.post ("/admin/repositories/reload"),
                                                   ApiPostAdminReloadRepositories.class));
    }
  }

  @Override
  protected void initAPI (@NonNull final IAPIRegistry aAPIRegistry)
  {
    // The admin API is only available if an admin token is configured
    final boolean bAdminAPI = StringHelper.isNotEmpty (AppConfig.getAdminToken ());
    registerAPIs (aAPIRegistry, bAdminAPI);
    if (!bAdminAPI)
      LOGGER.info ("The admin API is disabled, because 'phorm.api.admin.token' is not set");
  }
}
