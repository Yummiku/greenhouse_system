(function () {
    'use strict';

    var ctx = (function () {
        var parts = location.pathname.split('/').filter(Boolean);
        return parts.length > 0 ? '/' + parts[0] : '';
    })();
    var api = ctx + '/api/collector';

    function $(id) { return document.getElementById(id); }

    function msg(text) {
        var el = $('task-message');
        if (el) { el.textContent = text; }
    }

    function params(obj) {
        return Object.keys(obj).filter(function (k) {
            return obj[k] !== '' && obj[k] !== null && obj[k] !== undefined;
        }).map(function (k) {
            return encodeURIComponent(k) + '=' + encodeURIComponent(obj[k]);
        }).join('&');
    }

    function request(action, data, method) {
        var url = api + '?action=' + encodeURIComponent(action);
        var opt = { credentials: 'same-origin', headers: {} };
        if (method === 'POST') {
            opt.method = 'POST';
            opt.headers['Content-Type'] = 'application/x-www-form-urlencoded;charset=UTF-8';
            opt.body = params(data || {});
        } else if (data && params(data)) {
            url += '&' + params(data);
        }
        return fetch(url, opt).then(function (r) {
            return r.json().then(function (body) {
                if (!r.ok || body.result_code !== 0) {
                    throw new Error(body.result_msg || ('HTTP ' + r.status));
                }
                return body.data;
            });
        });
    }

    function cell(text) {
        var td = document.createElement('td');
        td.textContent = (text === null || text === undefined || text === '') ? '—' : text;
        return td;
    }

    function statusText(s) {
        switch (s) {
            case 'success': return '成功';
            case 'failed': return '失败';
            case 'skipped': return '跳过';
            case 'session_expired': return '会话过期';
            default: return s || '—';
        }
    }

    function loadStatus() {
        return request('status').then(function (d) {
            var box = $('run-status');
            if (!box) { return; }
            box.className = 'task-status' + (d.need_renewal ? ' is-warn' : '');
            var parts = [
                '最近尝试：' + (d.last_attempt_at || '无') + '（' + statusText(d.last_status) + '）',
                '最近成功：' + (d.last_success_at || '无')
            ];
            if (d.last_message) { parts.push('说明：' + d.last_message); }
            box.textContent = parts.join('　');
            if (d.need_renewal) {
                var tip = document.createElement('div');
                tip.className = 'task-renew';
                tip.textContent = d.renew_hint || '平台会话已失效，需要人工续期。';
                box.appendChild(tip);
            }
        }).catch(function (e) {
            var box = $('run-status');
            if (box) { box.textContent = '运行状态读取失败：' + e.message; }
        });
    }

    function loadSummary() {
        return request('summary').then(function (d) {
            var box = $('task-summary');
            box.innerHTML = '';
            var items = [
                { title: '任务总数', body: d.total + ' 个，启用 ' + d.enabled + ' 个' },
                { title: '今日运行', body: d.runs_today + ' 次' },
                { title: '最近一次', body: (d.last_run_at || '无') + '　' + statusText(d.last_status) }
            ];
            items.forEach(function (it) {
                var card = document.createElement('div');
                card.className = 'task-card';
                card.innerHTML = '<div class="task-card-title"></div><div class="task-card-body"></div>';
                card.querySelector('.task-card-title').textContent = it.title;
                card.querySelector('.task-card-body').textContent = it.body;
                box.appendChild(card);
            });
        });
    }

    function loadTasks() {
        return request('tasks').then(function (rows) {
            var tbody = $('task-rows');
            var sel = $('run-task');
            var keep = sel.value;
            tbody.innerHTML = '';
            sel.innerHTML = '<option value="">全部任务</option>';
            rows.forEach(function (t) {
                var tr = document.createElement('tr');
                tr.appendChild(cell(t.task_name));
                tr.appendChild(cell(t.platform));
                tr.appendChild(cell(t.greenhouse_name || t.greenhouse_id));
                tr.appendChild(cell(t.device_pk));
                tr.appendChild(cell(t.metric_type));
                tr.appendChild(cell(t.interval_minutes));
                tr.appendChild(cell(t.source === 'real' ? '实采' : '模拟'));
                tr.appendChild(cell(t.enabled ? '启用' : '停用'));
                tr.appendChild(cell(t.last_started_at));
                tr.appendChild(cell(statusText(t.last_status)));
                tr.appendChild(cell((t.last_accepted || 0) + ' / ' + (t.last_duplicated || 0) + ' / ' + (t.last_rejected || 0)));
                var ops = document.createElement('td');
                var toggle = document.createElement('button');
                toggle.type = 'button';
                toggle.className = 'btn btn-xs ' + (t.enabled ? 'default' : 'green');
                toggle.textContent = t.enabled ? '停用' : '启用';
                toggle.addEventListener('click', function () {
                    request('toggle-task', { id: t.id }, 'POST').then(function () {
                        msg('任务「' + t.task_name + '」状态已切换');
                        return Promise.all([loadTasks(), loadSummary()]);
                    }).catch(function (e) { msg('操作失败：' + e.message); });
                });
                ops.appendChild(toggle);
                tr.appendChild(ops);
                tbody.appendChild(tr);

                var o = document.createElement('option');
                o.value = t.id;
                o.textContent = t.task_name;
                sel.appendChild(o);
            });
            if (keep) { sel.value = keep; }
        });
    }

    function loadRuns() {
        return request('runs', { task_id: $('run-task').value, limit: 50 }).then(function (d) {
            var tbody = $('run-rows');
            tbody.innerHTML = '';
            if (!d.rows.length) {
                var tr = document.createElement('tr');
                var td = document.createElement('td');
                td.colSpan = 9;
                td.textContent = '还没有运行记录。计划任务执行一次后这里会出现记录。';
                tr.appendChild(td);
                tbody.appendChild(tr);
                return;
            }
            d.rows.forEach(function (r) {
                var tr = document.createElement('tr');
                tr.appendChild(cell(r.task_name || ('#' + r.task_id)));
                tr.appendChild(cell(r.metric_type));
                tr.appendChild(cell(r.started_at));
                tr.appendChild(cell(r.finished_at));
                tr.appendChild(cell(statusText(r.status)));
                tr.appendChild(cell(r.accepted));
                tr.appendChild(cell(r.duplicated));
                tr.appendChild(cell(r.rejected));
                tr.appendChild(cell(r.message));
                tbody.appendChild(tr);
            });
        });
    }

    function bind() {
        $('task-refresh').addEventListener('click', function () {
            Promise.all([loadSummary(), loadTasks(), loadRuns(), loadStatus()])
                .catch(function (e) { msg('刷新失败：' + e.message); });
        });
        $('run-refresh').addEventListener('click', function () {
            loadRuns().catch(function (e) { msg('查询失败：' + e.message); });
        });
        $('task-run-now').addEventListener('click', function () {
            if (!confirm('立即触发一次采集任务？')) { return; }
            request('run-now', {}, 'POST').then(function (d) {
                $('run-hint').textContent = d.triggered ? '已触发，稍后刷新查看运行记录。' : ('触发失败：' + d.message);
            }).catch(function (e) { $('run-hint').textContent = '触发失败：' + e.message; });
        });
    }

    bind();
    Promise.all([loadSummary(), loadTasks(), loadStatus()]).then(function () {
        return loadRuns();
    }).then(function () {
        msg('采集任务已加载。');
    }).catch(function (e) {
        msg('加载失败：' + e.message);
    });
})();
