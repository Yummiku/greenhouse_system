"""Run against localhost only, with GH_TEST_JAVA and GH_TEST_CLASSES configured."""
import json
import os
from pathlib import Path
import subprocess
import tempfile
import threading
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import parse_qs

repo = Path(__file__).resolve().parents[1]
state = {'mode': 'ok', 'requests': []}


class Handler(BaseHTTPRequestHandler):
    def log_message(self, *args):
        pass

    def reply(self, status, body=b'', cookie=None, location=None, kind='text/html'):
        self.send_response(status)
        self.send_header('Content-Type', kind)
        if cookie:
            self.send_header('Set-Cookie', cookie)
        if location:
            self.send_header('Location', location)
        self.end_headers()
        self.wfile.write(body)

    def do_GET(self):
        state['requests'].append(self.path)
        if self.path == '/login.jsp':
            self.reply(200, b'<form></form>', cookie='JSESSIONID=before-login; Path=/; HttpOnly')
        elif self.path == '/code.jsp':
            assert 'JSESSIONID=before-login' in self.headers.get('Cookie', '')
            if state['mode'] == 'bad_image':
                self.reply(200, b'<html>not an image</html>')
            else:
                self.reply(200, b'\xff\xd8\xff\xe0fixture', kind='image/jpeg')
        else:
            self.reply(404)

    def do_POST(self):
        state['requests'].append(self.path)
        form = parse_qs(self.rfile.read(int(self.headers.get('Content-Length', '0'))).decode())
        if self.path == '/j_spring_security_check':
            assert 'JSESSIONID=before-login' in self.headers.get('Cookie', '')
            assert form['j_username'] == ['fixture-user'] and form['j_password'] == ['fixture-password']
            if state['mode'] == 'network':
                self.reply(503)
            elif state['mode'] == 'wrong_code' or form.get('checkCode') != ['1234']:
                self.reply(302, location='/login.jsp?loginFailure=codeError')
            elif state['mode'] == 'cross_redirect':
                self.reply(302, location='http://127.0.0.1:1/other')
            else:
                self.reply(302, cookie='JSESSIONID=after-login; Path=/; HttpOnly', location='/jsp/index.jsp')
        elif self.path == '/data':
            assert 'JSESSIONID=after-login' in self.headers.get('Cookie', '')
            assert form['offset'] == ['0'] and form['limit'] == ['1']
            if state['mode'] == 'expired_probe':
                self.reply(200, b'<html>login again</html>')
            else:
                data = {} if state['mode'] == 'bad_probe' else {'aaData': []}
                self.reply(200, json.dumps(data).encode(), kind='application/json')
        else:
            self.reply(404)


server = ThreadingHTTPServer(('127.0.0.1', 0), Handler)
threading.Thread(target=server.serve_forever, daemon=True).start()
base = f'http://127.0.0.1:{server.server_address[1]}'
try:
    with tempfile.TemporaryDirectory(prefix='gh-login-') as folder:
        folder = Path(folder)
        config = dict(source_url=base+'/data', request_method='POST', cookie_file='platform-cookie.txt',
                      pagination=dict(start_param='offset', length_param='limit', size=200),
                      login=dict(page_url=base+'/login.jsp', captcha_url=base+'/code.jsp',
                                 url=base+'/j_spring_security_check',
                                 username_env='GH_LOGIN_FIXTURE_USER', password_env='GH_LOGIN_FIXTURE_PASSWORD'))
        config_file = folder/'external-fetch.local.json'
        config_file.write_text(json.dumps(config), encoding='utf-8')
        cookie_file = folder/'platform-cookie.txt'
        environment = {**os.environ, 'GH_LOGIN_FIXTURE_USER': 'fixture-user', 'GH_LOGIN_FIXTURE_PASSWORD': 'fixture-password'}
        command = [os.environ.get('GH_TEST_JAVA', 'java'), '-cp',
                   os.environ['GH_TEST_CLASSES']+os.pathsep+str(repo/'web/WEB-INF/lib/json.jar'),
                   'greenhouse.environment.external.ExternalSessionLogin', '--config', str(config_file), '--no-open']
        cases = [('ok', 0), ('wrong_code', 3), ('bad_image', 1), ('network', 1),
                 ('expired_probe', 3), ('bad_probe', 1), ('cross_redirect', 1), ('cancel', 3)]
        selected_mode = os.environ.get('GH_LOGIN_TEST_MODE')
        if selected_mode:
            cases = [case for case in cases if case[0] == selected_mode]
            assert cases, 'Unknown GH_LOGIN_TEST_MODE'
        for mode, expected in cases:
            state.update(mode=mode, requests=[])
            cookie_file.write_text('JSESSIONID=keep-existing', encoding='utf-8')
            invocation = command
            if mode == 'ok' and os.environ.get('GH_TEST_PWSH'):
                invocation = [os.environ['GH_TEST_PWSH'], '-NoProfile', '-File',
                              str(repo/'client/external-puller/login-testfood.ps1'), '-Config', str(config_file),
                              '-ClassesDirectory', os.environ['GH_TEST_CLASSES'],
                              '-JsonJar', str(repo/'web/WEB-INF/lib/json.jar'), '-Java', command[0], '-NoOpen']
            result = subprocess.run(invocation, input='\n' if mode == 'cancel' else '1234\n',
                                    text=True, capture_output=True, env=environment, timeout=40)
            assert result.returncode == expected, (mode, result.returncode, result.stderr)
            if mode == 'ok':
                assert 'JSESSIONID=after-login' in cookie_file.read_text()
                assert state['requests'] == ['/login.jsp', '/code.jsp', '/j_spring_security_check', '/data']
                assert 'LOGIN_OK' in result.stdout
            else:
                assert cookie_file.read_text() == 'JSESSIONID=keep-existing'
                assert 'LOGIN_OK' not in result.stdout
            output = result.stdout+result.stderr
            for secret in ['before-login', 'after-login', 'fixture-password', 'fixture-user']:
                assert secret not in output, (mode, 'credential leaked')
            image_line = next(line for line in result.stdout.splitlines() if line.startswith('CAPTCHA_IMAGE ')) if mode != 'bad_image' else None
            if image_line:
                assert not Path(image_line.removeprefix('CAPTCHA_IMAGE ')).exists()
            print(mode+': PASS', flush=True)
finally:
    server.shutdown()
print(f'{len(cases)} login checks passed')
