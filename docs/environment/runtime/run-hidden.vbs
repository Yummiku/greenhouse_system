Option Explicit
Dim fs, shell, root, target, command, q, result
Set fs = CreateObject("Scripting.FileSystemObject")
Set shell = CreateObject("WScript.Shell")
root = fs.GetParentFolderName(fs.GetParentFolderName(fs.GetParentFolderName(fs.GetParentFolderName(WScript.ScriptFullName))))
target = fs.BuildPath(root, "client\external-puller\run-scheduled-hidden.vbs")
q = Chr(34)
command = q & shell.ExpandEnvironmentStrings("%SystemRoot%") & "\System32\wscript.exe" & q & " //B //Nologo " & q & target & q
If WScript.Arguments.Count > 0 Then command = command & " " & q & WScript.Arguments(0) & q
result = shell.Run(command, 0, True)
WScript.Quit result
