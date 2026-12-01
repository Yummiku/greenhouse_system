package greenhouse.work;

import static greenhouse.work.WorkTaskServlet.*;

import device.dao.Db;
import greenhouse.config.LocalSettings;
import jakarta.servlet.annotation.WebServlet;
import jakarta.servlet.http.*;
import org.json.*;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.sql.*;
import java.time.DateTimeException;
import java.util.*;

@WebServlet("/api/mini/work-notices")
public class MiniWorkNoticeServlet extends HttpServlet {
    @Override protected void doGet(HttpServletRequest q, HttpServletResponse response) throws IOException {
        q.setCharacterEncoding("UTF-8");
        response.setContentType("application/json;charset=UTF-8");
        response.setHeader("Cache-Control", "no-store");
        try {
            String token = q.getHeader("X-Week08-Token");
            if (token == null || !token.matches("[a-f0-9]{64}")) throw new Problem(401, "请重新登录小程序");
            String appId = LocalSettings.get("week08.wxAppId", "WEEK08_WX_APPID", "");
            if (appId.isBlank()) throw new Problem(503, "小程序 AppID 尚未配置");
            String action = parameter(q, "action");
            if (!Set.of("list", "detail").contains(action)) throw new Problem(400, "不支持的操作");
            String hash = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                .digest(token.getBytes(StandardCharsets.UTF_8)));
            try (Connection db = new Db("greenhouse_system").getConnection()) {
                String prefix = rows(db, """
                    SELECT TABLE_NAME FROM information_schema.TABLES
                    WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='week08_login_session'
                    """).length() == 1 ? "week08" : "wechat";
                JSONArray users = rows(db, """
                    SELECT u.id FROM %1$s_login_session s
                    JOIN %1$s_user_bind b ON b.appid=s.appid AND b.openid=s.openid
                    JOIN todo_login_user u ON u.id=b.user_id
                    WHERE s.token_hash=? AND s.appid=? AND s.expires_at>NOW() AND s.created_at>u.updated_at
                    AND u.status='active' AND u.role_id IN (1,2,3)
                    """.formatted(prefix), hash, appId);
                if (users.length() != 1) throw new Problem(401, "登录已过期或账号状态已变化，请重新登录");
                // The mobile view intentionally applies the public published-only scope to every role.
                Actor reader = new Actor(users.getJSONObject(0).getLong("id"), 3);
                reply(response, 200, "成功", WorkNoticeServlet.readItems(db, reader, action, q));
            }
        } catch (Problem failure) {
            reply(response, failure.status, failure.getMessage(), null);
        } catch (IllegalArgumentException | DateTimeException failure) {
            reply(response, 400, "请求参数无效", null);
        } catch (SQLException | JSONException | NoSuchAlgorithmException failure) {
            log("小程序公告读取失败", failure);
            reply(response, 500, "公告读取失败，请重试", null);
        }
    }
}
