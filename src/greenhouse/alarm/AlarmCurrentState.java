package greenhouse.alarm;

import java.sql.*;
import java.time.*;
import java.util.*;
import greenhouse.config.LocalSettings;
import static greenhouse.alarm.AlarmDatabase.*;

/** Read-only model adapter. An active event is greenhouse+metric scoped, not falsely device scoped. */
public final class AlarmCurrentState {
    public Map<String,Object> read(Long houseId,Long deviceId) throws SQLException {
        if(houseId==null&&deviceId==null)throw new IllegalArgumentException("请指定大棚或设备");
        try(var c=open()) {
            c.setTransactionIsolation(Connection.TRANSACTION_REPEATABLE_READ);c.setReadOnly(true);c.setAutoCommit(false);
            try {
                if(houseId!=null&&one(c,"SELECT id FROM greenhouse_file WHERE id=?",houseId)==null)throw new IllegalArgumentException("大棚不存在");
                String sql="SELECT d.id device_pk,d.device_id device_code,d.device_name,d.device_type,b.greenhouse_id,b.metric_type,b.unit,g.name greenhouse_name,g.greenhouse_code,g.status greenhouse_status,g.is_deleted greenhouse_deleted FROM device_file d LEFT JOIN greenhouse_device_binding b ON b.device_pk=d.id LEFT JOIN greenhouse_file g ON g.id=b.greenhouse_id WHERE 1=1";
                List<Object> args=new ArrayList<>();
                if(deviceId!=null){sql+=" AND d.id=?";args.add(deviceId);}
                if(houseId!=null){sql+=" AND b.greenhouse_id=?";args.add(houseId);}
                var devices=rows(c,sql+" ORDER BY d.id",args.toArray());
                if(deviceId!=null&&devices.isEmpty())throw new IllegalArgumentException("设备不存在或不属于指定大棚，请刷新归属");
                for(var device:devices)decorate(c,device);
                Map<String,Object> result=new LinkedHashMap<>();result.put("greenhouse_id",houseId);result.put("devices",devices);
                result.put("read_at",LocalDateTime.now(ZONE).withNano(0).toString());
                result.put("event_scope","报警按大棚与指标聚合；事件可能由同棚另一设备触发，触发设备另列，不代表当前设备刚刚超限");
                if(houseId!=null)result.put("active_events",rows(c,"SELECT id,metric_type,status,first_device_pk,last_device_pk,first_sample_id,last_sample_id,invalid_reason FROM alarm_event WHERE greenhouse_id=? AND active_slot=1 ORDER BY id",houseId));
                c.commit();return result;
            }catch(SQLException|RuntimeException e){c.rollback();throw e;}
        }
    }
    private static void decorate(Connection c,Map<String,Object> d)throws SQLException {
        d.put("current_state","NO_DATA");d.put("message","尚无可判定的新采样");d.put("sample",null);d.put("event",null);
        if(d.get("greenhouse_id")==null){state(d,"UNBOUND","设备未绑定大棚，历史事件不迁移");return;}
        long house=number(d,"greenhouse_id"),device=number(d,"device_pk");String metric=text(d,"metric_type");
        var event=one(c,"SELECT id,status,first_device_pk,last_device_pk,first_sample_id,last_sample_id,last_sample_value,last_triggered_at,invalid_reason FROM alarm_event WHERE greenhouse_id=? AND metric_type=? AND active_slot=1",house,metric);
        if(event!=null){event.put("detail_path","/maintain/alarm/index.jsp?eventId="+number(event,"id"));d.put("event",event);}
        if(number(d,"greenhouse_deleted")!=0||!text(d,"greenhouse_status").equals("enabled")){state(d,"INVALID_ASSOCIATION","所属大棚已停用或删除，历史报警保留，不视为恢复");return;}
        if(!text(d,"device_type").equals("sensor")){state(d,"NOT_SAMPLING_DEVICE","控制设备不作为采样报警源");return;}
        var rule=one(c,"SELECT id,lower_limit,upper_limit,unit,updated_at FROM threshold_rule WHERE greenhouse_id=? AND metric_type=? AND active_slot=1",house,metric);d.put("effective_rule",rule);
        if(rule==null||!text(rule,"unit").equals(text(d,"unit"))){state(d,"NO_EFFECTIVE_RULE","当前无有效匹配规则，已有事件不作正常恢复");return;}
        var changed=one(c,"SELECT COUNT(*) n FROM environment_sample e LEFT JOIN environment_sample_revision r ON r.sample_id=e.id WHERE e.greenhouse_id=? AND e.device_pk=? AND e.metric_type=? AND (e.is_deleted=1 OR r.id IS NOT NULL) AND NOT EXISTS(SELECT 1 FROM environment_sample newer WHERE newer.greenhouse_id=e.greenhouse_id AND newer.device_pk=e.device_pk AND newer.metric_type=e.metric_type AND newer.is_deleted=0 AND newer.id>e.id AND newer.sample_time>=e.sample_time)",house,device,metric);
        if(changed!=null&&number(changed,"n")>0){state(d,"NEEDS_NEW_SAMPLE","原采样已更正或逻辑删除，历史报警快照保留，等待新的有效采样，不按修改值重算");return;}
        var sample=one(c,"SELECT id,device_pk,metric_type,value,unit,sample_time,received_at,source,updated_at FROM environment_sample WHERE greenhouse_id=? AND device_pk=? AND metric_type=? AND is_deleted=0 ORDER BY sample_time DESC,id DESC LIMIT 1",house,device,metric);d.put("sample",sample);
        // Do not fall back to an older normal value after the latest manual sample was deleted.
        var latest=one(c,"SELECT id,is_deleted FROM environment_sample WHERE greenhouse_id=? AND device_pk=? AND metric_type=? ORDER BY sample_time DESC,id DESC LIMIT 1",house,device,metric);
        if(latest!=null&&number(latest,"is_deleted")!=0){state(d,"NEEDS_NEW_SAMPLE","最近采样已逻辑删除，历史事件保留，等待新的有效采样，不回退为旧值正常");return;}
        if(sample==null)return;
        var task=one(c,"SELECT state,outcome,event_id,last_error_code,completed_at FROM alarm_sample_task WHERE sample_id=?",number(sample,"id"));d.put("judgement",task);
        if(task==null){state(d,"NOT_EVALUATED","采样尚无判定任务，不能认定正常");return;}
        if(!text(task,"state").equals("done")){state(d,text(task,"state").equals("failed")?"FAILED":"PENDING","采样判定未完成，请查看判定任务");return;}
        String outcome=text(task,"outcome");
        if(!Set.of("NORMAL","CREATED","UPDATED","RECOVERED","RECOVERY_PENDING").contains(outcome)){state(d,outcome,"该样本未形成当前有效判定，不显示为正常");return;}
        // Existing task results are evidence, never recalculate an old sample with today's rule.
        int seconds=300;try{seconds=Integer.parseInt(LocalSettings.get("greenhouse.alarm.staleSeconds","GH_ALARM_STALE_SECONDS","300"));}catch(NumberFormatException ignored){}
        seconds=Math.max(1,seconds);d.put("stale_after_seconds",seconds);
        if(time(sample,"sample_time").isBefore(LocalDateTime.now(ZONE).minusSeconds(seconds))){state(d,"STALE","最近采样已过期，事件关联仍保留，不能称为实时正常");return;}
        if(event!=null){state(d,"ACTIVE_ALARM","同棚同指标存在未关闭报警，请核对事件触发设备及处理状态");return;}
        LocalDateTime completed=time(task,"completed_at");
        if(completed==null||time(rule,"updated_at").isAfter(completed)||time(sample,"updated_at").isAfter(completed)){
            state(d,"NEEDS_NEW_SAMPLE","规则或原样本发生变化，等待新的有效采样，不重算历史判定");return;
        }
        if(Set.of("CREATED","UPDATED").contains(outcome)){state(d,"NEEDS_NEW_SAMPLE","原报警已处理或失效关闭，等待新的有效采样，不把关闭当作恢复");return;}
        state(d,"NORMAL","最近有效采样已正常判定；不代表设备执行过控制");
    }
    private static void state(Map<String,Object> d,String state,String message){d.put("current_state",state);d.put("message",message);}
}
