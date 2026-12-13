/* Read-only exhibition UI. All business requests retain GHApi/session authentication. */
(function () {
    "use strict";
    const $ = id => document.getElementById(id);
    const NS = "http://www.w3.org/2000/svg";
    const SOURCE = {real: "实采", manual: "人工", simulated: "模拟"};
    const ICONS = {air_temperature:"♧", air_humidity:"◈", soil_temperature:"≋", soil_moisture:"♧", illuminance:"☀"};
    const state = {houses: [], devices: [], metrics: [], selected: null, cards: [],
        metric: null, epoch: 0, detailEpoch: 0, refreshing: false, loaded: false,
        camera: {x: 0, y: 0, scale: 1}, opener: null, lastRead: "", alarms: null};
    let drag = null, moved = false, scene3d = null;
    state.device = null;
    function show3d() {
        if(!scene3d)return false;
        const tones={};
        houseMetrics().forEach(m=>alarmMetric(m.code).devices.forEach(d=>tones[String(d.binding.device_pk)]=d.tone));
        scene3d.show({houses:state.houses,selected:state.selected,devices:state.devices,tones});return true;
    }

    function node(tag, text, cls) {
        const el = document.createElement(tag);
        if (text !== undefined) el.textContent = text;
        if (cls) el.className = cls;
        return el;
    }
    function svg(tag, attrs, parent, text) {
        const el = document.createElementNS(NS, tag);
        Object.keys(attrs || {}).forEach(k => el.setAttribute(k, attrs[k]));
        if (text !== undefined) el.textContent = text;
        if (parent) parent.append(el);
        return el;
    }
    function notice(text, error) { $("twin-notice").textContent = text; $("twin-notice").classList.toggle("error", !!error); }
    function value(v) { return v === null || v === undefined || v === "" || !Number.isFinite(Number(v)) ? "—" : Number(v).toLocaleString("zh-CN", {maximumFractionDigits: 2}); }
    function stamp() { return new Date().toLocaleString("zh-CN", {hour12: false}); }
    async function api(params) {
        if (!window.GHApi) throw new Error("业务接口尚未连接，请在已登录的主项目中打开。");
        return (await window.GHApi.get("/api/environment", params)).data;
    }
    function houseMetrics() {
        if (!state.selected) return [];
        const codes = new Set(state.devices.filter(d=>String(d.greenhouse_id)===String(state.selected.id)).map(d=>d.metric_type).filter(Boolean));
        // 当前模型入口只来自当前绑定，历史采样仍在原采样页面查询。
        return state.metrics.filter(m=>codes.has(m.code));
    }
    function alarmMetric(code) {
        return window.TwinAlarmView ? window.TwinAlarmView.metric(state.alarms, code) :
            {code:"READ_FAILED",label:"报警展示组件未加载",tone:"warning",devices:[],events:[],message:"请刷新页面重试"};
    }
    function sampleFreshness(card) {
        return window.TwinAlarmView && window.TwinAlarmView.freshness ? window.TwinAlarmView.freshness(card) :
            {label:"采样时效未确认",note:"时效展示组件未加载，请刷新重试。"};
    }
    function alarmLinks(root, events) {
        root.replaceChildren();
        events.forEach(e=>{
            const href=window.TwinAlarmView.eventHref(typeof window.GH_CONTEXT_PATH==="string"?window.GH_CONTEXT_PATH:"",e.id);
            if(!href)return;
            const label=(state.metrics.find(m=>m.code===e.metric_type)||{}).label||e.metric_type;
            const status=e.status==="processing"?"处理中":e.status==="pending"?"待确认":"状态待核对";
            const link=node("a",label+" · 事件 #"+e.id+" · "+status+" ↗","alarm-event-link");
            link.href=href;link.dataset.eventId=e.id;root.append(link);
        });
    }
    function renderAlarmOverview() {
        const root=$("alarm-read-status"), links=$("house-alarm-events"), a=state.alarms;
        root.className="";links.replaceChildren();
        if(!state.selected){root.textContent="选择大棚后读取报警状态";return;}
        if(!a||a.phase==="loading"){root.textContent="正在读取报警判定……";return;}
        if(a.phase==="error"){root.textContent="报警状态读取失败："+a.message+"。不能认定正常，请刷新重试。";root.className="alarm-warning";return;}
        root.textContent="报警判定读取于 "+(a.readAt||"未提供时间")+"；已返回 "+a.received+"/"+a.bindings.length+" 个绑定设备；关联未关闭事件 "+a.events.length+" 个。";
        if(a.events.length)root.className="alarm-danger";
        alarmLinks(links,a.events);
    }
    function renderAlarmDetail() {
        if(!state.metric)return;
        const a=alarmMetric(state.metric), badge=$("detail-alarm-status"), devices=$("detail-alarm-devices");
        const own=state.device?a.devices.find(d=>String(d.binding.device_pk)===String(state.device.device_pk)):null;
        const shown=state.device?(own||{label:"本设备判定未核实",tone:"warning",code:"UNAVAILABLE"}):a;
        badge.textContent=shown.label;badge.className="alarm-badge alarm-"+shown.tone;badge.dataset.alarmState=shown.code;
        $("detail-alarm-message").textContent=a.message||"";devices.replaceChildren();
        a.devices.filter(d=>!state.device||String(d.binding.device_pk)===String(state.device.device_pk)).forEach(d=>{
            const row=node("div",undefined,"alarm-device");
            row.append(node("strong",d.binding.device_name||d.binding.device_code||"设备 #"+d.binding.device_pk),node("span",d.label,"alarm-badge alarm-"+d.tone));
            row.append(node("p",(d.binding.device_code||"设备 #"+d.binding.device_pk)+" · "+d.message));
            const sample=d.record&&d.record.sample,rule=d.record&&d.record.effective_rule,event=d.record&&d.record.event;
            if(sample)row.append(node("p","判定样本 #"+sample.id+" · "+sample.sample_time+" · "+(SOURCE[sample.source]||"来源未标注")));
            if(rule)row.append(node("p","规则 #"+rule.id+" · "+rule.lower_limit+" ～ "+rule.upper_limit+" "+rule.unit));
            if(event)row.append(node("p","关联事件 #"+event.id+" · 首次设备 #"+event.first_device_pk+" · 最近触发设备 #"+event.last_device_pk));
            devices.append(row);
        });
        alarmLinks($("detail-alarm-events"),a.events);
    }
    function iso(x, y, z) { return [700 + (x - y) * .78, 155 + (x + y) * .42 - (z || 0)]; }
    function points(coords) { return coords.map(p => iso(...p).join(",")).join(" "); }
    function poly(parent, coords, fill, stroke) { return svg("polygon", {points: points(coords), fill: fill, stroke: stroke || "#438b92", "stroke-width": 1.3}, parent); }
    function line(parent, a, b, color, width) { const p = iso(...a), q = iso(...b); return svg("line", {x1: p[0], y1: p[1], x2: q[0], y2: q[1], stroke: color || "#94dadc", "stroke-width": width || 1}, parent); }
    function plants(parent, x, y, w, d, dense) {
        const rows = dense ? 8 : 5;
        for (let r = 0; r < rows; r++) {
            const xx = x + 15 + r * (w - 30) / rows;
            poly(parent, [[xx,y+12,1],[xx+10,y+12,1],[xx+10,y+d-12,1],[xx,y+d-12,1]], "#21644f", "#276e67");
            for (let j = 0; j < (dense ? 15 : 6); j++) {
                const p = iso(xx + 5, y + 22 + j * (d - 40) / (dense ? 15 : 6), 6);
                svg("path", {d:`M${p[0]} ${p[1]+5}q-13 -15 -3 -18q7 1 3 13q7 -15 13 -10q4 8 -13 15`, fill: j%2 ? "#58bc8b" : "#45a98e", opacity: .85}, parent);
            }
        }
    }
    function greenhouse(parent, x, y, w, d, tall, inside) {
        const g = svg("g", {}, parent);
        poly(g, [[x,y,0],[x+w,y,0],[x+w,y+d,0],[x,y+d,0]], "#163f48", "#56a2a2");
        plants(g, x, y, w, d, inside);
        const h = tall * .68;
        poly(g, [[x+w,y,0],[x+w,y+d,0],[x+w,y+d,h],[x+w,y,h]], "url(#wall)");
        poly(g, [[x,y+d,0],[x+w,y+d,0],[x+w,y+d,h],[x+w/2,y+d,tall],[x,y+d,h]], "url(#wall)");
        if (inside) {
            line(g,[x+w/2,y+15,2],[x+w/2,y+d-15,2],"#6ba4a4",11);
        }
        const roof = svg("g", {class: "roof", fill: "url(#glass)", stroke: "#9ad9df", "stroke-width": 1.5, opacity: inside ? .2 : .82}, g);
        poly(roof, [[x,y,h],[x+w/2,y,tall],[x+w/2,y+d,tall],[x,y+d,h]], "inherit", "inherit");
        poly(roof, [[x+w/2,y,tall],[x+w,y,h],[x+w,y+d,h],[x+w/2,y+d,tall]], "inherit", "inherit");
        const frames = inside ? 10 : 5;
        for (let j = 0; j <= frames; j++) {
            const yy = y + d * j / frames;
            [[x,yy,0],[x,yy,h],[x+w/2,yy,tall],[x+w,yy,h],[x+w,yy,0]].slice(1).forEach((p,i) => {
                const a = [[x,yy,0],[x,yy,h],[x+w/2,yy,tall],[x+w,yy,h]][i];
                line(g, a, p, inside ? "#77bac4" : "#96dbe1", inside ? 1.2 : 1.6);
            });
        }
        // Entrance, with transparent walls so the crop rows remain visible.
        poly(g, [[x+w*.42,y+d,0],[x+w*.58,y+d,0],[x+w*.58,y+d,h*.8],[x+w*.42,y+d,h*.8]], "#103347", "#89cbd4");
        return g;
    }
    function tree(parent,x,y) {
        const p=iso(x,y,0);svg("ellipse",{cx:p[0],cy:p[1]+6,rx:14,ry:6,fill:"#061b2b",opacity:.45},parent);
        svg("path",{d:`M${p[0]} ${p[1]+1}v-18`,stroke:"#4f8b7b","stroke-width":4},parent);
        svg("path",{d:`M${p[0]} ${p[1]-50}l-18 30h10l-14 15h44l-14 -15h10z`,fill:"#287960",stroke:"#54a98b","stroke-width":1},parent);
    }
    function drawPark() {
        if(show3d())return;
        const camera=$("scene-camera");camera.replaceChildren();
        const g=svg("g",{transform:"translate(-100 0)"},camera);
        const cols=Math.max(1,Math.ceil(Math.sqrt(state.houses.length))), rows=Math.ceil(state.houses.length/cols);
        const width=cols*280+70, depth=Math.max(330, rows*190+110);
        poly(g, [[-20,-20,-14],[width,-20,-14],[width,depth,-14],[-20,depth,-14]], "#061727", "#204c61");
        poly(g, [[-20,-20,0],[width,-20,0],[width,depth,0],[-20,depth,0]], "url(#ground)", "#377484");
        for(let i=0;i<cols;i++) {
            const x=65+i*280;
            poly(g, [[x-18,0,1],[x+240,0,1],[x+240,depth-20,1],[x-18,depth-20,1]], "#163c43", "#285258");
        }
        poly(g, [[0,65,1],[width-10,65,1],[width-10,95,1],[0,95,1]], "#365569", "#597c8d");
        poly(g, [[0,depth-55,2],[width-10,depth-55,2],[width-10,depth-25,2],[0,depth-25,2]], "#365569", "#597c8d");
        for(let i=0;i<width;i+=65)tree(g,i,depth+3);
        for(let i=0;i<depth;i+=80)tree(g,width+20,i);
        state.houses.forEach((house,i)=>{
            const x=90+(i%cols)*280,y=145+Math.floor(i/cols)*190;
            const obj=svg("g",{class:"scene-object",role:"button",tabindex:0,"aria-label":"进入"+house.name,"data-house":house.id},g);
            greenhouse(obj,x,y,190,125,66,false);
            const p=iso(x+95,y+152,0);svg("text",{x:p[0],y:p[1],class:"gh-label"},obj,house.name);
            svg("title",{},obj,house.greenhouse_code+" · "+house.name+"，点击进入");
        });
        // Fit actual content, without a fixed maximum number of houses or panning extent.
        const bounds=g.getBBox(), scale=Math.min(1150/Math.max(1,bounds.width),630/Math.max(1,bounds.height));
        g.setAttribute("transform",`translate(700 510) scale(${scale}) translate(${-bounds.x-bounds.width/2} ${-bounds.y-bounds.height/2})`);
    }
    function drawInterior() {
        if(show3d())return;
        const g=$("scene-camera");g.replaceChildren();
        poly(g, [[75,30,-10],[535,30,-10],[535,690,-10],[75,690,-10]], "#0a2435", "#3d7088");
        poly(g, [[75,30,0],[535,30,0],[535,690,0],[75,690,0]], "url(#ground)");
        greenhouse(g,110,65,390,560,130,true);
        const metrics=houseMetrics(), sideCount=Math.ceil(metrics.length/2);
        metrics.forEach((m,i)=>{
            const left=i<sideCount, count=left?sideCount:metrics.length-sideCount;
            const p=iso(left?110:500,130+(i%sideCount)*440/Math.max(1,count-1),55);
            const alarm=alarmMetric(m.code);
            const s=svg("g",{class:"scene-sensor alarm-"+alarm.tone+(alarm.events.length?" has-alarm-event":""),role:"button",tabindex:0,"data-metric":m.code,"data-alarm-state":alarm.code,"aria-label":"查看"+m.label+"详情，"+alarm.label+(alarm.events.length?"，有关联未关闭报警":"")},g);
            svg("circle",{cx:p[0],cy:p[1],r:16,fill:"#123f55",stroke:"#7adeda","stroke-width":2},s);
            svg("circle",{cx:p[0],cy:p[1],r:5,fill:"#82fff0"},s);
            const tx=p[0]+(left?-25:25);
            svg("text",{x:tx,y:p[1]-4,"text-anchor":left?"end":"start"},s,m.label);
            svg("title",{},s,alarm.label+(alarm.events.length?"；同棚同指标存在关联未关闭事件，请在详情核对触发设备":""));
        });
        const p=iso(300,680,0);svg("text",{x:p[0],y:p[1],class:"gh-label"},g,metrics.length?"点击指标入口，查看实际数据":"本棚尚无绑定指标或历史采样");
    }
    function applyCamera() { if(scene3d)return;const c=state.camera;$("scene-camera").setAttribute("transform",`translate(${c.x} ${c.y}) translate(700 450) scale(${c.scale}) translate(-700 -450)`);$("zoom-level").textContent=Math.round(c.scale*100)+"%"; }
    function resetCamera() { if(scene3d){scene3d.reset();$("zoom-level").textContent="100%";return;} state.camera={x:0,y:0,scale:1};applyCamera(); }
    function renderDirectory() {
        const list=$("greenhouse-list");list.replaceChildren();
        const search=$("greenhouse-search").value.trim().toLowerCase();
        const visible=state.houses.filter(h=>(h.name+" "+h.greenhouse_code).toLowerCase().includes(search));
        visible.forEach((h,i)=>{
            const b=node("button",undefined,"gh-row"+(state.selected && String(state.selected.id)===String(h.id)?" active":""));b.type="button";
            b.setAttribute("data-house",h.id);b.setAttribute("aria-pressed",String(!!state.selected&&String(state.selected.id)===String(h.id)));
            const name=node("span");name.append(node("strong",h.name),node("small",h.greenhouse_code));
            b.append(node("span",String(state.houses.indexOf(h)+1).padStart(2,"0"),"gh-index"),name);list.append(b);
        });
        if(!visible.length) list.append(node("p",search?"没有匹配的大棚":"暂无大棚档案","scope-note"));
        $("greenhouse-count").textContent=state.houses.length;
    }
    function renderCards() {
        const root=$("metric-cards");root.replaceChildren();
        const available=houseMetrics().map(m=>state.cards.find(c=>c.metric_type===m.code)||{metric_type:m.code,label:m.label,unit:m.unit,has_data:false});
        available.forEach(c=>{
            const m=state.metrics.find(m=>m.code===c.metric_type)||{code:c.metric_type};
            const alarm=alarmMetric(c.metric_type);
            const b=node("button",undefined,"metric-card"+(c.has_data?"":" is-empty")+" alarm-"+alarm.tone+(alarm.events.length?" has-alarm-event":""));b.type="button";b.dataset.metric=c.metric_type;b.dataset.alarmState=alarm.code;b.disabled=!state.selected;
            b.append(node("span",(ICONS[m.code]||"◈"),"metric-icon"),node("span",c.label,"metric-label"),node("span","↗","metric-arrow"));
            const reading=node("div",c.has_data?value(c.sample.value):"—","metric-value");reading.append(node("small",c.unit));b.append(reading);
            b.append(node("div",!state.selected?"选择大棚查看":!c.has_data?"暂无采样 · 点击查看详情":(SOURCE[c.sample.source]||"来源未标注")+" · "+c.sample.sample_time+" · "+sampleFreshness(c).label,"metric-status"));
            b.append(node("span",alarm.label,"alarm-badge alarm-"+alarm.tone));
            if(alarm.events.length)b.append(node("span","关联未关闭报警 "+alarm.events.length,"alarm-badge alarm-danger"));
            root.append(b);
        });
        if(!available.length)root.append(node("p",state.selected?"本棚尚无绑定指标或历史采样":"选择大棚后按实际绑定显示指标","scope-note"));
        $("metric-count").textContent=state.selected?available.filter(c=>c.has_data).length:"—";
        $("metric-total").textContent=state.selected?available.length:"—";
        $("bound-count").textContent=state.selected?new Set(state.devices.filter(d=>String(d.greenhouse_id)===String(state.selected.id)).map(d=>d.device_pk)).size:"—";
        renderAlarmOverview();
    }
    function animateScene() {const el=$("twin-scene");el.classList.remove("scene-camera-enter");void el.getBoundingClientRect();el.classList.add("scene-camera-enter");}
    function goPark() {
        closeDetail();state.epoch++;state.selected=null;state.cards=[];state.lastRead="";state.alarms=null;state.refreshing=false;$("refresh-data").disabled=false;
        $("scene-title").textContent="大棚全景";$("scene-subtitle").textContent="拖动探索园区，点击大棚进入内部";$("scene-kicker").textContent="CAMPUS OVERVIEW";
        $("telemetry-title").textContent="环境感知";$("telemetry-subtitle").textContent="选择一座大棚，查看它的环境数据。";$("read-time").textContent="等待选择大棚";
        $("park-home").classList.add("selected");resetCamera();drawPark();applyCamera();renderDirectory();renderCards();animateScene();
    }
    function selectHouse(id) {
        const h=state.houses.find(h=>String(h.id)===String(id));if(!h)return;
        closeDetail();state.epoch++;state.selected=h;state.cards=[];state.lastRead="";state.alarms={phase:"loading"};state.refreshing=false;$("refresh-data").disabled=false;
        $("scene-title").textContent=h.name;$("scene-subtitle").textContent=h.greenhouse_code+" · 棚体剖面与设备位置为示意";$("scene-kicker").textContent="GREENHOUSE INTERIOR";
        $("telemetry-title").textContent="单棚环境";$("telemetry-subtitle").textContent=h.name+" · 点击指标深入查看";$("park-home").classList.remove("selected");
        $("read-time").textContent="正在读取该棚采样……";resetCamera();drawInterior();renderDirectory();renderCards();animateScene();loadLatest();
    }
    async function loadLatest() {
        if(!state.selected||state.refreshing)return;
        const epoch=state.epoch,id=state.selected.id;state.refreshing=true;$("refresh-data").disabled=true;
        state.alarms={phase:"loading"};renderCards();drawInterior();renderAlarmDetail();
        try {
            const results=await Promise.allSettled([api({action:"latest",greenhouse_id:id}), window.GHApi.get("/api/greenhouse-mapping",{greenhouse_id:id}),window.GHApi.get("/api/alarms",{action:"current",greenhouseId:id})]);
            if(epoch!==state.epoch)return;
            if(results[0].status==="rejected")throw results[0].reason;
            if(results[1].status==="rejected")throw results[1].reason;
            const data=results[0].value,mapping=results[1].value.data;
            if(!mapping||!mapping.greenhouse||String(mapping.greenhouse.id)!==String(id)||!Array.isArray(mapping.devices))throw new Error("设备映射响应归属或格式不正确");
            const before=JSON.stringify(state.devices.filter(d=>String(d.greenhouse_id)===String(id)));
            state.devices=state.devices.filter(d=>String(d.greenhouse_id)!==String(id)).concat(mapping.devices);
            if(before!==JSON.stringify(mapping.devices)) closeDetail();
            state.selected={...state.selected,...mapping.greenhouse};
            try {
                if(results[2].status==="rejected")throw results[2].reason;
                if(!window.TwinAlarmView)throw new Error("报警展示组件未加载");
                state.alarms=window.TwinAlarmView.snapshot(results[2].value.data,mapping.devices,id);
            }catch(e){state.alarms={phase:"error",message:e.message||"无法读取报警状态"};}
            const valid=new Set(mapping.devices.filter(d=>d.sampling_allowed).map(d=>String(d.device_pk)+':'+d.metric_type));
            state.cards=(data.cards||[]).map(c=>c.has_data&&!valid.has(String(c.sample.device_pk)+':'+c.metric_type)?{...c,has_data:false,sample:null}:c);state.lastRead=data.server_time||stamp();renderCards();drawInterior();
            $("read-time").textContent="本系统接口读取于 "+state.lastRead+"；30秒刷新一次。";
            notice("已读取所选大棚。当前值已核对当前绑定；停用、解绑或旧归属采样不作当前读数。历史记录在采样页面保留。");
            renderAlarmDetail();
        } catch(e) { if(epoch!==state.epoch)return;state.alarms={phase:"error",message:"本轮采样或设备归属未核实，报警状态待确认"};renderCards();drawInterior();renderAlarmDetail();$("read-time").textContent="读取失败；"+(state.lastRead?"保留上次读取 "+state.lastRead:"暂无成功读取结果");notice(e.message+"。未生成替代数据。",true); }
        finally {if(epoch===state.epoch){state.refreshing=false;$("refresh-data").disabled=false;}}
    }
    function meta(items) { const root=$("sample-meta");root.replaceChildren();items.forEach(([k,v])=>root.append(node("dt",k),node("dd",v===null||v===undefined||v===""?"—":String(v)))); }
    function plot(data) {
        const root=$("detail-chart");root.replaceChildren();
        const pts=(data.trend||[]).filter(p=>p.value!==null&&p.value!==""&&Number.isFinite(Number(p.value))&&Number.isFinite(Date.parse(String(p.sample_time).replace(" ","T"))));
        if(!pts.length) {root.append(node("p","该时间范围暂无可绘制的采样记录"));return;}
        const vals=pts.map(p=>Number(p.value)),lo=Math.min(...vals),hi=Math.max(...vals),span=hi-lo||Math.max(1,Math.abs(hi)*.1);
        const times=pts.map(p=>Date.parse(String(p.sample_time).replace(" ","T"))),tmin=Math.min(...times),tmax=Math.max(...times);
        const chart=svg("svg",{viewBox:"0 0 400 180",role:"img","aria-label":data.metric_label+"采样趋势，横轴采样时间，纵轴"+data.unit});
        [0,1,2,3].forEach(i=>{svg("line",{x1:42,x2:390,y1:15+i*43,y2:15+i*43,stroke:"#2a4862","stroke-dasharray":"3 5"},chart);svg("text",{x:36,y:19+i*43,"text-anchor":"end"},chart,value(hi-i*(hi-lo)/3));});
        const coords=pts.map((p,i)=>[tmax===tmin?215:47+(times[i]-tmin)/(tmax-tmin)*337,hi===lo?80:15+(hi-Number(p.value))/span*129,p]);
        svg("path",{d:coords.map(([x,y],i)=>(i?"L":"M")+x+" "+y).join(" "),fill:"none",stroke:"#73eee3","stroke-width":2},chart);
        coords.forEach(([x,y,p])=>{const dot=svg("circle",{cx:x,cy:y,r:3,fill:"#9affed"},chart);svg("title",{},dot,p.sample_time+" · "+value(p.value)+" "+data.unit+" · "+(SOURCE[p.source]||"来源未标注"));});
        const first=pts[times.indexOf(tmin)].sample_time,last=pts[times.indexOf(tmax)].sample_time;
        svg("text",{x:45,y:169},chart,String(first).slice(5,16));svg("text",{x:388,y:169,"text-anchor":"end"},chart,String(last).slice(5,16));root.append(chart);
    }
    async function loadDetail() {
        if(!state.selected||!state.metric)return;
        renderAlarmDetail();
        const epoch=state.epoch,request=++state.detailEpoch,m=state.metrics.find(m=>m.code===state.metric),days=$("detail-days").value;
        $("detail-title").textContent=state.device?(state.device.device_name||state.device.device_code):m.label;$("detail-greenhouse").textContent=state.selected.name+" / "+state.selected.greenhouse_code;
        $("detail-message").textContent="正在读取该指标及时间范围……";$("detail-value").textContent="—";$("detail-unit").textContent=m.unit;$("detail-source").textContent="读取中";
        meta([]);$("detail-chart").replaceChildren(node("p","正在读取趋势……"));$("detail-stats").replaceChildren();$("trend-caption").textContent="";
        try {
            const data=await api({action:"dashboard",greenhouse_id:state.selected.id,metric_type:m.code,days,...(state.device?{device_pk:state.device.device_pk}:{})});
            if(epoch!==state.epoch||request!==state.detailEpoch)return;
            if(state.device&&String(data.device_pk)!==String(state.device.device_pk))throw new Error("设备详情接口未确认该设备，请核对后端是否已更新");
            const card=data.latest;
            const matched=card&&card.has_data&&state.selected.status==='enabled'&&state.devices.some(d=>String(d.greenhouse_id)===String(state.selected.id)&&String(d.device_pk)===String(card.sample.device_pk)&&d.metric_type===m.code&&d.device_type!=='control');
            const s=matched&&(!state.device||String(card.sample.device_pk)===String(state.device.device_pk))?card.sample:null;
            $("detail-value").textContent=s?value(s.value):"—";$("detail-source").textContent=s?(SOURCE[s.source]||"来源未标注"):"暂无采样";
            const freshness=sampleFreshness(s?card:null);
            meta([["采样时间",s?s.sample_time:"暂无记录"],["接收入库",s?s.received_at:"—"],["设备编号",state.device?state.device.device_code:s?s.device_code:"未确认"],["设备名称",state.device?state.device.device_name:s?s.device_name:"未确认"],["安装位置",state.device?"棚内示意位置，尚无实测安装坐标":"按指标汇总"],["采样时效",freshness.label],["时效说明",freshness.note],["采样读取时间",state.lastRead||"未取得成功读取时间"],["报警读取时间",state.alarms&&state.alarms.phase==="ready"?state.alarms.readAt:"本轮报警未核实"]]);
            plot(data);$("detail-unit").textContent=data.unit||m.unit;$("trend-caption").textContent="按采样时间绘制最近"+days+"天内至多120个最新采样点；统计覆盖所选范围全部记录。";
            [["平均值",data.avg_value],["最小值",data.min_value],["最大值",data.max_value]].forEach(([title,v])=>{const b=node("div");b.append(node("small",title),node("strong",data.empty?"—":value(v)+" "+(data.unit||m.unit)));$("detail-stats").append(b);});
            $("detail-message").textContent=(data.empty?"所选范围暂无记录。":"所选范围共 "+data.total+" 条采样。")+" 最新值可能在统计范围之外，以采样时间为准。";
        } catch(e) {if(epoch!==state.epoch||request!==state.detailEpoch)return;$("detail-message").textContent="读取失败："+e.message;$("detail-source").textContent="读取失败";$("detail-chart").replaceChildren(node("p","趋势读取失败，请稍后重试"));}
    }
    function openDevice(pk) {
        const d=state.devices.find(d=>state.selected&&String(d.greenhouse_id)===String(state.selected.id)&&String(d.device_pk)===String(pk));
        if(!d)return;
        state.device=d;state.metric=d.device_type!=="control"&&houseMetrics().some(m=>m.code===d.metric_type)?d.metric_type:null;
        state.opener=document.activeElement;$("metric-drawer").hidden=false;$("drawer-scrim").hidden=false;
        document.querySelector(".twin-workspace").inert=true;$("close-detail").focus();
        if(state.metric){loadDetail();return;}
        $("detail-title").textContent=d.device_name||d.device_code;$("detail-greenhouse").textContent=state.selected.name;
        $("detail-value").textContent="—";$("detail-unit").textContent="";$("detail-source").textContent="设备档案";
        $("detail-message").textContent="当前绑定设备；控制设备仅展示档案，尚未接入执行回执。";
        meta([["设备编号",d.device_code],["设备名称",d.device_name],["设备类型",d.device_type],["控制用途",d.control_purpose||"未登记"],["安装位置","棚内示意布局，尚无实测坐标"]]);
        $("detail-chart").replaceChildren(node("p","本设备无环境采样指标"));$("detail-stats").replaceChildren();$("trend-caption").textContent="";
        $("detail-alarm-status").textContent="未提供环境判定";$("detail-alarm-status").className="alarm-badge alarm-muted";$("detail-alarm-message").textContent="不根据档案推断设备在线或执行状态。";
        ["detail-alarm-events","detail-alarm-devices"].forEach(id=>$(id).replaceChildren());
    }
    function openDetail(code,opener) {
        if(!state.selected||!houseMetrics().some(m=>m.code===code))return;
        state.device=null;state.metric=code;state.opener=opener||document.activeElement;$("metric-drawer").hidden=false;$("drawer-scrim").hidden=false;
        // The directory/scene are inert while the modal is open; keyboard stays in the drawer.
        document.querySelector(".twin-workspace").inert=true;$("close-detail").focus();loadDetail();
    }
    function closeDetail() {
        if($("metric-drawer").hidden)return;state.detailEpoch++;state.metric=null;state.device=null;$("metric-drawer").hidden=true;$("drawer-scrim").hidden=true;
        document.querySelector(".twin-workspace").inert=false;if(state.opener&&state.opener.isConnected)state.opener.focus();state.opener=null;
    }
    async function loadContext() {
        const selectedId=state.selected&&state.selected.id;
        const epoch=++state.epoch;state.refreshing=false;closeDetail();
        notice("正在读取大棚档案与设备绑定……");
        try {
            const context=await api({action:"context"});
            if(epoch!==state.epoch)return;state.houses=context.greenhouses||[];state.devices=context.devices||[];state.metrics=context.metrics||[];state.loaded=true;
            $("scene-empty").hidden=!!state.houses.length;
            if(selectedId && state.houses.some(h=>String(h.id)===String(selectedId)))selectHouse(selectedId);else goPark();
            notice("已载入 "+state.houses.length+" 座大棚档案。选择大棚后读取其采样，不推断设备在线状态。");
        } catch(e) {if(epoch!==state.epoch)return;
            if(!state.loaded){goPark();$("scene-empty").hidden=false;}
            $("refresh-data").disabled=false;
            notice("大棚档案读取失败："+e.message+(state.loaded?"。当前保留上次读取的档案及数据，请重试。":"。请重新读取或检查登录、部署与数据库。"),true);
        }
    }
    function zoom(step) {if(scene3d){$("zoom-level").textContent=Math.round(scene3d.zoom(step)*100)+"%";return;}state.camera.scale=Math.min(2.4,Math.max(.3,state.camera.scale+step));applyCamera();}
    function setup() {
        try {
            if(!window.Twin3D)throw Error("3D组件未加载");
            scene3d=window.Twin3D.create($("scene-viewport"),selectHouse,openDevice);
            $("twin-scene").hidden=true;$("scene-viewport").classList.add("is-3d");
            document.querySelector(".scene-tag").textContent="WebGL 3D";
            $("scene-guide").textContent="拖动旋转 · Shift拖动平移 · 滚轮缩放";
        } catch(e) {
            document.querySelector(".scene-tag").textContent="3D不可用 · 二维备用";
            const warning=node("p","3D初始化失败："+e.message+"。请启用浏览器图形加速/虚拟机3D加速后刷新。当前为二维备用图。","three-error");
            $("scene-viewport").append(warning);
        }
        const base=typeof window.GH_CONTEXT_PATH==="string"?window.GH_CONTEXT_PATH:"";
        [["system-home","/home/main/index.jsp"],["exit-twin","/home/main/index.jsp"],["environment-link","/maintain/environment/environment.jsp"],["alarm-link","/maintain/alarm/index.jsp"]].forEach(([id,path])=>$(id).href=base+path);
        $("park-home").addEventListener("click",goPark);$("greenhouse-search").addEventListener("input",renderDirectory);
        $("greenhouse-list").addEventListener("click",e=>{const b=e.target.closest("[data-house]");if(b)selectHouse(b.dataset.house);});
        $("metric-cards").addEventListener("click",e=>{const b=e.target.closest("[data-metric]");if(b)openDetail(b.dataset.metric,b);});
        $("twin-scene").addEventListener("click",e=>{if(moved)return;const h=e.target.closest("[data-house]"),m=e.target.closest("[data-metric]");if(h)selectHouse(h.dataset.house);else if(m)openDetail(m.dataset.metric,m);});
        $("twin-scene").addEventListener("keydown",e=>{if(e.key!=="Enter"&&e.key!==" ")return;const h=e.target.closest("[data-house]"),m=e.target.closest("[data-metric]");if(h||m){e.preventDefault();if(h)selectHouse(h.dataset.house);else openDetail(m.dataset.metric,m);}});
        $("refresh-data").addEventListener("click",loadContext);
        $("retry-context").addEventListener("click",loadContext);
        $("zoom-in").addEventListener("click",()=>zoom(.15));$("zoom-out").addEventListener("click",()=>zoom(-.15));$("reset-view").addEventListener("click",resetCamera);
        $("fullscreen").addEventListener("click",async()=>{try{if(document.fullscreenElement)await document.exitFullscreen();else await $("twin-app").requestFullscreen();}catch(e){notice("浏览器未允许全屏，可以继续使用普通窗口。");}});
        $("close-detail").addEventListener("click",closeDetail);$("drawer-scrim").addEventListener("click",closeDetail);$("detail-days").addEventListener("change",loadDetail);
        document.addEventListener("keydown",e=>{
            if(!$("metric-drawer").hidden) {
                if(e.key==="Escape"){e.preventDefault();closeDetail();}
                if(e.key==="Tab"){const items=Array.from($("metric-drawer").querySelectorAll("button,select,a[href]"));const first=items[0],last=items[items.length-1];if(e.shiftKey&&document.activeElement===first){e.preventDefault();last.focus();}else if(!e.shiftKey&&document.activeElement===last){e.preventDefault();first.focus();}}return;
            }
            if(e.key==="Escape"&&state.selected)goPark();
        });
        const viewport=$("scene-viewport");
        viewport.addEventListener("pointerdown",e=>{if(scene3d||e.button!==0)return;moved=false;drag={x:e.clientX,y:e.clientY,cx:state.camera.x,cy:state.camera.y};});
        viewport.addEventListener("pointermove",e=>{if(!drag)return;const dx=e.clientX-drag.x,dy=e.clientY-drag.y;if(Math.hypot(dx,dy)>5){moved=true;viewport.classList.add("dragging");if(!viewport.hasPointerCapture(e.pointerId))viewport.setPointerCapture(e.pointerId);}if(moved){const rect=$("twin-scene").getBoundingClientRect();const factor=1400/rect.width;state.camera.x=drag.cx+dx*factor;state.camera.y=drag.cy+dy*factor;applyCamera();}});
        function endDrag(){drag=null;viewport.classList.remove("dragging");}
        viewport.addEventListener("pointerup",endDrag);viewport.addEventListener("pointercancel",endDrag);viewport.addEventListener("lostpointercapture",endDrag);
        viewport.addEventListener("wheel",e=>{if(scene3d)return;e.preventDefault();zoom(e.deltaY<0?.08:-.08);},{passive:false});
        viewport.addEventListener("keydown",e=>{if(scene3d||e.target!==viewport)return;const delta={ArrowLeft:[40,0],ArrowRight:[-40,0],ArrowUp:[0,40],ArrowDown:[0,-40]}[e.key];if(delta){e.preventDefault();state.camera.x+=delta[0];state.camera.y+=delta[1];applyCamera();}else if(e.key==="+"||e.key==="="){e.preventDefault();zoom(.15);}else if(e.key==="-"){e.preventDefault();zoom(-.15);}});
        loadContext();
        window.setInterval(()=>{if(!document.hidden&&state.selected){loadLatest().then(()=>{if(state.metric)loadDetail();});}},30000);
    }
    setup();
})();
