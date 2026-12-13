package greenhouse.control;

import java.nio.file.*;
import java.sql.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicReference;
import static greenhouse.control.ControlDatabase.*;

/** Runs ONLY in an existing disposable alarm review database. No physical execution. */
public final class ControlIntegrationCheck {
    static List<String> checks=new ArrayList<>();static long admin,manager,worker,house,device;
    static class Time extends Clock {AtomicReference<Instant> at=new AtomicReference<>(Instant.now());public ZoneId getZone(){return ZONE;}public Clock withZone(ZoneId z){return this;}public Instant instant(){return at.get();}void advance(int seconds){at.updateAndGet(x->x.plusSeconds(seconds));}}
    interface Task{void run()throws Exception;}
    static void check(boolean v,String n){if(!v)throw new AssertionError(n);checks.add(n);System.out.println("PASS "+n);}
    static void reject(Class<? extends Throwable> kind,Task task,String n)throws Exception{try{task.run();}catch(Exception e){if(!kind.isInstance(e))throw e;check(true,n);return;}throw new AssertionError(n);}
    static long id(Map<String,Object> r){return Long.parseLong(r.get("id").toString());}
    static void script(Connection c,String file)throws Exception{String text=Files.readString(Path.of(file)).replaceAll("(?m)^\\s*--.*$","");for(String sql:text.split(";"))if(!sql.isBlank())try(var s=c.createStatement()){s.execute(sql);}}
    public static void main(String[] args)throws Exception {
        if(args.length<4||!args[0].matches("greenhouse_alarm_review_[0-9_]+"))throw new IllegalArgumentException("reviewDb privateConfig migration37 resultFile");
        System.setProperty("greenhouse.db.name",args[0]);System.setProperty("greenhouse.configFile",args[1]);
        try(var c=open()) {
            for(String[] column:new String[][]{{"bound_at","DATETIME NULL"},{"control_purpose","VARCHAR(32) NULL"}})if(one(c,"SELECT COLUMN_NAME FROM information_schema.COLUMNS WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='greenhouse_device_binding' AND COLUMN_NAME=?",column[0])==null)update(c,"ALTER TABLE greenhouse_device_binding ADD COLUMN "+column[0]+" "+column[1]);
            script(c,args[2]);script(c,args[2]);
            admin=number(one(c,"SELECT id FROM todo_login_user WHERE username='admin'"),"id");manager=number(one(c,"SELECT id FROM todo_login_user WHERE username='manager'"),"id");worker=number(one(c,"SELECT id FROM todo_login_user WHERE username='worker'"),"id");
            String key=UUID.randomUUID().toString();house=insert(c,"INSERT INTO greenhouse_file(greenhouse_code,name,location,area,length,width,manager_id,status) VALUES(?,?,'QA',100,10,10,?,'enabled')","CONTROL-QA-"+key,"控制闭环测试棚",admin);
            device=insert(c,"INSERT INTO device_file(device_id,device_name,device_type) VALUES(?,?,'control')","CONTROL-QA-"+key,"模拟通风设备");update(c,"INSERT INTO greenhouse_device_binding(device_pk,greenhouse_id,metric_type,unit,control_purpose,bound_at) VALUES(?,?,'control','','ventilation',NOW())",device,house);
        }
        Time time=new Time();ControlService s=new ControlService(time);
        reject(SecurityException.class,()->s.create(worker,house,device,"on",60,"worker-test",""),"worker cannot create control");
        reject(IllegalArgumentException.class,()->s.create(manager,house,device,"arbitrary",60,"invalid-test",""),"unlisted device action rejected");
        long first=id(s.create(manager,house,device,"on",60,"create-first","<script>bad()</script>"));check(s.create(manager,house,device,"on",60,"create-first","<script>bad()</script>").get("duplicate").equals(true),"same request reuses command");
        reject(IllegalStateException.class,()->s.create(manager,house,device,"off",60,"create-first",""),"same request different payload rejected");
        reject(IllegalStateException.class,()->s.create(admin,house,device,"off",60,"create-second",""),"one active command per device");
        s.change(manager,first,1,"update","off",30,null,"更正动作");reject(IllegalStateException.class,()->s.change(manager,first,1,"dispatch",null,60,null,""),"optimistic version prevents stale dispatch");
        s.change(manager,first,2,"dispatch",null,60,null,"");var detail=s.detail(first);check(text(detail,"state").equals("dispatched")&&detail.get("completed_at")==null,"dispatch is waiting for receipt, never success");
        reject(IllegalStateException.class,()->s.change(manager,first,3,"update","on",30,null,""),"cannot edit a dispatched command");
        reject(SecurityException.class,()->s.change(worker,first,3,"receipt","success",60,"receipt-first","模拟"),"worker cannot forge receipt");
        s.change(admin,first,3,"receipt","success",60,"receipt-first","明确模拟成功");check(text(s.detail(first),"state").equals("success"),"simulated success completes command");
        check(s.change(admin,first,3,"receipt","success",60,"receipt-first","明确模拟成功").get("duplicate").equals(true),"duplicate receipt is idempotent even after state change");
        reject(IllegalStateException.class,()->s.change(admin,first,4,"receipt","failed",60,"receipt-first","冲突"),"receipt key payload mismatch rejected");
        long failed=id(s.create(manager,house,device,"on",60,"create-failed","失败验证"));s.change(manager,failed,1,"dispatch",null,60,null,"");s.change(manager,failed,2,"receipt","failed",60,"receipt-failed","模拟执行器拒绝");check(text(s.detail(failed),"state").equals("failed"),"explicit failed receipt retained");
        long timeout=id(s.create(manager,house,device,"off",5,"create-timeout","超时验证"));s.change(manager,timeout,1,"dispatch",null,60,null,"");time.advance(5);check(s.expireDue()==1&&s.expireDue()==0,"durable deadline expires once at boundary");
        reject(IllegalStateException.class,()->s.change(manager,timeout,3,"receipt","success",60,"receipt-late","晚到"),"late success cannot rewrite timeout");
        long cancel=id(s.create(manager,house,device,"on",60,"create-cancel","取消验证"));s.change(manager,cancel,1,"cancel",null,60,null,"取消测试指令");check(text(s.detail(cancel),"state").equals("cancelled"),"cancellation preserves history");
        long rebound=id(s.create(manager,house,device,"on",60,"create-rebound","归属验证"));try(var c=open()){update(c,"UPDATE greenhouse_device_binding SET control_purpose='cooling' WHERE device_pk=?",device);}
        reject(IllegalStateException.class,()->s.change(manager,rebound,1,"dispatch",null,60,null,""),"changed binding invalidates pending dispatch");s.change(manager,rebound,1,"cancel",null,60,null,"归属变化取消");
        try(var c=open()){update(c,"UPDATE greenhouse_file SET status='disabled' WHERE id=?",house);}
        reject(IllegalStateException.class,()->s.create(manager,house,device,"on",60,"create-disabled",""),"disabled house cannot receive a new command");
        check(text(s.detail(first),"control_purpose").equals("ventilation"),"history retains original purpose after archive changes");
        try(var c=open()){update(c,"UPDATE greenhouse_file SET status='enabled' WHERE id=?",house);}
        ExecutorService pool=Executors.newFixedThreadPool(2);try {var futures=pool.invokeAll(List.<Callable<Boolean>>of(()->{try{s.create(manager,house,device,"on",60,"concurrent-one","");return true;}catch(SQLException|IllegalStateException e){return false;}},()->{try{s.create(admin,house,device,"off",60,"concurrent-two","");return true;}catch(SQLException|IllegalStateException e){return false;}}));int won=0;for(var f:futures)if(f.get())won++;check(won==1,"concurrent issuers create only one active command");}finally{pool.shutdownNow();}
        try(var c=open()){var m=one(c,"SELECT * FROM control_command WHERE device_pk=? AND active_slot=1",device);s.change(admin,number(m,"id"),number(m,"version"),"cancel",null,60,null,"并发验证结束");}
        var history=(List<?>)s.detail(first).get("history");check(history.size()==4,"create edit dispatch receipt append exactly four history entries");
        Files.writeString(Path.of(args[3]),String.join("\n",checks));Files.writeString(Path.of(args[3]).resolveSibling("control-fixture.json"),"{\"house\":"+house+",\"device\":"+device+",\"success\":"+first+",\"failed\":"+failed+",\"timeout\":"+timeout+"}");
        System.out.println("Control integration checks: "+checks.size());
    }
}
