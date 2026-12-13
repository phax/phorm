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
package com.helger.phorm;

import org.jspecify.annotations.NonNull;

import com.helger.annotation.concurrent.Immutable;
import com.helger.base.exception.InitializationException;
import com.helger.base.version.BuildVersionInfo;
import com.helger.base.version.Version;

/**
 * Validation Service version number
 *
 * @author Philip Helger
 */
@Immutable
public final class AppVersion
{
  public static final String PHORM_VERSION_FILENAME = "phorm-version.properties";

  /**
   * The version number of the Phorm read from the internal properties file. Never
   * <code>null</code>.
   *
   * @since 3.1.4
   */
  public static final String BUILD_VERSION;
  /**
   * The build timestamp of the Phorm read from the internal properties file. Never
   * <code>null</code>.
   *
   * @since 3.1.4
   */
  public static final String BUILD_TIMESTAMP;
  /**
   * The version number of the Phorm as a parsed {@link Version}, e.g. to access only the major and
   * minor version. A qualifier like <code>SNAPSHOT</code> is part of it. Never <code>null</code>.
   *
   * @since 3.1.4
   */
  public static final Version BUILD_VERSION_PARSED;

  static
  {
    // Read version number
    final BuildVersionInfo aInfo = BuildVersionInfo.readFromClassPath (AppVersion.class, PHORM_VERSION_FILENAME);

    BUILD_VERSION = aInfo.getVersion ();
    if (BuildVersionInfo.UNDEFINED.equals (BUILD_VERSION))
      throw new InitializationException ("Error determining Validation Service version number!");

    BUILD_TIMESTAMP = aInfo.getTimestamp ();
    if (BuildVersionInfo.UNDEFINED.equals (BUILD_TIMESTAMP))
      throw new InitializationException ("Error determining Validation Service build timestamp!");

    BUILD_VERSION_PARSED = Version.parse (BUILD_VERSION);
  }

  private AppVersion ()
  {}

  /**
   * @return The version number of the Phorm read from the internal properties file. Never
   *         <code>null</code>.
   * @deprecated Use {@link #BUILD_VERSION} instead
   */
  @NonNull
  @Deprecated (forRemoval = true, since = "3.1.4")
  public static String getVersionNumber ()
  {
    return BUILD_VERSION;
  }

  /**
   * @return The version number of the Phorm as a parsed {@link Version}, e.g. to access only the
   *         major and minor version. A qualifier like <code>SNAPSHOT</code> is part of it. Never
   *         <code>null</code>.
   * @since 2.2.18
   * @deprecated Use {@link #BUILD_VERSION_PARSED} instead
   */
  @NonNull
  @Deprecated (forRemoval = true, since = "3.1.4")
  public static Version getVersion ()
  {
    return BUILD_VERSION_PARSED;
  }

  /**
   * @return The build timestamp of the Phorm read from the internal properties file. Never
   *         <code>null</code>.
   * @deprecated Use {@link #BUILD_TIMESTAMP} instead
   */
  @NonNull
  @Deprecated (forRemoval = true, since = "3.1.4")
  public static String getBuildTimestamp ()
  {
    return BUILD_TIMESTAMP;
  }
}
