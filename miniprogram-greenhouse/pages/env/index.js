const api = require('../../api');

const METRICS = [
    { code: 'air_temperature', name: '空气温度' },
    { code: 'air_humidity', name: '空气湿度' },
    { code: 'illuminance', name: '光照强度' },
    { code: 'soil_temperature', name: '土壤温度' },
    { code: 'soil_moisture', name: '土壤湿度' }
];

Page({
    data: {
        greenhouseId: 0,
        greenhouseName: '',
        metrics: METRICS,
        metricIndex: 0,
        total: 0,
        cards: [],
        items: [],
        loading: false,
        error: ''
    },

    onLoad(options) {
        const id = Number(options.greenhouse_id || options.id || 0);
        this.setData({ greenhouseId: id, greenhouseName: decodeURIComponent(options.name || '') });
        this.loadLatest();
    },

    onPullDownRefresh() {
        Promise.all([this.loadLatest(), this.loadList()]).finally(() => wx.stopPullDownRefresh());
    },

    retry() {
        this.loadLatest();
    },

    onMetricChange(e) {
        this.setData({ metricIndex: Number(e.detail.value) });
        this.loadList();
    },

    refresh() {
        this.loadLatest();
        this.loadList();
    },

    /** 最新值：五个指标一起给，没数据的显示“暂无数据” */
    async loadLatest() {
        if (!this.data.greenhouseId) {
            this.setData({ error: '缺少大棚参数，请从大棚列表进入' });
            return;
        }
        this.setData({ loading: true, error: '' });
        try {
            const r = await api.env({ action: 'latest', greenhouse_id: this.data.greenhouseId });
            const cards = (r.data.cards || []).map(c => ({
                metric_type: c.metric_type,
                label: c.label || c.metric_type,
                value: c.has_data ? c.sample.value : null,
                unit: c.unit || '',
                stale: !!c.stale,
                sample_time: c.has_data ? c.sample.sample_time : '',
                received_at: c.has_data ? c.sample.received_at : '',
                source: c.has_data ? (c.sample.source || '') : '',
                device: c.has_data ? (c.sample.device_name || '') : ''
            }));
            this.setData({ cards, loading: false });
        } catch (e) {
            this.setData({ error: e.message, loading: false });
        }
    },

    /** 最近记录：按所选指标取 10 条 */
    async loadList() {
        if (!this.data.greenhouseId) { return; }
        const metric = METRICS[this.data.metricIndex];
        try {
            const r = await api.env({
                action: 'list',
                greenhouse_id: this.data.greenhouseId,
                metric_type: metric.code,
                page: 1,
                size: 10,
                sort: 'sample_time',
                dir: 'desc'
            });
            const items = (r.data.items || []).map(i => ({
                sample_time: i.sample_time,
                value: i.value,
                unit: i.unit,
                source: i.source
            }));
            this.setData({
                items,
                total: r.data.total || items.length,
                error: items.length ? '' : '该指标暂无数据'
            });
        } catch (e) {
            this.setData({ error: e.message, items: [] });
        }
    },

    goTrend() {
        const metric = METRICS[this.data.metricIndex];
        wx.navigateTo({
            url: '/pages/trend/index?greenhouse_id=' + this.data.greenhouseId +
                '&metric_type=' + metric.code +
                '&name=' + encodeURIComponent(metric.name)
        });
    }
});
