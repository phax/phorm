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

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.helger.annotation.concurrent.ThreadSafe;
import com.helger.annotation.style.VisibleForTesting;

/**
 * The readiness state of {@link AppValidator}. This is a separate class, because accessing
 * {@link AppValidator} triggers the loading of all built-in VES (if they are registered) and blocks
 * until it is finished.
 * Phorm is ready, after the built-in VES and the external repositories were loaded successfully. A
 * reload of the external repositories sets the readiness according to its result.
 *
 * @author Philip Helger
 * @since 2.2.18
 */
@ThreadSafe
public final class AppValidatorReadiness
{
  private static final Logger LOGGER = LoggerFactory.getLogger (AppValidatorReadiness.class);

  private static volatile boolean s_bReady = false;

  private AppValidatorReadiness ()
  {}

  private static void _setReady (final boolean bReady)
  {
    s_bReady = bReady;
  }

  /**
   * @return <code>true</code> if all VES are loaded and validation requests can be served,
   *         <code>false</code> if not (yet). This method never blocks.
   */
  public static boolean isReady ()
  {
    return s_bReady;
  }

  /**
   * Load all built-in VES of {@link AppValidator} and afterwards the external repositories
   * configured in <code>phorm.repositories.file</code>. Only if both succeed, the readiness changes
   * to <code>true</code>. Any error is logged and the readiness stays <code>false</code> - this
   * includes disabled built-in rules without configured external repositories.
   *
   * @return <code>true</code> if everything was loaded, <code>false</code> if not.
   */
  @VisibleForTesting
  static boolean loadAllVES ()
  {
    try
    {
      LOGGER.info ("Starting to load all VES");
      // Touching the class loads all built-in VES, if they are registered
      if (AppValidator.isBuiltinVESRegistered ())
        LOGGER.info ("Registered " + AppValidator.getBuiltinVESCount () + " built-in VES");
      else
        LOGGER.info ("The built-in VES are not registered");

      // Throws an InitializationException on error
      AppValidator.initExternalRepositories ();

      _setReady (true);
      return true;
    }
    catch (final LinkageError | RuntimeException ex)
    {
      // E.g. an ExceptionInInitializerError of the built-in VES or an InitializationException of
      // the external repositories - the readiness stays false
      LOGGER.error ("Failed to load the VES - phorm is not ready", ex);
      return false;
    }
  }

  /**
   * Called after the external repositories were reloaded via the admin API. A successful reload
   * makes phorm ready, a failed reload makes phorm not ready - even though the previously loaded VES
   * stay active.
   *
   * @param bSuccess
   *        <code>true</code> if the reload succeeded, <code>false</code> if not.
   * @since 3.0.0
   */
  public static void onExternalRepositoriesReloaded (final boolean bSuccess)
  {
    if (bSuccess != s_bReady)
      LOGGER.info ("Readiness changes to '" + bSuccess + "' after reloading the external repositories");
    _setReady (bSuccess);
  }

  /**
   * Start loading all built-in VES and the external repositories in a background thread, so that
   * the application startup is not delayed and the readiness changes to <code>true</code> without
   * a validation request. Requests arriving before the loading of the built-in VES has finished
   * wait for it.
   */
  public static void startLoadingInBackground ()
  {
    final Thread aThread = new Thread (AppValidatorReadiness::loadAllVES, "phorm-ves-loader");
    aThread.setDaemon (true);
    aThread.start ();
  }
}
