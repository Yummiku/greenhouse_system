package greenhouse.work;

import static greenhouse.work.WorkTaskServlet.*;

import device.dao.Db;
import greenhouse.greenhouse.CsrfGuard;
import jakarta.servlet.annotation.WebServlet;
import jakarta.servlet.http.*;
import org.json.*;

import java.io.IOException;
import java.sql.*;
import java.time.*;
import java.util.*;

@WebServlet("/api/work-notices")
public class WorkNoticeServlet extends HttpServlet {
    private static final Set<String> WRITES = Set.of("create", "edit", "publish", "withdraw", "delete");
    private static final Set<String> READS = Set.of("context", "list", "detail", "report");
    private static final String SELECT = """
        SELECT n.id,n.title,n.status,n.creator_id,n.publisher_id,n.published_at,n.updated_at,
            n.version, u.display_name publisher
        """;
    private static final String FROM = """
        FROM greenhouse_work_notice n LEFT JOIN todo_login_user u ON u.id=n.publisher_id
        WHERE n.deleted_at IS NULL
        """;

    @Override protected void doGet(HttpServletRequest request, HttpServletResponse response) throws IOException {
        handle(request, response, false);
    }

    @Override protected void doPost(HttpServletRequest request, HttpServletResponse response) throws IOException {
        handle(request, response, true);
    }

    private void handle(HttpServletRequest request, HttpServletResponse response, boolean write) throws IOException {
        request.setCharacterEncoding("UTF-8");
        response.setContentType("application/json;charset=UTF-8");
        response.setHeader("Cache-Control", "no-store");
        try {
            HttpSession session = request.getSession(false);
            if (session == null || !(session.getAttribute("loginUser") instanceof Map<?, ?> user)) {
                throw new Problem(401, "请先登录");
            }
            Actor actor = new Actor(Long.parseLong(String.valueOf(user.get("id"))),
                Integer.parseInt(String.valueOf(user.get("roleId"))));
            if (actor.role() < 1 || actor.role() > 3) throw new Problem(403, "无权限");
            String action = parameter(request, "action");
            if (!(write ? WRITES : READS).contains(action)) throw new Problem(405, "不支持的操作");
            if (write && (!actor.manages() || !CsrfGuard.valid(request))) throw new Problem(403, "无权操作或页面验证失效");
            try (Connection db = new Db("greenhouse_system").getConnection()) {
                Object data = write ? mutate(db, actor, action, request) : read(db, actor, action, request, session);
                reply(response, 200, "成功", data);
            }
        } catch (Problem failure) {
            reply(response, failure.status, failure.getMessage(), null);
        } catch (IllegalArgumentException | DateTimeException failure) {
            reply(response, 400, "请求参数无效", null);
        } catch (SQLException | JSONException failure) {
            log("公告操作失败", failure);
            reply(response, 500, "公告操作失败，请检查数据库配置和升级脚本", null);
        }
    }

    static String visibility(Actor actor, List<Object> values) {
        if (actor.role() == 1) return "";
        if (actor.role() == 3) return " AND n.status='published'";
        values.add(actor.id());
        return " AND (n.status='published' OR n.creator_id=?)";
    }

    private Object read(Connection db, Actor actor, String action, HttpServletRequest q, HttpSession session)
            throws SQLException, JSONException {
        if (action.equals("context")) {
            return new JSONObject().put("actorId", actor.id()).put("role", actor.role())
                .put("csrf_token", CsrfGuard.token(session));
        }
        return readItems(db, actor, action, q);
    }

    static JSONObject readItems(Connection db, Actor actor, String action, HttpServletRequest q)
            throws SQLException, JSONException {
        List<Object> args = new ArrayList<>();
        String where = visibility(actor, args);
        if (action.equals("detail")) {
            args.add(number(q, "id", 1));
            JSONArray items = rows(db, SELECT + ",n.body,n.publish_count,n.previous_published_at " + FROM
                + where + " AND n.id=?", args.toArray());
            if (items.length() == 0) throw new Problem(404, "公告不存在或无权阅读");
            return items.getJSONObject(0);
        }
        String keyword = parameter(q, "keyword");
        if (!keyword.isEmpty()) {
            where += " AND LOCATE(?,n.title)>0";
            args.add(keyword);
        }
        String status = parameter(q, "status");
        if (actor.manages() && !status.isEmpty()) {
            if (!Set.of("draft", "published", "withdrawn").contains(status)) throw new Problem(400, "状态无效");
            where += " AND n.status=?";
            args.add(status);
        }
        String publisher = parameter(q, "publisher");
        if (actor.manages() && !publisher.isEmpty()) {
            where += " AND LOCATE(?,u.display_name)>0";
            args.add(publisher);
        }
        String from = parameter(q, "date_from"), to = parameter(q, "date_to");
        if (!from.isEmpty()) {
            where += " AND n.published_at>=?";
            args.add(LocalDate.parse(from).atStartOfDay());
        }
        if (!to.isEmpty()) {
            if (!from.isEmpty() && LocalDate.parse(to).isBefore(LocalDate.parse(from))) {
                throw new Problem(400, "发布日期范围无效");
            }
            where += " AND n.published_at<?";
            args.add(LocalDate.parse(to).plusDays(1).atStartOfDay());
        }
        JSONObject summary = rows(db, """
            SELECT COUNT(*) total, COUNT(CASE WHEN n.status='draft' THEN 1 END) draft,
            COUNT(CASE WHEN n.status='published' THEN 1 END) published,
            COUNT(CASE WHEN n.status='withdrawn' THEN 1 END) withdrawn
            """ + FROM + where, args.toArray()).getJSONObject(0);
        String direction = "oldest".equals(parameter(q, "sort")) ? " ASC" : " DESC";
        String sql = SELECT + FROM + where + " ORDER BY COALESCE(n.published_at,n.updated_at)"
            + direction + ",n.id" + direction;
        if (action.equals("list")) {
            long page = parameter(q, "page").isEmpty() ? 1 : number(q, "page", 1);
            if (page > Integer.MAX_VALUE) throw new Problem(400, "页码无效");
            sql += " LIMIT 10 OFFSET ?";
            args.add((page - 1) * 10);
        }
        return new JSONObject().put("summary", summary).put("items", rows(db, sql, args.toArray()));
    }

    private Object mutate(Connection db, Actor actor, String action, HttpServletRequest q)
            throws SQLException, JSONException {
        if (action.equals("create")) {
            update(db, "INSERT INTO greenhouse_work_notice(title,body,creator_id) VALUES(?,?,?)",
                required(q, "title", "标题", 100), required(q, "body", "正文", 5000), actor.id());
            return null;
        }
        long id = number(q, "id", 1), version = number(q, "version", 0);
        db.setAutoCommit(false);
        try {
            JSONArray notices = rows(db, """
                SELECT status,creator_id,version FROM greenhouse_work_notice
                WHERE id=? AND deleted_at IS NULL FOR UPDATE
                """, id);
            if (notices.length() != 1) throw new Problem(404, "公告不存在或已删除");
            JSONObject notice = notices.getJSONObject(0);
            if (!actor.manages(notice.getLong("creator_id"))) throw new Problem(403, "无权维护此公告");
            if (version != notice.getLong("version")) throw new Problem(409, "公告已改变，请刷新");
            boolean published = notice.getString("status").equals("published");
            if (published != action.equals("withdraw")) throw new Problem(409, "当前状态不允许此操作");
            switch (action) {
                case "edit" -> update(db, "UPDATE greenhouse_work_notice SET title=?,body=?,version=version+1 WHERE id=?",
                    required(q, "title", "标题", 100), required(q, "body", "正文", 5000), id);
                case "delete" -> update(db, "UPDATE greenhouse_work_notice SET deleted_at=NOW(),version=version+1 WHERE id=?", id);
                case "publish", "withdraw" -> {
                    if (action.equals("publish")) {
                        update(db, """
                            UPDATE greenhouse_work_notice SET status='published',publisher_id=?,
                            previous_published_at=published_at,published_at=NOW(),
                            publish_count=publish_count+1,version=version+1 WHERE id=?
                            """, actor.id(), id);
                    } else {
                        update(db, "UPDATE greenhouse_work_notice SET status='withdrawn',version=version+1 WHERE id=?", id);
                    }
                    update(db, "INSERT INTO greenhouse_notice_event(notice_id,actor_id,action) VALUES(?,?,?)",
                        id, actor.id(), action);
                }
                default -> throw new Problem(405, "不支持的操作");
            }
            db.commit();
            return null;
        } catch (SQLException | JSONException | RuntimeException failure) {
            try { db.rollback(); } catch (SQLException rollback) { failure.addSuppressed(rollback); }
            throw failure;
        }
    }
}
