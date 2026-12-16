package greenhouse.greenhouse;

import static greenhouse.greenhouse.GreenhouseServlet.*;

import device.dao.Db;
import greenhouse.config.LocalSettings;
import greenhouse.environment.EnvironmentDao;
import greenhouse.environment.FreshnessPolicy;
import jakarta.servlet.annotation.WebServlet;
import jakarta.servlet.http.*;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.*;
import java.util.*;
import org.json.*;

/**
 * 小程序环境查询接口（第15周，唐昕煜）。
 *
 * <p>只读，供 miniprogram-greenhouse 的“环境查询/趋势”两个页面使用。
 * 身份沿用大盘小程序已有的做法：请求头 X-Week08-Token，服务端用 token 的 SHA-256
 * 去 week08/wechat 登录会话表里换绑定用户，不接受 PC 会话，也不接受客户端传 user_id/role_id。
 *
 * <p>数据结构与网页端一致：最新值给 cards，历史给 items，趋势给 points，
 * 这样同一份数据两个端显示的口径不会分叉。
 */
@WebServlet("/api/mini/environment")
public class MiniEnvironmentServlet extends HttpServlet {

    @Override
    protected void doGet(HttpServletRequest q, HttpServletResponse p) throws IOException {
        p.setContentType("application/json;charset=UTF-8");
        p.setHeader("Cache-Control", "no-store");
        String appid = LocalSettings.get("week08.wxAppId", "WEEK08_WX_APPID", "");
        if (appid.isBlank()) {
            reply(p, 503, "小程序AppID尚未配置", null);
            return;
        }
        String token = q.getHeader("X-Week08-Token");
        if (token == null || !token.matches("[a-f0-9]{64}")) {
            reply(p, 401, "请重新登录小程序", null);
            return;
        }
        try (Connection c = new Db("greenhouse_system").getConnection()) {
            String prefix = rows(c,
                    "SELECT TABLE_NAME FROM information_schema.TABLES WHERE"
                            + " TABLE_SCHEMA=DATABASE() AND TABLE_NAME='week08_login_session'",
                    List.of()).length() > 0 ? "week08" : "wechat";
            String hash = HexFormat.of().formatHex(
                    MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8)));
            JSONArray users = rows(c,
                    "SELECT u.id,u.role_id,u.status,u.updated_at,s.created_at issued_at FROM "
                            + prefix + "_login_session s JOIN " + prefix + "_user_bind b"
                            + " ON b.appid=s.appid AND b.openid=s.openid JOIN todo_login_user u"
                            + " ON u.id=b.user_id WHERE s.token_hash=? AND s.appid=? AND s.expires_at>NOW()",
                    List.of(hash, appid));
            if (users.length() != 1) {
                reply(p, 401, "登录已过期或未绑定平台账号", null);
                return;
            }
            JSONObject u = users.getJSONObject(0);
            if (!"active".equals(u.getString("status"))
                    || !Set.of(1, 2, 3).contains(u.getInt("role_id"))
                    || !Timestamp.valueOf(u.getString("issued_at"))
                            .after(Timestamp.valueOf(u.getString("updated_at")))) {
                reply(p, 401, "账号状态或权限已变化，请重新登录", null);
                return;
            }
            if (q.getParameter("user_id") != null || q.getParameter("role_id") != null) {
                reply(p, 403, "不得指定其他身份", null);
                return;
            }
            serve(c, q, p);
        } catch (IllegalArgumentException e) {
            reply(p, 400, e.getMessage(), null);
        } catch (Exception e) {
            reply(p, 500, "处理失败：" + e.getClass().getSimpleName()
                    + (e.getMessage() == null ? "" : " - " + e.getMessage()), null);
        }
    }

    private void serve(Connection c, HttpServletRequest q, HttpServletResponse p)
            throws SQLException, JSONException, IOException {
        EnvironmentDao dao = new EnvironmentDao();
        long greenhouseId = number(q.getParameter("greenhouse_id"), 0);
        if (greenhouseId <= 0) {
            throw new IllegalArgumentException("缺少大棚参数");
        }
        if (dao.greenhouse(c, greenhouseId) == null) {
            reply(p, 404, "大棚不存在", null);
            return;
        }
        String action = param(q, "action", "latest");
        switch (action) {
            case "latest" -> {
                Integer devicePk = q.getParameter("device_pk") == null
                        ? null : (int) number(q.getParameter("device_pk"), 0);
                JSONArray cards = dao.latest(c, greenhouseId, devicePk);
                Timestamp now = new Timestamp(System.currentTimeMillis());
                for (int i = 0; i < cards.length(); i++) {
                    JSONObject card = cards.getJSONObject(i);
                    JSONObject sample = card.optJSONObject("sample");
                    if (sample == null) {
                        card.put("stale", false);
                        card.put("age_seconds", -1);
                        continue;
                    }
                    Timestamp t = EnvironmentDao.parseTime(sample.optString("sample_time"), "采样时间");
                    long age = t == null ? -1 : Math.max(0, (now.getTime() - t.getTime()) / 1000);
                    long staleSeconds = FreshnessPolicy.seconds(sample.optString("source", ""));
                    card.put("age_seconds", age);
                    card.put("stale_after_seconds", staleSeconds);
                    card.put("stale", age < 0 || age > staleSeconds);
                }
                reply(p, 200, "成功", new JSONObject()
                        .put("greenhouse_id", greenhouseId)
                        .put("server_time", EnvironmentDao.time(now))
                        .put("cards", cards));
            }
            case "list" -> {
                EnvironmentDao.Filter f = new EnvironmentDao.Filter().greenhouseId(greenhouseId);
                if (q.getParameter("metric_type") != null && !q.getParameter("metric_type").isBlank()) {
                    f.metricType(q.getParameter("metric_type").trim());
                }
                if (q.getParameter("device_pk") != null && !q.getParameter("device_pk").isBlank()) {
                    f.devicePk((int) number(q.getParameter("device_pk"), 0));
                }
                int listHours = (int) number(q.getParameter("hours"), 0);
                if (listHours > 0) {
                    f.from(new Timestamp(System.currentTimeMillis()
                            - Math.min(listHours, 720) * 3600_000L));
                }
                int page = (int) Math.max(1, number(q.getParameter("page"), 1));
                int size = (int) Math.min(50, Math.max(1, number(q.getParameter("size"), 10)));
                String sort = param(q, "sort", "sample_time");
                String dir = "asc".equalsIgnoreCase(param(q, "dir", "desc")) ? "asc" : "desc";
                reply(p, 200, "成功", new JSONObject()
                        .put("total", dao.count(c, f))
                        .put("page", page)
                        .put("size", size)
                        .put("items", dao.list(c, f, sort, dir, page, size)));
            }
            case "trend" -> {
                EnvironmentDao.Filter f = new EnvironmentDao.Filter().greenhouseId(greenhouseId);
                if (q.getParameter("metric_type") != null && !q.getParameter("metric_type").isBlank()) {
                    f.metricType(q.getParameter("metric_type").trim());
                }
                if (q.getParameter("device_pk") != null && !q.getParameter("device_pk").isBlank()) {
                    f.devicePk((int) number(q.getParameter("device_pk"), 0));
                }
                int hours = (int) Math.min(168, Math.max(1, number(q.getParameter("hours"), 24)));
                f.from(new Timestamp(System.currentTimeMillis() - hours * 3600_000L));
                reply(p, 200, "成功", new JSONObject()
                        .put("hours", hours)
                        .put("points", dao.trend(c, f, 240)));
            }
            case "devices" -> {
                JSONArray items = new JSONArray();
                try (PreparedStatement s = c.prepareStatement(
                        "SELECT b.device_pk, b.metric_type, b.unit, b.control_purpose, d.device_id, d.device_name, "
                                + "d.device_type FROM greenhouse_device_binding b "
                                + "LEFT JOIN device_file d ON d.id=b.device_pk "
                                + "WHERE b.greenhouse_id=? AND b.metric_type<>'control' ORDER BY b.device_pk")) {
                    s.setLong(1, greenhouseId);
                    try (ResultSet r = s.executeQuery()) {
                        while (r.next()) {
                            items.put(new JSONObject()
                                    .put("device_pk", r.getInt("device_pk"))
                                    .put("metric_type", r.getString("metric_type"))
                                    .put("unit", r.getString("unit"))
                                    .put("control_purpose", r.getString("control_purpose"))
                                    .put("device_code", r.getString("device_id"))
                                    .put("device_name", r.getString("device_name"))
                                    .put("device_type", r.getString("device_type")));
                        }
                    }
                }
                reply(p, 200, "成功", new JSONObject().put("items", items));
            }
            default -> reply(p, 400, "未知操作", null);
        }
    }

    private static long number(String text, long fallback) {
        if (text == null || text.isBlank()) {
            return fallback;
        }
        try {
            return Long.parseLong(text.trim());
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("参数格式错误");
        }
    }
}
