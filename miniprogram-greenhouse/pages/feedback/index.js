const api = require('../../api');
Page({
    data: {title:'', body:'', items:[], total:0, rate:'—', page:0, loading:false, sending:false, error:'',
        labels:{pending:'待处理',replied:'已回复',withdrawn:'已撤销'}},
    onLoad() { this.refresh(); },
    onPullDownRefresh() { this.refresh().finally(() => wx.stopPullDownRefresh()); },
    titleInput(e) { this.setData({title:e.detail.value}); },
    bodyInput(e) { this.setData({body:e.detail.value}); },
    refresh() { return this.load(1); },
    more() { if (!this.data.loading) this.load(this.data.page + 1); },
    async load(page) {
        const revision = this.revision = (this.revision || 0) + 1;
        this.setData({loading:true,error:''});
        try {
            const {data} = await api.feedback({action:'list',page});
            if (this.revision !== revision) return;
            const rate = data.summary.processing_rate;
            this.setData({items:page === 1 ? data.items : this.data.items.concat(data.items),
                total:data.summary.total, rate:rate == null ? '—' : rate.toFixed(1) + '%', page});
        } catch (e) { if (this.revision === revision) this.setData({error:e.message}); }
        finally { if (this.revision === revision) this.setData({loading:false}); }
    },
    async submit() {
        if (this.data.sending) return;
        const title = this.data.title.trim(), body = this.data.body.trim();
        if (!title || !body) return wx.showToast({title:'请填写标题和内容',icon:'none'});
        this.setData({sending:true});
        try {
            await api.feedback({action:'create',title,body},'POST');
            this.setData({title:'',body:''});
            wx.showToast({title:'已提交'});
            await this.refresh();
        } catch (e) { this.setData({error:e.message}); }
        finally { this.setData({sending:false}); }
    },
    async detail(e) {
        try {
            const {data} = await api.feedback({action:'detail',id:e.currentTarget.dataset.id});
            wx.showModal({title:data.title,content:data.body + '\n状态：' + this.data.labels[data.status]
                + (data.reply_text ? '\n回复：' + data.reply_text + '\n' + data.handler + ' · ' + data.replied_at : ''),showCancel:false});
        } catch (err) { this.setData({error:err.message}); }
    }
});
