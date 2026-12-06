const fs=require('fs'),vm=require('vm'),assert=require('assert/strict');
const path=require('path'),os=require('os');
const source=fs.readFileSync(path.resolve(__dirname,'../../../web/maintain/twin/twin.js'),'utf8');
const fn=source.slice(source.indexOf('    async function loadLatest()'),source.indexOf('    function meta('));
const results=[];
async function test(name,devices,sample,status='enabled',fail=false){
 const elements={},state={selected:{id:7,status:'enabled'},devices:[],cards:[{has_data:true}],epoch:1,lastRead:'old',metric:'air_humidity'};
 const sandbox={state,$:id=>elements[id]||(elements[id]={}),api:async()=>({cards:[{metric_type:'air_humidity',has_data:true,sample}],server_time:'QA'}),window:{TwinAlarmView:require('../../../web/maintain/twin/twin-alarm.js'),GHApi:{get:async(url)=>{if(fail)throw Error('QA映射失败');if(url==='/api/alarms')return {data:{greenhouse_id:7,devices:[],active_events:[]}};return {data:{greenhouse:{id:7,status},devices}};}}},stamp:()=>'',renderCards(){},drawInterior(){},renderAlarmDetail(){},closeDetail(){state.metric=null;},notice(text){sandbox.message=text;}};
 vm.createContext(sandbox);vm.runInContext(fn,sandbox);await sandbox.loadLatest();
 if(fail){assert.match(elements['read-time'].textContent,/读取失败/);assert.match(sandbox.message,/未生成替代数据/);}
 else assert.equal(state.cards[0].has_data,devices.some(d=>d.sampling_allowed&&d.device_pk===sample.device_pk));
 results.push({name,passed:true,level:'Node模型刷新函数，非浏览器或真实采集'});
}
(async()=>{
 const bound={device_pk:4,greenhouse_id:7,metric_type:'air_humidity',sampling_allowed:true};
 await test('当前绑定保留读数',[bound],{device_pk:4});
 await test('解绑后清除旧设备读数',[],{device_pk:4});
 await test('重绑新设备不沿用旧设备读数',[{...bound,device_pk:5}],{device_pk:4});
 await test('停用棚不显示当前读数',[{...bound,sampling_allowed:false}],{device_pk:4},'disabled');
 await test('映射失败明确旧值不是最新',[],{device_pk:4},'enabled',true);
 const output=process.env.TWIN_OUTPUT_DIR||path.join(os.tmpdir(),'greenhouse-w14-model');fs.mkdirSync(output,{recursive:true});
 fs.writeFileSync(path.join(output,'w14-model-results.json'),JSON.stringify(results,null,2));console.log('PASS',results.length);
})().catch(e=>{console.error(e);process.exitCode=1;});
