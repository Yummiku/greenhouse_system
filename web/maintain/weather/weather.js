(function () {
    'use strict';

    // 项目访问前缀从当前地址取，避免硬编码或取到空串把请求发到根路径
    var ctx = (function () {
        var parts = location.pathname.split('/').filter(Boolean);
        return parts.length > 0 ? '/' + parts[0] : '';
    })();
    var api = ctx + '/api/weather';
    var state = { page: 1, size: 20, total: 0 };

    function $(id) { return document.getElementById(id); }

    function msg(text) {
        var el = $('weather-message');
        if (el) { el.textContent = text; }
    }

    function params(obj) {
        var out = [];
        Object.keys(obj).forEach(function (k) {
            if (obj[k] !== '' && obj[k] !== null && obj[k] !== undefined) {
                out.push(encodeURIComponent(k) + '=' + encodeURIComponent(obj[k]));
            }
        });
        return out.join('&');
    }

    function request(action, data, method) {
        var url = api + '?action=' + encodeURIComponent(action);
        var opt = { credentials: 'same-origin', headers: {} };
        if (method === 'POST') {
            opt.method = 'POST';
            opt.headers['Content-Type'] = 'application/x-www-form-urlencoded;charset=UTF-8';
            opt.body = params(data || {});
        } else {
            url += (params(data || {}) ? '&' + params(data || {}) : '');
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

    function loadRegions() {
        return request('regions').then(function (rows) {
            var sel = $('weather-region');
            sel.innerHTML = '';
            rows.forEach(function (r) {
                var o = document.createElement('option');
                o.value = r.id;
                o.textContent = r.region_name + '（' + r.region_code + '）';
                sel.appendChild(o);
            });
            return rows;
        });
    }

    function loadStats() {
        var data = { from: $('stat-from').value, to: $('stat-to').value };
        return request('stats', data).then(function (d) {
            var box = $('weather-stat');
            box.innerHTML = '';
            var byRegion = d.by_region || [];
            if (!byRegion.length) {
                box.textContent = '暂无地区或观测数据。';
                return;
            }
            byRegion.forEach(function (r) {
                var card = document.createElement('div');
                card.className = 'weather-card';
                card.innerHTML = '<div class="weather-card-title"></div><div class="weather-card-body"></div>';
                card.querySelector('.weather-card-title').textContent = r.region_name;
                card.querySelector('.weather-card-body').textContent =
                    '记录 ' + r.count + ' 条　平均温度 ' + (r.temperature_avg === null ? '—' : r.temperature_avg + '℃') +
                    '　平均湿度 ' + (r.humidity_avg === null ? '—' : r.humidity_avg + '%');
                box.appendChild(card);
            });
        });
    }

    function loadList() {
        var data = {
            region_id: $('weather-region').value,
            from: $('list-from').value,
            to: $('list-to').value,
            source: $('list-source').value,
            sort: $('list-sort').value,
            page: state.page,
            size: state.size
        };
        return request('list', data).then(function (d) {
            state.total = d.total;
            var tbody = $('weather-rows');
            tbody.innerHTML = '';
            if (!d.rows.length) {
                var tr = document.createElement('tr');
                var td = document.createElement('td');
                td.colSpan = 11;
                td.textContent = '当前条件下没有记录。';
                tr.appendChild(td);
                tbody.appendChild(tr);
            }
            d.rows.forEach(function (r) {
                var tr = document.createElement('tr');
                tr.appendChild(cell(r.region_name));
                tr.appendChild(cell(r.observed_at));
                tr.appendChild(cell(r.temperature));
                tr.appendChild(cell(r.humidity));
                tr.appendChild(cell(r.weather_text));
                tr.appendChild(cell(r.wind));
                tr.appendChild(cell(r.source === 'api' ? '接口' : '模拟'));
                tr.appendChild(cell(r.fetch_status));
                tr.appendChild(cell(r.error_message));
                tr.appendChild(cell(r.fetched_at));
                var ops = document.createElement('td');
                var btn = document.createElement('button');
                btn.type = 'button';
                btn.className = 'btn btn-xs default';
                btn.textContent = '详情';
                btn.addEventListener('click', function () {
                    request('detail', { id: r.id }).then(function (x) {
                        alert('地区：' + (x.region_name || '') + '\n观测时间：' + x.observed_at +
                            '\n温度：' + (x.temperature === null ? '—' : x.temperature + '℃') +
                            '\n湿度：' + (x.humidity === null ? '—' : x.humidity + '%') +
                            '\n来源：' + x.source + '　状态：' + x.fetch_status +
                            '\n失败原因：' + (x.error_message || '无') +
                            '\n获取时间：' + x.fetched_at);
                    }).catch(function (e) { msg('详情读取失败：' + e.message); });
                });
                ops.appendChild(btn);
                tr.appendChild(ops);
                tbody.appendChild(tr);
            });
            var pages = Math.max(1, Math.ceil(state.total / state.size));
            $('page-info').textContent = '第 ' + state.page + ' / ' + pages + ' 页，共 ' + state.total + ' 条';
            $('list-total').textContent = '共 ' + state.total + ' 条';
        });
    }

    function loadTests() {
        return request('manual-list', { region_id: $('weather-region').value }).then(function (rows) {
            var tbody = $('weather-test-rows');
            tbody.innerHTML = '';
            if (!rows.length) {
                var tr = document.createElement('tr');
                var td = document.createElement('td');
                td.colSpan = 6;
                td.textContent = '还没有人工测试记录。';
                tr.appendChild(td);
                tbody.appendChild(tr);
                return;
            }
            rows.forEach(function (r) {
                var tr = document.createElement('tr');
                tr.appendChild(cell(r.region_name));
                tr.appendChild(cell(r.tested_at));
                tr.appendChild(cell(r.temperature));
                tr.appendChild(cell(r.humidity));
                tr.appendChild(cell(r.weather_text));
                tr.appendChild(cell(r.note));
                tbody.appendChild(tr);
            });
        });
    }

    function fetchNow() {
        var regionId = $('weather-region').value;
        if (!regionId) { msg('请先选择地区'); return; }
        msg('正在获取天气……');
        request('fetch', { region_id: regionId }, 'POST').then(function (d) {
            var text = '获取完成：' + (d.temperature === null ? '—' : d.temperature + '℃') +
                ' / ' + (d.humidity === null ? '—' : d.humidity + '%') +
                '，来源 ' + (d.source === 'api' ? '接口' : '模拟') + '，状态 ' + d.fetch_status;
            if (d.error_message) { text += '，失败原因：' + d.error_message; }
            if (d.cache_used) { text += '（显示缓存，最近成功时间 ' + d.last_success_at + '）'; }
            msg(text);
            $('weather-source-hint').textContent = '最近成功时间：' + (d.last_success_at || '无');
            return Promise.all([loadList(), loadStats()]);
        }).catch(function (e) { msg('获取失败：' + e.message); });
    }

    function initDates() {
        var today = new Date();
        function iso(d) { return d.toISOString().slice(0, 10); }
        var week = new Date(today.getTime() - 6 * 86400000);
        $('stat-from').value = iso(week);
        $('stat-to').value = iso(today);
        $('list-from').value = iso(week);
        $('list-to').value = iso(today);
    }

    function bind() {
        $('weather-fetch').addEventListener('click', fetchNow);
        $('weather-print').addEventListener('click', function () { window.print(); });
        $('weather-export').addEventListener('click', function () {
            var q = params({
                region_id: $('weather-region').value,
                from: $('list-from').value,
                to: $('list-to').value,
                source: $('list-source').value,
                sort: $('list-sort').value,
                page: 1, size: 1000
            });
            window.open(api + '?action=export&' + q, '_blank');
        });
        $('weather-region').addEventListener('change', function () {
            state.page = 1;
            loadList().catch(function (e) { msg('查询失败：' + e.message); });
            loadTests().catch(function () { });
            loadStats().catch(function () { });
        });
        $('list-refresh').addEventListener('click', function () {
            state.page = 1;
            loadList().catch(function (e) { msg('查询失败：' + e.message); });
        });
        $('stat-refresh').addEventListener('click', function () {
            loadStats().catch(function (e) { msg('统计失败：' + e.message); });
        });
        $('page-prev').addEventListener('click', function () {
            if (state.page > 1) { state.page -= 1; loadList().catch(function () { }); }
        });
        $('page-next').addEventListener('click', function () {
            if (state.page * state.size < state.total) { state.page += 1; loadList().catch(function () { }); }
        });
        $('weather-region-form').addEventListener('submit', function (ev) {
            ev.preventDefault();
            request('save-region', {
                id: $('region-id').value,
                region_code: $('region-code').value,
                region_name: $('region-name').value,
                latitude: $('region-lat').value,
                longitude: $('region-lon').value,
                enabled: $('region-enabled').checked ? '1' : '0'
            }, 'POST').then(function () {
                msg('地区已保存');
                return loadRegions();
            }).catch(function (e) { msg('保存失败：' + e.message); });
        });
        $('region-reset').addEventListener('click', function () {
            $('region-id').value = '';
            $('region-code').value = '';
            $('region-name').value = '';
            $('region-lat').value = '';
            $('region-lon').value = '';
        });
        $('weather-test-form').addEventListener('submit', function (ev) {
            ev.preventDefault();
            request('manual-test', {
                region_id: $('weather-region').value,
                temperature: $('test-temp').value,
                humidity: $('test-humid').value,
                weather_text: $('test-text').value,
                note: $('test-note').value
            }, 'POST').then(function () {
                msg('人工测试记录已保存');
                $('test-temp').value = '';
                $('test-humid').value = '';
                $('test-text').value = '';
                $('test-note').value = '';
                return loadTests();
            }).catch(function (e) { msg('保存失败：' + e.message); });
        });
    }

    initDates();
    bind();
    loadRegions().then(function () {
        return Promise.all([loadList(), loadStats(), loadTests()]);
    }).then(function () {
        msg('天气数据已加载。');
    }).catch(function (e) {
        msg('加载失败：' + e.message);
    });
})();
