"""Fake project only: legacy entry points share the canonical collector and exit codes."""
import os
import shutil
import subprocess
import tempfile
from pathlib import Path

repo = Path(__file__).resolve().parents[1]
with tempfile.TemporaryDirectory(prefix='runtime compatibility ', dir=os.environ['GH_TEST_OUTPUT']) as tmp:
    root = Path(tmp)
    legacy = root/'docs/environment/runtime'
    client = root/'client/external-puller'
    legacy.mkdir(parents=True)
    client.mkdir(parents=True)
    for name in ['pull-today.ps1', 'login-renew.ps1', 'run-hidden.vbs']:
        shutil.copy2(repo/'docs/environment/runtime'/name, legacy/name)
    ps = ['powershell.exe', '-NoProfile', '-ExecutionPolicy', 'Bypass', '-File']
    # A fake runner records the forwarded root/Java and exits unsuccessfully.
    (client/'scheduled-pull.ps1').write_text("""param($ProjectRoot,$Java)
[IO.File]::WriteAllText((Join-Path $ProjectRoot 'args.txt'),$Java)
exit 7
""")
    r = subprocess.run([*ps, str(legacy/'pull-today.ps1'), '-Java', 'fixture Java path'], capture_output=True, timeout=20)
    assert r.returncode == 7, r.stderr
    assert (root/'args.txt').read_text() == 'fixture Java path'
    print('Scheduled compatibility: inferred project root, Java argument and failure exit preserved: PASS')
    (client/'login-testfood.ps1').write_text("""param($Config,$ClassesDirectory,$JsonJar,$Java,[switch]$NoOpen)
if (!$NoOpen -or $Java -ne 'fixture Java path' -or $Config -notlike '*external-fetch-temperature.local.json') {exit 8}
exit 7
""")
    r = subprocess.run([*ps, str(legacy/'login-renew.ps1'), '-Java', 'fixture Java path', '-NoOpen'], capture_output=True, timeout=20)
    assert r.returncode == 7, r.stderr
    print('Login compatibility: canonical config, no-open and failure exit preserved: PASS')
    (client/'run-scheduled-hidden.vbs').write_text('If WScript.Arguments(0) <> "fixture Java path" Then WScript.Quit 8\nWScript.Quit 7\n')
    r = subprocess.run([str(Path(os.environ['SystemRoot'])/'System32/wscript.exe'), '//B', '//Nologo', str(legacy/'run-hidden.vbs'), 'fixture Java path'], capture_output=True, timeout=20)
    assert r.returncode == 7, r.stderr
    print('Hidden compatibility: root, quoted argument, wait and failure exit preserved: PASS')
