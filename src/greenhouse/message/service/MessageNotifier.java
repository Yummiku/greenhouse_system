package greenhouse.message.service;

import greenhouse.message.dao.PersonalMessageDao;

import java.sql.SQLException;

public final class MessageNotifier {

    public static final String TYPE_NOTICE = "notice";
    public static final String TYPE_TASK = "task";
    public static final String TYPE_SYSTEM = "system";

    private static final int TITLE_MAX = 200;
    private static final int CONTENT_MAX = 5000;
    private static final int TYPE_MAX = 50;

    private static final PersonalMessageDao MESSAGE_DAO = new PersonalMessageDao();

    private MessageNotifier() {
    }

    public static long notify(int recipientId, String title, String content, String messageType)
            throws SQLException {
        Integer systemSender = MESSAGE_DAO.findSystemSenderId();
        if (systemSender == null) {
            throw new IllegalStateException("未找到状态为active的系统管理员账号，无法确定默认发送人");
        }
        return notify(systemSender.intValue(), recipientId, title, content, messageType);
    }

    public static long notify(int senderId, int recipientId, String title,
                              String content, String messageType)
            throws SQLException {

        if (senderId <= 0) {
            throw new IllegalArgumentException("发送人id必须为正整数");
        }
        if (recipientId <= 0) {
            throw new IllegalArgumentException("接收人id必须为正整数");
        }
        if (!MESSAGE_DAO.activeUserExists(recipientId)) {
            throw new IllegalArgumentException("接收人不存在或已停用：" + recipientId);
        }
        if (!MESSAGE_DAO.activeUserExists(senderId)) {
            throw new IllegalArgumentException("发送人不存在或已停用：" + senderId);
        }
        if (recipientId == senderId) {
            throw new IllegalArgumentException("不能给自己发送消息");
        }

        String safeTitle = title == null ? "" : title.trim();
        if (safeTitle.isEmpty()) {
            throw new IllegalArgumentException("消息标题不能为空");
        }
        if (safeTitle.length() > TITLE_MAX) {
            safeTitle = safeTitle.substring(0, TITLE_MAX);
        }

        String safeContent = content == null ? "" : content.trim();
        if (safeContent.length() > CONTENT_MAX) {
            safeContent = safeContent.substring(0, CONTENT_MAX);
        }

        String safeType = normalType(messageType);

        return MESSAGE_DAO.createSent(senderId, recipientId, safeTitle, safeContent, safeType);
    }

    private static String normalType(String messageType) {
        if (messageType == null) {
            return TYPE_SYSTEM;
        }
        String type = messageType.trim();
        if (type.isEmpty()) {
            return TYPE_SYSTEM;
        }
        if (type.length() > TYPE_MAX) {
            type = type.substring(0, TYPE_MAX);
        }
        if (TYPE_NOTICE.equals(type) || TYPE_TASK.equals(type) || TYPE_SYSTEM.equals(type)) {
            return type;
        }
        return TYPE_SYSTEM;
    }
}
