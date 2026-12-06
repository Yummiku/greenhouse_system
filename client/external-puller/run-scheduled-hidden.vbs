Option Explicit
Dim fs, shell, tools, root, runner, command, quote, result
Set fs = CreateObject("Scripting.FileSystemObject")
Set shell = CreateObject("WScript.Shell")
tools = fs.GetParentFolderName(WScript.ScriptFullName)
root = fs.GetParentFolderName(fs.GetParentFolderName(tools))
runner = fs.BuildPath(tools, "scheduled-pull.ps1")
If Not fs.FileExists(runner) Then WScript.Quit 2
quote = Chr(34)
command = quote & shell.ExpandEnvironmentStrings("%SystemRoot%") & "\System32\WindowsPowerShell\v1.0\powershell.exe" & quote
command = command & " -NoProfile -NonInteractive -WindowStyle Hidden -ExecutionPolicy Bypass -File " & quote & runner & quote
command = command & " -ProjectRoot " & quote & root & quote
If WScript.Arguments.Count > 0 Then command = command & " -Java " & quote & WScript.Arguments(0) & quote
shell.CurrentDirectory = root
On Error Resume Next
' 0 hides the child from launch; True keeps the task running until collection ends.
result = shell.Run(command, 0, True)
If Err.Number <> 0 Then WScript.Quit 1
On Error GoTo 0
WScript.Quit result
