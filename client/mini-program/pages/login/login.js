const api = require('../../utils/api.js');

Page({
  data: {
    baseUrl: '',
    username: '',
    password: '',
    message: '',
    busy: false
  },

  onLoad() {
    this.setData({ baseUrl: api.baseUrl() });
  },

  onBaseUrl(e) { this.setData({ baseUrl: e.detail.value }); },
  onUsername(e) { this.setData({ username: e.detail.value }); },
  onPassword(e) { this.setData({ password: e.detail.value }); },

  submit() {
    const d = this.data;
    if (!d.username || !d.password) {
      this.setData({ message: '请填写账号和密码' });
      return;
    }
    api.setBaseUrl(d.baseUrl || 'http://127.0.0.1:8080/greenhouse_system');
    this.setData({ busy: true, message: '正在登录……' });
    const that = this;
    api.login(d.username, d.password).then(function () {
      that.setData({ busy: false, message: '登录成功' });
      wx.redirectTo({ url: '/pages/env/env' });
    }).catch(function (err) {
      that.setData({ busy: false, message: '登录失败：' + err.message });
    });
  }
});
