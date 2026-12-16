package greenhouse.control;

import java.sql.*;
import java.time.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import static greenhouse.control.ControlDatabase.*;

/** 模拟控制指令。低温关联指令由 HeatingService 创建，共用回执与超时记录。 */
public final class ControlService {
    private final Clock clock;
    public ControlService(){this(Clock.system(ZONE));}
    ControlService(Clock clock){this.clock=clock;}
    private LocalDateTime now(){return LocalDateTime.now(clock.withZone(ZONE)).withNano(0);}
    private static String key(String v){if(v==null||!v.matches("[A-Za-z0-9_-]{8,64}"))throw new IllegalArgumentException("请求标识须为8至64位字母、数字或横线");return v;}
    private static String note(String v,boolean required){v=v==null?"":v.strip();if(v.length()>1000||(required&&v.isEmpty()))throw new IllegalArgumentException("说明须为"+(required?"1":"0")+"至1000字");return v;}
    private static void validate(String action,int seconds){if(!Set.of("on","off").contains(action)||seconds<5||seconds>3600)throw new IllegalArgumentException("动作仅支持开/关，超时须为5至3600秒");}
    static Map<String,Object> identity(Connection c,long id,boolean write)throws SQLException {
        var a=one(c,"SELECT id,display_name,role_id FROM todo_login_user WHERE id=? AND status='active' FOR UPDATE",id);
        if(a==null||!Set.of(1L,2L,3L).contains(number(a,"role_id"))||(write&&number(a,"role_id")==3))throw new SecurityException("当前账号无权执行此操作");return a;
    }
    static Map<String,Object> target(Connection c,long house,long device)throws SQLException {
        // Same lock order as the archive binding writer: greenhouse -> device -> binding.
        var g=one(c,"SELECT * FROM greenhouse_file WHERE id=? FOR UPDATE",house);
        if(g==null||number(g,"is_deleted")!=0||!text(g,"status").equals("enabled"))throw new IllegalStateException("大棚已停用、删除或不存在");
        var d=one(c,"SELECT * FROM device_file WHERE id=? FOR UPDATE",device);
        if(d==null||!text(d,"device_type").equals("control"))throw new IllegalArgumentException("请选择已绑定的控制设备");
        var b=one(c,"SELECT * FROM greenhouse_device_binding WHERE device_pk=? FOR UPDATE",device);
        if(b==null||number(b,"greenhouse_id")!=house||!text(b,"metric_type").equals("control")||!Set.of("ventilation","cooling","irrigation","heating").contains(text(b,"control_purpose")))throw new IllegalStateException("设备归属或控制用途无效，请刷新档案");
        Map<String,Object> m=new LinkedHashMap<>(b);m.put("greenhouse_code",g.get("greenhouse_code"));m.put("greenhouse_name",g.get("name"));m.put("device_code",d.get("device_id"));m.put("device_name",d.get("device_name"));return m;
    }
    private void history(Connection c,long id,String action,Map<String,Object> actor,String from,String to,String note)throws SQLException {
        insert(c,"INSERT INTO control_command_history(command_id,action,actor_id,actor_name,from_state,to_state,note,created_at) VALUES(?,?,?,?,?,?,?,?)",id,action,actor==null?null:actor.get("id"),actor==null?"系统计时器":actor.get("display_name"),from,to,note,now());
    }
    private static String fingerprint(long house,long device,String action,int seconds,String note){try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest((house+"\n"+device+"\n"+action+"\n"+seconds+"\n"+note).getBytes(StandardCharsets.UTF_8)));}catch(Exception e){throw new IllegalStateException(e);}}
    public Map<String,Object> create(long actorId,long house,long device,String action,int seconds,String requestKey,String note)throws SQLException {
        validate(action,seconds);requestKey=key(requestKey);note=note(note,false);String hash=fingerprint(house,device,action,seconds,note);
        try(var c=open()){c.setAutoCommit(false);try {
            var actor=identity(c,actorId,true);
            var prior=one(c,"SELECT * FROM control_command WHERE operator_id=? AND request_key=? FOR UPDATE",actorId,requestKey);
            if(prior!=null){if(!hash.equals(text(prior,"request_fingerprint")))throw new IllegalStateException("同一请求标识不能更换内容");c.commit();return result(number(prior,"id"),true);}
            var t=target(c,house,device);
            if(one(c,"SELECT id FROM control_command WHERE device_pk=? AND active_slot=1 FOR UPDATE",device)!=null)throw new IllegalStateException("该设备已有待执行指令，请先完成或取消");
            long id=insert(c,"INSERT INTO control_command(greenhouse_id,greenhouse_code,greenhouse_name,device_pk,device_code,device_name,control_purpose,binding_time,command_action,operator_id,operator_name,request_key,request_fingerprint,note,timeout_seconds,created_at,updated_at) VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)",house,t.get("greenhouse_code"),t.get("greenhouse_name"),device,t.get("device_code"),t.get("device_name"),t.get("control_purpose"),t.get("bound_at"),action,actorId,actor.get("display_name"),requestKey,hash,note,seconds,now(),now());
            history(c,id,"create",actor,null,"pending","模拟指令，尚未下发。"+note);c.commit();return result(id,false);
        }catch(SQLException|RuntimeException e){c.rollback();throw e;}}
    }
    private static Map<String,Object> result(long id,boolean duplicate){return Map.of("id",Long.toString(id),"duplicate",duplicate);}
    public Map<String,Object> change(long actorId,long id,long version,String operation,String action,int seconds,String key,String note)throws SQLException {
        if(!Set.of("update","cancel","dispatch","receipt").contains(operation))throw new IllegalArgumentException("不支持的维护操作");
        if(operation.equals("update"))validate(action,seconds);
        if(operation.equals("receipt")){key=key(key);if(!Set.of("success","failed").contains(action))throw new IllegalArgumentException("模拟回执须为成功或失败");}
        note=note(note,Set.of("cancel","receipt").contains(operation));
        try(var c=open()){c.setAutoCommit(false);try {
            var actor=identity(c,actorId,true);var m=one(c,"SELECT * FROM control_command WHERE id=? FOR UPDATE",id);
            if(m==null)throw new IllegalArgumentException("指令不存在");
            if(HeatingService.installed(c)&&one(c,"SELECT command_id FROM alarm_heating_command WHERE command_id=?",id)!=null&&!operation.equals("receipt"))throw new IllegalStateException("低温关联指令保留启停证据，不支持改写或取消；请通过处置流程核对");
            if(operation.equals("receipt")&&key.equals(m.get("receipt_key"))){if(!action.equals(m.get("receipt_result"))||!note.equals(m.get("receipt_note")))throw new IllegalStateException("同一回执标识不能更换内容");c.commit();return result(id,true);}
            if(expire(c,m)){c.commit();throw new IllegalStateException("指令已超时，晚到回执不会改写结果");}
            if(number(m,"version")!=version)throw new IllegalStateException("记录已变化，请刷新后重试");
            String from=text(m,"state"),to=from;
            if(operation.equals("receipt")) {
                if(!from.equals("dispatched"))throw new IllegalStateException("仅等待回执的模拟指令可以接收回执");to=action;
                var currentTarget=target(c,number(m,"greenhouse_id"),number(m,"device_pk"));
                if(!Objects.equals(currentTarget.get("bound_at"),m.get("binding_time"))||!Objects.equals(currentTarget.get("control_purpose"),m.get("control_purpose")))throw new IllegalStateException("设备归属已变化，不能登记旧归属的成功或失败回执");
                update(c,"UPDATE control_command SET state=?,receipt_key=?,receipt_result=?,receipt_note=?,completed_at=?,updated_at=?,version=version+1 WHERE id=?",to,key,action,note,now(),now(),id);
            }else {
                if(!from.equals("pending"))throw new IllegalStateException("仅未下发指令可修改、取消或下发");
                if(operation.equals("cancel")){to="cancelled";update(c,"UPDATE control_command SET state=?,completed_at=?,updated_at=?,version=version+1 WHERE id=?",to,now(),now(),id);}
                else {
                    var t=target(c,number(m,"greenhouse_id"),number(m,"device_pk"));
                    if(!Objects.equals(t.get("bound_at"),m.get("binding_time"))||!Objects.equals(t.get("control_purpose"),m.get("control_purpose"))||!Objects.equals(t.get("device_code"),m.get("device_code")))throw new IllegalStateException("创建后设备绑定已变化，请取消并新建指令");
                    if(operation.equals("update"))update(c,"UPDATE control_command SET command_action=?,timeout_seconds=?,note=?,updated_at=?,version=version+1 WHERE id=?",action,seconds,note,now(),id);
                    else {to="dispatched";update(c,"UPDATE control_command SET state=?,dispatched_by=?,dispatched_name=?,dispatched_at=?,deadline_at=?,updated_at=?,version=version+1 WHERE id=?",to,actorId,actor.get("display_name"),now(),now().plusSeconds(number(m,"timeout_seconds")),now(),id);note="已确认模拟下发，尚未执行成功；无物理设备调用。";}
                }
            }
            history(c,id,operation,actor,from,to,note);c.commit();return result(id,false);
        }catch(SQLException|RuntimeException e){c.rollback();throw e;}}
    }
    private boolean expire(Connection c,Map<String,Object> m)throws SQLException {
        if(!text(m,"state").equals("dispatched")||((Timestamp)m.get("deadline_at")).toLocalDateTime().isAfter(now()))return false;
        long id=number(m,"id");update(c,"UPDATE control_command SET state='timeout',completed_at=?,updated_at=?,version=version+1 WHERE id=?",now(),now(),id);history(c,id,"timeout",null,"dispatched","timeout","超时未收到模拟回执；不代表设备成功或失败执行。");return true;
    }
    public int expireDue()throws SQLException {
        int n=0;try(var c=open()){c.setAutoCommit(false);try{for(var m:rows(c,"SELECT * FROM control_command WHERE state='dispatched' AND deadline_at<=? ORDER BY id LIMIT 100 FOR UPDATE",now()))if(expire(c,m))n++;c.commit();return n;}catch(SQLException|RuntimeException e){c.rollback();throw e;}}
    }
    public Map<String,Object> detail(long id)throws SQLException{try(var c=open()){c.setTransactionIsolation(Connection.TRANSACTION_REPEATABLE_READ);c.setReadOnly(true);c.setAutoCommit(false);try{var m=one(c,"SELECT * FROM control_command WHERE id=?",id);if(m==null)throw new IllegalArgumentException("指令不存在");m.remove("request_fingerprint");if(HeatingService.installed(c)){var link=one(c,"SELECT event_id,phase,sample_id trigger_sample_id FROM alarm_heating_command WHERE command_id=?",id);if(link!=null)m.putAll(link);}m.put("history",rows(c,"SELECT * FROM control_command_history WHERE command_id=? ORDER BY id",id));c.commit();return m;}catch(SQLException|RuntimeException e){c.rollback();throw e;}}}
}
