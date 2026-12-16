const api = require('../../api');

Page({
    data: {
        greenhouseId: 0,
        metricType: 'air_temperature',
        name: '空气温度',
        hours: 24,
        points: [],
        bars: [],
        min: '',
        max: '',
        error: '',
        loading: false
    },

    onLoad(options) {
        this.setData({
            greenhouseId: Number(options.greenhouse_id || 0),
            metricType: options.metric_type || 'air_temperature',
            name: decodeURIComponent(options.name || '指标'),
            devicePk: options.device_pk ? Number(options.device_pk) : 0,
            hours: options.hours ? Number(options.hours) : 24
        });
        this.load();
    },

    refresh() {
        this.load();
    },

    async load() {
        if (!this.data.greenhouseId) {
            this.setData({ error: '缺少大棚参数' });
            return;
        }
        this.setData({ loading: true, error: '' });
        try {
            const q = {
                action: 'trend',
                greenhouse_id: this.data.greenhouseId,
                metric_type: this.data.metricType,
                hours: this.data.hours
            };
            if (this.data.devicePk) { q.device_pk = this.data.devicePk; }
            const r = await api.env(q);
            const points = r.data.points || [];
            if (!points.length) {
                this.setData({ points: [], bars: [], min: '', max: '', error: '该时间段暂无数据', loading: false });
                return;
            }
            const values = points.map(p => Number(p.value));
            const min = Math.min(...values);
            const max = Math.max(...values);
            const span = (max - min) || 1;
            // 用条形高度表示走势，避免依赖 canvas，真机与开发者工具表现一致
            const bars = points.map(p => ({
                t: p.sample_time,
                v: p.value,
                h: Math.round(((Number(p.value) - min) / span) * 100) + 8
            }));
            this.setData({
                points,
                bars: bars.slice(-60),
                min: min.toFixed(1),
                max: max.toFixed(1),
                loading: false
            });
        } catch (e) {
            this.setData({ error: e.message, loading: false });
        }
    }
});
