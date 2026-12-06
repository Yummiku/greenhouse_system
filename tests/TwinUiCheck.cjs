/* Run with Playwright available on NODE_PATH. Uses an isolated headless browser. */
const { chromium } = require('playwright');
const http = require('node:http');
const fs = require('node:fs');
const path = require('node:path');
const assert = require('node:assert/strict');
const root = path.resolve(__dirname, '../web/maintain/twin');
const output = process.env.TWIN_OUTPUT_DIR || path.resolve(__dirname, '../../../模块验收/数字孪生初版-20261202');
fs.mkdirSync(output, {recursive: true});
const shell = () => fs.readFileSync(path.join(root,'twin-shell.jspf'),'utf8').replace(/<%@\s*page\s+pageEncoding="UTF-8"\s*%>/g,'');
const fixture = () => {
  window.twinFixture = {fail: false, delay: false, calls: [], count: 2, renamed: false, noBindings: false};
  const houses = () => Array.from({length:twinFixture.count},(_,i)=>({id:i+1,name:(twinFixture.renamed?'已改名的数据库棚':'接口大棚')+(i+1),greenhouse_code:'DB-'+(i+1)}));
  const metrics = ['air_temperature','air_humidity','soil_temperature','soil_moisture','illuminance'];
  const labels = ['空气温度','空气湿度','土壤温度','土壤湿度','光照强度'];
  const cards = id => metrics.map((metric_type,i) => ({metric_type, label: labels[i], unit: i===4?'lx':i===0||i===2?'℃':'%', has_data: i<2||i===4, stale:false,
    sample:{device_pk:100,value:i===4?0:id===1?11:22, unit:i===4?'lx':'℃', source:'real', sample_time:'2026-12-02T10:00:00', received_at:'2026-12-02T10:01:00',device_code:'DEVICE-'+id,device_name:'测试夹具设备'}}));
  window.GH_CONTEXT_PATH = '';
  window.GHApi = {get: async (url,p) => {
    window.twinFixture.calls.push({...p});
    if(window.twinFixture.fail) throw new Error('测试夹具：会话失效，请先登录');
    if(url==='/api/alarms')return {data:{greenhouse_id:p.greenhouseId,read_at:'2026-12-06T15:00:00',active_events:[],devices:twinFixture.noBindings?[]:metrics.filter(m=>m!=='soil_moisture').map(metric_type=>({greenhouse_id:p.greenhouseId,device_pk:100,metric_type,current_state:metric_type==='soil_temperature'?'NO_DATA':'NORMAL',event:null,message:'本地夹具判定'}))}};
    if(url==='/api/greenhouse-mapping') return {data:{greenhouse:{id:p.greenhouse_id,status:'enabled'},devices:twinFixture.noBindings?[]:metrics.filter(m=>m!=='soil_moisture').map(metric_type=>({greenhouse_id:p.greenhouse_id,device_pk:100,metric_type,sampling_allowed:true,device_type:'sensor'}))}};
    if(p.action==='context')return {data:{greenhouses:houses(),metrics:metrics.map((code,i)=>({code,label:labels[i],unit:i===4?'lx':i===0||i===2?'℃':'%'})),devices:twinFixture.noBindings?[]:[{greenhouse_id:1,device_pk:100,metric_type:'air_temperature'},{greenhouse_id:1,device_pk:100,metric_type:'soil_temperature'}]}};
    if(p.action==='latest') {
      const id=Number(p.greenhouse_id);
      if(window.twinFixture.delay&&id===1)await new Promise(r=>setTimeout(r,260));
      return {data:{cards:twinFixture.noBindings?[]:cards(id),server_time:'2026-12-02 10:02:00'}};
    }
    if(p.action==='dashboard') {
      const c=cards(Number(p.greenhouse_id)).find(c=>c.metric_type===p.metric_type);
      return {data:{latest:c,empty:!c.has_data,metric_label:c.label,unit:c.unit,total:c.has_data?4:0,avg_value:0,min_value:0,max_value:0,
        trend:c.has_data?[{sample_time:'2026-12-02T08:00:00',value:0,source:'real'},{sample_time:'2026-12-02T10:00:00',value:0,source:'real'}]:[]}};
    }
    throw new Error('Unexpected action '+p.action);
  }};
};
const server = http.createServer((req,res) => {
  const pathname = new URL(req.url, 'http://localhost').pathname;
  if(pathname==='/') {
    res.setHeader('Content-Type','text/html;charset=UTF-8');
    res.end('<!DOCTYPE html><html lang="zh-CN"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><link rel="stylesheet" href="/twin.css"></head><body class="twin-body">'+shell()+'<script src="/twin-alarm.js"></script><script src="/twin.js"></script></body></html>');
  } else if(['/twin.js','/twin-alarm.js','/twin.css'].includes(pathname)) {
    res.setHeader('Content-Type',pathname.endsWith('.js')?'text/javascript':'text/css');res.end(fs.readFileSync(path.join(root,pathname.slice(1))));
  } else {res.statusCode=404;res.end('not found');}
});
(async()=>{
  await new Promise(r=>server.listen(0,'127.0.0.1',r));
  const url='http://127.0.0.1:'+server.address().port;
  let browser;
  const results=[];
  try {
    browser=await chromium.launch({channel:'msedge',headless:true});
    const page=await browser.newPage({viewport:{width:1600,height:1000},deviceScaleFactor:1});
    const errors=[];page.on('pageerror',e=>errors.push(e.message));
    await page.addInitScript(fixture);
    await page.goto(url+'/?demo=1');
    await page.locator('.gh-row').first().waitFor();
    assert.equal(await page.locator('.gh-row').count(),2);
    assert.ok(await page.evaluate(()=>twinFixture.calls.some(p=>p.action==='context')));
    await page.screenshot({path:path.join(output,'01-园区全景.png'),fullPage:true,animations:'disabled'});
    await page.locator('.gh-row').first().click();
    await page.waitForFunction(()=>document.querySelector('#metric-count').textContent==='3');
    await page.screenshot({path:path.join(output,'02-大棚内部.png'),fullPage:true,animations:'disabled'});
    await page.locator('.metric-card[data-metric="air_temperature"]').click();
    await page.locator('#detail-chart svg').waitFor();
    await page.screenshot({path:path.join(output,'03-指标详情.png'),fullPage:true,animations:'disabled'});
    await page.keyboard.press('Escape');assert.equal(await page.locator('#metric-drawer').isVisible(),false);
    assert.equal(await page.locator('.metric-card[data-metric="air_temperature"]').evaluate(el=>el===document.activeElement),true);
    await page.getByRole('button',{name:'返回总览',exact:false}).click();
    assert.equal(await page.locator('#scene-title').textContent(),'大棚全景');
    results.push('名称与数量来自接口；demo参数不生成固定大棚；进入返回、详情、焦点恢复，通过');
    const before=await page.locator('#scene-camera').getAttribute('transform');
    const vp=await page.locator('#scene-viewport').boundingBox();
    await page.mouse.move(vp.x+vp.width*.5,vp.y+vp.height*.4);await page.mouse.down();await page.mouse.move(vp.x+vp.width*.5+80,vp.y+vp.height*.4+30,{steps:8});await page.mouse.up();
    assert.notEqual(await page.locator('#scene-camera').getAttribute('transform'),before);
    await page.getByRole('button',{name:'放大',exact:true}).click();assert.equal(await page.locator('#zoom-level').textContent(),'115%');
    await page.getByRole('button',{name:'恢复视角',exact:true}).click();assert.equal(await page.locator('#zoom-level').textContent(),'100%');
    results.push('园区平移、按钮缩放、恢复视角，通过');
    await page.evaluate(()=>twinFixture.renamed=true);await page.locator('#refresh-data').click();await page.waitForFunction(()=>document.querySelector('.gh-row strong').textContent.includes('已改名'));
    await page.locator('.gh-row').first().click();await page.waitForFunction(()=>document.querySelector('#metric-count').textContent==='3');
    assert.equal(await page.locator('#bound-count').textContent(),'1');
    assert.match(await page.locator('[data-metric="illuminance"].metric-card').textContent(),/0/);
    assert.match(await page.locator('[data-metric="soil_temperature"].metric-card').textContent(),/暂无采样/);
    await page.locator('[data-metric="illuminance"].metric-card').click();await page.locator('#detail-chart svg').waitFor();
    assert.equal(await page.locator('#detail-value').textContent(),'0');assert.match(await page.locator('#sample-meta').textContent(),/DEVICE-1/);
    await page.keyboard.press('Shift+Tab');assert.equal(await page.locator('#alarm-link').evaluate(el=>el===document.activeElement),true);
    await page.keyboard.press('Tab');assert.equal(await page.locator('#close-detail').evaluate(el=>el===document.activeElement),true);
    await page.keyboard.press('Escape');
    results.push('业务夹具：零值有效、空值不造数、绑定设备去重、来源与设备、模态焦点循环，通过');
    await page.evaluate(()=>twinFixture.delay=true);
    await page.locator('.gh-row').first().click();await page.locator('.gh-row').nth(1).click();
    await page.waitForTimeout(400);
    assert.equal(await page.locator('#scene-title').textContent(),'已改名的数据库棚2');
    assert.match(await page.locator('.metric-card[data-metric="air_temperature"] .metric-value').textContent(),/^22/);
    results.push('跨棚迟到响应丢弃，不串棚，通过');
    await page.evaluate(()=>twinFixture.fail=true);await page.locator('#refresh-data').click();await page.waitForFunction(()=>document.querySelector('#twin-notice').classList.contains('error'));
    assert.equal(await page.locator('#mode-badge').textContent(),'业务数据');assert.match(await page.locator('#twin-notice').textContent(),/保留上次/);
    assert.match(await page.locator('.metric-card[data-metric="air_temperature"] .metric-value').textContent(),/^22/);
    results.push('读取失败保留旧值并标失败，不自动转模拟，通过');
    await page.setViewportSize({width:390,height:844});await page.goto(url+'/?demo=1');await page.locator('.gh-row').first().waitFor();await page.locator('.gh-row').first().click();
    assert.ok(await page.evaluate(()=>document.documentElement.scrollWidth<=window.innerWidth));
    await page.screenshot({path:path.join(output,'04-手机布局.png'),fullPage:true,animations:'disabled'});
    results.push('390px窄屏无横向页面溢出，通过');
    const noApi=await browser.newPage({viewport:{width:1366,height:900}});
    await noApi.goto(url);await noApi.locator('#scene-empty').waitFor();
    assert.equal(await noApi.locator('.gh-row').count(),0);assert.match(await noApi.locator('#twin-notice').textContent(),/读取失败/);
    results.push('无业务接口时明确失败，无伪造大棚，通过');
    assert.deepEqual(errors,[]);results.push('浏览器脚本异常：0');
    await page.setViewportSize({width:1600,height:1000});
    for(const count of [0,1,7,25,120]) {
      await page.evaluate(count=>{twinFixture.count=count;twinFixture.fail=false;},count);
      await page.locator('#refresh-data').click();
      await page.waitForFunction(count=>document.querySelectorAll('.gh-row').length===count,count);
      assert.equal(await page.locator('.scene-object[data-house]').count(),count);
      assert.equal(await page.locator('#greenhouse-count').textContent(),String(count));
      if(count) {
        const box=await page.locator('.scene-object').last().boundingBox(),vp=await page.locator('#twin-scene').boundingBox();
        assert.ok(box.x>=vp.x-1&&box.x+box.width<=vp.x+vp.width+1,'Last house must fit scene');
        await page.locator('.gh-row').last().click();assert.match(await page.locator('#scene-title').textContent(),new RegExp(String(count)+'$'));
        await page.locator('#park-home').click();
      } else assert.equal(await page.locator('#scene-empty').isVisible(),true);
    }
    results.push('实际数量0/1/7/25/120：目录、模型数量、计数与最后一棚进入均通过；场景自适应');
    await page.evaluate(()=>{twinFixture.count=1;twinFixture.noBindings=true;});
    await page.locator('#refresh-data').click();await page.waitForFunction(()=>document.querySelectorAll('.gh-row').length===1);
    await page.locator('.gh-row').first().click();await page.waitForTimeout(100);
    assert.equal(await page.locator('.metric-card').count(),0);assert.equal(await page.locator('.scene-sensor').count(),0);
    assert.equal(await page.locator('#metric-total').textContent(),'0');
    results.push('无实际绑定或采样时不生成指标或传感器点，通过');
    fs.writeFileSync(path.join(output,'测试结果.txt'),new Date().toISOString()+'\n'+results.join('\n')+'\n仅测试夹具；尚未验证Tomcat和真实数据库。生产页面不含模拟数据。\n');
    console.log(results.join('\n'));console.log('Evidence: '+output);
  } finally {if(browser)await browser.close();await new Promise(r=>server.close(r));}
})().catch(e=>{console.error(e);process.exitCode=1;});
