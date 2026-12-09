App({
  globalData: {
    user: null
  },
  onLaunch() {
    const base = wx.getStorageSync('baseUrl');
    if (!base) {
      wx.setStorageSync('baseUrl', 'http://127.0.0.1:8080/greenhouse_system');
    }
  }
});
