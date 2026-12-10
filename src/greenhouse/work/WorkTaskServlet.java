package greenhouse.work;

import device.dao.Db;
import greenhouse.greenhouse.CsrfGuard;
import greenhouse.message.service.MessageNotifier;
import jakarta.servlet.annotation.WebServlet;
import jakarta.servlet.http.*;
import org.json.*;

import java.io.IOException;
import java.sql.*;
import java.time.*;
import java.util.*;

@WebServlet("/api/work-tasks")
public class WorkTaskServlet extends HttpServlet {
    private static final Set<String> READS = Set.of("context", "list", "detail", "report", "dashboard");
    private static final Set<String> WRITES = Set.of("create", "edit", "delete", "start", "complete");
    private static final String COLUMNS = """
        SELECT t.*, u.username assignee, g.name greenhouse,
            (t.status <> 'completed' AND t.due_at < CURRENT_TIMESTAMP) overdue
        FROM greenhouse_work_task t
        JOIN todo_login_user u ON u.id=t.assignee_id
        LEFT JOIN greenhouse_file g ON g.id=t.greenhouse_id
        WHERE t.deleted_at IS NULL
        """;

    record Actor(long id, int role) {
        boolean manages() { return role == 1 || role == 2; }
        boolean manages(long creator) { return role == 1 || role == 2 && id == creator; }
    }

    private record Assignment(long taskId, long recipientId, String title, LocalDateTime deadline) {}

    static final class Problem extends RuntimeException {
        final int status;
        Problem(int status, String message) { super(message); this.status = status; }
    }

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
            if (actor.role < 1 || actor.role > 3) throw new Problem(403, "无权限");
            String action = parameter(request, "action");
            if (!(write ? WRITES : READS).contains(action)) throw new Problem(405, "不支持的操作");
            if (write && !CsrfGuard.valid(request)) throw new Problem(403, "页面验证失效，请刷新后重试");
            Object data;
            Assignment assignment = null;
            try (Connection connection = new Db("greenhouse_system").getConnection()) {
                if (write) {
                    assignment = mutate(connection, actor, action, request);
                    data = null;
                } else {
                    data = read(connection, actor, action, request, session);
                }
            }
            if (assignment != null) data = sendAssignmentReminder(actor, assignment);
            reply(response, 200, "成功", data);
        } catch (Problem failure) {
            reply(response, failure.status, failure.getMessage(), null);
        } catch (IllegalArgumentException | DateTimeException failure) {
            reply(response, 400, "请求参数无效", null);
        } catch (SQLException | JSONException failure) {
            log("待办事项操作失败", failure);
            reply(response, 500, "待办操作失败，请检查数据库配置和升级脚本", null);
        }
    }

    private Object read(Connection db, Actor actor, String action, HttpServletRequest request,
                        HttpSession session) throws SQLException, JSONException {
        if (action.equals("context")) {
            JSONObject result = new JSONObject().put("actorId", actor.id).put("role", actor.role)
                .put("csrf_token", CsrfGuard.token(session))
                .put("greenhouses", rows(db, "SELECT id, name, greenhouse_code FROM greenhouse_file WHERE status='enabled' AND is_deleted=0 ORDER BY name"));
            if (actor.manages()) {
                result.put("users", rows(db, "SELECT id, username, display_name FROM todo_login_user WHERE status='active' ORDER BY username"));
            }
            return result;
        }
        String scope = actor.role == 1 ? "" : actor.role == 2
            ? " AND (t.creator_id=? OR t.assignee_id=?)" : " AND t.assignee_id=?";
        List<Object> values = new ArrayList<>();
        if (actor.role == 2) values.add(actor.id);
        if (actor.role != 1) values.add(actor.id);
        if (action.equals("dashboard")) return dashboard(db, actor, scope, values, request);
        if (action.equals("detail")) {
            long id = number(request, "id", 1);
            values.add(id);
            JSONArray items = rows(db, COLUMNS + scope + " AND t.id=?", values.toArray());
            if (items.length() == 0) throw new Problem(404, "待办不存在或无查看权限");
            return items.getJSONObject(0).put("progress", rows(db, """
                SELECT p.status,p.note,p.created_at,u.username
                FROM greenhouse_work_progress p JOIN todo_login_user u ON u.id=p.actor_id
                WHERE p.task_id=? ORDER BY p.id
                """, id));
        }
        String keyword = parameter(request, "keyword");
        if (!keyword.isEmpty()) {
            scope += " AND LOCATE(?,t.title)>0";
            values.add(keyword);
        }
        String status = parameter(request, "status");
        if (!status.isEmpty()) {
            if (!Set.of("pending", "in_progress", "completed").contains(status)) {
                throw new Problem(400, "状态无效");
            }
            scope += " AND t.status=?";
            values.add(status);
        }
        for (String field : List.of("greenhouse_id", "assignee_id")) {
            if (!parameter(request, field).isEmpty()) {
                scope += " AND t." + field + "=?";
                values.add(number(request, field, 1));
            }
        }
        String from = parameter(request, "date_from");
        String to = parameter(request, "date_to");
        if (!from.isEmpty()) {
            scope += " AND t.due_at>=?";
            values.add(LocalDate.parse(from).atStartOfDay());
        }
        if (!to.isEmpty()) {
            if (!from.isEmpty() && LocalDate.parse(to).isBefore(LocalDate.parse(from))) {
                throw new Problem(400, "截止日期范围无效");
            }
            scope += " AND t.due_at<?";
            values.add(LocalDate.parse(to).plusDays(1).atStartOfDay());
        }
        JSONArray summary = rows(db, """
            SELECT COUNT(*) total, COUNT(CASE WHEN t.status='pending' THEN 1 END) pending,
            COUNT(CASE WHEN t.status='in_progress' THEN 1 END) in_progress,
            COUNT(CASE WHEN t.status='completed' THEN 1 END) completed,
            COUNT(CASE WHEN t.status<>'completed' AND t.due_at<CURRENT_TIMESTAMP THEN 1 END) overdue
            FROM greenhouse_work_task t WHERE t.deleted_at IS NULL
            """ + scope, values.toArray());
        String order = switch (parameter(request, "sort")) {
            case "due_desc" -> "t.due_at DESC";
            case "created_asc" -> "t.created_at ASC";
            case "created_desc" -> "t.created_at DESC";
            default -> "t.due_at ASC";
        };
        String sql = COLUMNS + scope + " ORDER BY " + order + ",t.id";
        if (action.equals("list")) {
            String page = parameter(request, "page");
            long offset = page.isEmpty() ? 0 : Math.multiplyExact(number(request, "page", 1) - 1, 10);
            values.add(offset);
            sql += " LIMIT 10 OFFSET ?";
        }
        return new JSONObject().put("summary", summary.getJSONObject(0))
            .put("items", rows(db, sql, values.toArray()));
    }

    private JSONObject dashboard(Connection db, Actor actor, String scope, List<Object> args, HttpServletRequest q)
            throws SQLException, JSONException {
        LocalDate today = LocalDate.now(ZoneId.of("Asia/Shanghai"));
        String from = parameter(q, "date_from"), to = parameter(q, "date_to");
        LocalDate start = from.isEmpty() ? today.minusDays(6) : LocalDate.parse(from);
        LocalDate end = to.isEmpty() ? today : LocalDate.parse(to);
        if (end.isBefore(start)) throw new Problem(400, "起始日期不能晚于结束日期");
        args.add(start.atStartOfDay());
        args.add(end.plusDays(1).atStartOfDay());
        JSONObject summary = rows(db, """
            SELECT COUNT(*) total, COUNT(CASE WHEN t.status='pending' THEN 1 END) pending,
            COUNT(CASE WHEN t.status='in_progress' THEN 1 END) in_progress,
            COUNT(CASE WHEN t.status='completed' THEN 1 END) completed,
            COUNT(CASE WHEN t.status<>'completed' AND t.due_at<CURRENT_TIMESTAMP THEN 1 END) overdue
            FROM greenhouse_work_task t WHERE t.deleted_at IS NULL
            """ + scope + " AND t.created_at>=? AND t.created_at<?", args.toArray()).getJSONObject(0);
        List<Object> noticeArgs = new ArrayList<>();
        String noticeScope = WorkNoticeServlet.visibility(actor, noticeArgs);
        long announcements = rows(db, "SELECT COUNT(*) total FROM greenhouse_work_notice n WHERE n.deleted_at IS NULL"
            + noticeScope, noticeArgs.toArray()).getJSONObject(0).getLong("total");
        long total = summary.getLong("total");
        String feedbackScope = " WHERE f.created_at>=? AND f.created_at<?";
        List<Object> feedbackArgs = new ArrayList<>(List.of(start.atStartOfDay(), end.plusDays(1).atStartOfDay()));
        if (!actor.manages()) {
            feedbackScope += " AND f.author_id=?";
            feedbackArgs.add(actor.id);
        }
        JSONObject feedback = WorkFeedbackServlet.summary(db, feedbackScope, feedbackArgs.toArray());
        return summary.put("completion_rate", total == 0 ? JSONObject.NULL : 100.0 * summary.getLong("completed") / total)
            .put("my_assigned_total", rows(db, """
                SELECT COUNT(*) total FROM greenhouse_work_task
                WHERE deleted_at IS NULL AND assignee_id=? AND created_at>=? AND created_at<?
                """, actor.id, start.atStartOfDay(), end.plusDays(1).atStartOfDay()).getJSONObject(0).getLong("total"))
            .put("announcement_total", announcements).put("feedback_summary", feedback).put("feedback", feedback.getLong("replied") + " 条已回复").put("date_from", start.toString())
            .put("date_to", end.toString()).put("updated_at", OffsetDateTime.now(ZoneId.of("Asia/Shanghai")).toString());
    }

    private Assignment mutate(Connection db, Actor actor, String action, HttpServletRequest request)
            throws SQLException, JSONException {
        db.setAutoCommit(false);
        Assignment assignment = null;
        try {
            if (action.equals("create")) {
                if (!actor.manages()) throw new Problem(403, "只有管理员可以分派待办");
                Object[] fields = taskFields(db, request);
                long id = insertTask(db, """
                    INSERT INTO greenhouse_work_task(title,description,greenhouse_id,assignee_id,due_at,creator_id)
                    VALUES(?,?,?,?,?,?)
                    """, fields[0], fields[1], fields[2], fields[3], fields[4], actor.id);
                assignment = new Assignment(id, (long) fields[3], (String) fields[0], (LocalDateTime) fields[4]);
            } else {
                long id = number(request, "id", 1);
                long version = number(request, "version", 0);
                JSONArray tasks = rows(db, """
                    SELECT creator_id,assignee_id,status,version FROM greenhouse_work_task
                    WHERE id=? AND deleted_at IS NULL FOR UPDATE
                    """, id);
                if (tasks.length() == 0) throw new Problem(404, "待办不存在或已删除");
                JSONObject task = tasks.getJSONObject(0);
                boolean process = action.equals("start") || action.equals("complete");
                if (process ? task.getLong("assignee_id") != actor.id : !actor.manages(task.getLong("creator_id"))) {
                    throw new Problem(403, "无权操作这项待办");
                }
                String expected = action.equals("complete") ? "in_progress" : "pending";
                if (version != task.getLong("version") || !expected.equals(task.getString("status"))) {
                    throw new Problem(409, "待办状态或分派已变更，请刷新");
                }
                switch (action) {
                    case "edit" -> {
                        Object[] fields = taskFields(db, request);
                        update(db, """
                            UPDATE greenhouse_work_task SET title=?,description=?,greenhouse_id=?,assignee_id=?,
                            due_at=?,version=version+1 WHERE id=?
                            """, fields[0], fields[1], fields[2], fields[3], fields[4], id);
                        if ((long) fields[3] != task.getLong("assignee_id")) {
                            assignment = new Assignment(id, (long) fields[3], (String) fields[0], (LocalDateTime) fields[4]);
                        }
                    }
                    case "delete" -> update(db, "UPDATE greenhouse_work_task SET deleted_at=CURRENT_TIMESTAMP,version=version+1 WHERE id=?", id);
                    case "start", "complete" -> {
                        String note = required(request, "note", "进度说明", 1000);
                        boolean complete = action.equals("complete");
                        String next = complete ? "completed" : "in_progress";
                        String timeField = complete ? "completed_at" : "started_at";
                        update(db, "UPDATE greenhouse_work_task SET status=?," + timeField
                            + "=CURRENT_TIMESTAMP,version=version+1 WHERE id=?", next, id);
                        update(db, "INSERT INTO greenhouse_work_progress(task_id,actor_id,status,note) VALUES(?,?,?,?)",
                            id, actor.id, next, note);
                    }
                    default -> throw new Problem(405, "不支持的操作");
                }
            }
            db.commit();
            return assignment;
        } catch (SQLException | JSONException | RuntimeException failure) {
            try { db.rollback(); } catch (SQLException rollback) { failure.addSuppressed(rollback); }
            throw failure;
        }
    }

    private JSONObject sendAssignmentReminder(Actor actor, Assignment assignment) throws JSONException {
        JSONObject result = new JSONObject().put("task_id", assignment.taskId);
        if (actor.id == assignment.recipientId) {
            return result.put("reminder_status", "skipped")
                .put("reminder_message", "待办已保存，分派给本人，无需发送站内提醒。");
        }
        long messageId;
        try {
            messageId = MessageNotifier.notify(Math.toIntExact(actor.id), Math.toIntExact(assignment.recipientId),
                "待办分派：" + assignment.title,
                "待办编号 " + assignment.taskId + "，截止时间 " + assignment.deadline.toString().replace('T', ' ')
                    + "。请前往工作管理中的待办事项查看详情。",
                MessageNotifier.TYPE_TASK);
        } catch (SQLException | IllegalArgumentException | ArithmeticException failure) {
            log("待办 " + assignment.taskId + " 的站内提醒发送失败", failure);
            return result.put("reminder_status", "failed")
                .put("reminder_message", "待办已保存，站内提醒发送失败。可在待办列表核对任务。");
        }
        return result.put("reminder_status", "sent").put("message_id", messageId)
            .put("reminder_message", "待办已保存，站内提醒已发送。");
    }

    private static long insertTask(Connection db, String sql, Object... values) throws SQLException {
        try (PreparedStatement statement = db.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS)) {
            for (int i = 0; i < values.length; i++) statement.setObject(i + 1, values[i]);
            statement.executeUpdate();
            try (ResultSet keys = statement.getGeneratedKeys()) {
                if (!keys.next()) throw new SQLException("未返回新建待办编号");
                return keys.getLong(1);
            }
        }
    }

    private Object[] taskFields(Connection db, HttpServletRequest request) throws SQLException, JSONException {
        String title = required(request, "title", "标题", 100);
        String description = required(request, "description", "任务说明", 2000);
        long user = number(request, "assignee_id", 1);
        Long greenhouse = parameter(request, "greenhouse_id").isEmpty() ? null : number(request, "greenhouse_id", 1);
        LocalDateTime deadline = LocalDateTime.parse(parameter(request, "due_at"));
        if (deadline.isBefore(LocalDateTime.now(ZoneId.of("Asia/Shanghai")).withSecond(0).withNano(0))) {
            throw new Problem(400, "截止时间不能早于当前分钟");
        }
        if (rows(db, "SELECT id FROM todo_login_user WHERE id=? AND status='active' FOR SHARE", user).length() == 0) {
            throw new Problem(400, "接收人不存在或已停用");
        }
        if (greenhouse != null && rows(db, """
            SELECT id FROM greenhouse_file WHERE id=? AND status='enabled' AND is_deleted=0 FOR SHARE
            """, greenhouse).length() == 0) {
            throw new Problem(400, "关联大棚不存在或已停用");
        }
        return new Object[] {title, description, greenhouse, user, deadline};
    }

    private static PreparedStatement prepare(Connection db, String sql, Object... values) throws SQLException {
        PreparedStatement statement = db.prepareStatement(sql);
        try {
            for (int i = 0; i < values.length; i++) statement.setObject(i + 1, values[i]);
            return statement;
        } catch (SQLException failure) {
            statement.close();
            throw failure;
        }
    }

    static JSONArray rows(Connection db, String sql, Object... values) throws SQLException, JSONException {
        JSONArray result = new JSONArray();
        try (PreparedStatement statement = prepare(db, sql, values); ResultSet records = statement.executeQuery()) {
            ResultSetMetaData columns = records.getMetaData();
            while (records.next()) {
                JSONObject row = new JSONObject();
                for (int i = 1; i <= columns.getColumnCount(); i++) {
                    Object value = records.getObject(i);
                    row.put(columns.getColumnLabel(i), value == null ? JSONObject.NULL
                        : value instanceof Number || value instanceof Boolean ? value : value.toString());
                }
                result.put(row);
            }
        }
        return result;
    }

    static void update(Connection db, String sql, Object... values) throws SQLException {
        try (PreparedStatement statement = prepare(db, sql, values)) { statement.executeUpdate(); }
    }

    static long number(HttpServletRequest request, String key, long min) {
        long value = Long.parseLong(parameter(request, key));
        if (value < min) throw new Problem(400, "编号或页码无效");
        return value;
    }

    static String required(HttpServletRequest request, String key, String label, int max) {
        String value = parameter(request, key);
        if (value.isEmpty() || value.codePointCount(0, value.length()) > max) {
            throw new Problem(400, label + "须为1至" + max + "字");
        }
        return value;
    }

    static String parameter(HttpServletRequest request, String name) {
        return Objects.toString(request.getParameter(name), "").strip();
    }

    static void reply(HttpServletResponse response, int status, String message, Object data) throws IOException {
        response.setStatus(status);
        try {
            response.getWriter().print(new JSONObject().put("result_code", status == 200 ? 0 : status)
                .put("result_msg", message).put("data", data == null ? JSONObject.NULL : data));
        } catch (JSONException failure) { throw new IOException(failure); }
    }
}
