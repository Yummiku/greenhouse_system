package greenhouse.control;

import greenhouse.greenhouse.CsrfGuard;
import greenhouse.log.service.OperationLogger;
import jakarta.servlet.annotation.WebServlet;
import jakarta.servlet.http.*;
import java.io.IOException;
import java.sql.*;
import java.util.*;
import org.json.*;
import static greenhouse.control.ControlDatabase.*;

@WebServlet("/api/control")
public final class ControlServlet extends HttpServlet {
    private static final Set<String> WRITES=Set.of("create","update","cancel","dispatch","receipt","heat_config","heat_start","heat_release");
    @Override protected void doGet(HttpServletRequest q,HttpServletResponse p)throws IOException{run(q,p);}
    @Override protected void doPost(HttpServletRequest q,HttpServletResponse p)throws IOException{run(q,p);}
    public static Object read(HttpServletRequest q,String action)throws SQLException{
        if(action.equals("heating"))return HeatingService.detail(positive(q.getParameter("event_id")));
        if(action.equals("heat_configs"))return HeatingService.configs();
        return ControlQueries.read(q,action);
    }
    private void run(HttpServletRequest q,HttpServletResponse p)throws IOException {
        q.setCharacterEncoding("UTF-8");p.setContentType("application/json;charset=UTF-8");p.setHeader("Cache-Control","no-store");
        var session=q.getSession(false);Object value=session==null?null:session.getAttribute("loginUser");
        if(!(value instanceof Map<?,?> actor)){reply(p,401,"请先登录",null);return;}
        String action=Objects.toString(q.getParameter("action"),"list");boolean write=WRITES.contains(action);
        try {
            try(var c=open()){ControlService.identity(c,positive(String.valueOf(actor.get("id"))),write);}
            if(!q.getMethod().equals(write?"POST":"GET")){reply(p,405,write?"维护请使用POST":"查询请使用GET",null);return;}
            if(write&&!CsrfGuard.valid(q))throw new SecurityException("操作令牌失效，请刷新后重试");
            if(write) {
                long actorId=positive(String.valueOf(actor.get("id")));ControlService service=new ControlService();Map<String,Object> result;
                int seconds=60;try{if(q.getParameter("timeout_seconds")!=null)seconds=Integer.parseInt(q.getParameter("timeout_seconds"));}catch(NumberFormatException e){throw new IllegalArgumentException("超时秒数无效");}
                if(action.equals("heat_config")) {
                    HeatingService.configure(actorId,positive(q.getParameter("rule_id")),positive(q.getParameter("device_pk")),q.getParameter("disposition_mode"),q.getParameter("release_mode"),seconds,!"0".equals(q.getParameter("enabled")));
                    result=Map.of("id",q.getParameter("rule_id"),"duplicate",false);
                }else if(action.equals("heat_start")||action.equals("heat_release")) {
                    if(!"yes".equals(q.getParameter("confirmed")))throw new IllegalArgumentException("请明确确认本次模拟处置");
                    result=HeatingService.operate(actorId,positive(q.getParameter("event_id")),action);
                }else if(action.equals("create")) {
                    if(!"simulated".equals(q.getParameter("execution_mode")))throw new IllegalArgumentException("当前无真实执行器，仅支持明确标识的模拟指令");
                    result=service.create(actorId,positive(q.getParameter("greenhouse_id")),positive(q.getParameter("device_pk")),q.getParameter("command_action"),seconds,q.getParameter("requestKey"),q.getParameter("note"));
                }else result=service.change(actorId,positive(q.getParameter("id")),positive(q.getParameter("version")),action,q.getParameter(action.equals("receipt")?"receipt_result":"command_action"),seconds,q.getParameter("requestKey"),q.getParameter("note"));
                if(!Boolean.TRUE.equals(result.get("duplicate")))OperationLogger.success(actor,"控制指令",action,String.valueOf(result.get("id")),"模拟控制指令","业务已提交；模拟模式，无真实设备下发");
                reply(p,200,"已处理（模拟控制）",result);
            }else reply(p,200,"读取成功",read(q,action));
        }catch(SecurityException e){if(write)OperationLogger.denied(actor,"控制指令",action,Objects.toString(q.getParameter("id"),""),"无权限或令牌失效");reply(p,403,e.getMessage(),null);}
        catch(IllegalArgumentException e){if(write)OperationLogger.failed(actor,"控制指令",action,"","invalid_argument","参数校验失败");reply(p,400,e.getMessage(),null);}
        catch(IllegalStateException|SQLIntegrityConstraintViolationException e){if(write)OperationLogger.failed(actor,"控制指令",action,"","state_conflict","状态或幂等冲突");reply(p,409,e instanceof IllegalStateException?e.getMessage():"并发指令冲突，请刷新后重试",null);}
        catch(SQLException e){getServletContext().log("Control API unavailable; verify migration 37");if(write)OperationLogger.failed(actor,"控制指令",action,"","database_unavailable","数据库不可用");reply(p,503,"控制服务不可用，请检查37迁移和数据库",null);}
    }
    private static Object json(Object value)throws JSONException{if(value==null)return JSONObject.NULL;if(value instanceof Timestamp||value instanceof java.math.BigDecimal||value instanceof Long)return value.toString();if(value instanceof Map<?,?> m){JSONObject o=new JSONObject();for(var e:m.entrySet())o.put(String.valueOf(e.getKey()),json(e.getValue()));return o;}if(value instanceof Iterable<?> a){JSONArray o=new JSONArray();for(var v:a)o.put(json(v));return o;}return value;}
    private static void reply(HttpServletResponse p,int status,String message,Object data)throws IOException{p.setStatus(status);try{p.getWriter().write(new JSONObject().put("result_code",status<400?0:status).put("result_msg",message).put("data",json(data)).toString());}catch(JSONException e){throw new IOException("生成控制响应失败",e);}}
}
