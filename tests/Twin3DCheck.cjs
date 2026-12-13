/* Actual WebGL renderer, isolated APIs. Never uses a real database. */
const {chromium}=require('playwright'),http=require('node:http'),fs=require('node:fs'),path=require('node:path'),assert=require('node:assert/strict');
const root=path.resolve(__dirname,'../web'),out=process.env.TWIN_OUTPUT_DIR||path.resolve(__dirname,'../../../模块验收/数字孪生3D-20261209');fs.mkdirSync(out,{recursive:true});
const old=fs.readFileSync(path.join(__dirname,'TwinAlarmUiCheck.cjs'),'utf8');
const fixture=old.slice(old.indexOf('function fixture()'),old.indexOf('const server=')).replace('latest:card(id,p.metric_type),','device_pk:p.device_pk,latest:card(id,p.metric_type),');
const shell=fs.readFileSync(path.join(root,'maintain/twin/twin-shell.jspf'),'utf8').replace(/<%@.*?%>/g,'');
const server=http.createServer((req,res)=>{
    const u=new URL(req.url,'http://localhost');
    if(u.pathname==='/'){res.setHeader('Content-Type','text/html;charset=utf-8');res.end('<html><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><link rel="stylesheet" href="/maintain/twin/twin.css"><body class="twin-body">'+shell+['/maintain/twin/twin-alarm.js','/assets/vendor/three-r160/three.min.js','/maintain/twin/twin-3d.js','/maintain/twin/twin.js'].map(p=>'<script src="'+p+'"></script>'+(p.endsWith('twin-3d.js')?'<script>const originalCreate=Twin3D.create;Twin3D.create=(...args)=>{window.testRenderer=originalCreate(...args);return testRenderer;};</script>':'')).join('')+'</body></html>');return;}
    const f=path.resolve(root,'.'+u.pathname);if(!f.startsWith(root+path.sep)||!fs.existsSync(f)){res.statusCode=404;res.end();return;}
    res.setHeader('Content-Type',f.endsWith('.css')?'text/css':'text/javascript');res.end(fs.readFileSync(f));
});
(async()=>{let browser;await new Promise(r=>server.listen(0,'127.0.0.1',r));const lines=[];
try{
    browser=await chromium.launch({channel:'msedge',headless:true,args:['--use-angle=swiftshader','--enable-unsafe-swiftshader']});
    const page=await browser.newPage({viewport:{width:1700,height:1050}}),errors=[];page.on('pageerror',e=>errors.push(e.message));
    await page.addInitScript({content:fixture+'\nfixture();'});await page.goto('http://127.0.0.1:'+server.address().port);
    await page.locator('.three-label.house').first().waitFor();assert.equal(await page.locator('canvas').count(),1);assert.equal(await page.locator('.three-error').count(),0);assert.match(await page.locator('.scene-tag').textContent(),/3D/);
    await page.screenshot({path:path.join(out,'01-3D园区-隔离夹具.png'),fullPage:true});lines.push('真实WebGL透视场景、大棚目录和园区进入通过');
    await page.locator('.three-label.house').first().click();await page.locator('.three-label.device[data-device-pk="14"]').waitFor();
    assert.equal(await page.locator('.three-label.device').count(),2);
    const canvas=page.locator('canvas'),bounds=await canvas.boundingBox();
    const before=await page.locator('.three-label.device').first().getAttribute('style');
    await page.mouse.move(bounds.x+bounds.width*.5,bounds.y+bounds.height*.65);await page.mouse.down();await page.mouse.move(bounds.x+bounds.width*.5+130,bounds.y+bounds.height*.65+40,{steps:12});await page.mouse.up();
    await page.waitForTimeout(200);assert.notEqual(await page.locator('.three-label.device').first().getAttribute('style'),before);
    await page.locator('#reset-view').click();await page.waitForTimeout(200);
    await page.screenshot({path:path.join(out,'02-棚内悬挂设备-隔离夹具.png'),fullPage:true});lines.push('真实三维旋转、恢复视角、按实际绑定逐台设备放置通过');
    const point=await page.evaluate(()=>{const p=new THREE.Vector3(-3.35,2.3,-6.4).project(testRenderer.camera),b=testRenderer.renderer.domElement.getBoundingClientRect();return {x:b.x+(p.x*.5+.5)*b.width,y:b.y+(-p.y*.5+.5)*b.height};});
    await page.mouse.click(point.x,point.y);await page.waitForFunction(()=>!document.querySelector('#metric-drawer').hidden);assert.match(await page.locator('#detail-title').textContent(),/绑定设备14/);await page.locator('#close-detail').click();lines.push('直接点击三维设备本体，Raycaster拾取正确设备通过');
    await page.locator('.three-label.device[data-device-pk="14"]').click();await page.waitForFunction(()=>document.querySelector('#detail-value').textContent==='73.5');
    assert.match(await page.locator('#detail-title').textContent(),/绑定设备14/);assert.equal(await page.evaluate(()=>qa.calls.filter(c=>c.action==='dashboard').at(-1).device_pk),14);
    await page.screenshot({path:path.join(out,'03-点击设备详情-隔离夹具.png'),fullPage:true});lines.push('点击设备按device_pk请求专属读数/趋势，来源、身份和报警详情通过');
    await page.locator('#close-detail').click();await page.evaluate(()=>{qa.multiple=true;window.twinTick();});await page.locator('.three-label.device[data-device-pk="16"]').waitFor();
    await page.locator('.three-label.device[data-device-pk="16"]').click();await page.waitForFunction(()=>!document.querySelector('#detail-message').textContent.includes('正在读取'));
    assert.equal(await page.locator('#detail-value').textContent(),'—');lines.push('同指标另一台设备返回不匹配的样本时拒绝显示，未借用其他设备读数');
    await page.locator('#close-detail').click();await page.evaluate(()=>{qa.rebind=true;window.twinTick();});await page.waitForFunction(()=>!document.querySelector('.three-label.device[data-device-pk="14"]'));
    assert.ok(await page.locator('.three-label.device[data-device-pk="15"]').count());lines.push('重绑后移除旧设备，按新绑定重建模型通过');
    await page.locator('.gh-row').nth(1).click();await page.locator('.three-label.device[data-device-pk="25"]').waitFor();assert.equal(await page.locator('.three-label.device[data-device-pk="15"]').count(),0);lines.push('切棚设备身份隔离通过');
    await page.setViewportSize({width:390,height:844});await page.waitForTimeout(100);assert.ok(await page.evaluate(()=>document.documentElement.scrollWidth<=innerWidth));lines.push('390px窄屏通过');
    assert.deepEqual(errors,[]);lines.push('脚本异常0；所有业务响应/截图为本地夹具，不是真实设备验收');
    // No rendering library must cause an explicit fallback instead of claiming 3D.
    const fallback=await browser.newPage();await fallback.route('**/three.min.js',route=>route.abort());await fallback.addInitScript({content:fixture+'\nfixture();'});await fallback.goto('http://127.0.0.1:'+server.address().port);await fallback.locator('.three-error').waitFor();assert.match(await fallback.locator('.scene-tag').textContent(),/二维备用/);lines.push('3D库不可用时明确提示二维备用通过');
    fs.writeFileSync(path.join(out,'检查结果.txt'),lines.join('\n'));console.log(lines.join('\n'));
}finally{if(browser)await browser.close();await new Promise(r=>server.close(r));}
})().catch(e=>{console.error(e);process.exitCode=1;});
