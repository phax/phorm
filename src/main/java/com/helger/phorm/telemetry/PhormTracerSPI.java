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
package com.helger.phorm.telemetry;

import com.helger.annotation.style.IsSPIImplementation;
import com.helger.phorm.AppVersion;
import com.helger.telemetry.otel.OtelTelemetryTracerSPI;

/**
 * OpenTelemetry tracer SPI binding for phorm. Discovered via
 * {@code META-INF/services/com.helger.telemetry.ITelemetryTracerSPI}.
 *
 * @author Philip Helger
 */
@IsSPIImplementation
public final class PhormTracerSPI extends OtelTelemetryTracerSPI
{
  public PhormTracerSPI ()
  {
    super (CPhormTelemetry.SCOPE_NAME, AppVersion.BUILD_VERSION);
  }
}
