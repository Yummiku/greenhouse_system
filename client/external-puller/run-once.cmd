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
rem 第15周：采集任务可以在系统页面里单独启停。计划任务脚本会把启用的指标写进
rem enabled-metrics.txt；文件存在时只跑列出的指标，文件不存在则按原来的全量运行。
set "ENABLED_FILE=%~dp0enabled-metrics.txt"
for %%M in (temperature humidity light) do (
  call :IsEnabled %%M
  if errorlevel 1 (
    echo Skipping %%M: task disabled in system.
  ) else (
    echo Collecting %%M...
    java -cp "web\WEB-INF\classes;web\WEB-INF\lib\json.jar" greenhouse.environment.external.ExternalSamplePuller --config "%~dp0external-fetch-%%M.local.json" --repeat %ROW_LIMIT% %EXTRA_ARGS%
    if errorlevel 1 (
      echo Collection stopped. Review the error above before retrying.
      popd
      exit /b 1
    )
  )
)
popd
exit /b 0

:IsEnabled
if not exist "%ENABLED_FILE%" exit /b 0
findstr /I /X /C:"%~1" "%ENABLED_FILE%" >nul 2>&1
if errorlevel 1 exit /b 1
exit /b 0
