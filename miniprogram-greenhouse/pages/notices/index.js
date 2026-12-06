const api = require('../../api');

Page({
    data: {items: [], total: 0, page: 0, loading: false, error: '', keyword: '', from: '', to: ''},
    onShow() { this.load(true); },
    onPullDownRefresh() { this.load(true).finally(() => wx.stopPullDownRefresh()); },
    keyword(e) { this.setData({keyword: e.detail.value}); },
    from(e) { this.setData({from: e.detail.value}); },
    to(e) { this.setData({to: e.detail.value}); },
    search() {
        if (this.data.loading) return;
        this.filters = {keyword: this.data.keyword, date_from: this.data.from, date_to: this.data.to};
        this.load(true);
    },
    retry() { this.load(true); },
    next() {
        if (this.data.items.length < this.data.total) this.load(false);
    },
    async load(reset) {
        if (this.data.loading) return;
        const page = reset ? 1 : this.data.page + 1;
        this.setData({loading: true, error: '', ...(reset ? {items: [], total: 0, page: 0} : {})});
        try {
            const {data} = await api.notices({action: 'list', page, ...this.filters});
            this.setData({items: this.data.items.concat(data.items), total: data.summary.total, page});
        } catch (error) {
            this.setData({error: error.message, ...(error.status === 401 ? {items: [], total: 0, page: 0} : {})});
        } finally {
            this.setData({loading: false});
        }
    },
    detail(e) { wx.navigateTo({url: 'detail?id=' + encodeURIComponent(e.currentTarget.dataset.id)}); }
});
