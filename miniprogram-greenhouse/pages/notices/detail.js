const api = require('../../api');

Page({
    data: {notice: null, loading: false, error: ''},
    onLoad(options) { this.id = options.id; },
    onShow() { this.load(); },
    onPullDownRefresh() { this.load().finally(() => wx.stopPullDownRefresh()); },
    async load() {
        if (this.data.loading) return;
        this.setData({notice: null, error: '', loading: true});
        try {
            const {data} = await api.notices({action: 'detail', id: this.id});
            this.setData({notice: data});
        } catch (error) {
            this.setData({error: error.message});
        } finally {
            this.setData({loading: false});
        }
    },
    retry() { this.load(); }
});
