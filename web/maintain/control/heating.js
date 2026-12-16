/* 第16周低温处置，沿用页面的表单与按钮样式。 */
(()=>{'use strict';
const app=document.getElementById('control-app');if(!app)return;
const write=app.dataset.role!=='3',base=app.dataset.base;
const section=document.createElement('section');section.className='portlet light bordered';
section.innerHTML=`<div class="portlet-title"><div class="caption"><span class="caption-subject bold">低温报警处置（模拟）</span></div></div><div class="portlet-body">
<p>温度低于下限触发。持续低温不重复启动；正常新采样到达后停止加热，停止成功后按配置解除。没有接入实物设备。</p>
<form id="heat-config" class="control-filters" ${write?'':'hidden'}>
<label>温度规则编号<input name="rule_id" class="form-control" type="number" min="1" required></label>
<label>本棚加热设备<select name="device_pk" class="form-control" required></select></label>
<label>处置方式<select name="disposition_mode" class="form-control"><option value="automatic">自动</option><option value="manual">人工确认</option></select></label>
<label>解除方式<select name="release_mode" class="form-control"><option value="automatic">自动解除</option><option value="review">人工复核解除</option></select></label>
<label>回执超时秒数<input name="timeout_seconds" class="form-control" type="number" min="5" max="3600" value="60" required></label>
<label>配置状态<select name="enabled" class="form-control"><option value="1">启用</option><option value="0">停用</option></select></label><button class="btn blue">保存配置</button></form>
<p>配置仅供下一次新事件使用，已有事件保留原配置和规则快照。先在设备归属中将控制用途设为“加热”。</p>
<button id="heat-config-refresh" class="btn btn-default" type="button">查看已存配置</button><div id="heat-config-list"></div>
<form id="heat-query" class="control-filters"><label>报警事件编号<input class="form-control" name="event_id" type="number" min="1" required></label><button class="btn btn-default">查看处置</button></form>
<p id="heat-message" role="status"></p><div id="heat-detail"></div>
<button id="heat-start" class="btn blue" type="button" hidden>确认模拟启动加热</button> <button id="heat-release" class="btn blue" type="button" hidden>复核恢复并解除报警</button></div>`;
app.querySelector('section').before(section);
const find=id=>document.getElementById(id),msg=find('heat-message');let eventId='';
async function api(action,data={},post=false){const response=await fetch(base+'/api/control'+(post?'':'?'+new URLSearchParams({action,...data})),{method:post?'POST':'GET',headers:post?{'content-type':'application/x-www-form-urlencoded','X-CSRF-Token':find('control-token').value}:{},body:post?new URLSearchParams({action,...data,csrf_token:find('control-token').value}):undefined});const body=await response.json();if(!response.ok||body.result_code!==0)throw Error(body.result_msg||'读取失败');return body.data;}
function line(parent,text){const p=document.createElement('p');p.textContent=text;parent.append(p);}
async function configs(){const box=find('heat-config-list');box.replaceChildren();try{const rows=await api('heat_configs');for(const r of rows)line(box,`规则${r.rule_id} / 设备${r.device_pk} / ${r.disposition_mode==='automatic'?'自动':'人工'}处置 / ${r.release_mode==='review'?'人工复核':'自动'}解除 / ${Number(r.enabled)?'启用':'停用'} / 配置人${r.updated_name}`);if(!rows.length)line(box,'尚未配置低温处置');}catch(e){line(box,e.message);}}
async function load(){find('heat-start').hidden=true;find('heat-release').hidden=true;const box=find('heat-detail');box.replaceChildren();msg.textContent='正在读取…';try{const h=await api('heating',{event_id:eventId});if(!h.available)throw Error('请先执行39低温处置迁移');if(!h.configured){msg.textContent='该事件没有低温处置配置，请核对规则和新采样';return;}msg.textContent='处置已读取（全部控制为模拟）';
const states={awaiting_start:'等待人工确认',waiting_start_receipt:'等待启动回执',heating:'加热中',recovery_pending:'恢复依据待核对',waiting_stop_receipt:'等待停止回执',ready_to_close:'待人工复核解除',closed:'已解除',blocked:'处置受阻',needs_attention:'需要人工核对'};
line(box,`事件${h.event_id} / 原规则${h.rule_id} / 加热设备${h.device_code} / ${states[h.state]||h.state}`);line(box,`配置人：${h.configured_name}；处置方式：${h.disposition_mode}；解除方式：${h.release_mode}`);if(h.trouble)line(box,h.trouble);if(h.recovery_sample_id)line(box,`恢复样本${h.recovery_sample_id} / ${h.recovery_value}℃ / ${h.recovery_time}`);
const a=document.createElement('a');a.href=base+'/maintain/alarm/index.jsp?eventId='+encodeURIComponent(eventId);a.textContent='查看同一报警的规则快照与采样';box.append(a);
for(const c of h.commands)line(box,`${c.phase==='start'?'启动':'停止'}指令${c.id} / 依据采样${c.sample_id} / ${c.operator_name} / 下发${c.dispatched_at} / ${c.state} / ${c.receipt_note||'尚无执行回执'}`);
find('heat-start').hidden=!(write&&h.disposition_mode==='manual'&&!h.start_command_id&&!h.recovery_sample_id&&h.state!=='closed');find('heat-release').hidden=!(write&&h.state==='ready_to_close');
}catch(e){msg.textContent=e.message;}}
find('heat-config').onsubmit=async e=>{e.preventDefault();try{await api('heat_config',Object.fromEntries(new FormData(e.target)),true);msg.textContent='低温配置已保存';configs();}catch(x){msg.textContent=x.message;}};
find('heat-query').onsubmit=e=>{e.preventDefault();eventId=e.target.elements.event_id.value;load();};
for(const [id,action,text]of [['heat-start','heat_start','确认对本次报警启动模拟加热？'],['heat-release','heat_release','已核对恢复采样与停止回执，确认解除本次报警？']])find(id).onclick=async()=>{if(!window.confirm(text))return;find(id).disabled=true;try{await api(action,{event_id:eventId,confirmed:'yes'},true);await load();}catch(e){msg.textContent=e.message;}finally{find(id).disabled=false;}};
find('heat-config-refresh').onclick=configs;
if(write)api('options').then(items=>{const s=find('heat-config').elements.device_pk;for(const d of items.filter(d=>d.control_purpose==='heating')){const o=document.createElement('option');o.value=d.device_pk;o.textContent=`${d.greenhouse_name}（${d.greenhouse_id}） / ${d.device_name}（${d.device_pk}）`;s.append(o);}}).catch(e=>{msg.textContent=e.message;});
const selected=new URLSearchParams(location.search).get('eventId');if(selected){find('heat-query').elements.event_id.value=selected;eventId=selected;load();}
})();
