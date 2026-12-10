(() => {
    const el = name => document.getElementById('notice-' + name);
    const endpoint = document.body.dataset.noticeApi;
    const statusLabels = {draft: '草稿', published: '已发布', withdrawn: '已撤回'};
    const headings = ['标题', '状态', '发布人', '发布时间', '更新时间'];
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

    function error(failure) { el('message').textContent = failure.message || '公告操作失败'; }
    function values(notice) {
        return [notice.title, statusLabels[notice.status], notice.publisher || '—',
            notice.published_at || '—', notice.updated_at];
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

    function open(mode, notice) {
        editing = mode === 'edit' ? notice : null;
        form.reset();
        const detail = mode === 'detail';
        el('title').textContent = detail ? notice.title : editing ? '编辑公告' : '新建公告';
        el('body').textContent = detail ? notice.body : '';
        el('error').textContent = '';
        el('fields').hidden = el('fields').disabled = el('save').hidden = el('save').disabled = detail;
        if (editing) {
            form.elements.title.value = editing.title;
            form.elements.body.value = editing.body;
        }
        el('save').textContent = editing ? '保存' : '保存草稿';
        el('dialog').showModal();
    }

    async function change(notice, action, label) {
        if (!confirm('确认' + label + '“' + notice.title + '”？')) return;
        await api(action, {id: notice.id, version: notice.version}, true);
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
        el('summary').textContent = '总数 ' + summary.total + '　已发布 ' + summary.published
            + (context.role === 3 ? '' : '　草稿 ' + summary.draft + '　已撤回 ' + summary.withdrawn);
        el('rows').replaceChildren();
        for (const notice of data.items) {
            const row = el('rows').insertRow();
            appendCells(row, values(notice));
            const target = row.insertCell();
            addButton(target, '详情', async () => open('detail', await api('detail', {id: notice.id})));
            const manages = context.role === 1 || (context.role === 2 && context.actorId === notice.creator_id);
            if (manages && notice.status === 'published') {
                addButton(target, '撤回', () => change(notice, 'withdraw', '撤回'));
            } else if (manages) {
                addButton(target, '编辑', async () => open('edit', await api('detail', {id: notice.id})));
                addButton(target, '发布', () => change(notice, 'publish', '发布'));
                addButton(target, '删除', () => change(notice, 'delete', '删除'));
            }
        }
        el('message').textContent = data.items.length ? '' : '暂无公告';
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
            link.download = '通知公告.csv';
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
            preview.document.title = '通知公告';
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
        if (el('save').hidden || el('save').disabled) return;
        const fields = Object.fromEntries(new FormData(form));
        if (editing) Object.assign(fields, {id: editing.id, version: editing.version});
        el('save').disabled = true;
        try {
            await api(editing ? 'edit' : 'create', fields, true);
            el('dialog').close();
            await load().catch(error);
        } catch (failure) { el('error').textContent = failure.message; }
        finally { el('save').disabled = false; }
    };
    api('context').then(data => {
        context = data;
        el('create').hidden = el('admin-filters').hidden = el('admin-filters').disabled = data.role === 3;
        return load();
    }).catch(error);
})();
