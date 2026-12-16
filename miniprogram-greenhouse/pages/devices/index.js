const api = require('../../api');
const metricLabels = {
    air_temperature: '空气温度',
    air_humidity: '空气湿度',
    soil_temperature: '土壤温度',
    soil_moisture: '土壤湿度',
    illuminance: '光照强度'
};
const purposes = {
    ventilation: '通风',
    cooling: '降温',
    irrigation: '灌溉', heating: '加热'
};
Page({
    data: {
        items: [],
        stats: null,
        total: 0,
        page: 1,
        keyword: '',
        applied: '',
        loading: false,
        error: ''
    },
    onLoad(q) {
        this.greenhouseId = q.greenhouse_id || '';
        this.load(true);
    },
    onKeyword(e) {
        this.setData({
            keyword: e.detail.value
        });
    },
    search() {
        if (this.data.loading) return;
        this.setData({
            applied: this.data.keyword
        });
        this.load(true);
    },
    retry() {
        this.load(true);
    },
    next() {
        if (this.data.items.length < this.data.total) this.load(false);
    },
    onPullDownRefresh() {
        this.load(true).finally(() => wx.stopPullDownRefresh());
    },
    async load(reset) {
        if (this.data.loading) return;
        const page = reset ? 1 : this.data.page + 1;
        this.setData({
            loading: true,
            error: ''
        });
        try {
            const r = await api.get({
                action: 'devices',
                greenhouse_id: this.greenhouseId,
                keyword: this.data.applied,
                page,
                size: 10
            });
            if (!r.data.stats || !Number.isFinite(Number(r.data.stats.bound))) throw new Error('设备统计格式异常，请重试');
            const items = r.data.items.map(d => ({
                ...d,
                type_label: d.device_type === 'sensor' ? '传感器' : d.device_type === 'control' ? '控制设备' : '其他设备',
                metric_label: d.metric_type === 'control' ? (purposes[d.control_purpose] || '旧记录未采集') : (metricLabels[d.metric_type] || '未绑定'),
                unit_label: d.unit === '-' ? '—' : d.unit || '—'
            }));
            this.setData({
                items: reset ? items : this.data.items.concat(items),
                stats: r.data.stats,
                total: Number(r.data.total),
                page
            });
        } catch (e) {
            this.setData({
                error: e.message,
                ...(e.status === 401 ? {
                    items: [],
                    stats: null,
                    total: 0,
                    page: 1
                } : {})
            });
        } finally {
            this.setData({
                loading: false
            });
        }
    }
});
