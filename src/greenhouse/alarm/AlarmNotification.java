package greenhouse.alarm;

import greenhouse.environment.MetricType;
import greenhouse.message.dao.PersonalMessageDao;
import greenhouse.message.entity.PersonalMessage;

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Savepoint;
import java.time.format.DateTimeFormatter;
import java.util.Map;

import static greenhouse.alarm.AlarmDatabase.number;
import static greenhouse.alarm.AlarmDatabase.one;
import static greenhouse.alarm.AlarmDatabase.text;
import static java.lang.System.Logger.Level.WARNING;

/** Writes the notification alongside the new alarm, using the installed inbox. */
final class AlarmNotification {
    private static final System.Logger LOG = System.getLogger(AlarmNotification.class.getName());
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private AlarmNotification() {}

    static void record(Connection connection, long eventId, Map<String, Object> house,
                       CommittedSample sample, String deviceCode, String classification,
                       BigDecimal breachedLimit) throws SQLException {
        // When available, the message and event become visible in the same commit.
        // A missing or broken inbox must not stop alarm processing.
        Savepoint inbox = connection.setSavepoint();
        try {
            writeMessage(connection, eventId, house, sample, deviceCode, classification, breachedLimit);
        } catch (SQLException failure) {
            try {
                connection.rollback(inbox);
            } catch (SQLException rollbackFailure) {
                failure.addSuppressed(rollbackFailure);
                throw failure;
            }
            LOG.log(WARNING, "站内提醒写入失败，报警事件 #{0}，SQLState {1}",
                    eventId, failure.getSQLState());
        }
        connection.releaseSavepoint(inbox);
    }

    private static void writeMessage(Connection connection, long eventId, Map<String, Object> house,
                                     CommittedSample sample, String deviceCode, String classification,
                                     BigDecimal breachedLimit) throws SQLException {
        var manager = one(connection, """
                SELECT u.id FROM greenhouse_file g JOIN todo_login_user u ON u.id=g.manager_id
                WHERE g.id=? AND u.status='active' AND u.role_id IN (1,2,3)
                  AND u.id BETWEEN 1 AND 2147483647
                """, sample.greenhouseId());
        Integer systemSender = PersonalMessageDao.findSystemSenderId(connection);
        Integer recipient = manager == null ? systemSender : Integer.valueOf((int) number(manager, "id"));
        if (recipient == null) {
            LOG.log(WARNING, "报警事件 #{0} 没有可接收站内提醒的负责人或系统管理员", eventId);
            return;
        }

        String metric = MetricType.find(sample.metricType()).orElseThrow().label();
        String source = switch (sample.source()) {
            case REAL -> "实采";
            case SIMULATED -> "模拟";
            case MANUAL -> "人工";
        };
        String name = text(house, "name");
        String title = "报警 #%d · %s · %s%s%s".formatted(eventId, name, metric, classification,
                sample.source() == CommittedSample.Source.SIMULATED ? "（模拟）" : "");
        String content = """
                %s（%s）的%s%s。
                触发读数 %s %s
                触发阈值 %s %s
                设备编号 %s
                采样时间 %s
                数据来源 %s
                """.formatted(name, text(house, "greenhouse_code"), metric, classification,
                sample.value().stripTrailingZeros().toPlainString(), sample.unit(),
                breachedLimit.stripTrailingZeros().toPlainString(), sample.unit(),
                deviceCode, TIME.format(sample.sampleTime()), source).stripTrailing();
        // System messages can be addressed to the account used as their sender.
        PersonalMessageDao.createSent(connection, systemSender == null ? recipient : systemSender,
                recipient, title, content, PersonalMessage.TYPE_ALARM);
    }
}
