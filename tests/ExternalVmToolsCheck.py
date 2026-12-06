"""VM helper checks in an isolated fake project and localhost ingest fixture only."""
import json
import os
from pathlib import Path
import shutil
import subprocess
import tempfile
import threading
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import parse_qs, urlsplit

repo = Path(__file__).resolve().parents[1]
classes = Path(os.environ['GH_TEST_CLASSES'])
state = {'uploads': [], 'seen': set()}


class Handler(BaseHTTPRequestHandler):
    def log_message(self, *args):
        pass

    def do_GET(self):
        query = parse_qs(urlsplit(self.path).query)
        start, size = int(query.get('offset', ['0'])[0]), int(query.get('limit', ['10'])[0])
        rows = [dict(value=i, time=f'2026-12-03 10:0{i}:00') for i in range(3)][start:start+size]
        self.reply({'aaData': rows})

    def reply(self, data):
        self.send_response(200)
        self.send_header('Content-Type', 'application/json')
        self.end_headers()
        self.wfile.write(json.dumps(data).encode())

    def do_POST(self):
        body = json.loads(self.rfile.read(int(self.headers['Content-Length'])))
        state['uploads'].append(body)
        accepted = duplicated = 0
        for sample in body['samples']:
            if sample['sample_key'] in state['seen']:
                duplicated += 1
            else:
                accepted += 1
                state['seen'].add(sample['sample_key'])
        self.reply({'result_code': 0, 'data': dict(accepted=accepted, duplicated=duplicated, rejected=0)})


server = ThreadingHTTPServer(('127.0.0.1', 0), Handler)
threading.Thread(target=server.serve_forever, daemon=True).start()
try:
    output = Path(os.environ['GH_TEST_OUTPUT'])
    with tempfile.TemporaryDirectory(prefix='vm-tool-', dir=output) as directory:
        project = Path(directory)
        tools = project/'client/external-puller'
        tools.mkdir(parents=True)
        lib = project/'web/WEB-INF/lib'
        lib.mkdir(parents=True)
        dest_classes = project/'web/WEB-INF/classes/greenhouse/environment/external'
        dest_classes.mkdir(parents=True)
        for path in (classes/'greenhouse/environment/external').glob('ExternalSamplePuller*.class'):
            shutil.copy2(path, dest_classes/path.name)
        shutil.copy2(repo/'web/WEB-INF/lib/json.jar', lib/'json.jar')
        for name in ['configure-key.ps1', 'run-once.cmd']:
            shutil.copy2(repo/'client/external-puller'/name, tools/name)
        properties = project/'web/WEB-INF/greenhouse.local.properties'
        original = 'greenhouse.db.password=fixture-db-password\n# 原有配置\n'
        properties.write_text(original, encoding='utf-8')
        environment = dict(os.environ)
        environment.pop('GH_COLLECTOR_KEY', None)
        environment['PATH'] = str(Path(environment['GH_TEST_JAVA']).parent)+os.pathsep+environment['PATH']
        setup = ['powershell.exe', '-NoProfile', '-ExecutionPolicy', 'Bypass', '-File',
                 str(tools/'configure-key.ps1'), '-ProjectRoot', str(project)]
        result = subprocess.run(setup, capture_output=True, env=environment, timeout=25)
        assert result.returncode == 0, result.stderr
        key = (tools/'collector-key.txt').read_text(encoding='utf-8')
        assert len(key) == 64 and key.encode() not in result.stdout
        assert original in properties.read_text(encoding='utf-8')
        assert f'greenhouse.environment.collectorKey={key}' in properties.read_text(encoding='utf-8')
        assert len(list((tools/'local-backups').glob('*.bak'))) == 1
        result = subprocess.run(setup, capture_output=True, env=environment, timeout=25)
        assert result.returncode == 0 and (tools/'collector-key.txt').read_text() == key
        assert len(list((tools/'local-backups').glob('*.bak'))) == 1
        print('PowerShell5 setup: generate, preserve, backup and repeat: PASS', flush=True)
        (tools/'platform-cookie.txt').write_text('fixture-only')
        base = f'http://127.0.0.1:{server.server_address[1]}'
        for index, metric in enumerate(['temperature', 'humidity', 'light']):
            config = dict(platform='fixture', device_code=metric, metric_type=['air_temperature', 'air_humidity', 'illuminance'][index],
                          source_url=base+'/data', cookie_file='platform-cookie.txt', collector_key_file='collector-key.txt',
                          ingest_url=base+'/ingest', greenhouse_id=1, device_pk=index+1,
                          value_path='aaData[{i}].value', time_path='aaData[{i}].time',
                          pagination=dict(start_param='offset', length_param='limit', size=10, max_pages=3))
            (tools/f'external-fetch-{metric}.local.json').write_text(json.dumps(config), encoding='utf-8')
        for args, expected in [(['dry'], 'DRY_RUN'), ([], 'accepted=3 duplicated=0'), ([], 'accepted=0 duplicated=3')]:
            result = subprocess.run(['cmd.exe', '/d', '/c', str(tools/'run-once.cmd'), *args],
                                    capture_output=True, env=environment, timeout=90)
            lines = result.stdout.splitlines()
            summaries = lines if args == ['dry'] else [line for line in lines if line.startswith(b'RESULT ')]
            assert result.returncode == 0 and sum(expected.encode() in line for line in summaries) == 3, result.stderr+result.stdout
            if args == ['dry']:
                assert not state['uploads']
            print('CMD '+('dry read' if args else expected)+': PASS', flush=True)
        assert len(state['seen']) == 9
        print('3 metrics mapped; dry run has no writes; duplicate retry adds no sample: PASS', flush=True)
finally:
    server.shutdown()
