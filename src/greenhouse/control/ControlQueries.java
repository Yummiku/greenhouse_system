package greenhouse.control;

import jakarta.servlet.http.HttpServletRequest;
import java.sql.*;
import java.time.*;
import java.math.*;
import java.util.*;
import static greenhouse.control.ControlDatabase.*;

final class ControlQueries {
    static final Set<String> STATES=Set.of("pending","dispatched","success","failed","timeout","cancelled");
    static Object read(HttpServletRequest q,String action)throws SQLException {
        if(action.equals("detail"))return new ControlService().detail(positive(q.getParameter("id")));
        try(var c=open()){c.setTransactionIsolation(Connection.TRANSACTION_REPEATABLE_READ);c.setReadOnly(true);c.setAutoCommit(false);try {
            if(action.equals("options")) {
                var options=rows(c,"SELECT g.id greenhouse_id,g.greenhouse_code,g.name greenhouse_name,d.id device_pk,d.device_id device_code,d.device_name,b.control_purpose FROM greenhouse_device_binding b JOIN greenhouse_file g ON g.id=b.greenhouse_id JOIN device_file d ON d.id=b.device_pk WHERE g.is_deleted=0 AND g.status='enabled' AND d.device_type='control' AND b.metric_type='control' AND b.control_purpose IN ('ventilation','cooling','irrigation','heating') ORDER BY g.name,d.id");c.commit();return options;
            }
            if(!Set.of("list","stats","report").contains(action))throw new IllegalArgumentException("不支持的查询");
            StringBuilder where=new StringBuilder(" WHERE 1=1");List<Object> args=new ArrayList<>();
            for(String field:List.of("greenhouse_id","device_pk")){String v=q.getParameter(field);if(v!=null&&!v.isBlank()){where.append(" AND ").append(field).append("=?");args.add(positive(v));}}
            String state=q.getParameter("state");if(state!=null&&!state.isBlank()){if(!STATES.contains(state))throw new IllegalArgumentException("状态无效");where.append(" AND state=?");args.add(state);}
            String source=q.getParameter("source");if(source!=null&&!source.isBlank()){if(!Set.of("manual","automatic").contains(source))throw new IllegalArgumentException("指令来源无效");where.append(" AND source=?");args.add(source);}
            try {
                String a=q.getParameter("start"),b=q.getParameter("end");LocalDate start=a==null||a.isBlank()?null:LocalDate.parse(a),end=b==null||b.isBlank()?null:LocalDate.parse(b);
                if(start!=null&&end!=null&&start.isAfter(end))throw new IllegalArgumentException("起日不能晚于止日");
                if(start!=null){where.append(" AND created_at>=?");args.add(start.atStartOfDay());}if(end!=null){where.append(" AND created_at<?");args.add(end.plusDays(1).atStartOfDay());}
            }catch(DateTimeException e){throw new IllegalArgumentException("日期格式无效");}
            var stats=one(c,"SELECT COUNT(*) total,COALESCE(SUM(state='pending'),0) pending,COALESCE(SUM(state='dispatched'),0) dispatched,COALESCE(SUM(state='success'),0) success,COALESCE(SUM(state='failed'),0) failed,COALESCE(SUM(state='timeout'),0) timeout,COALESCE(SUM(state='cancelled'),0) cancelled FROM control_command"+where,args.toArray());
            long completed=number(stats,"success")+number(stats,"failed")+number(stats,"timeout");stats.put("completed",completed);stats.put("success_rate",completed==0?null:BigDecimal.valueOf(number(stats,"success")).divide(BigDecimal.valueOf(completed),6,RoundingMode.HALF_UP));
            stats.put("time_basis","指令创建时间 Asia/Shanghai，起日含、止日含");stats.put("scope","所有有效登录角色只读全项目指令；role 1/2维护，role 3只读");stats.put("mode","simulated");stats.put("success_rate_basis","成功 / (成功+失败+超时)，不含待执行、待回执、取消");stats.put("read_at",LocalDateTime.now(ZONE).withNano(0).toString());
            Object result=stats;
            if(!action.equals("stats")) {
                String sort=Objects.toString(q.getParameter("sort"),"created_at"),dir=Objects.toString(q.getParameter("dir"),"desc").toLowerCase(Locale.ROOT);
                if(!Set.of("created_at","state","device_code","dispatched_at","id").contains(sort)||!Set.of("asc","desc").contains(dir))throw new IllegalArgumentException("排序参数无效");
                long total=number(stats,"total");int size=10,page=1;
                try{if(q.getParameter("size")!=null)size=Integer.parseInt(q.getParameter("size"));if(q.getParameter("page")!=null)page=Integer.parseInt(q.getParameter("page"));}catch(NumberFormatException e){throw new IllegalArgumentException("分页参数无效");}
                if(!Set.of(10,20,50).contains(size)||page<1||page>1000000)throw new IllegalArgumentException("分页参数无效");page=(int)Math.min(page,Math.max(1,(total+size-1)/size));
                // Refuse partial exports rather than silently truncate a report.
                if(action.equals("report")&&total>20000)throw new IllegalArgumentException("报表超过20000条，请缩小日期范围");
                String sql="SELECT id,greenhouse_id,greenhouse_code,greenhouse_name,device_pk,device_code,device_name,control_purpose,command_action,source,execution_mode,state,operator_name,dispatched_name,dispatched_at,deadline_at,completed_at,receipt_result,receipt_note,note,timeout_seconds,version,created_at FROM control_command"+where+" ORDER BY "+sort+" "+dir+",id "+dir;
                if(!action.equals("report")){sql+=" LIMIT ? OFFSET ?";args.add(size);args.add((page-1)*size);}
                result=Map.of("items",rows(c,sql,args.toArray()),"total",total,"page",page,"size",size,"stats",stats);
            }
            c.commit();return result;
        }catch(SQLException|RuntimeException e){c.rollback();throw e;}}
    }
}
