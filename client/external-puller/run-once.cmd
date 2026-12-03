@echo off
setlocal
pushd "%~dp0..\.."
if errorlevel 1 exit /b 1
if not exist "web\WEB-INF\classes\greenhouse\environment\external\ExternalSamplePuller.class" (
  echo Missing compiled collector. Rebuild the project first.
  popd
  exit /b 1
)
set "ROW_LIMIT=10"
set "EXTRA_ARGS="
if /I "%~1"=="dry" set "EXTRA_ARGS=--dry-run"
if /I "%~1"=="full" set "ROW_LIMIT=100000"
if not "%~1"=="" if /I not "%~1"=="dry" if /I not "%~1"=="full" (
  echo Usage: run-once.cmd [dry^|full]
  popd
  exit /b 1
)
for %%M in (temperature humidity light) do (
  echo Collecting %%M...
  java -cp "web\WEB-INF\classes;web\WEB-INF\lib\json.jar" greenhouse.environment.external.ExternalSamplePuller --config "%~dp0external-fetch-%%M.local.json" --repeat %ROW_LIMIT% %EXTRA_ARGS%
  if errorlevel 1 (
    echo Collection stopped. Review the error above before retrying.
    popd
    exit /b 1
  )
)
popd
exit /b 0
