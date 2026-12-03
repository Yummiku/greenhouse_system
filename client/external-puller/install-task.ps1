param([Parameter(Mandatory=$true)][string]$ProjectRoot, [string]$Java = 'java.exe', [switch]$Preview)
$ErrorActionPreference = 'Stop'
$root = (Resolve-Path -LiteralPath $ProjectRoot).Path
$tools = Join-Path $root 'client\external-puller'
foreach ($relative in @('web\WEB-INF\lib\json.jar','web\WEB-INF\classes\greenhouse\environment\external\ExternalSamplePuller.class')) {
    if (!(Test-Path -LiteralPath (Join-Path $root $relative) -PathType Leaf)) { throw ('Missing project dependency: '+$relative) }
}
foreach ($name in @('scheduled-pull.ps1','run-once.cmd','platform-cookie.txt','collector-key.txt','external-fetch-temperature.local.json','external-fetch-humidity.local.json','external-fetch-light.local.json')) {
    if (!(Test-Path -LiteralPath (Join-Path $tools $name) -PathType Leaf)) { throw ('Missing local file: '+$name) }
}
$javaPath = (Get-Command $Java -ErrorAction Stop).Source
$powerShell = Join-Path $env:SystemRoot 'System32\WindowsPowerShell\v1.0\powershell.exe'
$runner = Join-Path $tools 'scheduled-pull.ps1'
$account = [Security.Principal.WindowsIdentity]::GetCurrent().User.Value
$firstRun = (Get-Date).AddMinutes(1).ToString('yyyy-MM-ddTHH:mm:ss')
$taskName = 'XM06-Testfood-Collector'
function Escape-Xml([string]$s) { [Security.SecurityElement]::Escape($s) }
$arguments = '-NoProfile -NonInteractive -WindowStyle Hidden -ExecutionPolicy Bypass -File "'+$runner+'" -ProjectRoot "'+$root+'" -Java "'+$javaPath+'"'
$xml = @"
<?xml version="1.0" encoding="UTF-16"?>
<Task version="1.2" xmlns="http://schemas.microsoft.com/windows/2004/02/mit/task">
  <RegistrationInfo><Description>XM06 testfood collection every 10 minutes while the current user is logged on. Logs are kept beside the collector.</Description></RegistrationInfo>
  <Triggers><TimeTrigger><Repetition><Interval>PT10M</Interval><StopAtDurationEnd>false</StopAtDurationEnd></Repetition><StartBoundary>$firstRun</StartBoundary><Enabled>true</Enabled></TimeTrigger></Triggers>
  <Principals><Principal id="Collector"><UserId>$account</UserId><LogonType>InteractiveToken</LogonType><RunLevel>LeastPrivilege</RunLevel></Principal></Principals>
  <Settings><MultipleInstancesPolicy>IgnoreNew</MultipleInstancesPolicy><DisallowStartIfOnBatteries>false</DisallowStartIfOnBatteries><StopIfGoingOnBatteries>false</StopIfGoingOnBatteries><StartWhenAvailable>true</StartWhenAvailable><Enabled>true</Enabled><ExecutionTimeLimit>PT9M</ExecutionTimeLimit><Priority>7</Priority></Settings>
  <Actions Context="Collector"><Exec><Command>$(Escape-Xml $powerShell)</Command><Arguments>$(Escape-Xml $arguments)</Arguments><WorkingDirectory>$(Escape-Xml $root)</WorkingDirectory></Exec></Actions>
</Task>
"@
[xml]$parsed = $xml
[IO.File]::WriteAllText((Join-Path $tools 'collector-task.local.xml'),$xml,[Text.Encoding]::Unicode)
if ($Preview) { Write-Output 'PREVIEW_READY: task XML generated; no task registered.'; exit 0 }
$service = New-Object -ComObject 'Schedule.Service'
$service.Connect()
$folder = $service.GetFolder('\')
$existingTasks = $folder.GetTasks(1)
for ($index = 1; $index -le $existingTasks.Count; $index++) {
    $existingName = [string]$existingTasks.Item($index).Name
    if ($existingName -eq $taskName -or $existingName -eq 'GreenhousePullRealData') {
        throw ('Existing task '+$existingName+' was preserved. Check that task before adding another collector.')
    }
}
# TASK_CREATE=2, TASK_LOGON_INTERACTIVE_TOKEN=3. No password and no overwrite.
$registered = $folder.RegisterTask($taskName,$xml,2,$account,$null,3,$null)
Write-Output ('TASK_INSTALLED: '+$taskName)
Write-Output ('FIRST_RUN='+$firstRun+'; INTERVAL=10 minutes; CURRENT_USER_LOGGED_ON_ONLY')
Write-Output ('STATUS_FILE='+ (Join-Path $tools 'scheduled-pull-status.json'))
Write-Output 'Keep the VM awake and Tomcat running. Session expiry requires normal CAPTCHA renewal.'
