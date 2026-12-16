package greenhouse.control;

import java.math.BigDecimal;
import java.sql.*;
import java.time.*;
import java.util.*;
import static greenhouse.control.ControlDatabase.*;

/** 低温事件的一次启停。采样判定和处置登记使用同一事务，执行回执单独核对。 */
public final class HeatingService {
    private HeatingService() {}
    public static boolean installed(Connection c)throws SQLException {
        try(var r=c.getMetaData().getTables(c.getCatalog(),null,"alarm_heating_config",new String[]{"TABLE"})){return r.next();}
    }
    private static LocalDateTime now(){return LocalDateTime.now(ZONE).withNano(0);}
    private static long n(Map<String,Object> m,String k){Object v=m.get(k);return v==null?0:v instanceof Boolean b?(b?1:0):((Number)v).longValue();}
    private static void audit(Connection c,long event,String action,Long actor,String name,String note)throws SQLException {
        insert(c,"INSERT INTO alarm_action(event_id,action,request_key,actor_id,actor_name,note,created_at) VALUES(?,?,?,?,?,?,?)",
            event,action,"heat:"+UUID.randomUUID(),actor,name,note,now());
    }
    public static void configure(long actorId,long ruleId,long device,String mode,String release,int seconds,boolean enabled)throws SQLException {
        if(!Set.of("automatic","manual").contains(mode)||!Set.of("automatic","review").contains(release)||seconds<5||seconds>3600)
            throw new IllegalArgumentException("请选择自动或人工处置、解除方式及5至3600秒超时");
        try(var c=open()){c.setAutoCommit(false);try {
            var actor=ControlService.identity(c,actorId,true);
            var r=one(c,"SELECT * FROM threshold_rule WHERE id=? FOR UPDATE",ruleId);
            if(r==null||n(r,"is_deleted")!=0||!text(r,"metric_type").equals("air_temperature")||r.get("lower_limit")==null||!text(r,"unit").equals("℃"))
                throw new IllegalArgumentException("低温处置只适用于设有下限、单位为℃的空气温度规则");
            var t=ControlService.target(c,number(r,"greenhouse_id"),device);
            if(!text(t,"control_purpose").equals("heating"))throw new IllegalArgumentException("请选择归属于该棚、用途为加热的控制设备");
            update(c,"""
                INSERT INTO alarm_heating_config(rule_id,device_pk,disposition_mode,release_mode,timeout_seconds,enabled,updated_by,updated_name,updated_at)
                VALUES(?,?,?,?,?,?,?,?,?) ON DUPLICATE KEY UPDATE device_pk=VALUES(device_pk),disposition_mode=VALUES(disposition_mode),
                release_mode=VALUES(release_mode),timeout_seconds=VALUES(timeout_seconds),enabled=VALUES(enabled),
                updated_by=VALUES(updated_by),updated_name=VALUES(updated_name),updated_at=VALUES(updated_at)
                """,ruleId,device,mode,release,seconds,enabled?1:0,actorId,actor.get("display_name"),now());
            c.commit();
        }catch(SQLException|RuntimeException e){c.rollback();throw e;}}
    }
    /** 在报警事务中调用。事件编号是幂等键，持续超限和重发都不会再启动。 */
    public static void onAbnormal(Connection c,long eventId)throws SQLException {
        if(!installed(c))return; // 未升级39时保留原报警能力，不悄悄开启自动控制。
        var e=one(c,"SELECT * FROM alarm_event WHERE id=?",eventId);
        if(!text(e,"metric_type").equals("air_temperature"))return;
        var cycle=one(c,"SELECT * FROM alarm_heating_cycle WHERE event_id=? FOR UPDATE",eventId);
        if(cycle!=null){
            if(cycle.get("recovery_sample_id")!=null){
                update(c,"UPDATE alarm_heating_cycle SET recovery_sample_id=NULL,state='needs_attention',trouble='恢复后再次异常，保留原启停记录，须核对新样本',updated_at=? WHERE event_id=?",now(),eventId);
                audit(c,eventId,"heat_abnormal_again",null,"系统","停止回执不能代替新的恢复样本");
            }
            return;
        }
        if(!text(e,"last_direction").equals("low"))return;
        var cfg=one(c,"SELECT * FROM alarm_heating_config WHERE rule_id=? AND enabled=1",e.get("last_rule_id"));
        if(cfg==null)return;
        var binding=one(c,"SELECT b.bound_at,d.device_id,d.device_name FROM greenhouse_device_binding b JOIN device_file d ON d.id=b.device_pk WHERE b.device_pk=?",cfg.get("device_pk"));
        update(c,"""
            INSERT INTO alarm_heating_cycle(event_id,rule_id,device_pk,binding_time,device_code,device_name,
            disposition_mode,release_mode,timeout_seconds,configured_by,configured_name,created_at,updated_at)
            VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?)
            """,eventId,cfg.get("rule_id"),cfg.get("device_pk"),binding==null?null:binding.get("bound_at"),
            binding==null?"未知设备":binding.get("device_id"),binding==null?"未知设备":binding.get("device_name"),
            cfg.get("disposition_mode"),cfg.get("release_mode"),cfg.get("timeout_seconds"),cfg.get("updated_by"),cfg.get("updated_name"),now(),now());
        cycle=one(c,"SELECT * FROM alarm_heating_cycle WHERE event_id=?",eventId);
        audit(c,eventId,"heat_prepare",null,"系统","低温模拟处置已登记；模式="+cfg.get("disposition_mode")+"，解除="+cfg.get("release_mode"));
        if(!bindingValid(c,e,cycle)){blocked(c,eventId,"加热设备未绑定、换棚、用途变化或大棚失效");return;}
        if(((Timestamp)e.get("last_triggered_at")).toLocalDateTime().isBefore(now().minusMinutes(5))||one(c,"SELECT device_pk FROM greenhouse_device_binding WHERE device_pk=? AND greenhouse_id=? AND metric_type='air_temperature'",e.get("last_device_pk"),e.get("greenhouse_id"))==null){blocked(c,eventId,"触发采样过旧或温度传感器已解绑，请核对新样本");return;}
        if(text(cycle,"disposition_mode").equals("automatic"))issue(c,e,cycle,"start",null);
    }
    private static boolean bindingValid(Connection c,Map<String,Object> e,Map<String,Object> h)throws SQLException {
        var b=one(c,"""
            SELECT b.bound_at,d.device_id FROM greenhouse_device_binding b JOIN device_file d ON d.id=b.device_pk
            JOIN greenhouse_file g ON g.id=b.greenhouse_id WHERE b.device_pk=? AND b.greenhouse_id=? AND b.metric_type='control'
            AND b.control_purpose='heating' AND d.device_type='control' AND g.status='enabled' AND g.is_deleted=0
            """,h.get("device_pk"),e.get("greenhouse_id"));
        return b!=null&&Objects.equals(b.get("bound_at"),h.get("binding_time"))&&Objects.equals(b.get("device_id"),h.get("device_code"));
    }
    private static boolean proofValid(Connection c,Map<String,Object> e,Map<String,Object> h)throws SQLException {
        if(h.get("recovery_sample_id")==null)return false;
        var s=one(c,"""
            SELECT s.* FROM environment_sample s JOIN greenhouse_device_binding b ON b.device_pk=s.device_pk AND b.greenhouse_id=s.greenhouse_id AND BINARY b.metric_type=BINARY s.metric_type
            JOIN greenhouse_file g ON g.id=s.greenhouse_id AND g.status='enabled' AND g.is_deleted=0
            JOIN threshold_rule r ON r.id=? AND r.active_slot=1
            JOIN alarm_sample_task t ON t.sample_id=s.id AND t.state='done' AND t.outcome='RECOVERY_PENDING'
            JOIN alarm_stream w ON w.greenhouse_id=s.greenhouse_id AND BINARY w.metric_type=BINARY s.metric_type AND w.watermark_sample_id=s.id
            WHERE s.id=? AND s.is_deleted=0 AND s.updated_at<=t.completed_at AND r.updated_at<=t.completed_at
            AND s.sample_time>=DATE_SUB(NOW(),INTERVAL 5 MINUTE) AND r.lower_limit <=> ? AND r.upper_limit <=> ?
            AND NOT EXISTS(SELECT 1 FROM environment_sample_revision v WHERE v.sample_id=s.id)
            """,h.get("recovery_rule_id"),h.get("recovery_sample_id"),h.get("recovery_lower"),h.get("recovery_upper"));
        return s!=null&&((BigDecimal)s.get("value")).compareTo((BigDecimal)h.get("recovery_value"))==0&&Objects.equals(s.get("sample_time"),h.get("recovery_time"))
            &&n(s,"greenhouse_id")==n(e,"greenhouse_id")&&text(s,"metric_type").equals("air_temperature")&&text(s,"unit").equals("℃");
    }
    /** true允许旧流程关闭；低温处置需等停止回执，因此通常返回false。 */
    public static boolean onNormal(Connection c,long eventId,long sampleId,long ruleId)throws SQLException {
        if(!installed(c))return true;
        var h=one(c,"SELECT * FROM alarm_heating_cycle WHERE event_id=? FOR UPDATE",eventId);
        if(h==null)return true;
        var s=one(c,"SELECT * FROM environment_sample WHERE id=?",sampleId);
        var e=one(c,"SELECT * FROM alarm_event WHERE id=?",eventId);
        var r=one(c,"SELECT * FROM threshold_rule WHERE id=?",ruleId);
        // 必须仍满足事件触发时的温度边界，不能靠改宽规则伪造恢复。
        BigDecimal value=(BigDecimal)s.get("value"),low=(BigDecimal)e.get("first_lower"),high=(BigDecimal)e.get("first_upper");
        if(ruleId!=n(h,"rule_id")||low!=null&&value.compareTo(low)<0||high!=null&&value.compareTo(high)>0){blocked(c,eventId,"新样本未满足事件原规则的恢复边界");return false;}
        update(c,"""
            UPDATE alarm_heating_cycle SET recovery_sample_id=?,recovery_value=?,recovery_time=?,recovery_rule_id=?,
            recovery_lower=?,recovery_upper=?,state='recovery_pending',trouble='',updated_at=? WHERE event_id=?
            """,sampleId,s.get("value"),s.get("sample_time"),ruleId,r.get("lower_limit"),r.get("upper_limit"),now(),eventId);
        audit(c,eventId,"heat_recovery_sample",null,"系统","有效性及停止回执待核对；恢复采样编号="+sampleId);
        return false;
    }
    private static void blocked(Connection c,long eventId,String why)throws SQLException {
        update(c,"UPDATE alarm_heating_cycle SET state='blocked',trouble=?,updated_at=? WHERE event_id=?",why,now(),eventId);
    }
    private static void issue(Connection c,Map<String,Object> e,Map<String,Object> h,String phase,Map<String,Object> actor)throws SQLException {
        long event=n(e,"id");
        if(one(c,"SELECT command_id FROM alarm_heating_command WHERE event_id=? AND phase=?",event,phase)!=null)return;
        if(!bindingValid(c,e,h)){blocked(c,event,"加热设备归属已变化，禁止向新归属下发");return;}
        if(one(c,"SELECT id FROM control_command WHERE device_pk=? AND active_slot=1 FOR UPDATE",h.get("device_pk"))!=null){blocked(c,event,"该设备存在其他未完成指令，请先核对原指令");return;}
        long actorId=actor==null?n(h,"configured_by"):n(actor,"id");
        String name=actor==null?"系统自动（配置人："+text(h,"configured_name")+"）":text(actor,"display_name");
        String source=actor==null?"automatic":"manual",key="heat_"+event+"_"+phase;
        long sample=phase.equals("start")?n(e,"last_sample_id"):n(h,"recovery_sample_id");
        long id=insert(c,"""
            INSERT INTO control_command(greenhouse_id,greenhouse_code,greenhouse_name,device_pk,device_code,device_name,control_purpose,binding_time,
            command_action,source,operator_id,operator_name,request_key,request_fingerprint,note,timeout_seconds,state,dispatched_by,dispatched_name,
            dispatched_at,deadline_at,created_at,updated_at)
            VALUES(?,?,?,?,?,?,'heating',?,?,?,?,?,?,?,?,?,'dispatched',?,?,?,?,?,?)
            """,e.get("greenhouse_id"),e.get("greenhouse_code"),e.get("greenhouse_name"),h.get("device_pk"),h.get("device_code"),h.get("device_name"),h.get("binding_time"),
            phase.equals("start")?"on":"off",source,actorId,name,key,"0".repeat(64),"模拟低温处置；事件="+event+"；采样="+sample,h.get("timeout_seconds"),
            actor==null?null:actorId,name,now(),now().plusSeconds(n(h,"timeout_seconds")),now(),now());
        update(c,"INSERT INTO alarm_heating_command(command_id,event_id,phase,sample_id) VALUES(?,?,?,?)",id,event,phase,sample);
        update(c,"UPDATE alarm_heating_cycle SET "+(phase.equals("start")?"start_command_id":"stop_command_id")+"=?,state=?,trouble='',updated_at=? WHERE event_id=?",id,phase.equals("start")?"waiting_start_receipt":"waiting_stop_receipt",now(),event);
        insert(c,"INSERT INTO control_command_history(command_id,action,actor_id,actor_name,to_state,note,created_at) VALUES(?,?,?,?,?,?,?)",id,"heat_"+phase,actor==null?null:actorId,name,"dispatched","模拟下发，等待独立回执；事件="+event,now());
        audit(c,event,"heat_"+phase,actor==null?null:actorId,name,"模拟指令="+id+"；采样="+sample+"；尚未执行成功");
    }
    public static Map<String,Object> operate(long actorId,long eventId,String operation)throws SQLException {
        try(var c=open()){c.setAutoCommit(false);try {
            var e=one(c,"SELECT * FROM alarm_event WHERE id=? FOR UPDATE",eventId);
            var h=one(c,"SELECT * FROM alarm_heating_cycle WHERE event_id=? FOR UPDATE",eventId);
            var actor=ControlService.identity(c,actorId,true);
            if(e==null||h==null)throw new IllegalArgumentException("该事件没有低温处置记录");
            if(operation.equals("heat_start")){
                if(n(h,"start_command_id")!=0){c.commit();var result=detail(eventId);result.put("duplicate",true);return result;}
                if(text(e,"status").equals("closed")||h.get("recovery_sample_id")!=null||!text(e,"last_direction").equals("low"))throw new IllegalStateException("当前没有可启动的低温报警");
                if(!text(h,"disposition_mode").equals("manual"))throw new IllegalStateException("该事件采用自动处置");
                var last=one(c,"SELECT s.id FROM environment_sample s JOIN greenhouse_device_binding b ON b.device_pk=s.device_pk AND b.greenhouse_id=s.greenhouse_id AND BINARY b.metric_type=BINARY s.metric_type JOIN threshold_rule r ON r.id=? AND r.active_slot=1 WHERE s.id=? AND s.is_deleted=0 AND s.updated_at<=? AND s.sample_time>=?",h.get("rule_id"),e.get("last_sample_id"),e.get("updated_at"),now().minusMinutes(5));
                if(last==null)throw new IllegalStateException("触发样本、规则或传感器归属已失效，请等待有效新样本");
                issue(c,e,h,"start",actor);
                if(one(c,"SELECT command_id FROM alarm_heating_command WHERE event_id=? AND phase='start'",eventId)==null)throw new IllegalStateException("设备归属或未完成指令阻止启动，请刷新详情");
            }else if(operation.equals("heat_release")){
                if(text(h,"state").equals("closed")){c.commit();var result=detail(eventId);result.put("duplicate",true);return result;}
                if(!text(h,"release_mode").equals("review")||!text(h,"state").equals("ready_to_close")||!proofValid(c,e,h)||!bindingValid(c,e,h))throw new IllegalStateException("须先有有效恢复采样和停止成功回执，才能复核解除");
                finish(c,e,h,actor);
            }else throw new IllegalArgumentException("不支持的低温操作");
            c.commit();return detail(eventId);
        }catch(SQLException|RuntimeException e){c.rollback();throw e;}}
    }
    private static void finish(Connection c,Map<String,Object> e,Map<String,Object> h,Map<String,Object> actor)throws SQLException {
        long id=n(e,"id");String name=actor==null?"系统":text(actor,"display_name");Long actorId=actor==null?null:n(actor,"id");
        update(c,"""
            UPDATE alarm_event SET status='closed',closed_by=?,closed_name=?,closed_at=?,close_reason='normal',
            close_note='低温恢复与模拟停止回执已核对',invalid_reason=NULL,recovery_sample_id=?,recovery_value=?,recovery_time=?,
            recovery_rule_id=?,recovery_lower=?,recovery_upper=?,updated_at=? WHERE id=?
            """,actorId,name,now(),h.get("recovery_sample_id"),h.get("recovery_value"),h.get("recovery_time"),h.get("recovery_rule_id"),h.get("recovery_lower"),h.get("recovery_upper"),now(),id);
        update(c,"UPDATE alarm_heating_cycle SET state='closed',reviewed_by=?,reviewed_name=?,reviewed_at=?,updated_at=? WHERE event_id=?",actorId,name,now(),now(),id);
        audit(c,id,"heat_release",actorId,name,"恢复采样="+h.get("recovery_sample_id")+"；停止指令="+h.get("stop_command_id"));
    }
    /** 控制定时器每两秒核对。无回执不当成功，重启后继续读取已存指令。 */
    public static void reconcile()throws SQLException {
        try(var c=open()){
            if(!installed(c))return;
            var pending=rows(c,"SELECT event_id FROM alarm_heating_cycle WHERE state<>'closed' ORDER BY event_id LIMIT 100");
            for(var item:pending){c.setAutoCommit(false);try {
                long id=n(item,"event_id");var e=one(c,"SELECT * FROM alarm_event WHERE id=? FOR UPDATE",id);
                var h=one(c,"SELECT * FROM alarm_heating_cycle WHERE event_id=? FOR UPDATE",id);
                if(text(h,"state").equals("closed")){c.commit();continue;}
                if(text(e,"status").equals("closed")){blocked(c,id,"事件已由其他操作关闭，仍需核对控制设备；不会伪造停止回执");c.commit();continue;}
                if(!bindingValid(c,e,h)){blocked(c,id,"加热设备解绑、换棚或大棚失效；停止自动下发并保留原指令");c.commit();continue;}
                var start=n(h,"start_command_id")==0?null:one(c,"SELECT * FROM control_command WHERE id=?",h.get("start_command_id"));
                if(h.get("recovery_sample_id")==null){
                    if(n(h,"stop_command_id")!=0){blocked(c,id,"停止过程中或停止后再次异常，保留原启停记录，须人工核对新样本");c.commit();continue;}
                    if(start!=null){String state=text(start,"state");update(c,"UPDATE alarm_heating_cycle SET state=?,trouble=?,updated_at=? WHERE event_id=?",state.equals("success")?"heating":state.equals("dispatched")?"waiting_start_receipt":"needs_attention",Set.of("failed","timeout","cancelled").contains(state)?"启动"+state+"，请核对设备，报警仍保留":"",now(),id);}
                    c.commit();continue;
                }
                if(!proofValid(c,e,h)){blocked(c,id,"恢复依据已修改、删除、过期于新异常或关联失效，请等待有效新样本");c.commit();continue;}
                if(start!=null&&Set.of("pending","dispatched").contains(text(start,"state"))){c.commit();continue;}
                if(start!=null&&n(h,"stop_command_id")==0){issue(c,e,h,"stop",null);c.commit();continue;}
                var stop=n(h,"stop_command_id")==0?null:one(c,"SELECT * FROM control_command WHERE id=?",h.get("stop_command_id"));
                if(start==null||stop!=null&&text(stop,"state").equals("success")){
                    if(text(h,"release_mode").equals("automatic"))finish(c,e,h,null);
                    else update(c,"UPDATE alarm_heating_cycle SET state='ready_to_close',trouble='',updated_at=? WHERE event_id=?",now(),id);
                }else if(stop!=null&&Set.of("failed","timeout","cancelled").contains(text(stop,"state")))blocked(c,id,"停止指令"+stop.get("state")+"，不得自动解除，须核对设备");
                c.commit();
            }catch(SQLException|RuntimeException ex){c.rollback();throw ex;}finally{c.setAutoCommit(true);}}
        }
    }
    public static Map<String,Object> detail(long eventId)throws SQLException {
        try(var c=open()){
            if(!installed(c))return Map.of("available",false);
            var h=one(c,"SELECT * FROM alarm_heating_cycle WHERE event_id=?",eventId);
            if(h==null)return Map.of("available",true,"configured",false);
            h.put("available",true);h.put("configured",true);h.put("execution_mode","simulated");h.put("id",Long.toString(eventId));
            var commands=rows(c,"SELECT l.phase,l.sample_id,c.* FROM alarm_heating_command l JOIN control_command c ON c.id=l.command_id WHERE l.event_id=? ORDER BY c.id",eventId);
            for(var row:commands)row.remove("request_fingerprint");h.put("commands",commands);
            return h;
        }
    }
    public static Object configs()throws SQLException {try(var c=open()){return rows(c,"SELECT * FROM alarm_heating_config ORDER BY rule_id");}}
}
