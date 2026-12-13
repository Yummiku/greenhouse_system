package greenhouse.alarm;

import greenhouse.message.entity.PersonalMessage;

import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.util.Map;

import static greenhouse.alarm.AlarmDatabase.*;
import static greenhouse.alarm.SampleAlarmProcessor.Outcome.*;

/** Exercises the real alarm processor with a private, in-memory database. */
public final class AlarmNotificationCheck {
    private static final String URL =
            "jdbc:h2:mem:alarmNotification;MODE=MySQL;DATABASE_TO_LOWER=TRUE;NON_KEYWORDS=VALUE;DB_CLOSE_DELAY=-1";
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-12-10T03:00:00Z"), ZONE);
    private static final JdbcSampleAlarmProcessor PROCESSOR =
            new JdbcSampleAlarmProcessor(AlarmNotificationCheck::memory, CLOCK);

    private static Connection memory() throws SQLException {
        return DriverManager.getConnection(URL, "sa", "");
    }

    private static void check(boolean matches, String description) {
        if (!matches) throw new AssertionError(description);
        System.out.println("PASS " + description);
    }

    private static void schema(Connection c, String file) throws Exception {
        String mysql = Files.readString(Path.of(file))
                .replaceAll("(?m)^\\s*--.*$", "")
                .replace(" STORED", "")
                .replaceAll("\\) ENGINE=InnoDB[^;]*;", ");");
        for (String statement : mysql.split(";")) {
            if (statement.stripLeading().startsWith("CREATE TABLE")) update(c, statement);
        }
    }

    private static void newHouse(Connection c, int houseId, int managerId) throws SQLException {
        update(c, "INSERT INTO greenhouse_file VALUES (?,?,?,?,'enabled',0)",
                houseId, "一号演示棚", "GH-DEMO-" + houseId, managerId);
        update(c, "INSERT INTO device_file VALUES (?,?,'sensor')", houseId, "HUMIDITY-" + houseId);
        update(c, "INSERT INTO threshold_rule VALUES (?,?,'air_humidity','%',0,80,1)", houseId, houseId);
    }

    private static SampleAlarmProcessor.Receipt sample(Connection c, int houseId, int id, int humidity)
            throws SQLException {
        update(c, """
                INSERT INTO environment_sample VALUES (?, ?, ?, ?, 'air_humidity', ?, ?, '%', 'simulated', 0)
                """, id, "notification-" + id, houseId, houseId, BigDecimal.valueOf(humidity),
                now(CLOCK).plusSeconds(id));
        return PROCESSOR.processCommittedSample(id);
    }

    private static long messageCount(Connection c, int recipient) throws SQLException {
        return number(one(c, """
                SELECT COUNT(*) n FROM personal_message
                WHERE recipient_id=? AND message_type=? AND send_status='sent' AND read_at IS NULL
                """, recipient, PersonalMessage.TYPE_ALARM), "n");
    }

    public static void main(String[] args) throws Exception {
        try (Connection c = memory()) {
            update(c, "CREATE TABLE todo_login_user(id BIGINT PRIMARY KEY, role_id INT, status VARCHAR(16))");
            update(c, "INSERT INTO todo_login_user VALUES (1,1,'active'),(2,2,'active'),(3,2,'disabled'),(4,3,'active')");
            update(c, """
                    CREATE TABLE greenhouse_file(id BIGINT PRIMARY KEY, name VARCHAR(100), greenhouse_code VARCHAR(64),
                    manager_id BIGINT NOT NULL, status VARCHAR(16), is_deleted TINYINT)
                    """);
            update(c, "CREATE TABLE device_file(id INT PRIMARY KEY, device_id VARCHAR(100), device_type VARCHAR(20))");
            update(c, """
                    CREATE TABLE threshold_rule(id BIGINT PRIMARY KEY, greenhouse_id BIGINT, metric_type VARCHAR(40),
                    unit VARCHAR(8), lower_limit DECIMAL(18,6), upper_limit DECIMAL(18,6), active_slot TINYINT)
                    """);
            update(c, """
                    CREATE TABLE environment_sample(id BIGINT PRIMARY KEY, sample_key VARCHAR(128), greenhouse_id BIGINT,
                    device_pk INT, metric_type VARCHAR(40), value DECIMAL(18,6), sample_time DATETIME(6),
                    unit VARCHAR(8), source VARCHAR(20), is_deleted TINYINT)
                    """);
            schema(c, "sql/33_alarm_event.sql");
            schema(c, "sql/51_personal_message.sql");
            newHouse(c, 1, 2);
            PROCESSOR.initialize();

            check(sample(c, 1, 1, 40).outcome() == NORMAL && messageCount(c, 2) == 0,
                    "Normal humidity produces no message");
            var first = sample(c, 1, 2, 85);
            check(first.outcome() == CREATED && messageCount(c, 2) == 1
                            && messageCount(c, 1) == 0 && messageCount(c, 4) == 0,
                    "First alarm creates one unread message for the current greenhouse manager");
            Map<String, Object> message = one(c, "SELECT title,content FROM personal_message WHERE recipient_id=2");
            check(text(message, "title").startsWith("报警 #" + first.eventId() + " · ")
                            && text(message, "content").contains("85 %") && text(message, "content").contains("80 %")
                            && text(message, "content").contains("模拟"),
                    "Message identifies its event, sample, threshold and source");
            var repeat = sample(c, 1, 3, 87);
            check(repeat.outcome() == UPDATED && repeat.eventId().equals(first.eventId())
                            && PROCESSOR.processCommittedSample(2).duplicate() && messageCount(c, 2) == 1,
                    "Continued breach and duplicate callback do not resend");
            check(sample(c, 1, 4, 40).outcome() == RECOVERED && messageCount(c, 2) == 1,
                    "Recovery leaves the notification history intact");
            var next = sample(c, 1, 5, 85);
            check(next.outcome() == CREATED && !next.eventId().equals(first.eventId()) && messageCount(c, 2) == 2,
                    "New event after recovery sends one new message");

            newHouse(c, 2, 3);
            check(sample(c, 2, 6, 85).outcome() == CREATED && messageCount(c, 1) == 1 && messageCount(c, 3) == 0,
                    "Disabled manager falls back to system administrator, including a sole admin sender");

            newHouse(c, 3, 2);
            update(c, "ALTER TABLE alarm_sample_task ADD CONSTRAINT force_rollback CHECK (greenhouse_id<>3 OR outcome IS NULL)");
            try {
                sample(c, 3, 7, 85);
                throw new AssertionError("Expected a failed alarm transaction");
            } catch (SQLException expected) {
                check(messageCount(c, 2) == 2
                                && one(c, "SELECT id FROM alarm_event WHERE greenhouse_id=3") == null,
                        "Failed alarm transaction rolls back the event and the message together");
            }

            newHouse(c, 4, 2);
            update(c, "ALTER TABLE personal_message RENAME TO unavailable_inbox");
            check(sample(c, 4, 8, 85).outcome() == CREATED
                            && one(c, "SELECT id FROM alarm_event WHERE greenhouse_id=4") != null,
                    "Missing inbox does not stop the alarm from being recorded");
        }
    }
}
