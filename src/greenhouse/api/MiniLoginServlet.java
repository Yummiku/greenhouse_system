package greenhouse.api;

import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import java.io.IOException;
import java.sql.SQLException;
import java.util.Map;
import org.json.JSONException;
import org.json.JSONObject;
import user.dao.UserDao;

/**
 * 小程序登录接口（第15周，唐昕煜）。
 *
 * <p>网页登录 {@code /user_center_servlet_action} 成功后会 302 跳首页，并在 302 上换一个新的
 * JSESSIONID（防会话固定）。小程序的 wx.request 跟随重定向后拿不到那次 Set-Cookie，
 * 后续请求就是 401。所以这里单独给小程序一个返回 JSON 的登录入口：
 * 校验逻辑复用同一个 UserDao，登录成功时把新会话 ID 直接放在响应体里，客户端显式带上。
 *
 * <p>只对微信小程序使用；网页端继续走原来的登录流程，不改动公共登录代码。
 */
public class MiniLoginServlet extends HttpServlet {

    @Override
    protected void doPost(HttpServletRequest request, HttpServletResponse response) throws IOException {
        handle(request, response);
    }

    @Override
    protected void doGet(HttpServletRequest request, HttpServletResponse response) throws IOException {
        handle(request, response);
    }

    private void handle(HttpServletRequest request, HttpServletResponse response) throws IOException {
        request.setCharacterEncoding("UTF-8");
        response.setContentType("application/json;charset=UTF-8");
        response.setHeader("Cache-Control", "no-store");

        String username = request.getParameter("username");
        String password = request.getParameter("password");
        if (username == null || password == null
                || username.trim().isEmpty() || password.isEmpty()) {
            reply(response, 400, "请填写账号和密码", null);
            return;
        }
        try {
            Map<String, String> user = new UserDao().login(username.trim(), password);
            if (user == null) {
                reply(response, 401, "账号或密码不正确", null);
                return;
            }
            HttpSession session = request.getSession(true);
            request.changeSessionId();
            session.setAttribute("loginUser", user);
            session.removeAttribute("userCsrfToken");

            JSONObject data = new JSONObject();
            data.put("session_id", session.getId());
            data.put("username", username.trim());
            data.put("role_id", String.valueOf(user.get("roleId")));
            data.put("display_name", user.get("displayName") == null ? "" : String.valueOf(user.get("displayName")));
            reply(response, 200, "登录成功", data);
        } catch (SQLException e) {
            reply(response, 500, "登录查询失败：" + e.getMessage(), null);
        } catch (JSONException e) {
            reply(response, 500, "响应组装失败", null);
        }
    }

    private static void reply(HttpServletResponse response, int status, String message, JSONObject data)
            throws IOException {
        response.setStatus(status);
        JSONObject body = new JSONObject();
        try {
            body.put("result_code", status == 200 ? 0 : status);
            body.put("result_msg", message);
            if (data != null) {
                body.put("data", data);
            }
        } catch (JSONException ignored) {
            // 基本类型组装不会失败
        }
        response.getWriter().write(body.toString());
    }
}
