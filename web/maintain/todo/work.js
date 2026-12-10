(() => {
    const byId = id => document.getElementById('work-' + id);
    const endpoint = document.body.dataset.workApi;
    const labels = {pending: '待处理', in_progress: '处理中', completed: '已完成'};
    const form = byId('form');
    const dialog = byId('dialog');
    let context, action, selected, conditions, page = 1;
    let requestNumber = 0;

    async function api(action, params = {}, write = false) {
        const values = new URLSearchParams(params);
        values.set('action', action);
        if (write) values.set('csrf_token', context.csrf_token);
        const response = await fetch(write ? endpoint : endpoint + '?' + values, {
            method: write ? 'POST' : 'GET', body: write ? values : undefined
        });
        const data = await response.json();
        if (!response.ok || data.result_code !== 0) throw new Error(data.result_msg);
        return data.data;
    }

    function cell(row, value) {
        const element = row.insertCell();
        element.textContent = value;
        return element;
    }

    function button(container, title, handler) {
        const element = document.createElement('button');
        element.type = 'button';
        element.className = 'btn btn-sm default';
        element.textContent = title;
        element.addEventListener('click', () => Promise.resolve().then(handler).catch(showError));
        container.append(element, ' ');
    }

    function showError(error) {
        byId('message').textContent = error.message || '操作失败，请重试';
    }

    function renderTask(task) {
        const row = byId('rows').insertRow();
        cell(row, task.title);
        cell(row, task.greenhouse || '通用任务');
        cell(row, task.assignee);
        cell(row, task.due_at.replace('T', ' '));
        cell(row, labels[task.status] + (Number(task.overdue) ? '（逾期）' : ''));
        const operations = cell(row, '');
        button(operations, '详情', async () => open('detail', await api('detail', {id: task.id})));
        const manages = context.role === 1 || (context.role === 2 && context.actorId === task.creator_id);
        if (task.status === 'pending' && manages) {
            button(operations, '编辑', () => open('edit', task));
            button(operations, '删除', async () => {
                if (!confirm('确认删除“' + task.title + '”？')) return;
                await api('delete', {id: task.id, version: task.version}, true);
                await load();
            });
        }
        if (context.actorId === task.assignee_id && task.status !== 'completed') {
            const start = task.status === 'pending';
            button(operations, start ? '开始处理' : '完成', () => open(start ? 'start' : 'complete', task));
        }
    }

    async function load() {
        const request = ++requestNumber;
        const data = await api('list', {...conditions, page});
        if (request !== requestNumber) return;
        const stats = data.summary;
        if (!data.items.length && page > 1) {
            page = Math.max(1, Math.ceil(stats.total / 10));
            return load();
        }
        byId('summary').textContent = '总数 ' + stats.total + '　待处理 ' + stats.pending
            + '　处理中 ' + stats.in_progress + '　已完成 ' + stats.completed + '　逾期 ' + stats.overdue;
        byId('rows').replaceChildren();
        data.items.forEach(renderTask);
        byId('message').textContent = data.items.length ? '' : '暂无待办';
        byId('page').textContent = '第 ' + page + ' 页';
        byId('prev').disabled = page <= 1;
        byId('next').disabled = page * 10 >= stats.total;
    }

    function open(mode, task) {
        action = mode;
        selected = task;
        form.reset();
        const fields = mode === 'create' || mode === 'edit';
        const progress = mode === 'start' || mode === 'complete';
        byId('fields').hidden = byId('fields').disabled = !fields;
        byId('progress').hidden = byId('progress').disabled = !progress;
        byId('save').hidden = byId('save').disabled = mode === 'detail';
        byId('error').textContent = '';
        byId('dialog-title').textContent = {
            create: '新增待办', edit: '编辑待办', detail: '待办详情', start: '开始处理', complete: '完成待办'
        }[mode];
        byId('detail').textContent = '';
        if (mode === 'edit') {
            for (const field of ['title', 'description', 'greenhouse_id', 'assignee_id', 'due_at']) {
                form.elements[field].value = task[field] ?? '';
            }
            form.elements.due_at.value = task.due_at.replace(' ', 'T').slice(0, 16);
        }
        if (mode === 'detail') {
            const history = task.progress.map(item => item.created_at + ' ' + item.username
                + ' · ' + labels[item.status] + '\n' + item.note);
            byId('detail').textContent = [
                task.title, task.description, '关联大棚 ' + (task.greenhouse || '通用任务'),
                '接收人 ' + task.assignee, '截止时间 ' + task.due_at, '状态 ' + labels[task.status],
                ...history
            ].join('\n\n');
        }
        dialog.showModal();
    }

    form.addEventListener('submit', async event => {
        event.preventDefault();
        if (byId('save').disabled) return;
        const params = Object.fromEntries(new FormData(form));
        if (selected) Object.assign(params, {id: selected.id, version: selected.version});
        if (action === 'create' && !confirm('确认分派此待办？')) return;
        if (action === 'edit' && String(selected.assignee_id) !== params.assignee_id
            && !confirm('确认更换接收人？')) return;
        byId('save').disabled = true;
        try {
            const result = await api(action, params, true);
            dialog.close();
            const operation = byId('operation');
            operation.textContent = result?.reminder_message || '待办已更新。';
            operation.className = 'alert ' + (result?.reminder_status === 'failed' ? 'alert-warning' : 'alert-success');
            operation.hidden = false;
            await load().catch(showError);
        } catch (error) {
            byId('error').textContent = error.message;
        } finally {
            byId('save').disabled = false;
        }
    });
    byId('close').onclick = () => dialog.close();
    byId('create').onclick = () => open('create', null);
    byId('prev').onclick = () => { page--; load().catch(showError); };
    byId('next').onclick = () => { page++; load().catch(showError); };
    const headings = ['标题', '大棚', '接收人', '截止时间', '状态', '完成时间'];
    function reportRows(items) {
        return items.map(task => [task.title, task.greenhouse || '通用任务', task.assignee,
            task.due_at, labels[task.status], task.completed_at || '']);
    }
    function csvField(value) {
        const safe = /^[\s]*[=+@-]|^[\t\r\n]/.test(value) ? "'" + value : value;
        return '"' + safe.replaceAll('"', '""') + '"';
    }
    byId('export').onclick = async () => {
        try {
            const {items} = await api('report', conditions);
            const csv = [headings, ...reportRows(items)].map(row => row.map(csvField).join(',')).join('\r\n');
            const url = URL.createObjectURL(new Blob(['\ufeff', csv], {type: 'text/csv;charset=utf-8'}));
            const link = document.createElement('a');
            link.href = url;
            link.download = '待办事项.csv';
            link.click();
            setTimeout(() => URL.revokeObjectURL(url), 1000);
        } catch (error) { showError(error); }
    };
    byId('print').onclick = async () => {
        const preview = window.open('', '_blank');
        if (!preview) return showError(new Error('请允许打开打印窗口'));
        preview.opener = null;
        try {
            const {items} = await api('report', conditions);
            preview.document.title = '待办事项';
            const table = preview.document.createElement('table');
            table.style.width = '100%';
            for (const row of [headings, ...reportRows(items)]) {
                const tr = table.insertRow();
                row.forEach(value => cell(tr, value));
            }
            preview.document.body.append(table);
            preview.print();
        } catch (error) { preview.close(); showError(error); }
    };
    byId('query').onsubmit = event => {
        event.preventDefault();
        conditions = Object.fromEntries(new FormData(event.currentTarget));
        page = 1;
        load().catch(showError);
    };
    byId('query').onreset = () => {
        conditions = {};
        page = 1;
        load().catch(showError);
    };
    api('context').then(data => {
        context = data;
        if (data.role !== 3) {
            const users = () => data.users.map(user => new Option(user.display_name + '（' + user.username + '）', user.id));
            form.elements.assignee_id.replaceChildren(new Option('请选择接收人', ''), ...users());
            byId('query').elements.assignee_id.append(...users());
            byId('assignee-filter').hidden = false;
            form.elements.greenhouse_id.replaceChildren(new Option('通用任务', ''),
                ...data.greenhouses.map(item => new Option(item.name + '（' + item.greenhouse_code + '）', item.id)));
            byId('create').style.display = '';
        }
        byId('query').elements.greenhouse_id.append(...data.greenhouses.map(item =>
            new Option(item.name + '（' + item.greenhouse_code + '）', item.id)));
        return load();
    }).catch(showError);
})();
