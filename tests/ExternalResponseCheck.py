"""Read-only localhost response-shape checks; no platform login or database writes."""
import json
import os
from pathlib import Path
import subprocess
import tempfile
import threading
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

repo = Path(__file__).resolve().parents[1]
state = {'body': b''}


class Handler(BaseHTTPRequestHandler):
    def log_message(self, *args):
        pass

    def do_GET(self):
        self.send_response(200)
        self.send_header('Content-Type', 'application/json;charset=UTF-8')
        self.end_headers()
        self.wfile.write(state['body'])


server = ThreadingHTTPServer(('127.0.0.1', 0), Handler)
threading.Thread(target=server.serve_forever, daemon=True).start()
valid = json.dumps({'aaData': [{'value': 0, 'time': '2026-12-03 10:00:00'}]}).encode()
try:
    with tempfile.TemporaryDirectory(prefix='gh-response-') as directory:
        directory = Path(directory)
        (directory/'cookie.txt').write_text('JSESSIONID=local-fixture')
        config = dict(platform='local-fixture', device_code='local-temperature', metric_type='air_temperature',
                      source_url=f'http://127.0.0.1:{server.server_address[1]}/data', cookie_file='cookie.txt',
                      value_path='aaData[{i}].value', time_path='aaData[{i}].time',
                      diagnostic_file='testfood-response.local.txt')
        path = directory/'external-fetch.local.json'
        path.write_text(json.dumps(config), encoding='utf-8')
        command = [os.environ.get('GH_TEST_JAVA', 'java'), '-cp',
                   os.environ['GH_TEST_CLASSES']+os.pathsep+str(repo/'web/WEB-INF/lib/json.jar'),
                   'greenhouse.environment.external.ExternalSamplePuller', '--config', str(path), '--dry-run']
        for name, body, expected, marker in [('empty', b'', 1, 'EMPTY'), ('array', b'[]', 1, 'JSON_ARRAY'),
                                              ('BOM', b'\xef\xbb\xbf'+valid, 0, 'DRY_RUN samples=1'),
                                              ('object', valid, 0, 'DRY_RUN samples=1')]:
            state['body'] = body
            result = subprocess.run(command, capture_output=True, timeout=35)
            output = (result.stdout+result.stderr).decode('utf-8', errors='replace')
            assert result.returncode == expected and marker in output, (name, result.returncode, output)
            assert 'local-fixture' not in output or expected == 0
            assert 'JSESSIONID' not in output
            if expected:
                assert 'characters=' in output and 'login is not yet verified' in output
                assert (directory/'testfood-response.local.txt').read_bytes() == body
            print(name+': PASS', flush=True)
finally:
    server.shutdown()
print('4 response checks passed')
