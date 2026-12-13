const assert=require('node:assert/strict');
const view=require('../web/maintain/twin/twin-alarm.js');
const bindings=[{greenhouse_id:7,device_pk:4,metric_type:'air_humidity'},{greenhouse_id:7,device_pk:5,metric_type:'air_humidity'}];
const row=(id,code)=>({greenhouse_id:7,device_pk:id,metric_type:'air_humidity',current_state:code});
const response=(devices,events=[])=>({greenhouse_id:7,devices,active_events:events,read_at:'2026-12-06T16:00:00'});
let checks=0;
function check(label,fn){fn();checks++;console.log('PASS '+label);}
for(const code of ['NORMAL','ACTIVE_ALARM','STALE','NO_EFFECTIVE_RULE','NO_DATA','PENDING','FAILED','NOT_EVALUATED','UNBOUND','INVALID_ASSOCIATION','NOT_SAMPLING_DEVICE','NEEDS_NEW_SAMPLE','OUT_OF_ORDER','UNRECOGNIZED']){
    check('Backend state '+code+' remains explicit',()=>{
        const m=view.metric(view.snapshot(response([row(4,code)]),bindings.slice(0,1),7),'air_humidity');
        assert.equal(m.code,code);
        assert.equal(m.tone==='normal',code==='NORMAL');
    });
}
check('One normal device cannot hide another failed device',()=>{
    const m=view.metric(view.snapshot(response([row(4,'NORMAL'),row(5,'FAILED')]),bindings,7),'air_humidity');
    assert.equal(m.tone,'danger');assert.match(m.label,/正常.*失败/);assert.equal(m.devices.length,2);
});
check('Missing device response cannot become normal',()=>{
    const m=view.metric(view.snapshot(response([row(4,'NORMAL')]),bindings,7),'air_humidity');
    assert.equal(m.code,'MIXED');assert.equal(m.tone,'warning');assert.match(m.label,/未返回/);
});
check('Current non-sampling mapping overrides an older normal response',()=>{
    const b=[{...bindings[0],sampling_allowed:false}];
    assert.equal(view.metric(view.snapshot(response([row(4,'NORMAL')]),b,7),'air_humidity').code,'INVALID_ASSOCIATION');
    b[0].device_type='control';assert.equal(view.metric(view.snapshot(response([row(4,'NORMAL')]),b,7),'air_humidity').code,'NOT_SAMPLING_DEVICE');
});
check('House mismatch rejected',()=>assert.throws(()=>view.snapshot({...response([]),greenhouse_id:8},bindings,7)));
check('Malformed current response rejected',()=>assert.throws(()=>view.snapshot({greenhouse_id:7,devices:[]},bindings,7)));
check('Old binding response ignored',()=>{
    const s=view.snapshot(response([row(99,'ACTIVE_ALARM')]),bindings,7);
    assert.equal(s.received,0);assert.equal(view.metric(s,'air_humidity').tone,'warning');
});
check('Duplicate device response rejected',()=>assert.throws(()=>view.snapshot(response([row(4,'NORMAL'),row(4,'NORMAL')]),bindings,7)));
check('Stale measurement can retain separate house-metric event',()=>{
    const e={id:19,metric_type:'air_humidity',status:'processing',last_device_pk:5};
    const s=view.snapshot(response([{...row(4,'STALE'),event:e},row(5,'NORMAL')],[e]),bindings,7);
    const m=view.metric(s,'air_humidity');assert.match(m.label,/陈旧/);assert.equal(m.events.length,1);assert.equal(m.events[0].last_device_pk,5);
});
check('Closed and foreign-house events excluded',()=>{
    const s=view.snapshot(response([row(4,'NORMAL')],[{id:1,status:'closed',metric_type:'air_humidity'},{id:2,status:'pending',greenhouse_id:8,metric_type:'air_humidity'}]),bindings,7);
    assert.equal(s.events.length,0);
});
check('Unbound metric event stays available in house overview',()=>{
    const s=view.snapshot(response([],[{id:3,status:'pending',metric_type:'soil_moisture'}]),[],7);
    assert.equal(s.events.length,1);
});
check('Event URL uses validated ID and context, never supplied external URL',()=>{
    assert.equal(view.eventHref('/greenhouse_system',19),'/greenhouse_system/maintain/alarm/index.jsp?eventId=19');
    for(const id of ['javascript:alert(1)','../1','0','-1','1&x=y'])assert.equal(view.eventHref('',id),null);
});
check('Loading and read failure are not normal and expose no stale links',()=>{
    assert.equal(view.metric({phase:'loading'},'air_humidity').code,'LOADING');
    const m=view.metric({phase:'error',message:'会话失效'},'air_humidity');assert.equal(m.code,'READ_FAILED');assert.equal(m.events.length,0);
});
check('Missing sampling freshness must not imply current or online',()=>{
    assert.match(view.freshness({has_data:true,sample:{}}).label,/未确认/);
    assert.match(view.freshness({has_data:true,sample:{},stale:'false'}).label,/未确认/);
    assert.match(view.freshness(null).label,/暂无/);
});
check('Sampling age and threshold normal remain distinct',()=>{
    assert.match(view.freshness({has_data:true,sample:{},stale:true}).note,/不能据此确认当前环境正常/);
    assert.match(view.freshness({has_data:true,sample:{},stale:false}).note,/是否越界请看报警判定/);
});
console.log('Alarm view contract checks passed: '+checks);
