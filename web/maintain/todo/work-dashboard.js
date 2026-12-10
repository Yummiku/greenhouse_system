(() => {
    const get = name => document.getElementById('dashboard-' + name);
    const form = get('query');
    let query = {}, initialized = false, last = '', pending = false, revision = 0;
    async function load() {
        if (pending) return;
        pending = true;
        const current = revision;
        try {
            const endpoint = document.body.dataset.dashboardApi;
            const response = await fetch(endpoint + '?' + new URLSearchParams({...query, action: 'dashboard'}));
            const result = await response.json();
            if (!response.ok || result.result_code !== 0) throw new Error(result.result_msg);
            if (current !== revision) return;
            const data = result.data;
            if (!initialized) {
                form.elements.date_from.value = data.date_from;
                form.elements.date_to.value = data.date_to;
                initialized = true;
            }
            const rate = data.completion_rate === null ? '—' : new Intl.NumberFormat('zh', {
                maximumFractionDigits: 2
            }).format(data.completion_rate) + '%';
            get('mine').textContent = '分派给我的待办 ' + data.my_assigned_total;
            get('summary').textContent = '待办 ' + data.total + '　已完成 ' + data.completed + '　完成率 ' + rate
                + '　当前逾期 ' + data.overdue + '　公告 ' + data.announcement_total;
            get('feedback').textContent = '建议反馈 ' + data.feedback + '，处理率 ' + (data.feedback_summary.processing_rate == null ? '—' : data.feedback_summary.processing_rate.toFixed(1) + '%');
            get('chart').replaceChildren();
            if (!data.total) get('chart').textContent = '日期范围内暂无待办';
            for (const [label, key] of [['待处理', 'pending'], ['处理中', 'in_progress'], ['已完成', 'completed']]) {
                if (!data.total) break;
                const line = document.createElement('p');
                const caption = document.createElement('label');
                caption.textContent = label + ' ' + data[key] + ' ';
                const bar = document.createElement('meter');
                bar.max = data.total;
                bar.value = data[key];
                bar.style.width = 'min(280px, 90%)';
                caption.append(bar);
                line.append(caption);
                get('chart').append(line);
            }
            last = new Date(data.updated_at).toLocaleString('zh-CN', {timeZone: 'Asia/Shanghai'});
            get('time').textContent = data.date_from + ' 至 ' + data.date_to + '　更新时间 ' + last;
        } catch (error) {
            if (current === revision) get('time').textContent = '读取失败：' + error.message
                + (last ? '　上次成功 ' + last : '');
        } finally {
            pending = false;
            if (current !== revision) load();
        }
    }
    form.onsubmit = event => {
        event.preventDefault();
        query = Object.fromEntries(new FormData(form));
        revision++;
        load();
    };
    get('refresh').onclick = load;
    setInterval(load, 30000);
    load();
})();
