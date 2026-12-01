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

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import com.helger.base.exception.InitializationException;
import com.helger.diagnostics.error.list.ErrorList;

/**
 * Test class for class {@link AppValidator}.
 *
 * @author Philip Helger
 */
public class AppValidatorTest
{
  @Test
  public void testBasic ()
  {
    // Make sure the registrations all work
    assertNotNull (AppValidator.getAllVESSorted ());
    // Loading all VES and the (not configured) external repositories makes phorm ready
    assertTrue (AppValidatorReadiness.loadAllVES ());
    assertTrue (AppValidatorReadiness.isReady ());
  }

  @Test
  public void testReadinessAfterReload ()
  {
    assertTrue (AppValidatorReadiness.loadAllVES ());
    try
    {
      AppValidatorReadiness.onExternalRepositoriesReloaded (false);
      assertFalse (AppValidatorReadiness.isReady ());
    }
    finally
    {
      AppValidatorReadiness.onExternalRepositoriesReloaded (true);
    }
    assertTrue (AppValidatorReadiness.isReady ());
  }

  @Test
  public void testBuiltinNotRegisteredWithoutExternalRepositories ()
  {
    // Previous tests may have loaded the external repositories of a local configuration
    assertTrue (AppValidator.loadExternalRepositories (null, ERepositoryLoadTrigger.RELOAD, new ErrorList ())
                            .isSuccess ());
    AppValidator.setBuiltinVESRegistered (false);
    try
    {
      assertThrows (InitializationException.class, () -> AppValidator.initExternalRepositories (null));
    }
    finally
    {
      AppValidator.setBuiltinVESRegistered (true);
    }
    // Allowed with the built-in VES
    AppValidator.initExternalRepositories (null);
  }
}
