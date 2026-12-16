@echo off
setlocal enabledelayedexpansion
pushd "%~dp0..\.."
if errorlevel 1 exit /b 1
if not exist "web\WEB-INF\classes\greenhouse\environment\external\ExternalSamplePuller.class" (
  echo Missing compiled collector. Rebuild the project first.
  popd
  exit /b 1
)
rem 参数：1=模式(dry|full|-) 2=回看天数(-=默认) 3=分页上限(-=默认) 4=窗口开始(-=用配置) 5=窗口结束(-=用配置)
rem 时间格式 yyyy-MM-ddTHH:mm:ss（不带空格，cmd 里好传）
set "MODE=%~1"
set "LOOKBACK=%~2"
set "MAXPAGES=%~3"
set "WINSTART=%~4"
set "WINEND=%~5"
if "%MODE%"=="-" set "MODE="
if "%LOOKBACK%"=="-" set "LOOKBACK="
if "%MAXPAGES%"=="-" set "MAXPAGES="
if "%WINSTART%"=="-" set "WINSTART="
if "%WINEND%"=="-" set "WINEND="
set "ROW_LIMIT=10"
set "EXTRA_ARGS="
if /I "%MODE%"=="dry" set "EXTRA_ARGS=--dry-run"
if /I "%MODE%"=="full" set "ROW_LIMIT=100000"
if not "%MODE%"=="" if /I not "%MODE%"=="dry" if /I not "%MODE%"=="full" (
  echo Usage: run-once.cmd [dry^|full^|-] [lookback^|-] [maxpages^|-] [window-start^|-] [window-end^|-]
  popd
  exit /b 1
)
set "PULL_OPTS="
if not "%LOOKBACK%"=="" set "PULL_OPTS=%PULL_OPTS% --lookback-days %LOOKBACK%"
if not "%MAXPAGES%"=="" set "PULL_OPTS=%PULL_OPTS% --max-pages %MAXPAGES%"
if not "%WINSTART%"=="" set "PULL_OPTS=%PULL_OPTS% --window-start %WINSTART%"
if not "%WINEND%"=="" set "PULL_OPTS=%PULL_OPTS% --window-end %WINEND%"
rem 每个指标跑之前先打一行 RUN_BEGIN / RUN_SKIP，跑完打 RUN_END 或 RUN_FAIL。
rem 调度脚本按这些行把结果对到具体任务；只看 RESULT 顺序会因为跳过而错位。
set "ENABLED_FILE=%~dp0enabled-metrics.txt"
for %%M in (temperature humidity light) do (
  call :IsEnabled %%M
  if errorlevel 1 (
    echo RUN_SKIP metric=%%M
    echo Skipping %%M: task disabled in system.
  ) else (
    echo RUN_BEGIN metric=%%M
    java -cp "web\WEB-INF\classes;web\WEB-INF\lib\json.jar" greenhouse.environment.external.ExternalSamplePuller --config "%~dp0external-fetch-%%M.local.json" --repeat %ROW_LIMIT% %EXTRA_ARGS% %PULL_OPTS%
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
