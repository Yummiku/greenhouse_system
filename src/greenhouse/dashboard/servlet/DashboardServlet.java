package greenhouse.dashboard.servlet;

import greenhouse.log.dao.LogDao;
import greenhouse.log.dao.LogQuery;
import greenhouse.dashboard.dao.MetricDao;
import greenhouse.message.dao.PersonalMessageDao;
import greenhouse.message.entity.MessageQuery;
import greenhouse.message.entity.MessageStats;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Map;

/**
 * /api/dashboard 驾驶舱数据接口。
 * my：所有已登录角色，管理员看全局，普通角色只看本人；
 * integration：仅系统管理员，聚合已接通真实来源，未接通业务明确标记“未接入”。
 */
public class DashboardServlet extends HttpServlet {

    private static final LogDao LOG_DAO = new LogDao();
    private static final MetricDao METRIC_DAO = new MetricDao();
    private static final PersonalMessageDao MESSAGE_DAO = new PersonalMessageDao();
    private static final DateTimeFormatter MINUTE =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");
    private static final DateTimeFormatter SECONDS =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    @Override
    protected void doGet(HttpServletRequest request, HttpServletResponse response) throws IOException {
        request.setCharacterEncoding("UTF-8");
        response.setContentType("application/json;charset=UTF-8");
        response.setHeader("Cache-Control", "no-store");
        response.setHeader("X-Content-Type-Options", "nosniff");

        Map<?, ?> actor = loginUser(request);
        if (actor == null) {
            reject(response, 401, "请先登录");
            return;
        }
        String roleId = String.valueOf(actor.get("roleId"));
        if (!"1".equals(roleId) && !"2".equals(roleId) && !"3".equals(roleId)) {
            reject(response, 403, "角色无效");
            return;
        }
        int userId = parseInt(actor.get("id"), 0);
        if (userId <= 0) {
            reject(response, 403, "您没有权限查看驾驶舱");
            return;
        }

        String action = request.getParameter("action");
        action = action == null || action.trim().isEmpty() ? "my" : action.trim();

        try {
            if ("my".equals(action)) {
                ok(response, my(actor, userId, roleId, request));
                return;
            }
            if ("integration".equals(action)) {
                if (!"1".equals(roleId)) {
                    reject(response, 403, "您没有权限查看集成驾驶舱");
                    return;
                }
                ok(response, integration(request));
                return;
            }
            reject(response, 400, "未注册的驾驶舱操作");
        } catch (SQLException | JSONException e) {
            log("驾驶舱数据读取失败", e);
            reject(response, 500, "驾驶舱数据读取失败，请检查后台日志");
        }
    }

    private JSONObject my(Map<?, ?> actor, int userId, String roleId, HttpServletRequest request)
            throws SQLException, JSONException {

        boolean admin = "1".equals(roleId);
        int scope = admin ? 0 : userId;
        LogQuery query = rangeQuery(request);

        JSONObject data = new JSONObject();
        data.put("roleId", Integer.parseInt(roleId));
        data.put("scope", admin ? "global" : "self");
        data.put("range", rangeInfo(query));
        data.put("updatedAt", MINUTE.format(LocalDateTime.now()));

        JSONObject login = LOG_DAO.statsLogin(query, scope);
        login.put("trend", LOG_DAO.loginTrend(query, scope));
        data.put("login", login);

        JSONObject operation = LOG_DAO.statsOperation(query, scope);
        operation.put("trend", LOG_DAO.operationTrend(query, scope));
        data.put("operation", operation);

        MessageQuery messageQuery = new MessageQuery();
        MessageStats stats = MESSAGE_DAO.statsInbox(userId, messageQuery);
        data.put("message", new JSONObject()
                .put("unread", stats.getUnread())
                .put("total", stats.getTotal())
                .put("read", stats.getRead()));

        data.put("displayName", String.valueOf(actor.get("displayName")));
        return data;
    }

    private JSONObject integration(HttpServletRequest request) throws SQLException, JSONException {
        LogQuery query = rangeQuery(request);
        LocalDate start = LocalDate.parse(query.getStartDate());
        LocalDate end = LocalDate.parse(query.getEndDate());

        JSONObject data = new JSONObject();
        data.put("range", rangeInfo(query));
        data.put("updatedAt", SECONDS.format(LocalDateTime.now()));

        // 每个来源单独兜底：一处失败只影响自己那张卡，其余数据照常返回。
        data.put("login", section(() -> {
            JSONObject login = LOG_DAO.statsLogin(query, 0);
            login.put("trend", LOG_DAO.loginTrend(query, 0));
            return login;
        }, "登录日志统计读取失败"));
        data.put("operation", section(() -> {
            JSONObject operation = LOG_DAO.statsOperation(query, 0);
            operation.put("trend", LOG_DAO.operationTrend(query, 0));
            return operation;
        }, "操作日志统计读取失败"));
        data.put("messageSystem", section(LOG_DAO::messageStat, "个人消息统计读取失败"));
        data.put("accounts", section(LOG_DAO::accountStat, "账号统计读取失败"));

        // 第14周接通：大棚档案、设备档案（只读聚合，口径与所属模块列表一致）。
        data.put("greenhouse", section(METRIC_DAO::greenhouseStat, "大棚档案统计读取失败"));
        data.put("device", section(METRIC_DAO::deviceStat, "设备档案统计读取失败"));
        // 第15周接通：环境采样、报警事件、待办任务；时间字段各自不同，见 timeBasis。
        data.put("sampling", section(() -> METRIC_DAO.samplingStat(start, end), "环境采样统计读取失败"));
        data.put("alarm", section(() -> METRIC_DAO.alarmStat(start, end), "报警事件统计读取失败"));
        data.put("todo", section(() -> METRIC_DAO.todoStat(start, end), "待办任务统计读取失败"));
        return data;
    }

    @FunctionalInterface
    private interface MetricCall {
        JSONObject read() throws Exception;
    }

    /** 单来源失败不影响整页：返回 available=false + status=error，前端据此显示“读取失败”。 */
    private JSONObject section(MetricCall call, String failLabel) throws JSONException {
        try {
            return call.read();
        } catch (Exception e) {
            log(failLabel, e);
            return new JSONObject()
                    .put("available", false)
                    .put("status", "error")
                    .put("readAt", SECONDS.format(LocalDateTime.now()))
                    .put("reason", failLabel);
        }
    }

    private LogQuery rangeQuery(HttpServletRequest request) {
        LogQuery query = new LogQuery();
        String start = value(request.getParameter("startDate"));
        String end = value(request.getParameter("endDate"));
        if (start.isEmpty() || !isDate(start)) {
            start = LocalDate.now().minusDays(6).toString();
        }
        if (end.isEmpty() || !isDate(end)) {
            end = LocalDate.now().toString();
        }
        query.setStartDate(start);
        query.setEndDate(end);
        query.setPageSize(10);
        query.setPage(1);
        return query;
    }

    private JSONObject rangeInfo(LogQuery query) throws JSONException {
        return new JSONObject()
                .put("startDate", query.getStartDate())
                .put("endDate", query.getEndDate())
                .put("label", "按业务时间 " + query.getStartDate() + " 00:00 至 "
                        + LocalDate.parse(query.getEndDate()).plusDays(1) + " 00:00（不含）");
    }

    private void ok(HttpServletResponse response, Object data) throws IOException {
        try {
            JSONObject body = new JSONObject();
            body.put("result_code", 0);
            body.put("result_msg", "ok");
            body.put("data", data);
            response.setStatus(200);
            response.getWriter().print(body.toString());
        } catch (JSONException e) {
            throw new IOException(e);
        }
    }

    private void reject(HttpServletResponse response, int status, String message) throws IOException {
        try {
            JSONObject body = new JSONObject();
            body.put("result_code", status);
            body.put("result_msg", message);
            body.put("data", new JSONObject());
            response.setStatus(status);
            response.getWriter().print(body.toString());
        } catch (JSONException e) {
            throw new IOException(e);
        }
    }

    private static Map<?, ?> loginUser(HttpServletRequest request) {
        Object user = request.getSession(false) == null
                ? null : request.getSession(false).getAttribute("loginUser");
        return user instanceof Map ? (Map<?, ?>) user : null;
    }

    private static String value(String text) {
        return text == null ? "" : text.trim();
    }

    private static boolean isDate(String text) {
        try {
            LocalDate.parse(text);
            return true;
        } catch (RuntimeException e) {
            return false;
        }
    }

    private static int parseInt(Object value, int fallback) {
        try {
            return Integer.parseInt(String.valueOf(value));
        } catch (RuntimeException e) {
            return fallback;
        }
    }
}
