const api = require('../../utils/api.js');

Page({
  data: {
    greenhouseId: 1,
    metricType: 'air_temperature',
    name: '空气温度',
    points: [],
    message: '',
    hours: 24
  },

  onLoad(options) {
    this.setData({
      greenhouseId: Number(options.greenhouse_id || 1),
      metricType: options.metric_type || 'air_temperature',
      name: decodeURIComponent(options.name || '指标')
    });
    this.load();
  },

  load() {
    const that = this;
    api.env('trend', {
      greenhouse_id: this.data.greenhouseId,
      metric_type: this.data.metricType,
      hours: this.data.hours
    }).then(function (data) {
      const points = ((data && data.points) || []).map(function (p) {
        return { time: p.sample_time, value: p.value };
      });
      that.setData({ points: points, message: points.length ? '' : '该时间段暂无数据' });
      that.draw(points);
    }).catch(function (err) {
      that.setData({ message: '读取趋势失败：' + err.message });
    });
  },

  draw(points) {
    const that = this;
    const query = wx.createSelectorQuery();
    query.select('#chart').fields({ node: true, size: true }).exec(function (res) {
      if (!res || !res[0] || !res[0].node) { return; }
      const canvas = res[0].node;
      const ctx = canvas.getContext('2d');
      const info = wx.getWindowInfo ? wx.getWindowInfo() : wx.getSystemInfoSync();
      const dpr = info.pixelRatio || 1;
      const w = res[0].width;
      const h = res[0].height;
      canvas.width = w * dpr;
      canvas.height = h * dpr;
      ctx.scale(dpr, dpr);
      ctx.clearRect(0, 0, w, h);
      if (!points.length) { return; }
      const values = points.map(function (p) { return Number(p.value); });
      const max = Math.max.apply(null, values);
      const min = Math.min.apply(null, values);
      const span = (max - min) || 1;
      ctx.strokeStyle = '#1b5e20';
      ctx.lineWidth = 2;
      ctx.beginPath();
      points.forEach(function (p, i) {
        const x = points.length === 1 ? w / 2 : (i / (points.length - 1)) * (w - 20) + 10;
        const y = h - 20 - ((Number(p.value) - min) / span) * (h - 40);
        if (i === 0) { ctx.moveTo(x, y); } else { ctx.lineTo(x, y); }
      });
      ctx.stroke();
      ctx.fillStyle = '#666';
      ctx.font = '12px sans-serif';
      ctx.fillText('最低 ' + min, 10, h - 4);
      ctx.fillText('最高 ' + max, w - 80, 16);
    });
  },

  refresh() {
    this.load();
  }
});
