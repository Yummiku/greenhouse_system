package greenhouse.message.dao;

import device.dao.Db;
import greenhouse.message.entity.MessagePage;
import greenhouse.message.entity.MessageQuery;
import greenhouse.message.entity.MessageStats;
import greenhouse.message.entity.PersonalMessage;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

public class PersonalMessageDao {

    private static final String DB_NAME = "greenhouse_system";

    private static final String COLUMNS = "id, title, content, message_type, sender_id, "
            + "recipient_id, send_status, sent_at, read_at, withdrawn_at, "
            + "recipient_deleted, created_at, updated_at";

    public MessagePage searchInbox(int recipientId, MessageQuery query) throws SQLException {
        Condition condition = inboxCondition(recipientId, query, true);

        Db db = new Db(DB_NAME);
        try {
            Connection connection = db.getConnection();
            long total = count(connection, condition);
            List<PersonalMessage> list = fetch(connection, condition,
                    sortColumn(query, "sentAt"), sortDirection(query),
                    query.getOffset(), query.getPageSize());
            return new MessagePage(list, total, query.getPage(), query.getPageSize());
        } finally {
            db.close();
        }
    }

    public MessagePage searchOutbox(int senderId, boolean onlyMine, MessageQuery query)
            throws SQLException {

        Condition condition = outboxCondition(senderId, onlyMine, query);

        Db db = new Db(DB_NAME);
        try {
            Connection connection = db.getConnection();
            long total = count(connection, condition);
            List<PersonalMessage> list = fetch(connection, condition,
                    sortColumn(query, "createdAt"), sortDirection(query),
                    query.getOffset(), query.getPageSize());
            return new MessagePage(list, total, query.getPage(), query.getPageSize());
        } finally {
            db.close();
        }
    }

    public MessageStats statsInbox(int recipientId, MessageQuery query) throws SQLException {
        Condition condition = inboxCondition(recipientId, query, false);

        Db db = new Db(DB_NAME);
        try {
            Connection connection = db.getConnection();

            long total = 0;
            long unread = 0;
            long read = 0;
            long unreadAlarms = 0;
            String countSql = "SELECT COUNT(*) AS total, "
                    + "SUM(CASE WHEN read_at IS NULL THEN 1 ELSE 0 END) AS unread_count, "
                    + "SUM(CASE WHEN read_at IS NOT NULL THEN 1 ELSE 0 END) AS read_count, "
                    + "SUM(CASE WHEN read_at IS NULL AND message_type = '"
                    + PersonalMessage.TYPE_ALARM + "' THEN 1 ELSE 0 END) AS unread_alarms "
                    + "FROM personal_message " + condition.sql;
            try (PreparedStatement statement = connection.prepareStatement(countSql)) {
                bind(statement, condition.params);
                try (ResultSet resultSet = statement.executeQuery()) {
                    if (resultSet.next()) {
                        total = resultSet.getLong("total");
                        unread = resultSet.getLong("unread_count");
                        read = resultSet.getLong("read_count");
                        unreadAlarms = resultSet.getLong("unread_alarms");
                    }
                }
            }

            MessageStats stats = new MessageStats(total, unread, read, unreadAlarms);
            String typeSql = "SELECT message_type, COUNT(*) AS type_count "
                    + "FROM personal_message " + condition.sql
                    + " GROUP BY message_type ORDER BY type_count DESC";
            try (PreparedStatement statement = connection.prepareStatement(typeSql)) {
                bind(statement, condition.params);
                try (ResultSet resultSet = statement.executeQuery()) {
                    while (resultSet.next()) {
                        stats.putType(resultSet.getString("message_type"),
                                resultSet.getLong("type_count"));
                    }
                }
            }
            return stats;
        } finally {
            db.close();
        }
    }

    public PersonalMessage findById(long id) throws SQLException {
        String sql = "SELECT " + COLUMNS + " FROM personal_message WHERE id = ?";

        Db db = new Db(DB_NAME);
        try {
            Connection connection = db.getConnection();
            try (PreparedStatement statement = connection.prepareStatement(sql)) {
                statement.setLong(1, id);
                try (ResultSet resultSet = statement.executeQuery()) {
                    return resultSet.next() ? readRow(resultSet) : null;
                }
            }
        } finally {
            db.close();
        }
    }

    public long createDraft(int senderId, int recipientId, String title,
                            String content, String messageType) throws SQLException {

        String sql = "INSERT INTO personal_message"
                + "(title, content, message_type, sender_id, recipient_id, send_status) "
                + "VALUES(?, ?, ?, ?, ?, 'draft')";

        Db db = new Db(DB_NAME);
        try {
            Connection connection = db.getConnection();
            try (PreparedStatement statement = connection.prepareStatement(
                    sql, Statement.RETURN_GENERATED_KEYS)) {
                statement.setString(1, title);
                statement.setString(2, content);
                statement.setString(3, messageType);
                statement.setInt(4, senderId);
                statement.setInt(5, recipientId);
                statement.executeUpdate();
                try (ResultSet keys = statement.getGeneratedKeys()) {
                    if (!keys.next()) {
                        throw new SQLException("未取得新建草稿的主键");
                    }
                    return keys.getLong(1);
                }
            }
        } finally {
            db.close();
        }
    }

    public int sendDraft(long id, int senderId) throws SQLException {
        String sql = "UPDATE personal_message "
                + "SET send_status = 'sent', sent_at = NOW() "
                + "WHERE id = ? AND sender_id = ? "
                + "AND send_status = 'draft' AND withdrawn_at IS NULL";

        Db db = new Db(DB_NAME);
        try {
            Connection connection = db.getConnection();
            try (PreparedStatement statement = connection.prepareStatement(sql)) {
                statement.setLong(1, id);
                statement.setInt(2, senderId);
                return statement.executeUpdate();
            }
        } finally {
            db.close();
        }
    }

    public int markRead(long id, int recipientId) throws SQLException {
        String sql = "UPDATE personal_message "
                + "SET read_at = NOW() "
                + "WHERE id = ? AND recipient_id = ? "
                + "AND send_status = 'sent' "
                + "AND withdrawn_at IS NULL "
                + "AND recipient_deleted = 0 "
                + "AND read_at IS NULL";

        Db db = new Db(DB_NAME);
        try {
            Connection connection = db.getConnection();
            try (PreparedStatement statement = connection.prepareStatement(sql)) {
                statement.setLong(1, id);
                statement.setInt(2, recipientId);
                return statement.executeUpdate();
            }
        } finally {
            db.close();
        }
    }

    public int deleteForRecipient(long id, int recipientId) throws SQLException {
        String sql = "UPDATE personal_message "
                + "SET recipient_deleted = 1, updated_at = NOW() "
                + "WHERE id = ? AND recipient_id = ? "
                + "AND send_status = 'sent' "
                + "AND withdrawn_at IS NULL "
                + "AND read_at IS NOT NULL "
                + "AND recipient_deleted = 0";

        Db db = new Db(DB_NAME);
        try {
            Connection connection = db.getConnection();
            try (PreparedStatement statement = connection.prepareStatement(sql)) {
                statement.setLong(1, id);
                statement.setInt(2, recipientId);
                return statement.executeUpdate();
            }
        } finally {
            db.close();
        }
    }

    public int withdraw(long id, int senderId, boolean allSenders) throws SQLException {
        String sql = "UPDATE personal_message "
                + "SET send_status = 'withdrawn', withdrawn_at = NOW() "
                + "WHERE id = ? "
                + (allSenders ? "" : "AND sender_id = ? ")
                + "AND send_status = 'sent' AND withdrawn_at IS NULL";

        Db db = new Db(DB_NAME);
        try {
            Connection connection = db.getConnection();
            try (PreparedStatement statement = connection.prepareStatement(sql)) {
                statement.setLong(1, id);
                if (!allSenders) {
                    statement.setInt(2, senderId);
                }
                return statement.executeUpdate();
            }
        } finally {
            db.close();
        }
    }

    public int deleteDraft(long id, int senderId) throws SQLException {
        String sql = "DELETE FROM personal_message "
                + "WHERE id = ? AND sender_id = ? "
                + "AND send_status = 'draft' AND withdrawn_at IS NULL";

        Db db = new Db(DB_NAME);
        try {
            Connection connection = db.getConnection();
            try (PreparedStatement statement = connection.prepareStatement(sql)) {
                statement.setLong(1, id);
                statement.setInt(2, senderId);
                return statement.executeUpdate();
            }
        } finally {
            db.close();
        }
    }

    public long createSent(int senderId, int recipientId, String title,
                           String content, String messageType) throws SQLException {
        Db db = new Db(DB_NAME);
        try {
            return createSent(db.getConnection(), senderId, recipientId, title, content, messageType);
        } finally {
            db.close();
        }
    }

    /** Uses the caller's connection, so inserts can commit with the triggering business record. */
    public static long createSent(Connection connection, int senderId, int recipientId, String title,
                                  String content, String messageType) throws SQLException {
        String sql = "INSERT INTO personal_message"
                + "(title, content, message_type, sender_id, recipient_id, send_status, sent_at) "
                + "VALUES(?, ?, ?, ?, ?, 'sent', NOW())";
        try (PreparedStatement statement = connection.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS)) {
            statement.setString(1, title);
            statement.setString(2, content);
            statement.setString(3, messageType);
            statement.setInt(4, senderId);
            statement.setInt(5, recipientId);
            statement.executeUpdate();
            try (ResultSet keys = statement.getGeneratedKeys()) {
                if (!keys.next()) {
                    throw new SQLException("未取得生成消息的主键");
                }
                return keys.getLong(1);
            }
        }
    }

    public int updateDraft(long id, int senderId, String title, String content,
                           String messageType, int recipientId) throws SQLException {

        String sql = "UPDATE personal_message "
                + "SET title = ?, content = ?, message_type = ?, recipient_id = ?, "
                + "updated_at = NOW() "
                + "WHERE id = ? AND sender_id = ? "
                + "AND send_status = 'draft' AND withdrawn_at IS NULL";

        Db db = new Db(DB_NAME);
        try {
            Connection connection = db.getConnection();
            try (PreparedStatement statement = connection.prepareStatement(sql)) {
                statement.setString(1, title);
                statement.setString(2, content);
                statement.setString(3, messageType);
                statement.setInt(4, recipientId);
                statement.setLong(5, id);
                statement.setInt(6, senderId);
                return statement.executeUpdate();
            }
        } finally {
            db.close();
        }
    }

    public boolean userExists(int userId) throws SQLException {
        return activeUserExists(userId);
    }

    public boolean activeUserExists(int userId) throws SQLException {
        String sql = "SELECT 1 FROM todo_login_user "
                + "WHERE id = ? AND role_id IN (1, 2, 3) AND status = 'active'";

        Db db = new Db(DB_NAME);
        try {
            Connection connection = db.getConnection();
            try (PreparedStatement statement = connection.prepareStatement(sql)) {
                statement.setInt(1, userId);
                try (ResultSet resultSet = statement.executeQuery()) {
                    return resultSet.next();
                }
            }
        } finally {
            db.close();
        }
    }

    public Integer findActiveUserIdByUsername(String username) throws SQLException {
        String sql = "SELECT id FROM todo_login_user "
                + "WHERE username = ? AND role_id IN (1, 2, 3) AND status = 'active' LIMIT 1";

        Db db = new Db(DB_NAME);
        try {
            Connection connection = db.getConnection();
            try (PreparedStatement statement = connection.prepareStatement(sql)) {
                statement.setString(1, username);
                try (ResultSet resultSet = statement.executeQuery()) {
                    return resultSet.next() ? Integer.valueOf(resultSet.getInt("id")) : null;
                }
            }
        } finally {
            db.close();
        }
    }

    public Integer findSystemSenderId() throws SQLException {
        Db db = new Db(DB_NAME);
        try {
            return findSystemSenderId(db.getConnection());
        } finally {
            db.close();
        }
    }

    public static Integer findSystemSenderId(Connection connection) throws SQLException {
        String sql = "SELECT id FROM todo_login_user "
                + "WHERE role_id = 1 AND status = 'active' ORDER BY id LIMIT 1";
        try (PreparedStatement statement = connection.prepareStatement(sql);
             ResultSet resultSet = statement.executeQuery()) {
            return resultSet.next() ? Integer.valueOf(resultSet.getInt("id")) : null;
        }
    }

    private Condition inboxCondition(int recipientId, MessageQuery query, boolean withReadState) {
        Condition condition = new Condition();
        condition.add(" WHERE recipient_id = ? AND send_status = 'sent' "
                + "AND withdrawn_at IS NULL AND recipient_deleted = 0", recipientId);
        appendCommonFilters(condition, query);

        if (withReadState) {
            if ("unread".equals(query.getReadState())) {
                condition.add(" AND read_at IS NULL");
            } else if ("read".equals(query.getReadState())) {
                condition.add(" AND read_at IS NOT NULL");
            }
        }
        return condition;
    }

    public org.json.JSONObject statsOutbox(int senderId, boolean onlyMine, MessageQuery query)
            throws SQLException, org.json.JSONException {

        Condition condition = new Condition();
        condition.add(" WHERE 1=1");
        if (onlyMine) {
            condition.add(" AND sender_id = ?", senderId);
        }
        appendCommonFilters(condition, query);

        Db db = new Db(DB_NAME);
        try {
            Connection connection = db.getConnection();
            org.json.JSONObject data = new org.json.JSONObject();
            String sql = "SELECT COUNT(*) AS total,"
                    + " SUM(CASE WHEN send_status='draft' AND withdrawn_at IS NULL THEN 1 ELSE 0 END) AS draft,"
                    + " SUM(CASE WHEN send_status='sent' AND withdrawn_at IS NULL THEN 1 ELSE 0 END) AS sent,"
                    + " SUM(CASE WHEN withdrawn_at IS NOT NULL THEN 1 ELSE 0 END) AS withdrawn"
                    + " FROM personal_message" + condition.sql;
            try (PreparedStatement statement = connection.prepareStatement(sql)) {
                bind(statement, condition.params);
                try (ResultSet rs = statement.executeQuery()) {
                    if (rs.next()) {
                        data.put("total", rs.getLong("total"));
                        data.put("draft", rs.getLong("draft"));
                        data.put("sent", rs.getLong("sent"));
                        data.put("withdrawn", rs.getLong("withdrawn"));
                    }
                }
            }

            org.json.JSONArray byType = new org.json.JSONArray();
            String typeSql = "SELECT message_type, COUNT(*) AS c FROM personal_message"
                    + condition.sql + " GROUP BY message_type ORDER BY c DESC";
            try (PreparedStatement statement = connection.prepareStatement(typeSql)) {
                bind(statement, condition.params);
                try (ResultSet rs = statement.executeQuery()) {
                    while (rs.next()) {
                        String type = rs.getString("message_type");
                        byType.put(new org.json.JSONObject()
                                .put("type", type == null || type.isBlank() ? "未分类" : type)
                                .put("count", rs.getLong("c")));
                    }
                }
            }
            data.put("byType", byType);
            return data;
        } finally {
            db.close();
        }
    }

    private Condition outboxCondition(int senderId, boolean onlyMine, MessageQuery query) {
        Condition condition = new Condition();
        condition.add(" WHERE withdrawn_at IS NULL");
        if (onlyMine) {
            condition.add(" AND sender_id = ?", senderId);
        }
        appendCommonFilters(condition, query);

        String status = query.getSendStatus();
        if ("draft".equals(status) || "sent".equals(status)) {
            condition.add(" AND send_status = ?", status);
        }
        return condition;
    }

    private void appendCommonFilters(Condition condition, MessageQuery query) {
        String keyword = query.getKeyword();
        if (keyword != null && !keyword.isBlank()) {
            String pattern = "%" + keyword.trim() + "%";
            condition.add(" AND (title LIKE ? OR content LIKE ?)", pattern, pattern);
        }
        String type = query.getMessageType();
        if (type != null && !type.isBlank()) {
            condition.add(" AND message_type = ?", type.trim());
        }
        if (query.getFrom() != null) {
            condition.add(" AND created_at >= ?", query.getFrom());
        }
        if (query.getTo() != null) {
            condition.add(" AND created_at < ?", query.getTo());
        }
    }

    private String sortColumn(MessageQuery query, String defaultField) {
        String field = query.getSortField();
        if ("createdAt".equals(field)) return "created_at";
        if ("sentAt".equals(field)) return "sent_at";
        if ("id".equals(field)) return "id";
        return "createdAt".equals(defaultField) ? "created_at" : "sent_at";
    }

    private String sortDirection(MessageQuery query) {
        return "asc".equalsIgnoreCase(query.getSortDir()) ? "ASC" : "DESC";
    }

    private long count(Connection connection, Condition condition) throws SQLException {
        String sql = "SELECT COUNT(*) AS total FROM personal_message " + condition.sql;
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            bind(statement, condition.params);
            try (ResultSet resultSet = statement.executeQuery()) {
                return resultSet.next() ? resultSet.getLong("total") : 0;
            }
        }
    }

    private List<PersonalMessage> fetch(Connection connection, Condition condition,
                                        String sortColumn, String sortDirection,
                                        int offset, int pageSize) throws SQLException {

        String orderExpression = "sent_at".equals(sortColumn)
                ? "COALESCE(sent_at, created_at)" : sortColumn;

        String sql = "SELECT " + COLUMNS + " FROM personal_message " + condition.sql
                + " ORDER BY " + orderExpression + " " + sortDirection
                + ", id " + sortDirection
                + " LIMIT ? OFFSET ?";

        List<PersonalMessage> list = new ArrayList<>();
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            int index = bind(statement, condition.params);
            statement.setInt(index, pageSize);
            statement.setInt(index + 1, offset);
            try (ResultSet resultSet = statement.executeQuery()) {
                while (resultSet.next()) {
                    list.add(readRow(resultSet));
                }
            }
        }
        return list;
    }

    private int bind(PreparedStatement statement, List<Object> params) throws SQLException {
        int index = 1;
        for (Object value : params) {
            if (value instanceof LocalDateTime) {
                statement.setTimestamp(index, Timestamp.valueOf((LocalDateTime) value));
            } else if (value instanceof Integer) {
                statement.setInt(index, (Integer) value);
            } else {
                statement.setString(index, String.valueOf(value));
            }
            index++;
        }
        return index;
    }

    private PersonalMessage readRow(ResultSet resultSet) throws SQLException {
        PersonalMessage message = new PersonalMessage();
        message.setId(resultSet.getLong("id"));
        message.setTitle(resultSet.getString("title"));
        message.setContent(resultSet.getString("content"));
        message.setMessageType(resultSet.getString("message_type"));
        message.setSenderId(resultSet.getInt("sender_id"));
        message.setRecipientId(resultSet.getInt("recipient_id"));
        message.setSendStatus(resultSet.getString("send_status"));
        message.setSentAt(toLocalDateTime(resultSet.getTimestamp("sent_at")));
        message.setReadAt(toLocalDateTime(resultSet.getTimestamp("read_at")));
        message.setWithdrawnAt(toLocalDateTime(resultSet.getTimestamp("withdrawn_at")));
        message.setRecipientDeleted(resultSet.getInt("recipient_deleted"));
        message.setCreatedAt(toLocalDateTime(resultSet.getTimestamp("created_at")));
        message.setUpdatedAt(toLocalDateTime(resultSet.getTimestamp("updated_at")));
        return message;
    }

    private LocalDateTime toLocalDateTime(Timestamp timestamp) {
        return timestamp == null ? null : timestamp.toLocalDateTime();
    }

    private static final class Condition {
        private String sql = "";
        private final List<Object> params = new ArrayList<>();

        private void add(String fragment, Object... values) {
            sql = sql + fragment;
            for (Object value : values) {
                params.add(value);
            }
        }
    }
}
