"""Hidden launcher and task action upgrade checks; no host task registration."""
import os
from pathlib import Path
import shutil
import subprocess
import tempfile
import xml.etree.ElementTree as ET
from xml.sax.saxutils import escape

repo = Path(__file__).resolve().parents[1]
out = Path(os.environ['GH_TEST_OUTPUT'])
common = ['powershell.exe', '-NoProfile', '-ExecutionPolicy', 'Bypass', '-File']
ns = {'t': 'http://schemas.microsoft.com/windows/2004/02/mit/task'}
with tempfile.TemporaryDirectory(prefix='hidden fixture-', dir=out) as directory:
    root = Path(directory)
    tools = root/'client/external-puller'
    tools.mkdir(parents=True)
    for name in ['run-scheduled-hidden.vbs', 'hide-task-window.ps1', 'install-task.ps1']:
        shutil.copy2(repo/'client/external-puller'/name, tools/name)
    # Fake runner verifies argument quoting, root resolution, waiting and exit code propagation.
    for code in [0, 7]:
        (tools/'scheduled-pull.ps1').write_text('''param([string]$ProjectRoot,[string]$Java)
Start-Sleep -Milliseconds 300
[IO.File]::WriteAllText((Join-Path $ProjectRoot 'launcher-result.txt'),$Java,[Text.Encoding]::UTF8)
exit '''+str(code), encoding='utf-8')
        result = subprocess.run([str(Path(os.environ['SystemRoot'])/'System32/wscript.exe'), '//B', '//Nologo',
                                 str(tools/'run-scheduled-hidden.vbs'), 'fixture Java path with spaces'],
                                capture_output=True, timeout=25)
        assert result.returncode == code, (code, result.returncode, result.stderr)
        assert (root/'launcher-result.txt').read_text(encoding='utf-8-sig') == 'fixture Java path with spaces'
        print(f'Hidden WScript launcher waits, quotes paths, preserves exit {code}: PASS', flush=True)
    args = '-NoProfile -NonInteractive -WindowStyle Hidden -File "'+str(tools/'scheduled-pull.ps1')+'" -ProjectRoot "'+str(root)+'" -Java "'+os.environ['GH_TEST_JAVA']+'"'
    source = '''<?xml version="1.0" encoding="UTF-16"?>
<Task version="1.2" xmlns="http://schemas.microsoft.com/windows/2004/02/mit/task">
<Triggers><TimeTrigger><Repetition><Interval>PT2M</Interval></Repetition><StartBoundary>2026-12-03T15:03:24</StartBoundary></TimeTrigger></Triggers>
<Principals><Principal id="Collector"><UserId>S-1-5-21-123-456-789-1000</UserId><LogonType>InteractiveToken</LogonType><RunLevel>LeastPrivilege</RunLevel></Principal></Principals>
<Settings><MultipleInstancesPolicy>IgnoreNew</MultipleInstancesPolicy><Enabled>false</Enabled><ExecutionTimeLimit>PT9M</ExecutionTimeLimit></Settings>
<Actions Context="Collector"><Exec><Command>C:\\Windows\\System32\\WindowsPowerShell\\v1.0\\powershell.exe</Command><Arguments>'''+escape(args)+'''</Arguments><WorkingDirectory>'''+escape(str(root))+'''</WorkingDirectory></Exec></Actions></Task>'''
    original = root/'original.xml'
    original.write_text(source, encoding='utf-16')
    command = [*common, str(tools/'hide-task-window.ps1'), '-ProjectRoot', str(root), '-PreviewTaskXml', str(original)]
    result = subprocess.run(command, capture_output=True, timeout=25)
    assert result.returncode == 0 and b'PREVIEW_READY' in result.stdout, result.stderr
    proposed = tools/'collector-task.local.xml.preview'
    before, after = ET.fromstring(source), ET.parse(proposed).getroot()
    for section in ['Triggers', 'Principals', 'Settings']:
        assert ET.tostring(before.find('t:'+section, ns)) == ET.tostring(after.find('t:'+section, ns)), section
    assert after.find('.//t:Interval', ns).text == 'PT2M'
    assert after.find('.//t:Enabled', ns).text == 'false'
    assert after.find('.//t:Command', ns).text.lower().endswith('wscript.exe')
    assert os.environ['GH_TEST_JAVA'] in after.find('.//t:Arguments', ns).text
    print('Action upgrade preserves 2-minute trigger, disabled state, principal and timeout: PASS', flush=True)
    again = subprocess.run(command[:-1]+[str(proposed)], capture_output=True, timeout=25)
    assert again.returncode == 0 and b'ALREADY_HIDDEN' in again.stdout, again.stderr
    print('Already-upgraded definition is left unchanged: PASS', flush=True)
    # Validate the new installer preview only; never call task registration.
    for relative in ['web/WEB-INF/lib/json.jar', 'web/WEB-INF/classes/greenhouse/environment/external/ExternalSamplePuller.class']:
        p = root/relative
        p.parent.mkdir(parents=True, exist_ok=True)
        p.write_bytes(b'fixture existence check only')
    for name in ['run-once.cmd', 'platform-cookie.txt', 'collector-key.txt', 'external-fetch-temperature.local.json', 'external-fetch-humidity.local.json', 'external-fetch-light.local.json']:
        (tools/name).write_text('fixture only')
    preview = subprocess.run([*common, str(tools/'install-task.ps1'), '-ProjectRoot', str(root), '-Java', os.environ['GH_TEST_JAVA'], '-Preview'], capture_output=True, timeout=25)
    assert preview.returncode == 0 and b'PREVIEW_READY' in preview.stdout, preview.stderr
    tree = ET.parse(tools/'collector-task.local.xml')
    assert tree.find('.//t:Command', ns).text.lower().endswith('wscript.exe')
    assert 'run-scheduled-hidden.vbs' in tree.find('.//t:Arguments', ns).text
    print('Fresh installer uses the console-free launcher; no task registered: PASS', flush=True)
