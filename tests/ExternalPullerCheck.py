"""Integration checks against localhost fixtures only.
Set GH_TEST_JAVA, GH_TEST_CLASSES to a Java executable and compiled project classes.
No real credentials, platform requests, database writes or scheduled tasks.
"""
import json
import os
from pathlib import Path
import subprocess
import tempfile
import threading
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import urlsplit, parse_qs

repo = Path(__file__).resolve().parents[1]
java = os.environ.get('GH_TEST_JAVA', 'java')
classes = os.environ['GH_TEST_CLASSES']
state = dict(mode='normal', uploads=[], seen=set(), logins=0, reads=0, retry_once=False)


class Handler(BaseHTTPRequestHandler):
    def log_message(self, *args):
        pass

    def reply(self, status, body, cookie=None):
        self.send_response(status)
        if cookie:
            self.send_header('Set-Cookie', cookie)
        self.end_headers()
        self.wfile.write(body.encode() if isinstance(body, str) else json.dumps(body).encode())

    def do_GET(self):
        self.read_data(parse_qs(urlsplit(self.path).query))

    def read_data(self, params):
        state['reads'] += 1
        if state['mode'] == 'network':
            self.reply(500, 'server unavailable')
            return
        if state['mode'] == 'html':
            self.reply(200, '<html>login required</html>')
            return
        if state['retry_once']:
            state['retry_once'] = False
            self.reply(401, {})
            return
        if 'session=good' not in self.headers.get('Cookie', ''):
            self.reply(401, {})
            return
        start = int(params.get('start', ['0'])[0])
        size = int(params.get('length', ['200'])[0])
        if state['mode'] == 'stuck':
            start = 0
        rows = [] if state['mode'] == 'empty' else [
            {'value': i, 'time': f'2026-12-02 10:0{i}:00'} for i in range(5)
        ][start:start + size]
        if state['mode'] == 'missing_field' and len(rows) > 1:
            del rows[1]['value']
        self.reply(200, {'aaData': rows})

    def do_POST(self):
        raw = self.rfile.read(int(self.headers.get('Content-Length', '0')))
        if self.path == '/login':
            state['logins'] += 1
            self.reply(200, {'ok': True}, 'session=good; Path=/; HttpOnly')
            return
        if self.path.startswith('/data'):
            self.read_data(parse_qs(raw.decode()))
            return
        data = json.loads(raw)
        state['uploads'].append(data)
        accepted = duplicated = rejected = 0
        for i, row in enumerate(data['samples']):
            if state['mode'] == 'partial' and i == 0:
                rejected += 1
            elif row['sample_key'] in state['seen']:
                duplicated += 1
            else:
                state['seen'].add(row['sample_key'])
                accepted += 1
        if state['mode'] == 'bad_count':
            accepted += 1
        self.reply(200, {'result_code': 0, 'data': dict(accepted=accepted, duplicated=duplicated, rejected=rejected)})


server = ThreadingHTTPServer(('127.0.0.1', 0), Handler)
threading.Thread(target=server.serve_forever, daemon=True).start()
url = f'http://127.0.0.1:{server.server_address[1]}'
results = []
try:
    with tempfile.TemporaryDirectory(prefix='gh-puller-') as directory:
        folder = Path(directory)
        (folder/'cookie.txt').write_text('session=good')
        (folder/'key.txt').write_text('local-fixture-key')
        config = dict(platform='fixture', source_url=url+'/data', request_method='GET',
                      cookie_file='cookie.txt', collector_key_file='key.txt',
                      ingest_url=url+'/ingest', greenhouse_id=7, device_pk=11,
                      device_code='fixture-temperature', metric_type='air_temperature',
                      value_path='aaData[{i}].value', time_path='aaData[{i}].time',
                      batch_size=2, pagination=dict(start_param='start', length_param='length', size=2, max_pages=5))

        def run(name, expected, mode='normal', settings=None):
            state.update(mode=mode, uploads=[], reads=0, logins=0)
            selected = {**config, **(settings or {})}
            path = folder/'external-fetch.local.json'
            path.write_text(json.dumps(selected), encoding='utf-8')
            completed = subprocess.run([java, '-cp', classes+os.pathsep+str(repo/'web/WEB-INF/lib/json.jar'),
                'greenhouse.environment.external.ExternalSamplePuller', '--config', str(path), '--repeat', '100'],
                capture_output=True, timeout=30)
            assert completed.returncode == expected, (name, completed.returncode, completed.stderr)
            output = completed.stdout.decode('utf-8', errors='replace')
            results.append(name+': PASS')
            print(results[-1], flush=True)
            return output

        output = run('pagination and chunking', 0)
        assert [len(b['samples']) for b in state['uploads']] == [2, 2, 1]
        assert 'accepted=5 duplicated=0 rejected=0 status=OK' in output
        assert state['uploads'][0]['samples'][0]['value'] == 0
        output = run('duplicate retry', 0)
        assert 'accepted=0 duplicated=5 rejected=0 status=OK' in output
        run('partial rejects fail the scheduled run', 2, 'partial')
        run('inconsistent receipt counts rejected', 1, 'bad_count')
        run('HTML session expiration', 3, 'html')
        assert not state['uploads'] and state['logins'] == 0
        (folder/'cookie.txt').write_text('session=expired')
        run('expired cookie', 3)
        (folder/'cookie.txt').write_text('session=good')
        run('recovered after updating cookie file', 0)
        run('empty data is not authentication failure', 0, 'empty')
        assert not state['uploads']
        state['retry_once'] = True
        login = dict(url=url+'/login', captcha_required=False, success_path='ok', success_value='true', form_params=dict(username='fixture'))
        run('same-session login and one reauthentication', 0, settings=dict(authentication_mode='form_login', login=login))
        assert state['logins'] == 2
        run('network error does not cause repeated login', 1, 'network', dict(authentication_mode='form_login', login=login))
        assert state['logins'] == 1
        run('CAPTCHA requires manual login', 3, settings=dict(authentication_mode='form_login', login={**login, 'captcha_required': True}))
        assert state['logins'] == 0 and state['reads'] == 0
        run('pagination not advancing is rejected before upload', 1, 'stuck')
        assert not state['uploads']
        run('missing field in a later row does not silently truncate data', 1, 'missing_field')
        assert not state['uploads']
        run('POST form fetch', 0, settings=dict(request_method='POST'))
        pwsh = os.environ.get('GH_TEST_PWSH')
        if pwsh:
            script = repo/'client/external-puller/pull-today.ps1'
            command = [pwsh, '-NoProfile', '-File', str(script), '-ConfigDirectory', str(folder),
                       '-ClassesDirectory', classes, '-JsonJar', str(repo/'web/WEB-INF/lib/json.jar'), '-Java', java]
            completed = subprocess.run(command, capture_output=True, timeout=40)
            assert completed.returncode == 0, completed.stderr
            status = json.loads((folder/'external-pull-status.json').read_text(encoding='utf-8-sig'))[0]
            assert status['status'] == 'OK' and status['last_success']
            last_success = status['last_success']
            (folder/'cookie.txt').write_text('session=expired')
            completed = subprocess.run(command, capture_output=True, timeout=40)
            assert completed.returncode != 0
            status = json.loads((folder/'external-pull-status.json').read_text(encoding='utf-8-sig'))[0]
            assert status['status'] == 'AUTH_REQUIRED' and status['last_success'] == last_success, (status, last_success)
            assert 'session=' not in json.dumps(status)
            (folder/'cookie.txt').write_text('session=good')
            completed = subprocess.run(command, capture_output=True, timeout=40)
            assert completed.returncode == 0
            results.append('PowerShell runner: success/auth expiration/cookie recovery/status persistence: PASS')

finally:
    server.shutdown()
print(f'{len(results)} checks passed')
