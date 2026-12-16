package greenhouse.control;

import greenhouse.alarm.*;
import java.nio.file.*;
import java.sql.*;
import java.time.*;
import java.util.*;
import static greenhouse.control.ControlDatabase.*;

/** 只创建独立验收库。模拟数据不写进正式库，测试结果不冒充四人联合验收。 */
public final class LowTemperatureIntegrationCheck {
    static int passed,second;static long admin,manager,worker;static LocalDateTime begin;
    static final JdbcSampleAlarmProcessor processor=new JdbcSampleAlarmProcessor();
    record World(long house,long sensor,long heater,long rule){}
    static void check(boolean ok,String name){if(!ok)throw new AssertionError(name);System.out.println("PASS "+(++passed)+" "+name);}
    interface Task{void run()throws Exception;}
    static void reject(Class<? extends Throwable> kind,Task run,String name)throws Exception{try{run.run();}catch(Exception e){if(!kind.isInstance(e))throw e;check(true,name);return;}throw new AssertionError("未拒绝："+name);}
    static void script(Connection c,Path file)throws Exception{
        String text=Files.readString(file).replace("\uFEFF","").replaceAll("(?m)^\\s*--.*$","");
        for(String part:text.split(";")){part=part.strip();if(part.isEmpty()||part.toUpperCase(Locale.ROOT).startsWith("USE "))continue;try(var s=c.createStatement()){s.execute(part);}}
    }
    static World world(String mode,String release)throws Exception{try(var c=open()){
        String tag=UUID.randomUUID().toString();
        long house=insert(c,"INSERT INTO greenhouse_file(greenhouse_code,name,location,area,length,width,manager_id,status) VALUES(?,?,'隔离模拟测试',100,10,10,?,'enabled')","HEAT-"+tag,"低温处置测试棚",admin);
        long sensor=insert(c,"INSERT INTO device_file(device_id,device_name,device_type) VALUES(?,?,'sensor')","TEMP-"+tag,"模拟温度传感器");
        long heater=insert(c,"INSERT INTO device_file(device_id,device_name,device_type) VALUES(?,?,'control')","HEATER-"+tag,"模拟加热设备");
        update(c,"INSERT INTO greenhouse_device_binding(device_pk,greenhouse_id,metric_type,unit,bound_at) VALUES(?,?,'air_temperature','℃',NOW())",sensor,house);
        update(c,"INSERT INTO greenhouse_device_binding(device_pk,greenhouse_id,metric_type,unit,control_purpose,bound_at) VALUES(?,?,'control','','heating',NOW())",heater,house);
        long rule=insert(c,"INSERT INTO threshold_rule(rule_name,greenhouse_id,metric_type,unit,lower_limit,upper_limit,enabled,created_by,updated_by) VALUES(?,?,'air_temperature','℃',10,30,1,?,?)","模拟温度10~30℃",house,admin,admin);
        HeatingService.configure(admin,rule,heater,mode,release,5,true);return new World(house,sensor,heater,rule);
    }}
    static long sample(World w,String value)throws Exception{try(var c=open()){c.setAutoCommit(false);
        long id=insert(c,"INSERT INTO environment_sample(sample_key,greenhouse_id,device_pk,metric_type,value,unit,sample_time,source) VALUES(?,?,?,'air_temperature',?,'℃',?,'simulated')","heating-test-"+UUID.randomUUID(),w.house,w.sensor,new java.math.BigDecimal(value),begin.plusSeconds(++second));
        AlarmSampleInbox.enqueue(c,id);c.commit();return id;
    }}
    static long low(World w)throws Exception {return processor.processCommittedSample(sample(w,"8")).eventId();}
    static Map<String,Object> heating(long id)throws Exception{return HeatingService.detail(id);}
    static long command(long event,String phase)throws Exception{try(var c=open()){return number(one(c,"SELECT command_id FROM alarm_heating_command WHERE event_id=? AND phase=?",event,phase),"command_id");}}
    static String state(long event)throws Exception{try(var c=open()){return text(one(c,"SELECT status FROM alarm_event WHERE id=?",event),"status");}}
    static long count(long event)throws Exception{try(var c=open()){return number(one(c,"SELECT COUNT(*) n FROM alarm_heating_command WHERE event_id=?",event),"n");}}
    static void receipt(long id,String result)throws Exception{ControlService s=new ControlService();long version=number(s.detail(id),"version");s.change(manager,id,version,"receipt",result,5,"receipt-"+id,"隔离测试模拟执行器"+result);}
    static void sql(String sql,Object... args)throws Exception{try(var c=open()){update(c,sql,args);}}
    public static void main(String[] args)throws Exception{
        if(args.length!=3||!args[0].matches("greenhouse_heating_review_[0-9_]+"))throw new IllegalArgumentException("独立新库名 私有配置 项目目录");
        System.setProperty("greenhouse.configFile",args[1]);System.setProperty("greenhouse.db.name","greenhouse_alarm_review_20261209_15");
        try(var c=open()){
            update(c,"CREATE DATABASE `"+args[0]+"` CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci");
            for(String table:List.of("todo_login_user","greenhouse_file","device_file","greenhouse_device_binding","threshold_rule","menu_tree")){
                update(c,"CREATE TABLE `"+args[0]+"`.`"+table+"` LIKE `"+table+"`");
                var cols=rows(c,"SELECT COLUMN_NAME FROM information_schema.COLUMNS WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME=? AND EXTRA NOT LIKE '%GENERATED%' ORDER BY ORDINAL_POSITION",table);
                String fields=String.join(",",cols.stream().map(m->"`"+m.get("COLUMN_NAME")+"`").toList());
                update(c,"INSERT INTO `"+args[0]+"`.`"+table+"` ("+fields+") SELECT "+fields+" FROM `"+table+"`");
            }
        }
        System.setProperty("greenhouse.db.name",args[0]);
        try(var c=open()){
            for(String file:List.of("21_environment_sample.sql","33_alarm_event.sql","37_control_command.sql","39_low_temperature_control.sql","39_low_temperature_control.sql"))script(c,Path.of(args[2],"sql",file));
            admin=number(one(c,"SELECT id FROM todo_login_user WHERE username='admin'"),"id");manager=number(one(c,"SELECT id FROM todo_login_user WHERE username='manager'"),"id");worker=number(one(c,"SELECT id FROM todo_login_user WHERE username='worker'"),"id");
        }
        check(true,"39迁移重复执行，不写入演示数据");processor.initialize();begin=LocalDateTime.now(ZONE).minusSeconds(60).withNano(0);sql("UPDATE alarm_runtime SET accept_from=?",begin.minusHours(1));
        World a=world("automatic","automatic");
        check(processor.processCommittedSample(sample(a,"10")).outcome()==SampleAlarmProcessor.Outcome.NORMAL,"等于下限正常");
        long e=low(a),start=command(e,"start");check(count(e)==1&&text(new ControlService().detail(start),"state").equals("dispatched"),"自动低温仅生成一次模拟启动，等待回执");
        long continued=sample(a,"7");processor.processCommittedSample(continued);processor.processCommittedSample(continued);HeatingService.reconcile();
        check(count(e)==1,"持续低温和同样本重试不重复启动");
        receipt(start,"success");HeatingService.reconcile();check(state(e).equals("pending")&&text(heating(e),"state").equals("heating"),"启动成功不解除仍异常的报警");
        long recovered=sample(a,"10");check(processor.processCommittedSample(recovered).outcome()==SampleAlarmProcessor.Outcome.RECOVERY_PENDING,"恢复样本只进入等待停止回执");HeatingService.reconcile();
        long stop=command(e,"stop");check(state(e).equals("pending")&&count(e)==2,"恢复后生成一次停止，未提前关闭");
        receipt(stop,"success");HeatingService.reconcile();check(state(e).equals("closed")&&number(heating(e),"recovery_sample_id")==recovered,"停止成功后自动解除，保留同一恢复样本");
        check(new ControlService().detail(start).get("event_id").toString().equals(Long.toString(e)),"指令详情反查同一事件");
        World b=world("manual","review");long eb=low(b);check(count(eb)==0,"人工模式只报警，不自动启动");
        reject(SecurityException.class,()->HeatingService.operate(worker,eb,"heat_start"),"普通用户伪造人工启动被服务端拒绝");
        HeatingService.operate(manager,eb,"heat_start");HeatingService.operate(manager,eb,"heat_start");check(count(eb)==1,"人工确认重复点击幂等");
        receipt(command(eb,"start"),"success");HeatingService.reconcile();
        reject(IllegalStateException.class,()->HeatingService.operate(admin,eb,"heat_release"),"环境仍异常不能复核解除");
        processor.processCommittedSample(sample(b,"20"));HeatingService.reconcile();receipt(command(eb,"stop"),"success");HeatingService.reconcile();
        check(state(eb).equals("pending")&&text(heating(eb),"state").equals("ready_to_close"),"人工复核模式在停止成功后仍等待确认");
        HeatingService.operate(manager,eb,"heat_release");check(state(eb).equals("closed")&&number(heating(eb),"reviewed_by")==manager,"有权限人员复核解除并留操作者");
        World f=world("automatic","automatic");long ef=low(f);receipt(command(ef,"start"),"failed");HeatingService.reconcile();check(state(ef).equals("pending")&&text(heating(ef),"state").equals("needs_attention"),"失败回执保留且不关闭报警");
        World timeout=world("automatic","automatic");long et=low(timeout),ct=command(et,"start");sql("UPDATE control_command SET deadline_at=DATE_SUB(NOW(),INTERVAL 1 SECOND) WHERE id=?",ct);new ControlService().expireDue();
        reject(IllegalStateException.class,()->receipt(ct,"success"),"超时后的晚到成功回执被拒绝");HeatingService.reconcile();check(state(et).equals("pending"),"超时报警仍保留");
        World u=world("manual","review");long eu=low(u);sql("DELETE FROM greenhouse_device_binding WHERE device_pk=?",u.heater);reject(IllegalStateException.class,()->HeatingService.operate(admin,eu,"heat_start"),"解绑后不能手动下发");check(count(eu)==0,"解绑未生成新归属控制");
        World stopFail=world("automatic","automatic");long es=low(stopFail);receipt(command(es,"start"),"success");processor.processCommittedSample(sample(stopFail,"20"));HeatingService.reconcile();receipt(command(es,"stop"),"failed");HeatingService.reconcile();check(!state(es).equals("closed"),"停止失败不得自动解除");
        World edit=world("automatic","review");long ee=low(edit);receipt(command(ee,"start"),"success");long rs=sample(edit,"20");processor.processCommittedSample(rs);HeatingService.reconcile();receipt(command(ee,"stop"),"success");HeatingService.reconcile();sql("UPDATE environment_sample SET is_deleted=1 WHERE id=?",rs);reject(IllegalStateException.class,()->HeatingService.operate(admin,ee,"heat_release"),"删除恢复依据后不能复核解除");
        World again=world("automatic","automatic");long ea=low(again);receipt(command(ea,"start"),"success");processor.processCommittedSample(sample(again,"20"));HeatingService.reconcile();processor.processCommittedSample(sample(again,"7"));receipt(command(ea,"stop"),"success");HeatingService.reconcile();check(!state(ea).equals("closed")&&count(ea)==2,"停止过程中再次异常不误解除、不重复启动");
        reject(SecurityException.class,()->HeatingService.configure(worker,a.rule,a.heater,"automatic","automatic",5,true),"普通用户不能改低温配置");
        System.out.println("TOTAL "+passed+" passed; independent database="+args[0]);
    }
}
