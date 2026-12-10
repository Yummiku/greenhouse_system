package greenhouse.work;

import static greenhouse.work.WorkTaskServlet.*;

import device.dao.Db;
import greenhouse.greenhouse.CsrfGuard;
import greenhouse.message.service.MessageNotifier;
import jakarta.servlet.annotation.WebServlet;
import jakarta.servlet.http.*;
import org.json.*;
import java.io.IOException;
import java.sql.*;
import java.security.NoSuchAlgorithmException;
import java.util.*;

@WebServlet({"/api/work-feedback", "/api/mini/work-feedback"})
public class WorkFeedbackServlet extends HttpServlet {
    private static final String SELECT = """
        SELECT f.*,u.username author,h.username handler FROM greenhouse_work_feedback f
        JOIN todo_login_user u ON u.id=f.author_id LEFT JOIN todo_login_user h ON h.id=f.handler_id
        """;

    @Override protected void doGet(HttpServletRequest q,HttpServletResponse r) throws IOException { handle(q,r,false); }
    @Override protected void doPost(HttpServletRequest q,HttpServletResponse r) throws IOException { handle(q,r,true); }

    private void handle(HttpServletRequest q,HttpServletResponse r,boolean write) throws IOException {
        q.setCharacterEncoding("UTF-8");
        r.setContentType("application/json;charset=UTF-8");
        r.setHeader("Cache-Control","no-store");
        try (Connection db = new Db("greenhouse_system").getConnection()) {
            boolean mini=q.getServletPath().equals("/api/mini/work-feedback");
            Actor actor;
            if (mini) {
                actor=MiniWorkNoticeServlet.boundReader(db,q);
            } else {
                HttpSession session=q.getSession(false);
                if (session==null || !(session.getAttribute("loginUser") instanceof Map<?,?> user))
                    throw new Problem(401,"请登录");
                actor=new Actor(Long.parseLong(user.get("id").toString()),Integer.parseInt(user.get("roleId").toString()));
                if (actor.role()<1 || actor.role()>3) throw new Problem(403,"无权访问");
                if (write && !CsrfGuard.valid(q)) throw new Problem(403,"页面验证失效，请刷新");
            }
            String action=parameter(q,"action");
            Object result;
            if (write) result=mutate(db,actor,q,action);
            else if (action.equals("context") && !mini) result=new JSONObject().put("actorId",actor.id())
                    .put("manages",actor.manages()).put("csrf_token",CsrfGuard.token(q.getSession(false)));
            else if (action.equals("detail")) {
                JSONArray items=rows(db,SELECT+" WHERE f.id=?"+(actor.manages()?"":" AND f.author_id=?"),
                    actor.manages()?new Object[]{number(q,"id",1)}:new Object[]{number(q,"id",1),actor.id()});
                if (items.length()==0) throw new Problem(404,"反馈不存在或无权限");
                result=items.getJSONObject(0);
            } else if (action.equals("list") || action.equals("report")) result=list(db,actor,q,action.equals("list"));
            else throw new Problem(405,"不支持的操作");
            reply(r,200,"成功",result);
        } catch (Problem e) { reply(r,e.status,e.getMessage(),null); }
        catch (IllegalArgumentException e) { reply(r,400,"请求参数无效",null); }
        catch (SQLException | JSONException | NoSuchAlgorithmException e) {
            log("建议反馈操作失败",e);
            reply(r,500,"建议反馈读取或保存失败，请检查数据库升级",null);
        }
    }

    private JSONObject list(Connection db,Actor actor,HttpServletRequest q,boolean paged) throws SQLException,JSONException {
        String where=" WHERE 1=1";
        List<Object> args=new ArrayList<>();
        if (!actor.manages() || parameter(q,"scope").equals("mine")) {
            where+=" AND f.author_id=?";
            args.add(actor.id());
        }
        String keyword=parameter(q,"keyword"),status=parameter(q,"status");
        if (!keyword.isEmpty()) {
            where+=" AND (LOCATE(?,f.title)>0 OR LOCATE(?,f.body)>0)";
            args.add(keyword);
            args.add(keyword);
        }
        if (!status.isEmpty()) {
            if (!Set.of("pending","replied","withdrawn").contains(status)) throw new Problem(400,"状态无效");
            where+=" AND f.status=?";
            args.add(status);
        }
        JSONObject summary=summary(db,where,args.toArray());
        String order=parameter(q,"sort").equals("oldest")?" ASC":" DESC";
        String sql=SELECT+where+" ORDER BY f.created_at"+order+",f.id"+order;
        if (paged) {
            long page=parameter(q,"page").isEmpty()?1:number(q,"page",1);
            if(page>Integer.MAX_VALUE) throw new Problem(400,"页码无效");
            sql+=" LIMIT 10 OFFSET ?";
            args.add((page-1)*10);
        }
        return new JSONObject().put("summary",summary).put("items",rows(db,sql,args.toArray()));
    }

    static JSONObject summary(Connection db,String where,Object... args) throws SQLException,JSONException {
        JSONObject counts=rows(db,"""
            SELECT COUNT(*) total,COUNT(CASE WHEN f.status='replied' THEN 1 END) replied,
            COUNT(CASE WHEN f.status='withdrawn' THEN 1 END) withdrawn FROM greenhouse_work_feedback f
            """+where,args).getJSONObject(0);
        long active=counts.getLong("total")-counts.getLong("withdrawn");
        return counts.put("processing_rate",active==0?JSONObject.NULL:100.0*counts.getLong("replied")/active);
    }

    private JSONObject mutate(Connection db,Actor actor,HttpServletRequest q,String action) throws SQLException,JSONException {
        if (action.equals("create")) {
            update(db,"INSERT INTO greenhouse_work_feedback(author_id,title,body) VALUES(?,?,?)",
                actor.id(),required(q,"title","标题",100),required(q,"body","内容",3000));
            return rows(db,"SELECT LAST_INSERT_ID() id").getJSONObject(0);
        }
        if (!Set.of("edit","withdraw","reply").contains(action)) throw new Problem(405,"不支持的操作");
        boolean replying=action.equals("reply");
        if (replying && !actor.manages()) throw new Problem(403,"需要管理员权限");
        long id=number(q,"id",1),version=number(q,"version",0);
        long author;
        db.setAutoCommit(false);
        try {
            JSONArray records=rows(db,"SELECT author_id,status,version FROM greenhouse_work_feedback WHERE id=? FOR UPDATE",id);
            if(records.length()==0) throw new Problem(404,"反馈不存在");
            JSONObject row=records.getJSONObject(0);
            author=row.getLong("author_id");
            if(!replying && actor.id()!=author) throw new Problem(403,"仅提交人可操作");
            if(!row.getString("status").equals("pending") || version!=row.getLong("version"))
                throw new Problem(409,"反馈已变更，请刷新");
            switch(action) {
                case "reply" -> update(db,"UPDATE greenhouse_work_feedback SET status='replied',reply_text=?,handler_id=?,replied_at=NOW(),version=version+1 WHERE id=?",
                    required(q,"reply_text","回复",3000),actor.id(),id);
                case "edit" -> update(db,"UPDATE greenhouse_work_feedback SET title=?,body=?,version=version+1 WHERE id=?",
                    required(q,"title","标题",100),required(q,"body","内容",3000),id);
                case "withdraw" -> update(db,"UPDATE greenhouse_work_feedback SET status='withdrawn',version=version+1 WHERE id=?",id);
            }
            db.commit();
        } catch (SQLException | JSONException | RuntimeException e) { db.rollback(); throw e; }
        JSONObject result=new JSONObject().put("id",id);
        if (replying && actor.id()!=author) {
            try {
                long message=MessageNotifier.notify(Math.toIntExact(actor.id()),Math.toIntExact(author),"建议反馈 #"+id+" 已回复",
                    "请在建议反馈详情查看管理员的处理结果。",MessageNotifier.TYPE_NOTICE);
                return result.put("message_id",message).put("reminder_status","sent");
            } catch (SQLException | IllegalArgumentException | ArithmeticException e) {
                log("反馈 #"+id+" 已保存，回复提醒失败",e);
                return result.put("reminder_status","failed");
            }
        }
        return result.put("reminder_status","skipped");
    }
}
