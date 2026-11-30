@REM
@REM Copyright (C) 2022-2026 Philip Helger (www.helger.com)
@REM philip[at]helger[dot]com
@REM
@REM Licensed under the Apache License, Version 2.0 (the "License");
@REM you may not use this file except in compliance with the License.
@REM You may obtain a copy of the License at
@REM
@REM         http://www.apache.org/licenses/LICENSE-2.0
@REM
@REM Unless required by applicable law or agreed to in writing, software
@REM distributed under the License is distributed on an "AS IS" BASIS,
@REM WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
@REM See the License for the specific language governing permissions and
@REM limitations under the License.
@REM

@echo off

if "%1"=="" (
  echo Usage: %~nx0 ^<phorm version^>
  goto error
)

cd ..
call mvn clean install
if errorlevel 1 goto error

docker build --pull --build-arg PHORM_VERSION=%1 -t phelger/phorm .
if errorlevel 1 goto error

docker tag phelger/phorm phelger/valsvc

goto end
:error
echo ERROR
:end
