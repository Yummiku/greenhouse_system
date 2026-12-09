const api = require('../../utils/api.js');

const METRICS = [
  { code: 'air_temperature', name: '空气温度', unit: '℃' },
  { code: 'air_humidity', name: '空气湿度', unit: '%' },
  { code: 'illuminance', name: '光照强度', unit: 'lx' },
  { code: 'soil_temperature', name: '土壤温度', unit: '℃' },
  { code: 'soil_moisture', name: '土壤湿度', unit: '%' }
];

Page({
  data: {
    metrics: METRICS,
    metricIndex: 0,
    greenhouses: [],
    greenhouseIndex: 0,
    latest: [],
    rows: [],
    message: ''
  },

  onLoad() {
    this.loadContext();
  },

  loadContext() {
    const that = this;
    api.env('context', {}).then(function (ctx) {
      const list = (ctx && ctx.greenhouses) || [];
      that.setData({ greenhouses: list });
      if (list.length) {
        that.loadLatest();
        that.loadList();
      } else {
        that.setData({ message: '当前账号没有可查询的大棚' });
      }
    }).catch(function (err) {
      that.setData({ message: '读取大棚失败：' + err.message });
    });
  },

  currentGreenhouse() {
    return this.data.greenhouses[this.data.greenhouseIndex] || null;
  },

  currentMetric() {
    return METRICS[this.data.metricIndex];
  },

  loadLatest() {
    const gh = this.currentGreenhouse();
    if (!gh) { return; }
    const that = this;
    api.env('latest', { greenhouse_id: gh.id }).then(function (data) {
      const cards = ((data && data.cards) || []).map(function (c) {
        const s = c.sample || {};
        return {
          metric_type: c.metric_type,
          label: c.label || c.metric_type,
          value: c.has_data ? s.value : null,
          unit: c.unit || s.unit || '',
          stale: !!c.stale,
          time: s.sample_time || ''
        };
      });
      that.setData({ latest: cards });
    }).catch(function (err) {
      that.setData({ message: '读取最新值失败：' + err.message });
    });
  },

  loadList() {
    const gh = this.currentGreenhouse();
    const metric = this.currentMetric();
    if (!gh) { return; }
    const that = this;
    // 接口的排序参数是 sort=列名 + dir=asc|desc，写成 sort=desc 会返回 400 排序字段无效
    api.env('list', {
      greenhouse_id: gh.id,
      metric_type: metric.code,
      page: 1,
      size: 10,
      sort: 'sample_time',
      dir: 'desc'
    }).then(function (data) {
      const rows = ((data && data.items) || []).map(function (r) {
        return { time: r.sample_time, value: r.value, unit: r.unit, source: r.source };
      });
      that.setData({ rows: rows, message: rows.length ? '' : '该指标暂无数据' });
    }).catch(function (err) {
      that.setData({ message: '读取记录失败：' + err.message });
    });
  },

  onMetricChange(e) {
    this.setData({ metricIndex: Number(e.detail.value) });
    this.loadList();
  },

  onGreenhouseChange(e) {
    this.setData({ greenhouseIndex: Number(e.detail.value) });
    this.loadLatest();
    this.loadList();
  },

  goTrend() {
    const gh = this.currentGreenhouse();
    const metric = this.currentMetric();
    if (!gh) { return; }
    wx.navigateTo({
      url: '/pages/trend/trend?greenhouse_id=' + gh.id +
        '&metric_type=' + metric.code + '&name=' + encodeURIComponent(metric.name)
    });
  },

  refresh() {
    this.loadLatest();
    this.loadList();
  }
});
