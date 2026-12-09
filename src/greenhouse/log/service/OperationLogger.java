package greenhouse.log.service;

import greenhouse.log.dao.LogDao;

import java.util.Map;
import java.util.UUID;

public final class OperationLogger {

    public static final String RESULT_SUCCESS = "success";
    public static final String RESULT_FAILED = "failed";
    public static final String RESULT_DENIED = "denied";

    private static final LogDao DAO = new LogDao();

    private OperationLogger() {
    }

    public static void success(Map<?, ?> actor, String module, String action,
                               String targetId, String targetName, String summary) {
        record(actor, module, action, targetId, targetName, RESULT_SUCCESS, "", summary);
    }

    public static void failed(Map<?, ?> actor, String module, String action,
                              String targetId, String reasonCode, String summary) {
        record(actor, module, action, targetId, "", RESULT_FAILED, reasonCode, summary);
    }

    public static void denied(Map<?, ?> actor, String module, String action,
                              String targetId, String summary) {
        record(actor, module, action, targetId, "", RESULT_DENIED, "no_permission", summary);
    }

    public static void record(Map<?, ?> actor, String module, String action,
                              String targetId, String targetName,
                              String result, String reasonCode, String summary) {
        Integer operatorId = parseInt(actor == null ? null : actor.get("id"));
        Integer roleId = parseInt(actor == null ? null : actor.get("roleId"));
        String operatorName = actor == null ? "" : String.valueOf(actor.get("displayName"));
        String traceId = UUID.randomUUID().toString().replace("-", "").substring(0, 16);
        try {
            DAO.insertOperation(operatorId, operatorName, roleId, module, action,
                    targetId, targetName, result, reasonCode, summary, traceId);
        } catch (Throwable e) {
            System.err.println("[OP_LOG_FAILED] module=" + module + " action=" + action
                    + " target=" + targetId + " result=" + result
                    + " operator=" + (operatorId == null ? "-" : operatorId)
                    + " trace=" + traceId + " error=" + e.getClass().getSimpleName());
        }
    }

    private static Integer parseInt(Object value) {
        if (value == null) {
            return null;
        }
        try {
            return Integer.valueOf(String.valueOf(value));
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
