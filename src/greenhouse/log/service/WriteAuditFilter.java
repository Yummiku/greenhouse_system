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
                boolean success = completed && status >= 200 && status < 400;
                String result = success ? "success"
                        : !completed ? "failed"
                        : status == 403 || status == 401 ? "denied"
                        : "failed";
                String reason = success ? "ok"
                        : !completed ? "request_exception"
                        : status == 403 || status == 401 ? "no_permission"
                        : status == 400 ? "validation_failed"
                        : status == 409 ? "conflict"
                        : status == 404 ? "not_found"
                        : "db_error";
                try {
                    OperationLogger.record(actor, module, actionLabel(module, action),
                            targetOf(request), targetNameOf(request), result, reason,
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
            return "大棚扩展";
        }
        if ("/api/work-tasks".equals(path)) return "待办任务";
        if ("/api/work-notices".equals(path)) return "通知公告";
        if ("/api/environment".equals(path)) return "环境采样";
        if ("/api/threshold".equals(path)) return "阈值规则";
        if ("/api/alarms".equals(path)) return "报警事件";
        return "业务维护";
    }

    private String actionLabel(String module, String action) {
        switch (action) {
            case "create": return "待办任务".equals(module) ? "新建待办" : "新增";
            case "update": return "编辑";
            case "delete": return "删除";
            case "edit": return "编辑待办";
            case "start": return "开始待办";
            case "complete": return "完成待办";
            case "reassign": return "改派待办";
            case "device_create": return "新增设备";
            case "bind": return "绑定设备";
            case "unbind": return "解绑设备";
            case "batch_save": return "保存种植批次";
            case "batch_delete": return "删除种植批次";
            case "geo_save": return "保存大棚定位";
            case "geo_clear": return "清除大棚定位";
            case "publish": return "发布公告";
            case "save": return "保存公告";
            case "confirm": return "确认报警";
            case "handle": return "处理报警";
            case "close_invalid": return "失效关闭";
            case "retry": return "重试判定";
            case "enable": return "启用";
            case "disable": return "停用";
            default: return action.isEmpty() ? "写操作" : action;
        }
    }

    private String targetOf(HttpServletRequest request) {
        for (String key : new String[]{"greenhouse_id", "device_pk", "task_id", "message_id",
                "notice_id", "sample_id", "rule_id", "id"}) {
            String value = trimmed(request.getParameter(key));
            if (!value.isEmpty()) return value;
        }
        return "";
    }

    private String targetNameOf(HttpServletRequest request) {
        for (String key : new String[]{"title", "name", "subject"}) {
            String value = trimmed(request.getParameter(key));
            if (!value.isEmpty()) {
                return value.length() > 80 ? value.substring(0, 80) : value;
            }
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
