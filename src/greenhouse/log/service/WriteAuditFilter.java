package greenhouse.log.service;

import jakarta.servlet.Filter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import java.io.IOException;
import java.util.Map;

/**
 * 写操作审计：为没有内嵌日志调用的模块补一层统一的操作日志。
 * 只记录 POST（项目约定写操作必须 POST），GET 查询不记录；不读取、不改写响应体。
 * 记录失败只写系统日志，不影响业务请求本身。
 * 已内嵌 OperationLogger 的接口（消息、用户维护）不要重复映射本过滤器，避免重复记录。
 */
public class WriteAuditFilter implements Filter {

    @Override
    public void doFilter(ServletRequest servletRequest, ServletResponse servletResponse,
                         FilterChain chain) throws IOException, ServletException {

        HttpServletRequest request = (HttpServletRequest) servletRequest;
        HttpServletResponse response = (HttpServletResponse) servletResponse;

        if (!"POST".equalsIgnoreCase(request.getMethod())) {
            chain.doFilter(request, response);
            return;
        }

        request.setCharacterEncoding("UTF-8");
        Map<?, ?> actor = loginUser(request);
        String path = request.getServletPath();
        String action = trimmed(request.getParameter("action"));
        String module = moduleOf(path, action);

        boolean completed = false;
        try {
            chain.doFilter(request, response);
            completed = true;
        } finally {
            if (actor != null) {
                int status = response.getStatus();
                String result = !completed ? "failed" : status == 200 ? "success"
                        : status == 403 ? "denied"
                        : "failed";
                String reason = !completed ? "request_exception" : status == 200 ? "ok"
                        : status == 403 ? "no_permission"
                        : status == 400 ? "validation_failed"
                        : status == 409 ? "conflict"
                        : "db_error";
                try {
                    OperationLogger.record(actor, module, actionLabel(action),
                            targetOf(request), "", result, reason,
                            "HTTP " + status + (action.isEmpty() ? "" : "，action=" + action));
                } catch (RuntimeException ignored) {
                    // OperationLogger 内部已兜底，这里再兜一层，任何情况都不影响业务响应。
                }
            }
        }
    }

    private String moduleOf(String path, String action) {
        if ("/api/greenhouses".equals(path)) return "大棚档案";
        if ("/api/greenhouse-ext".equals(path)) {
            if (action.startsWith("device_") || "bind".equals(action) || "unbind".equals(action)) {
                return "设备绑定";
            }
            if (action.startsWith("batch_")) return "种植批次";
            if (action.startsWith("geo_")) return "大棚地图";
        }
        return "业务维护";
    }

    private String actionLabel(String action) {
        switch (action) {
            case "create": return "新增大棚";
            case "update": return "编辑大棚";
            case "delete": return "删除大棚";
            case "device_create": return "新增设备";
            case "bind": return "绑定设备";
            case "unbind": return "解绑设备";
            case "batch_save": return "保存种植批次";
            case "batch_delete": return "删除种植批次";
            case "geo_save": return "保存大棚定位";
            case "geo_clear": return "清除大棚定位";
            default: return action.isEmpty() ? "写操作" : action;
        }
    }

    private String targetOf(HttpServletRequest request) {
        for (String key : new String[]{"greenhouse_id", "device_pk", "id"}) {
            String value = trimmed(request.getParameter(key));
            if (!value.isEmpty()) return value;
        }
        return "";
    }

    private static Map<?, ?> loginUser(HttpServletRequest request) {
        Object user = request.getSession(false) == null
                ? null : request.getSession(false).getAttribute("loginUser");
        return user instanceof Map ? (Map<?, ?>) user : null;
    }

    private static String trimmed(String text) {
        return text == null ? "" : text.trim();
    }
}
