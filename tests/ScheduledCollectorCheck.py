"""Localhost collection/status and task XML checks. Never registers a host task."""
import json
import os
from pathlib import Path
import shutil
import subprocess
import tempfile
import threading
import xml.etree.ElementTree as ET
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import parse_qs, urlsplit

repo = Path(__file__).resolve().parents[1]
state = {'mode': 'ok', 'seen': set(), 'uploads': 0}


class Handler(BaseHTTPRequestHandler):
    def log_message(self, *args):
        pass

    def reply(self, code, data):
        self.send_response(code)
        self.send_header('Content-Type', 'application/json')
        self.end_headers()
        self.wfile.write(json.dumps(data).encode())

    def do_GET(self):
        if state['mode'] == 'expired':
            self.reply(401, {})
            return
        q = parse_qs(urlsplit(self.path).query)
        start, length = int(q.get('offset', ['0'])[0]), int(q.get('limit', ['10'])[0])
        rows = [{'value': i, 'time': f'2026-12-03 14:0{i}:00'} for i in range(3)][start:start+length]
        self.reply(200, {'aaData': rows})

    def do_POST(self):
        state['uploads'] += 1
        data = json.loads(self.rfile.read(int(self.headers['Content-Length'])))
        assert self.headers.get('X-Collector-Key') == 'fixture-key-private'
        a = d = 0
        for item in data['samples']:
            if item['sample_key'] in state['seen']:
                d += 1
            else:
                state['seen'].add(item['sample_key'])
                a += 1
        self.reply(200, {'result_code': 0, 'data': {'accepted': a, 'duplicated': d, 'rejected': 0}})


server = ThreadingHTTPServer(('127.0.0.1', 0), Handler)
threading.Thread(target=server.serve_forever, daemon=True).start()
try:
    output = Path(os.environ['GH_TEST_OUTPUT'])
    with tempfile.TemporaryDirectory(prefix='scheduler fixture-', dir=output) as directory:
        project = Path(directory)
        tools = project/'client/external-puller'
        tools.mkdir(parents=True)
        for name in ['run-once.cmd', 'scheduled-pull.ps1', 'install-task.ps1', 'run-scheduled-hidden.vbs']:
            shutil.copy2(repo/'client/external-puller'/name, tools/name)
        dest = project/'web/WEB-INF/classes/greenhouse/environment/external'
        dest.mkdir(parents=True)
        for path in (Path(os.environ['GH_TEST_CLASSES'])/'greenhouse/environment/external').glob('ExternalSamplePuller*.class'):
            shutil.copy2(path, dest/path.name)
        lib = project/'web/WEB-INF/lib'
        lib.mkdir(parents=True)
        shutil.copy2(repo/'web/WEB-INF/lib/json.jar', lib/'json.jar')
        (tools/'platform-cookie.txt').write_text('fixture-cookie-private')
        (tools/'collector-key.txt').write_text('fixture-key-private')
        base = f'http://127.0.0.1:{server.server_address[1]}'
        for i, name in enumerate(['temperature', 'humidity', 'light']):
            config = dict(platform='fixture', device_code=name, metric_type=['air_temperature', 'air_humidity', 'illuminance'][i],
                          source_url=base+'/data', cookie_file='platform-cookie.txt', collector_key_file='collector-key.txt',
                          ingest_url=base+'/ingest', greenhouse_id=1, device_pk=i+1,
                          value_path='aaData[{i}].value', time_path='aaData[{i}].time',
                          pagination=dict(start_param='offset', length_param='limit', size=10, max_pages=3))
            (tools/f'external-fetch-{name}.local.json').write_text(json.dumps(config), encoding='utf-8')
        common = ['powershell.exe', '-NoProfile', '-ExecutionPolicy', 'Bypass', '-File']
        install = subprocess.run([*common, str(tools/'install-task.ps1'), '-ProjectRoot', str(project),
                                  '-Java', os.environ['GH_TEST_JAVA'], '-Preview'], capture_output=True, timeout=25)
        assert install.returncode == 0 and b'PREVIEW_READY' in install.stdout, install.stderr
        tree = ET.parse(tools/'collector-task.local.xml')
        ns = {'t': 'http://schemas.microsoft.com/windows/2004/02/mit/task'}
        assert tree.find('.//t:Interval', ns).text == 'PT10M'
        assert tree.find('.//t:Repetition/t:Duration', ns) is None
        assert tree.find('.//t:LogonType', ns).text == 'InteractiveToken'
        assert tree.find('.//t:MultipleInstancesPolicy', ns).text == 'IgnoreNew'
        assert tree.find('.//t:Command', ns).text.lower().endswith('wscript.exe')
        assert 'run-scheduled-hidden.vbs' in tree.find('.//t:Arguments', ns).text
        print('Task preview: 10-minute recurrence, hidden action, logged-on user, IgnoreNew, no registration: PASS', flush=True)
        run = [*common, str(tools/'scheduled-pull.ps1'), '-ProjectRoot', str(project), '-Java', os.environ['GH_TEST_JAVA']]
        last_success = None
        for mode, expected_code, expected_status, accepted, duplicated in [
            ('ok', 0, 'OK', 9, 0), ('ok', 0, 'OK', 0, 9), ('expired', 1, 'AUTH_REQUIRED', 0, 0), ('ok', 0, 'OK', 0, 9)
        ]:
            state['mode'] = mode
            r = subprocess.run(run, capture_output=True, timeout=90)
            assert r.returncode == expected_code, r.stderr+r.stdout
            s = json.loads((tools/'scheduled-pull-status.json').read_text(encoding='utf-8-sig'))
            assert (s['status'], s['accepted'], s['duplicated'], s['rejected']) == (expected_status, accepted, duplicated, 0), s
            if expected_status == 'AUTH_REQUIRED':
                assert s['last_success'] == last_success and (tools/'NEED_RELOGIN.txt').exists()
            else:
                assert s['last_success'] and not (tools/'NEED_RELOGIN.txt').exists()
                last_success = s['last_success']
            print(f'Scheduled runner {mode}: {expected_status}, accepted={accepted}, duplicated={duplicated}: PASS', flush=True)
        log = (tools/'scheduled-pull.log').read_text(encoding='utf-8')
        assert 'fixture-cookie-private' not in log and 'fixture-key-private' not in log
        assert log.count('START ') == 4
        assert log.count('FINISH ') == 4
        print('Failure keeps last success; recovery clears marker; log has no credential values: PASS', flush=True)
finally:
    server.shutdown()
