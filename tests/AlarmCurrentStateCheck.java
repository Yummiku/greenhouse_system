package greenhouse.alarm;
import java.time.*;
import java.util.*;
import static greenhouse.alarm.AlarmDatabase.*;
/** Run only against an explicitly named disposable review database. */
public final class AlarmCurrentStateCheck {
 static int count;
 static void check(boolean ok,String name){if(!ok)throw new AssertionError(name);count++;System.out.println("PASS "+name);}
 static Map<String,Object> device(AlarmCurrentState api,AlarmEngineIntegrationCheck.World w)throws Exception {
  return ((List<Map<String,Object>>)api.read(w.house(),(long)w.device()).get("devices")).get(0);
 }
 public static void main(String[] args)throws Exception {
  if(args.length!=2||!args[0].matches("greenhouse_alarm_review_[0-9_]+"))throw new IllegalArgumentException("isolated review database and private config required");
  System.setProperty("greenhouse.db.name",args[0]);System.setProperty("greenhouse.configFile",args[1]);
  try(var c=open()){AlarmEngineIntegrationCheck.admin=number(one(c,"SELECT id FROM todo_login_user WHERE username='admin'"),"id");}
  var engine=new JdbcSampleAlarmProcessor();engine.initialize();var api=new AlarmCurrentState();var w=AlarmEngineIntegrationCheck.world();LocalDateTime now=LocalDateTime.now(ZONE).withNano(0);
  check(text(device(api,w),"current_state").equals("NO_DATA"),"no data is not normal");
  long normal=AlarmEngineIntegrationCheck.sample(w,"25",now,true);
  check(text(device(api,w),"current_state").equals("PENDING"),"pending task is not normal");engine.processCommittedSample(normal);
  check(text(device(api,w),"current_state").equals("NORMAL"),"processed fresh normal sample");
  long high=AlarmEngineIntegrationCheck.sample(w,"36",now.plusSeconds(1),true);long eid=engine.processCommittedSample(high).eventId();
  var current=device(api,w);check(text(current,"current_state").equals("ACTIVE_ALARM")&&number((Map<String,Object>)current.get("event"),"id")==eid,"active event matches real processor result");
  check(text((Map<String,Object>)current.get("event"),"detail_path").endsWith("eventId="+eid),"model event link supplied");
  new AlarmEventActions().confirm(eid,AlarmEngineIntegrationCheck.admin);
  check(text((Map<String,Object>)device(api,w).get("event"),"status").equals("processing"),"confirmation stays alarm not recovery");
  engine.processCommittedSample(AlarmEngineIntegrationCheck.sample(w,"25",now.plusSeconds(2),true));
  check(text(device(api,w),"current_state").equals("NORMAL")&&device(api,w).get("event")==null,"recovery clears current activity with evidence retained");
  try(var c=open()){update(c,"UPDATE greenhouse_file SET status='disabled' WHERE id=?",w.house());}
  check(text(device(api,w),"current_state").equals("INVALID_ASSOCIATION"),"disabled house clearly invalid");
  try(var c=open()){update(c,"UPDATE greenhouse_file SET status='enabled' WHERE id=?",w.house());update(c,"UPDATE threshold_rule SET enabled=0 WHERE id=?",w.rule());}
  check(text(device(api,w),"current_state").equals("NO_EFFECTIVE_RULE"),"disabled rule does not pretend recovery");
  try(var c=open()){update(c,"DELETE FROM greenhouse_device_binding WHERE device_pk=?",w.device());}
  var unbound=((List<Map<String,Object>>)api.read(null,(long)w.device()).get("devices")).get(0);
  check(text(unbound,"current_state").equals("UNBOUND")&&unbound.get("event")==null,"unbound device does not carry old house alarm");
  boolean mismatch=false;try{api.read(w.house(),(long)w.device());}catch(IllegalArgumentException e){mismatch=true;}check(mismatch,"wrong house device pair rejected");
  var old=AlarmEngineIntegrationCheck.world();long id=AlarmEngineIntegrationCheck.sample(old,"25",now.minusHours(1),true);
  try(var c=open()){update(c,"UPDATE alarm_sample_task SET state='done',outcome='NORMAL' WHERE sample_id=?",id);}
  check(text(device(api,old),"current_state").equals("STALE"),"expired evidence not current normal");
  var failed=AlarmEngineIntegrationCheck.world();long bad=AlarmEngineIntegrationCheck.sample(failed,"36",now,true);
  try(var c=open()){update(c,"UPDATE alarm_sample_task SET state='failed' WHERE sample_id=?",bad);}
  check(text(device(api,failed),"current_state").equals("FAILED"),"failed task visible");
  check(((List<?>)api.read(w.house(),null).get("devices")).isEmpty(),"house with no current devices returns empty list");
  var corrected=AlarmEngineIntegrationCheck.world();long edited=AlarmEngineIntegrationCheck.sample(corrected,"25",now,true);engine.processCommittedSample(edited);
  try(var c=open()){
   update(c,"UPDATE environment_sample SET source='manual',value=36,sample_time=? WHERE id=?",now.minusMinutes(1),edited);
   update(c,"INSERT INTO environment_sample_revision(sample_id,old_value,new_value,old_sample_time,new_sample_time,changed_by,reason) VALUES(?,25,36,?,?,?,'same-second correction')",edited,now,now.minusMinutes(1),AlarmEngineIntegrationCheck.admin);
  }
  check(text(device(api,corrected),"current_state").equals("NEEDS_NEW_SAMPLE"),"same-second manual correction cannot retain old normal judgement");
  long fresh=AlarmEngineIntegrationCheck.sample(corrected,"25",now.plusSeconds(1),true);engine.processCommittedSample(fresh);
  check(text(device(api,corrected),"current_state").equals("NORMAL"),"new valid sample supersedes manual correction without rewriting history");
  try(var c=open()){update(c,"UPDATE environment_sample SET is_deleted=1 WHERE id=?",fresh);}
  check(text(device(api,corrected),"current_state").equals("NEEDS_NEW_SAMPLE"),"deleted newest sample cannot expose older normal result");
  System.out.println("Current state checks passed: "+count);
 }
}
