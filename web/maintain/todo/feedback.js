(() => {
    const el = name => document.getElementById('feedback-' + name);
    const endpoint = document.body.dataset.feedbackApi;
    const statusLabels = {pending: '待处理', replied: '已回复', withdrawn: '已撤销'};
    const headings = ['标题', '状态', '提交人', '提交时间', '处理人', '回复时间'];
    const form = el('edit');
    let context, editing, page = 1, query = {}, requestId = 0;

    async function api(action, fields = {}, write = false) {
        const params = new URLSearchParams({...fields, action});
        if (write) params.set('csrf_token', context.csrf_token);
        const response = await fetch(write ? endpoint : endpoint + '?' + params,
            {method: write ? 'POST' : 'GET', body: write ? params : undefined});
        const payload = await response.json();
        if (!response.ok || payload.result_code !== 0) throw new Error(payload.result_msg);
        return payload.data;
    }

    function error(failure) { el('message').textContent = failure.message || '反馈操作失败'; }
    function values(feedback) {
        return [feedback.title, statusLabels[feedback.status], feedback.author,
            feedback.created_at, feedback.handler || '—', feedback.replied_at || '—'];
    }
    function appendCells(row, cells) { cells.forEach(value => { row.insertCell().textContent = value; }); }
    function addButton(target, label, action) {
        const button = document.createElement('button');
        button.type = 'button';
        button.className = 'btn btn-sm default';
        button.textContent = label;
        button.onclick = () => Promise.resolve().then(action).catch(error);
        target.append(button, ' ');
    }

    function open(mode, feedback) {
        editing = {mode, item: feedback};
        form.reset();
        const detail = mode === 'detail';
        const replying = mode === 'reply';
        el('title').textContent = {detail:'反馈详情',reply:'处理反馈',edit:'更正反馈',create:'提交反馈'}[mode];
        el('body').textContent = detail || replying ? [
            '#' + feedback.id + ' ' + feedback.title, feedback.body,
            statusLabels[feedback.status] + ' · ' + feedback.author + ' · ' + feedback.created_at,
            feedback.reply_text && ('回复：' + feedback.reply_text + '（' + feedback.handler + '，' + feedback.replied_at + '）')
        ].filter(Boolean).join('\n') : '';
        el('error').textContent = '';
        el('fields').hidden = el('fields').disabled = detail || replying;
        el('response').hidden = el('response').disabled = !replying;
        el('save').hidden = detail;
        if (mode === 'edit') {
            form.elements.title.value = feedback.title;
            form.elements.body.value = feedback.body;
        }
        el('save').textContent = replying ? '发送回复' : '保存';
        el('dialog').showModal();
    }

    async function change(feedback, action, label) {
        if (!confirm('确认' + label + '“' + feedback.title + '”？')) return;
        await api(action, {id: feedback.id, version: feedback.version}, true);
        await load();
    }

    async function load() {
        const id = ++requestId;
        const data = await api('list', {...query, page});
        if (id !== requestId) return;
        if (!data.items.length && page > 1) {
            page = Math.max(1, Math.ceil(data.summary.total / 10));
            return load();
        }
        const summary = data.summary;
        const rate = summary.processing_rate;
        el('summary').textContent = '共 ' + summary.total + ' 条，已回复 ' + summary.replied
            + ' 条，已撤销 ' + summary.withdrawn + ' 条，处理率 ' + (rate == null ? '—' : rate.toFixed(1) + '%');
        el('rows').replaceChildren();
        for (const feedback of data.items) {
            const row = el('rows').insertRow();
            appendCells(row, values(feedback));
            const target = row.insertCell();
            addButton(target, '详情', async () => open('detail', await api('detail', {id: feedback.id})));
            if (feedback.status === 'pending') {
                if (feedback.author_id === context.actorId) {
                    addButton(target, '更正', () => open('edit', feedback));
                    addButton(target, '撤销', () => change(feedback, 'withdraw', '撤销'));
                }
                if (context.manages) addButton(target, '回复', () => open('reply', feedback));
            }
        }
        el('message').textContent = data.items.length ? '' : '暂无反馈';
        el('prev').disabled = page === 1;
        el('next').disabled = page * 10 >= summary.total;
        el('page').textContent = '第 ' + page + ' 页';
    }

    function csvField(value) {
        const safe = /^[\s]*[=+@-]|^[\t\r\n]/.test(value) ? "'" + value : value;
        return '"' + safe.replaceAll('"', '""') + '"';
    }
    el('export').onclick = async () => {
        try {
            const report = await api('report', query);
            const csv = [headings, ...report.items.map(values)].map(row => row.map(csvField).join(',')).join('\r\n');
            const url = URL.createObjectURL(new Blob(['\ufeff', csv], {type: 'text/csv;charset=utf-8'}));
            const link = document.createElement('a');
            link.href = url;
            link.download = '建议反馈.csv';
            link.click();
            setTimeout(() => URL.revokeObjectURL(url), 1000);
        } catch (failure) { error(failure); }
    };
    el('print').onclick = async () => {
        const preview = window.open('', '_blank');
        if (!preview) return error(new Error('请允许打开打印窗口'));
        preview.opener = null;
        try {
            const report = await api('report', query);
            preview.document.title = '建议反馈';
            const table = preview.document.createElement('table');
            table.style.width = '100%';
            for (const row of [headings, ...report.items.map(values)]) appendCells(table.insertRow(), row);
            preview.document.body.append(table);
            preview.print();
        } catch (failure) { preview.close(); error(failure); }
    };
    el('query').onsubmit = event => {
        event.preventDefault();
        query = Object.fromEntries(new FormData(event.currentTarget));
        page = 1;
        load().catch(error);
    };
    el('query').onreset = () => { query = {}; page = 1; load().catch(error); };
    el('close').onclick = () => el('dialog').close();
    el('create').onclick = () => open('create');
    el('prev').onclick = () => { page--; load().catch(error); };
    el('next').onclick = () => { page++; load().catch(error); };
    form.onsubmit = async event => {
        event.preventDefault();
        const fields = Object.fromEntries(new FormData(form));
        if (editing.mode === 'detail' || el('save').disabled) return;
        if (editing.item) Object.assign(fields, {id: editing.item.id, version: editing.item.version});
        el('save').disabled = true;
        try {
            const result = await api(editing.mode, fields, true);
            el('dialog').close();
            await load().catch(error);
            if (result.reminder_status === 'failed') el('message').textContent = '回复已保存，但站内提醒发送失败。';
        } catch (failure) { el('error').textContent = failure.message; }
        finally { el('save').disabled = false; }
    };
    api('context').then(data => {
        context = data;
        el('create').hidden = false;
        return load();
    }).catch(error);
})();
