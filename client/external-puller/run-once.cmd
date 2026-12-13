@echo off
setlocal enabledelayedexpansion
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
rem 每个指标跑之前先打一行 RUN_BEGIN / RUN_SKIP，跑完打 RUN_END 或 RUN_FAIL。
rem 调度脚本按这些行把结果对到具体任务；只看 RESULT 顺序会因为跳过而错位。
set "ENABLED_FILE=%~dp0enabled-metrics.txt"
rem 第 2、3 个参数用于补采：回看天数、分页上限
set "EXTRA_OPTS="
if not "%~2"=="" set "EXTRA_OPTS=--lookback-days %~2 --max-pages %~3"
for %%M in (temperature humidity light) do (
  call :IsEnabled %%M
  if errorlevel 1 (
    echo RUN_SKIP metric=%%M
    echo Skipping %%M: task disabled in system.
  ) else (
    echo RUN_BEGIN metric=%%M
    java -cp "web\WEB-INF\classes;web\WEB-INF\lib\json.jar" greenhouse.environment.external.ExternalSamplePuller --config "%~dp0external-fetch-%%M.local.json" --repeat %ROW_LIMIT% %EXTRA_ARGS% %EXTRA_OPTS%
    set "CODE=!errorlevel!"
    if "!CODE!"=="3" (
      echo RUN_FAIL metric=%%M code=3
      echo Session expired. Renew the platform login before retrying.
      popd
      exit /b 3
    )
    if "!CODE!"=="0" (
      echo RUN_END metric=%%M
    ) else (
      echo RUN_FAIL metric=%%M code=!CODE!
      echo Metric %%M failed with code !CODE!; continuing with the rest.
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
