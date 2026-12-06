param([Parameter(Mandatory=$true)][string]$ProjectRoot, [string]$PreviewTaskXml = '')
$ErrorActionPreference = 'Stop'
$root = (Resolve-Path -LiteralPath $ProjectRoot).Path
$tools = Join-Path $root 'client\external-puller'
$wrapper = Join-Path $tools 'run-scheduled-hidden.vbs'
if (!(Test-Path -LiteralPath $wrapper -PathType Leaf)) { throw 'Missing run-scheduled-hidden.vbs' }
$name = 'XM06-Testfood-Collector'
$folder = $null
if ($PreviewTaskXml) {
    $original = Get-Content -LiteralPath $PreviewTaskXml -Raw -Encoding Unicode
} else {
    $service = New-Object -ComObject 'Schedule.Service'; $service.Connect()
    $folder = $service.GetFolder('\'); $task = $folder.GetTask($name)
    if ($task.State -eq 4) { throw 'Task is running. Wait until this round finishes and run this update again.' }
    $original = $task.Xml
}
$xml = New-Object Xml.XmlDocument
$xml.PreserveWhitespace = $true
$xml.LoadXml($original)
$ns = New-Object Xml.XmlNamespaceManager($xml.NameTable)
$ns.AddNamespace('t','http://schemas.microsoft.com/windows/2004/02/mit/task')
$execs = @($xml.SelectNodes('/t:Task/t:Actions/t:Exec',$ns))
if ($execs.Count -ne 1) { throw 'Unexpected task action; no task was changed.' }
$exec = $execs[0]
$command = $exec.SelectSingleNode('t:Command',$ns)
$arguments = $exec.SelectSingleNode('t:Arguments',$ns)
if ([IO.Path]::GetFileName($command.InnerText) -ieq 'wscript.exe' -and $arguments.InnerText.Contains($wrapper)) {
    Write-Output 'ALREADY_HIDDEN: task already uses this launcher.'; exit 0
}
if ([IO.Path]::GetFileName($command.InnerText) -ine 'powershell.exe' -or
        !$arguments.InnerText.Contains((Join-Path $tools 'scheduled-pull.ps1'))) {
    throw 'This is not the expected collector action; no task was changed.'
}
if ($arguments.InnerText -notmatch '-Java\s+"([^"]+)"') { throw 'Cannot identify the existing Java path; no task was changed.' }
$javaPath = $Matches[1]
$principal = $xml.SelectSingleNode('/t:Task/t:Principals/t:Principal',$ns)
if ($principal.SelectSingleNode('t:LogonType',$ns).InnerText -ne 'InteractiveToken') {
    throw 'Unexpected task logon type; no task was changed.'
}
$command.InnerText = Join-Path $env:SystemRoot 'System32\wscript.exe'
$arguments.InnerText = '//B //Nologo "'+$wrapper+'" "'+$javaPath+'"'
$proposed = $xml.OuterXml
if ($PreviewTaskXml) {
    [IO.File]::WriteAllText((Join-Path $tools 'collector-task.local.xml.preview'),$proposed,[Text.Encoding]::Unicode)
    Write-Output 'PREVIEW_READY: action changed in XML only; no registered task was updated.'; exit 0
}
$backupDirectory = Join-Path $tools 'local-backups'
[IO.Directory]::CreateDirectory($backupDirectory) | Out-Null
[IO.File]::WriteAllText((Join-Path $backupDirectory ('task-before-hidden-'+[guid]::NewGuid().ToString('N')+'.xml')),$original,[Text.Encoding]::Unicode)
$user = $principal.SelectSingleNode('t:UserId',$ns).InnerText
# TASK_UPDATE=4 preserves the existing definition instead of recreating a task.
$updated = $folder.RegisterTask($name,$proposed,4,$user,$null,3,$null)
[IO.File]::WriteAllText((Join-Path $tools 'collector-task.local.xml'),$proposed,[Text.Encoding]::Unicode)
$intervals = @($xml.SelectNodes('//t:Repetition/t:Interval',$ns) | ForEach-Object { $_.InnerText }) -join ','
Write-Output ('WINDOW_FIX_APPLIED: interval preserved='+$intervals)
Write-Output 'Credentials, trigger times and enabled/disabled state were preserved. No manual collection was requested by this update.'
