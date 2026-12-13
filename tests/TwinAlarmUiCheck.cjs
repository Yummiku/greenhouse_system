/* Browser integration using local fake APIs only. No database or platform writes. */
const {chromium}=require('playwright');
const http=require('node:http'),fs=require('node:fs'),path=require('node:path'),assert=require('node:assert/strict');
const root=path.resolve(__dirname,'../web/maintain/twin');
const output=process.env.TWIN_OUTPUT_DIR||path.resolve(__dirname,'../../../模块验收/模型报警联动-20261206/报警回归');
fs.mkdirSync(output,{recursive:true});
const shell=fs.readFileSync(path.join(root,'twin-shell.jspf'),'utf8').replace(/<%@\s*page\s+pageEncoding="UTF-8"\s*%>/g,'');
function fixture(){
    window.qa={mode:'normal',fail:false,mappingFail:false,delayHouse:0,rebind:false,multiple:false,disabled:false,calls:[]};
    window.setInterval=fn=>{window.twinTick=fn;return 1;};
    window.GH_CONTEXT_PATH='/greenhouse_system';
    const metrics=[{code:'air_humidity',label:'空气湿度',unit:'%'},{code:'air_temperature',label:'空气温度',unit:'℃'}];
    const binding=(id,pk,metric)=>({greenhouse_id:id,device_pk:pk,metric_type:metric,device_type:'sensor',device_name:'绑定设备'+pk,device_code:'DEVICE-'+pk,sampling_allowed:!qa.disabled});
    const bindings=id=>[binding(id,id*10+4+(qa.rebind?1:0),'air_humidity'),binding(id,id*10+2,'air_temperature'),...(qa.multiple?[binding(id,id*10+6,'air_humidity')]:[])];
    const sample=(id,metric)=>({device_pk:id*10+(metric==='air_humidity'?4:2),value:metric==='air_humidity'?73.5:12.3,source:'real',sample_time:'2026-12-03 18:23:57',received_at:'2026-12-03 18:27:31',device_code:'DEVICE-'+id,device_name:'采样设备'});
    const card=(id,metric)=>({metric_type:metric,label:metric==='air_humidity'?'空气湿度':'空气温度',unit:metric==='air_humidity'?'%':'℃',has_data:true,sample:sample(id,metric),stale:qa.sampleAge==='unknown'?undefined:qa.sampleAge==='stale'});
    window.GHApi={get:async(url,p)=>{
        qa.calls.push({url,...p});
        if(p.action==='context')return {data:{greenhouses:[{id:1,name:'接口一号棚',greenhouse_code:'DB-1'},{id:2,name:'接口二号棚',greenhouse_code:'DB-2'}],metrics,devices:[]}};
        const id=Number(p.greenhouse_id||p.greenhouseId);
        if(url==='/api/greenhouse-mapping'){
            if(qa.mappingFail)throw Error('归属读取失败');
            return {data:{greenhouse:{id,status:qa.disabled?'disabled':'enabled'},devices:bindings(id)}};
        }
        if(url==='/api/alarms'){
            const mode=qa.mode,fail=qa.fail,delayed=qa.delayHouse===id;
            if(delayed)await new Promise(r=>setTimeout(r,450));
            if(fail)throw Error('401 会话失效，请重新登录');
            const e={id:id*100+1,metric_type:'air_humidity',status:'pending',first_device_pk:id*10+6,last_device_pk:id*10+6,detail_path:'https://untrusted.example/should-not-open'};
            const event=['active','stale_event'].includes(mode)?e:null;
            const codes={normal:'NORMAL',active:'ACTIVE_ALARM',stale_event:'STALE',no_rule:'NO_EFFECTIVE_RULE',no_data:'NO_DATA',pending:'PENDING',failed:'FAILED',not_evaluated:'NOT_EVALUATED',changed:'NEEDS_NEW_SAMPLE',unknown:'UNKNOWN_BACKEND_STATE'};
            const devices=bindings(id).map(d=>({...d,current_state:d.metric_type==='air_temperature'?'NO_EFFECTIVE_RULE':codes[mode]||'NORMAL',message:'后台返回的判定说明',sample:sample(id,d.metric_type),event:d.metric_type==='air_humidity'?event:null}));
            if(mode==='missing')devices.splice(0,1);
            if(mode==='old_binding')devices[0].device_pk=id*10+4;
            if(mode==='mixed')devices[devices.length-1].current_state='FAILED';
            return {data:{greenhouse_id:mode==='wrong_house'?id+1:id,devices,active_events:event?[e]:[],read_at:'2026-12-06T16:00:00'}};
        }
        if(p.action==='latest')return {data:{cards:metrics.map(m=>card(id,m.code)),server_time:'2026-12-06 16:00:00'}};
        if(p.action==='dashboard')return {data:{latest:card(id,p.metric_type),metric_label:'空气湿度',unit:'%',empty:false,total:1,min_value:73.5,max_value:73.5,avg_value:73.5,trend:[{sample_time:'2026-12-03 18:23:57',value:73.5,source:'real'}]}};
        throw Error('Unexpected fixture request '+url);
    }};
}
const server=http.createServer((req,res)=>{
    const u=new URL(req.url,'http://localhost');
    if(u.pathname==='/'){
        res.setHeader('Content-Type','text/html;charset=utf-8');
        res.end('<!doctype html><html lang="zh-CN"><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><link rel="stylesheet" href="/twin.css"><body class="twin-body">'+shell+'<script src="/twin-alarm.js"></script><script src="/twin.js"></script></body></html>');
    }else if(['/twin.css','/twin.js','/twin-alarm.js'].includes(u.pathname)){
        res.setHeader('Content-Type',u.pathname.endsWith('.css')?'text/css':'text/javascript');res.end(fs.readFileSync(path.join(root,u.pathname.slice(1))));
    }else if(u.pathname==='/greenhouse_system/maintain/alarm/index.jsp'){
        res.setHeader('Content-Type','text/html');res.end('<title>Event '+u.searchParams.get('eventId')+'</title>fixture destination');
    }else{res.statusCode=404;res.end('not found');}
});
(async()=>{
    await new Promise(r=>server.listen(0,'127.0.0.1',r));let browser;const results=[];
    try{
        browser=await chromium.launch({channel:'msedge',headless:true});
        const page=await browser.newPage({viewport:{width:1600,height:1000}}),errors=[];
        page.on('pageerror',e=>errors.push(e.message));await page.addInitScript(fixture);
        await page.goto('http://127.0.0.1:'+server.address().port);await page.locator('.gh-row').first().click();
        const card=page.locator('.metric-card[data-metric="air_humidity"]');
        const wait=code=>page.waitForFunction(code=>document.querySelector('.metric-card[data-metric="air_humidity"]')?.dataset.alarmState===code,code);
        const tick=async(mode,expected)=>{await page.evaluate(mode=>{qa.mode=mode;window.twinTick();},mode);await wait(expected);};
        await wait('NORMAL');assert.match(await card.textContent(),/73.5/);assert.equal(await card.locator('.alarm-normal').textContent(),'判定正常');
        assert.equal(await page.locator('.metric-card[data-metric="air_temperature"]').getAttribute('data-alarm-state'),'NO_EFFECTIVE_RULE');
        results.push('采样值与判定分开；无规则不冒充正常，通过');
        await card.click();await page.locator('#detail-chart svg').waitFor();
        await page.evaluate(()=>{qa.sampleAge='stale';window.twinTick();});
        await page.waitForFunction(()=>document.querySelector('#sample-meta').textContent.includes('不能据此确认当前环境正常'));
        assert.equal(await page.locator('#detail-alarm-status').textContent(),'判定正常');
        assert.match(await page.locator('#sample-meta').textContent(),/采样读取时间.*报警读取时间/);
        await page.screenshot({path:path.join(output,'00-陈旧采样与报警判定说明-夹具.png'),fullPage:true,animations:'disabled'});
        await page.evaluate(()=>{qa.sampleAge='unknown';window.twinTick();});
        await page.waitForFunction(()=>document.querySelector('#sample-meta').textContent.includes('采样时效未确认'));
        await page.evaluate(()=>{qa.sampleAge='fresh';window.twinTick();});
        await page.waitForFunction(()=>document.querySelector('#sample-meta').textContent.includes('采样在有效期内'));
        results.push('采样陈旧与阈值正常并列解释、未知时效不冒充实时、两类读取时间可见，通过');
        await tick('active','ACTIVE_ALARM');await page.waitForFunction(()=>document.querySelector('#detail-alarm-events a')!==null);
        const link=page.locator('#detail-alarm-events a');assert.equal(await link.getAttribute('href'),'/greenhouse_system/maintain/alarm/index.jsp?eventId=101');
        assert.match(await page.locator('#detail-alarm-message').textContent(),/同棚另一设备/);
        assert.match(await page.locator('#detail-alarm-devices').textContent(),/最近触发设备 #16/);
        assert.ok((await page.locator('.scene-sensor[data-metric="air_humidity"]').getAttribute('class')).includes('has-alarm-event'));
        await page.screenshot({path:path.join(output,'01-活动报警与事件关联-夹具.png'),fullPage:true,animations:'disabled'});
        await page.locator('#close-detail').click();await page.screenshot({path:path.join(output,'01b-场景报警显示-夹具.png'),fullPage:true,animations:'disabled'});await card.click();
        results.push('后台活动事件更新卡片、场景点、已打开详情；保留实际触发设备，通过');
        await tick('stale_event','STALE');assert.match(await card.textContent(),/陈旧/);assert.equal(await page.locator('#detail-alarm-events a').count(),1);
        results.push('陈旧状态与未关闭事件同时保留，不把旧事件称为新超限，通过');
        await tick('normal','NORMAL');await page.waitForFunction(()=>document.querySelectorAll('#detail-alarm-events a').length===0);assert.equal(await page.locator('#house-alarm-events a').count(),0);
        results.push('正常恢复后旧事件链接与报警颜色移除，通过');
        for(const [mode,code] of [['no_rule','NO_EFFECTIVE_RULE'],['no_data','NO_DATA'],['pending','PENDING'],['failed','FAILED'],['not_evaluated','NOT_EVALUATED'],['changed','NEEDS_NEW_SAMPLE'],['unknown','UNKNOWN_BACKEND_STATE'],['missing','UNAVAILABLE']]){
            await tick(mode,code);assert.equal(await card.evaluate(el=>el.classList.contains('alarm-normal')),false);assert.equal(await page.locator('#detail-alarm-events a').count(),0);
        }
        results.push('无规则、无数据、等待/失败/未判定、新样本等待、未知状态、缺失响应均不报正常，通过');
        await page.evaluate(()=>qa.fail=true);await tick('active','READ_FAILED');assert.match(await card.textContent(),/73.5/);assert.equal(await page.locator('#house-alarm-events a').count(),0);assert.match(await page.locator('#alarm-read-status').textContent(),/401/);
        await page.screenshot({path:path.join(output,'02-报警失败保留采样-夹具.png'),fullPage:true,animations:'disabled'});
        results.push('仅报警API失效时采样仍显示，清除旧事件链接并提示失败，通过');
        await page.evaluate(()=>qa.fail=false);await tick('wrong_house','READ_FAILED');assert.equal(await page.locator('#detail-alarm-events a').count(),0);
        results.push('错误大棚响应拒绝展示，通过');
        await page.evaluate(()=>qa.multiple=true);await tick('mixed','MIXED');assert.match(await card.textContent(),/正常.*失败/);assert.equal(await page.locator('#metric-drawer').isVisible(),false);await card.click();assert.equal(await page.locator('#detail-alarm-devices .alarm-device').count(),2);
        results.push('同指标多设备逐台显示，一台正常不会遮掉另一台失败，通过');
        await page.evaluate(()=>{qa.rebind=true;qa.multiple=false;});await tick('old_binding','UNAVAILABLE');assert.match(await card.locator('.metric-value').textContent(),/—/);
        results.push('重绑后丢弃旧设备读数与判定，通过');
        await page.evaluate(()=>{qa.rebind=false;qa.disabled=true;});await tick('normal','INVALID_ASSOCIATION');assert.match(await card.locator('.metric-value').textContent(),/—/);
        results.push('最新映射禁止采样时不沿用旧正常判定，通过');
        await page.evaluate(()=>qa.disabled=false);
        await page.evaluate(()=>{qa.rebind=false;qa.mode='active';});if(await page.locator('#metric-drawer').isVisible())await page.locator('#close-detail').click();await page.locator('#refresh-data').click();await wait('ACTIVE_ALARM');
        await page.evaluate(()=>qa.mappingFail=true);await tick('active','READ_FAILED');assert.equal(await page.locator('#house-alarm-events a').count(),0);
        results.push('归属读取失败时报警不再冒充已核实状态，通过');
        await page.evaluate(()=>{qa.mappingFail=false;qa.mode='active';qa.delayHouse=1;});await page.locator('.gh-row').first().click();await page.locator('.gh-row').nth(1).click();await wait('ACTIVE_ALARM');
        await page.waitForTimeout(600);assert.equal(await page.locator('#scene-title').textContent(),'接口二号棚');assert.equal(await page.locator('#house-alarm-events a').getAttribute('data-event-id'),'201');
        results.push('切棚丢弃前棚迟到报警响应和事件链接，通过');
        await page.locator('#park-home').click();assert.equal(await page.locator('#house-alarm-events a').count(),0);assert.match(await page.locator('#alarm-read-status').textContent(),/选择大棚/);
        await page.evaluate(()=>{qa.mode='active';qa.delayHouse=0;});await page.locator('.gh-row').first().click();await wait('ACTIVE_ALARM');
        await page.setViewportSize({width:390,height:844});assert.ok(await page.evaluate(()=>document.documentElement.scrollWidth<=innerWidth));
        await page.screenshot({path:path.join(output,'03-窄屏状态卡片-夹具.png'),fullPage:true,animations:'disabled'});
        await card.click();await page.locator('#detail-alarm-events a').click();await page.waitForURL('**/greenhouse_system/maintain/alarm/index.jsp?eventId=101');assert.equal(await page.title(),'Event 101');
        results.push('390px窄屏不溢出；点击事件按应用上下文传递正确eventId，通过');
        assert.deepEqual(errors,[]);results.push('浏览器脚本异常：0；所有响应与截图均为本地夹具，未连接真实平台或数据库');
        fs.writeFileSync(path.join(output,'报警联动测试结果.txt'),results.join('\n'));console.log(results.join('\n'));
    }finally{if(browser)await browser.close();await new Promise(r=>server.close(r));}
})().catch(e=>{console.error(e);process.exitCode=1;});
