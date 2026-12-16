package greenhouse.collector;

import device.dao.Db;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import java.io.IOException;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * 采集任务管理接口（第15周，唐昕煜）。
 *
 * <p>任务配置存 collector_task，运行结果存 collector_run；实际执行器仍是既有的 Windows 计划任务
 * 与 pull-today.ps1（脚本按此处 enabled 跳过停用任务，并把每次结果写回 collector_run），
 * 不另建并行采集通道。
 *
 * <p>权限：普通用户（roleId=3）只读；启停、修改、立即执行要求管理员或负责人。
 */
public class CollectorTaskServlet extends HttpServlet {

    private static final String DB = "greenhouse_system";
    private static final Set<String> ROLES = Set.of("1", "2", "3");
    private static final Set<String> WRITES = Set.of("save-task", "toggle-task", "delete-task", "run-now");
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    @Override
    protected void doGet(HttpServletRequest request, HttpServletResponse response) throws IOException {
        run(request, response);
    }

    @Override
    protected void doPost(HttpServletRequest request, HttpServletResponse response) throws IOException {
        run(request, response);
    }

    private void run(HttpServletRequest q, HttpServletResponse p) throws IOException {
        q.setCharacterEncoding("UTF-8");
        p.setContentType("application/json;charset=UTF-8");
        p.setHeader("Cache-Control", "no-store");

        Map<?, ?> user = user(q);
        if (user == null) {
            reply(p, 401, "请先登录", null);
            return;
        }
        String role = String.valueOf(user.get("roleId"));
        if (!ROLES.contains(role)) {
            reply(p, 403, "角色无效", null);
            return;
        }
        String action = param(q, "action", "tasks");
        if (WRITES.contains(action) && "3".equals(role)) {
            reply(p, 403, "普通用户只读，采集任务维护需要管理员或负责人角色", null);
            return;
        }
        try (Connection c = new Db(DB).getConnection()) {
            switch (action) {
                case "tasks" -> reply(p, 200, "成功", tasks(c));
                case "save-task" -> reply(p, 200, "保存成功", saveTask(c, q, user));
                case "toggle-task" -> reply(p, 200, "操作成功", toggleTask(c, q, user));
                case "delete-task" -> reply(p, 200, "已删除", deleteTask(c, q));
                case "runs" -> reply(p, 200, "成功", runs(c, q));
                case "summary" -> reply(p, 200, "成功", summary(c));
                case "status" -> reply(p, 200, "成功", status(c));
                case "run-now" -> reply(p, 200, "已触发", runNow(c, role, operatorId(user)));
                case "run-status" -> reply(p, 200, "成功", runStatus(c, q));
                default -> reply(p, 400, "未知操作", null);
            }
        } catch (IllegalArgumentException e) {
            reply(p, 400, e.getMessage(), null);
        } catch (SQLException e) {
            reply(p, 500, "数据库错误：" + e.getMessage(), null);
        } catch (Exception e) {
            reply(p, 500, "处理失败：" + e.getClass().getSimpleName()
                    + (e.getMessage() == null ? "" : " - " + e.getMessage()), null);
        }
    }

    private JSONArray tasks(Connection c) throws SQLException, JSONException {
        JSONArray out = new JSONArray();
        String sql = "SELECT t.*, g.name AS greenhouse_name, r.status AS last_status, r.started_at AS last_started, "
                + "r.finished_at AS last_finished, r.accepted, r.duplicated, r.rejected, r.message "
                + "FROM collector_task t "
                + "LEFT JOIN greenhouse_file g ON g.id=t.greenhouse_id "
                + "LEFT JOIN collector_run r ON r.id=("
                + "  SELECT id FROM collector_run WHERE task_id=t.id ORDER BY started_at DESC, id DESC LIMIT 1) "
                + "ORDER BY t.id";
        try (PreparedStatement s = c.prepareStatement(sql); ResultSet r = s.executeQuery()) {
            while (r.next()) {
                out.put(new JSONObject()
                        .put("id", r.getLong("id"))
                        .put("task_name", r.getString("task_name"))
                        .put("platform", r.getString("platform"))
                        .put("greenhouse_id", r.getLong("greenhouse_id"))
                        .put("greenhouse_name", r.getString("greenhouse_name"))
                        .put("device_pk", r.getInt("device_pk"))
                        .put("metric_type", r.getString("metric_type"))
                        .put("interval_minutes", r.getInt("interval_minutes"))
                        .put("source", r.getString("source"))
                        .put("enabled", r.getInt("enabled") == 1)
                        .put("updated_at", str(r.getTimestamp("updated_at")))
                        .put("last_status", r.getString("last_status"))
                        .put("last_started_at", str(r.getTimestamp("last_started")))
                        .put("last_finished_at", str(r.getTimestamp("last_finished")))
                        .put("last_accepted", r.getInt("accepted"))
                        .put("last_duplicated", r.getInt("duplicated"))
                        .put("last_rejected", r.getInt("rejected"))
                        .put("last_message", r.getString("message")));
            }
        }
        return out;
    }

    private JSONObject saveTask(Connection c, HttpServletRequest q, Map<?, ?> user) throws SQLException, JSONException {
        long id = longParam(q, "id", 0);
        String name = required(q, "task_name");
        String platform = param(q, "platform", "testfood-guzhen");
        long greenhouseId = longParam(q, "greenhouse_id", 0);
        int devicePk = intParam(q, "device_pk", 0);
        String metric = required(q, "metric_type");
        int interval = Math.min(1440, Math.max(1, intParam(q, "interval_minutes", 5)));
        String source = param(q, "source", "real");
        boolean enabled = "1".equals(param(q, "enabled", "1"));
        if (greenhouseId <= 0 || devicePk <= 0) throw new IllegalArgumentException("请选择大棚与设备");
        if (!Set.of("air_temperature", "air_humidity", "illuminance", "soil_temperature", "soil_moisture")
                .contains(metric)) {
            throw new IllegalArgumentException("指标无效");
        }
        if (!Set.of("real", "simulated").contains(source)) throw new IllegalArgumentException("来源无效");
        long uid = operatorId(user);
        if (id > 0) {
            try (PreparedStatement s = c.prepareStatement(
                    "UPDATE collector_task SET task_name=?, platform=?, greenhouse_id=?, device_pk=?, metric_type=?, "
                            + "interval_minutes=?, source=?, enabled=?, updated_by=? WHERE id=?")) {
                s.setString(1, name);
                s.setString(2, platform);
                s.setLong(3, greenhouseId);
                s.setInt(4, devicePk);
                s.setString(5, metric);
                s.setInt(6, interval);
                s.setString(7, source);
                s.setInt(8, enabled ? 1 : 0);
                s.setLong(9, uid);
                s.setLong(10, id);
                if (s.executeUpdate() == 0) throw new IllegalArgumentException("任务不存在");
            }
            return new JSONObject().put("id", id);
        }
        try (PreparedStatement s = c.prepareStatement(
                "INSERT INTO collector_task (task_name, platform, greenhouse_id, device_pk, metric_type, "
                        + "interval_minutes, source, enabled, created_by, updated_by) VALUES (?,?,?,?,?,?,?,?,?,?)",
                PreparedStatement.RETURN_GENERATED_KEYS)) {
            s.setString(1, name);
            s.setString(2, platform);
            s.setLong(3, greenhouseId);
            s.setInt(4, devicePk);
            s.setString(5, metric);
            s.setInt(6, interval);
            s.setString(7, source);
            s.setInt(8, enabled ? 1 : 0);
            s.setLong(9, uid);
            s.setLong(10, uid);
            s.executeUpdate();
            try (ResultSet k = s.getGeneratedKeys()) {
                k.next();
                return new JSONObject().put("id", k.getLong(1));
            }
        } catch (SQLException e) {
            if ("23000".equals(e.getSQLState())) {
                throw new IllegalArgumentException("同一平台下该大棚/设备/指标已有任务，请直接修改");
            }
            throw e;
        }
    }

    private JSONObject toggleTask(Connection c, HttpServletRequest q, Map<?, ?> user) throws SQLException, JSONException {
        long id = longParam(q, "id", 0);
        if (id <= 0) throw new IllegalArgumentException("缺少任务ID");
        try (PreparedStatement s = c.prepareStatement(
                "UPDATE collector_task SET enabled = 1 - enabled, updated_by=? WHERE id=?")) {
            s.setLong(1, operatorId(user));
            s.setLong(2, id);
            if (s.executeUpdate() == 0) throw new IllegalArgumentException("任务不存在");
        }
        try (PreparedStatement s = c.prepareStatement("SELECT enabled FROM collector_task WHERE id=?")) {
            s.setLong(1, id);
            try (ResultSet r = s.executeQuery()) {
                r.next();
                return new JSONObject().put("id", id).put("enabled", r.getInt(1) == 1);
            }
        }
    }

    private JSONObject deleteTask(Connection c, HttpServletRequest q) throws SQLException, JSONException {
        long id = longParam(q, "id", 0);
        try (PreparedStatement s = c.prepareStatement("DELETE FROM collector_task WHERE id=?")) {
            s.setLong(1, id);
            if (s.executeUpdate() == 0) throw new IllegalArgumentException("任务不存在");
        }
        return new JSONObject().put("id", id);
    }

    private JSONObject runs(Connection c, HttpServletRequest q) throws SQLException, JSONException {
        long taskId = longParam(q, "task_id", 0);
        int limit = Math.min(200, Math.max(1, intParam(q, "limit", 50)));
        List<Object> args = new ArrayList<>();
        String sql = "SELECT r.*, t.task_name, t.metric_type FROM collector_run r "
                + "LEFT JOIN collector_task t ON t.id=r.task_id"
                + (taskId > 0 ? " WHERE r.task_id=?" : "") + " ORDER BY r.started_at DESC, r.id DESC LIMIT ?";
        if (taskId > 0) args.add(taskId);
        args.add(limit);
        JSONArray rows = new JSONArray();
        try (PreparedStatement s = c.prepareStatement(sql)) {
            for (int i = 0; i < args.size(); i++) s.setObject(i + 1, args.get(i));
            try (ResultSet r = s.executeQuery()) {
                while (r.next()) {
                    rows.put(new JSONObject()
                            .put("id", r.getLong("id"))
                            .put("task_id", r.getLong("task_id"))
                            .put("task_name", r.getString("task_name"))
                            .put("metric_type", r.getString("metric_type"))
                            .put("started_at", str(r.getTimestamp("started_at")))
                            .put("finished_at", str(r.getTimestamp("finished_at")))
                            .put("status", r.getString("status"))
                            .put("accepted", r.getInt("accepted"))
                            .put("duplicated", r.getInt("duplicated"))
                            .put("rejected", r.getInt("rejected"))
                            .put("message", r.getString("message")));
                }
            }
        }
        return new JSONObject().put("rows", rows);
    }

    /**
     * 采集运行状态：最近一次尝试、最近一次成功、最近失败原因，以及是否需要在平台重新登录。
     * 判定依据是 collector_run，不读文件，避免页面和脚本各说各话。
     */
    private JSONObject status(Connection c) throws SQLException, JSONException {
        String lastStatus = null, lastAt = null, lastMessage = null, lastSuccessAt = null;
        int recentErrors = 0;
        try (PreparedStatement s = c.prepareStatement(
                "SELECT status, started_at, message FROM collector_run ORDER BY started_at DESC, id DESC LIMIT 1");
                ResultSet r = s.executeQuery()) {
            if (r.next()) {
                lastStatus = r.getString("status");
                lastAt = str(r.getTimestamp("started_at"));
                lastMessage = r.getString("message");
            }
        }
        try (PreparedStatement s = c.prepareStatement(
                "SELECT MAX(finished_at) FROM collector_run WHERE status='success'");
                ResultSet r = s.executeQuery()) {
            if (r.next()) {
                lastSuccessAt = str(r.getTimestamp(1));
            }
        }
        try (PreparedStatement s = c.prepareStatement(
                "SELECT COUNT(*) FROM collector_run WHERE status IN ('session_expired','failed') AND started_at >= ?")) {
            s.setTimestamp(1, Timestamp.valueOf(LocalDateTime.now().minusHours(2)));
            try (ResultSet r = s.executeQuery()) {
                r.next();
                recentErrors = r.getInt(1);
            }
        }
        boolean needRenewal = lastStatus != null
                && ("session_expired".equals(lastStatus) || ("failed".equals(lastStatus) && recentErrors > 0));
        JSONObject out = new JSONObject();
        out.put("last_attempt_at", lastAt);
        out.put("last_status", lastStatus);
        out.put("last_message", lastMessage);
        out.put("last_success_at", lastSuccessAt);
        out.put("recent_errors", recentErrors);
        out.put("need_renewal", needRenewal);
        out.put("schedule_interval_minutes", scheduleInterval());
        out.put("schedule_task_name", collectorTaskName());
        out.put("schedule_hint", "调度周期与入口由 Windows 计划任务控制：目前每 " + scheduleInterval()
                + " 分钟；修改周期请运行 client\\external-puller\\install-task.ps1 -ProjectRoot <仓库根>（任务 XM06-Testfood-Collector）。");
        out.put("renew_hint", needRenewal
                ? "平台会话已失效，需要人工输验证码续期（双击 renew-session.cmd），续期后自动补采。"
                : "");
        // 最近一轮（页面立即执行后按轮次看结果，不再拿上一轮记录充数）
        try (PreparedStatement s = c.prepareStatement(
                "SELECT id, trigger_type, status, started_at, finished_at, message FROM collector_run_group "
                        + "ORDER BY requested_at DESC LIMIT 1");
                ResultSet r = s.executeQuery()) {
            if (r.next()) {
                out.put("latest_group_id", r.getString("id"));
                out.put("latest_group_trigger", r.getString("trigger_type"));
                out.put("latest_group_status", r.getString("status"));
                out.put("latest_group_started_at", str(r.getTimestamp("started_at")));
                out.put("latest_group_finished_at", str(r.getTimestamp("finished_at")));
                out.put("latest_group_message", r.getString("message"));
            }
        }
        return out;
    }

    /** 按轮次查结果：页面点“立即执行”后拿这个编号轮询，看到本轮什么结果。 */
    private JSONObject runStatus(Connection c, HttpServletRequest q) throws SQLException, JSONException {
        String id = param(q, "id", "");
        JSONObject group = new JSONObject();
        String sql = "SELECT id, trigger_type, requested_by, requested_at, started_at, finished_at, status, message "
                + "FROM collector_run_group " + (id.isEmpty() ? "ORDER BY requested_at DESC LIMIT 1" : "WHERE id=?");
        try (PreparedStatement s = c.prepareStatement(sql)) {
            if (!id.isEmpty()) s.setString(1, id);
            try (ResultSet r = s.executeQuery()) {
                if (r.next()) {
                    group.put("id", r.getString("id"))
                            .put("trigger_type", r.getString("trigger_type"))
                            .put("requested_by", r.getLong("requested_by"))
                            .put("requested_at", str(r.getTimestamp("requested_at")))
                            .put("started_at", str(r.getTimestamp("started_at")))
                            .put("finished_at", str(r.getTimestamp("finished_at")))
                            .put("status", r.getString("status"))
                            .put("message", r.getString("message"));
                }
            }
        }
        JSONArray rows = new JSONArray();
        try (PreparedStatement s = c.prepareStatement(
                "SELECT r.id, r.task_id, t.task_name, t.metric_type, r.started_at, r.finished_at, r.status, "
                        + "r.accepted, r.duplicated, r.rejected, r.message FROM collector_run r "
                        + "JOIN collector_task t ON t.id=r.task_id WHERE r.run_group=? ORDER BY r.id")) {
            s.setString(1, group.optString("id", ""));
            try (ResultSet r = s.executeQuery()) {
                while (r.next()) {
                    rows.put(new JSONObject()
                            .put("id", r.getLong("id"))
                            .put("task_name", r.getString("task_name"))
                            .put("metric_type", r.getString("metric_type"))
                            .put("started_at", str(r.getTimestamp("started_at")))
                            .put("finished_at", str(r.getTimestamp("finished_at")))
                            .put("status", r.getString("status"))
                            .put("accepted", r.getInt("accepted"))
                            .put("duplicated", r.getInt("duplicated"))
                            .put("rejected", r.getInt("rejected"))
                            .put("message", r.getString("message")));
                }
            }
        }
        return new JSONObject().put("run_group", group).put("runs", rows);
    }
    private JSONObject summary(Connection c) throws SQLException, JSONException {
        int total = 0, enabled = 0;
        try (PreparedStatement s = c.prepareStatement(
                "SELECT COUNT(*), SUM(enabled) FROM collector_task"); ResultSet r = s.executeQuery()) {
            r.next();
            total = r.getInt(1);
            enabled = r.getInt(2);
        }
        String lastStatus = null;
        String lastRun = null;
        try (PreparedStatement s = c.prepareStatement(
                "SELECT status, started_at FROM collector_run ORDER BY started_at DESC, id DESC LIMIT 1");
                ResultSet r = s.executeQuery()) {
            if (r.next()) {
                lastStatus = r.getString("status");
                lastRun = str(r.getTimestamp("started_at"));
            }
        }
        long today = 0;
        try (PreparedStatement s = c.prepareStatement(
                "SELECT COUNT(*) FROM collector_run WHERE started_at >= ?")) {
            s.setTimestamp(1, Timestamp.valueOf(LocalDateTime.now().toLocalDate().atStartOfDay()));
            try (ResultSet r = s.executeQuery()) {
                r.next();
                today = r.getLong(1);
            }
        }
        return new JSONObject().put("total", total).put("enabled", enabled)
                .put("last_status", lastStatus).put("last_run_at", lastRun)
                .put("runs_today", today);
    }

    private JSONObject runNow(Connection c, String role, long uid) throws Exception {
        if (!"1".equals(role)) throw new IllegalArgumentException("只有管理员可以立即执行");
        String groupId = java.util.UUID.randomUUID().toString();
        try (PreparedStatement s = c.prepareStatement(
                "INSERT INTO collector_run_group (id, trigger_type, requested_by, requested_at, status) "
                        + "VALUES (?, 'manual', ?, NOW(), 'requested')")) {
            s.setString(1, groupId);
            s.setLong(2, uid);
            s.executeUpdate();
        }
        // 任务名要和 install-task.ps1 注册的一致；允许用配置覆盖，避免再次写死旧名
        String taskName = "XM06-Testfood-Collector";
        try {
            java.util.Properties p = new java.util.Properties();
            String path = getServletContext().getRealPath("/WEB-INF/greenhouse.local.properties");
            if (path != null) {
                try (java.io.Reader r = java.nio.file.Files.newBufferedReader(java.nio.file.Path.of(path),
                        java.nio.charset.StandardCharsets.UTF_8)) {
                    p.load(r);
                }
                String configured = p.getProperty("greenhouse.collector.taskName", "").trim();
                if (!configured.isEmpty()) {
                    taskName = configured;
                }
            }
        } catch (Exception ignored) {
            // 读不到配置就用默认名
        }
        Process query = new ProcessBuilder("schtasks", "/Query", "/TN", taskName)
                .redirectErrorStream(true).start();
        String queryOutput = new String(query.getInputStream().readAllBytes(),
                java.nio.charset.Charset.defaultCharset()).trim();
        if (query.waitFor() != 0) {
            String why = "计划任务不存在或无权访问：" + queryOutput;
            markGroup(c, groupId, "failed", why);
            return new JSONObject().put("triggered", false).put("run_group", groupId).put("task_name", taskName)
                    .put("message", why);
        }
        Process run = new ProcessBuilder("schtasks", "/Run", "/TN", taskName)
                .redirectErrorStream(true).start();
        String output = new String(run.getInputStream().readAllBytes(),
                java.nio.charset.Charset.defaultCharset()).trim();
        boolean ok = run.waitFor() == 0;
        if (!ok) {
            markGroup(c, groupId, "failed", "触发失败：" + output);
        }
        return new JSONObject().put("triggered", ok).put("run_group", groupId).put("task_name", taskName)
                .put("message", ok ? "已触发 " + taskName + "：" + output : "触发失败：" + output);
    }

    /** 计划任务实际周期（分钟）；只用于页面显示，修改要到 install-task.ps1 / 计划任务里改。 */
    /** 读取计划任务真实调度周期（分钟），读不到才退回配置里的值。 */
    private int scheduleInterval() {
        try {
            Process p = new ProcessBuilder("schtasks", "/Query", "/TN", collectorTaskName(), "/XML")
                    .redirectErrorStream(true).start();
            String xml = new String(p.getInputStream().readAllBytes(),
                    java.nio.charset.Charset.defaultCharset());
            if (p.waitFor() == 0) {
                java.util.regex.Matcher m = java.util.regex.Pattern
                        .compile("<Interval>PT(\\d+)M</Interval>").matcher(xml);
                if (m.find()) return Integer.parseInt(m.group(1));
            }
        } catch (Exception ignored) {
            // 计划任务不存在或不可读时退回配置值
        }
        try {
            java.util.Properties p = new java.util.Properties();
            String path = getServletContext().getRealPath("/WEB-INF/greenhouse.local.properties");
            if (path != null) {
                try (java.io.Reader r = java.nio.file.Files.newBufferedReader(java.nio.file.Path.of(path),
                        java.nio.charset.StandardCharsets.UTF_8)) {
                    p.load(r);
                }
                return Integer.parseInt(p.getProperty("greenhouse.collector.intervalMinutes", "2").trim());
            }
        } catch (Exception ignored) {
            // 读不到就用默认 2
        }
        return 2;
    }

    private String collectorTaskName() {
        String taskName = "XM06-Testfood-Collector";
        try {
            java.util.Properties p = new java.util.Properties();
            String path = getServletContext().getRealPath("/WEB-INF/greenhouse.local.properties");
            if (path != null) {
                try (java.io.Reader r = java.nio.file.Files.newBufferedReader(java.nio.file.Path.of(path),
                        java.nio.charset.StandardCharsets.UTF_8)) {
                    p.load(r);
                }
                String configured = p.getProperty("greenhouse.collector.taskName", "").trim();
                if (!configured.isEmpty()) {
                    taskName = configured;
                }
            }
        } catch (Exception ignored) {
            // 读不到就用默认名
        }
        return taskName;
    }

    private void markGroup(Connection c, String groupId, String status, String message) throws SQLException {
        try (PreparedStatement s = c.prepareStatement(
                "UPDATE collector_run_group SET status=?, finished_at=NOW(), message=? WHERE id=?")) {
            s.setString(1, status);
            s.setString(2, message == null ? null : message.substring(0, Math.min(255, message.length())));
            s.setString(3, groupId);
            s.executeUpdate();
        }
    }

    // ---------------------------------------------------------------- 工具

    private Map<?, ?> user(HttpServletRequest q) {
        HttpSession s = q.getSession(false);
        Object v = s == null ? null : s.getAttribute("loginUser");
        return v instanceof Map ? (Map<?, ?>) v : null;
    }

    private long operatorId(Map<?, ?> user) {
        // 登录会话里账号主键的键名是 id；以前读 userId，取不到就写成了 0
        Object v = user.get("id");
        if (v == null) {
            v = user.get("userId");
        }
        if (v instanceof Number n) return n.longValue();
        try {
            return Long.parseLong(String.valueOf(v));
        } catch (Exception e) {
            return 0L;
        }
    }

    private static String param(HttpServletRequest q, String name, String def) {
        String v = q.getParameter(name);
        return v == null ? def : v.trim();
    }

    private static String required(HttpServletRequest q, String name) {
        String v = param(q, name, "");
        if (v.isEmpty()) throw new IllegalArgumentException("缺少参数：" + name);
        return v;
    }

    private static long longParam(HttpServletRequest q, String name, long def) {
        String v = param(q, name, "");
        if (v.isEmpty()) return def;
        try {
            return Long.parseLong(v);
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("参数格式错误：" + name);
        }
    }

    private static int intParam(HttpServletRequest q, String name, int def) {
        String v = param(q, name, "");
        if (v.isEmpty()) return def;
        try {
            return Integer.parseInt(v);
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("参数格式错误：" + name);
        }
    }

    private static String str(Timestamp t) {
        return t == null ? null : t.toLocalDateTime().format(TIME);
    }

    private static void reply(HttpServletResponse p, int status, String message, Object data) throws IOException {
        p.setStatus(status);
        JSONObject body = new JSONObject();
        try {
            body.put("result_code", status == 200 ? 0 : status);
            body.put("result_msg", message);
            if (data != null) body.put("data", data);
        } catch (JSONException ignored) {
            // 结果对象都是本类构造的基本类型，不会序列化失败
        }
        p.getWriter().write(body.toString());
    }
}
