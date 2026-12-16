// Page state checks with synthetic responses; does not stand in for real wx.login or a phone test.
const vm=require('node:vm'),fs=require('node:fs'),path=require('node:path'),assert=require('node:assert/strict');
const root=path.join(__dirname,'../miniprogram-greenhouse');let result,failed=false,calls=[],count=0;
const api={request:async(action,args)=>{calls.push({action,args});if(failed)throw Error('连接失败');return result;}};
function check(name,v){assert.ok(v,name);count++;console.log('PASS '+name);}
function load(file){let definition;vm.runInNewContext(fs.readFileSync(path.join(root,file),'utf8'),{Page:p=>definition=p,require:n=>(n.includes('/api')||n.includes('alarm-api'))?api:require(path.join(root,'utils/format.js')),wx:{stopPullDownRefresh(){}},Map});return {...definition,data:structuredClone(definition.data),setData(x){Object.assign(this.data,x);}};}
(async()=>{for(const kind of ['control','threshold']){const p=load('pages/'+kind+'/index.js');p.applied=kind==='control'?{state:'success',greenhouse_id:'1'}:{greenhouseId:'1',metric:'air_humidity'};
result={items:[kind==='control'?{id:'9',state:'success',command_action:'on'}:{id:'9',metricType:'air_humidity',enabled:true,greenhouseValid:true}],page:1,total:2,stats:{total:2,success_rate:'0.500000'}};await p.load(1);check(kind+' displays backend statistics and rows',p.data.loaded&&p.data.items.length===1&&p.data.stats.total===2);
result={...result,page:2};await p.load(2);await p.load(2);check(kind+' repeated page does not duplicate items',p.data.items.length===1);
check(kind+' uses applied combined filters',calls.at(-1).args.greenhouse_id==='1'||calls.at(-1).args.greenhouseId==='1');
failed=true;await p.load(1);check(kind+' failed refresh clears old results and zero is not fabricated',!p.data.loaded&&p.data.items.length===0&&p.data.stats===null&&p.data.error==='连接失败');failed=false;
result={items:[],page:1,total:0,stats:{total:0,success_rate:null}};await p.load(1);check(kind+' successful empty result is distinct from failure',p.data.loaded&&p.data.total===0&&!p.data.error);
p.data.detail={id:'old'};failed=true;await p.detail({currentTarget:{dataset:{id:'new'}}});check(kind+' detail failure cannot retain previous object',p.data.detail===null);failed=false;
p.data.busy=true;const before=calls.length;await p.load(1);check(kind+' overlapping request prevented',calls.length===before);}
console.log('Unified mobile state checks passed: '+count);})().catch(e=>{console.error(e);process.exitCode=1;});
