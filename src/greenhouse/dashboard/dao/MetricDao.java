package greenhouse.dashboard.dao;

import device.dao.Db;
import org.json.JSONException;
import org.json.JSONObject;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;

/**
 * 驾驶舱只读指标：只做聚合查询，不写业务表。
 * 口径与对应模块列表保持一致，与模块负责人核对不一致时以模块接口为准，不另立一套口径。
 * 业务表尚未迁移时返回 available=false 并给出原因，不抛 500、也不用 0 冒充数据。
 * 第15周接入环境采样、报警事件、待办任务三项统计，时间字段分别按采样时间、首次触发时间、创建时间。
 */
public class MetricDao {

    private static final String DB_NAME = "greenhouse_system";
    private static final DateTimeFormatter READ_AT =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    /** 大棚档案：与 /api/greenhouses?action=stats 同口径（is_deleted=0）。 */
    public JSONObject greenhouseStat() throws SQLException, JSONException {
        Db db = new Db(DB_NAME);
        try {
            Connection connection = db.getConnection();
            if (!tableExists(connection, "greenhouse_file")) {
                return unavailable("数据表 greenhouse_file 未创建，需先执行大棚模块迁移（11_greenhouse.sql）");
            }
            String sql = "SELECT COUNT(*) AS total,"
                    + " COALESCE(SUM(area),0) AS area,"
                    + " COALESCE(SUM(status='enabled'),0) AS enabled,"
                    + " COALESCE(SUM(status='disabled'),0) AS disabled"
                    + " FROM greenhouse_file WHERE is_deleted=0";
            try (PreparedStatement statement = connection.prepareStatement(sql);
                 ResultSet rs = statement.executeQuery()) {
                JSONObject data = new JSONObject()
                        .put("available", true)
                        .put("status", "ok")
                        .put("readAt", LocalDateTime.now().format(READ_AT));
                if (rs.next()) {
                    data.put("total", rs.getLong("total"));
                    data.put("area", rs.getBigDecimal("area"));
                    data.put("enabled", rs.getLong("enabled"));
                    data.put("disabled", rs.getLong("disabled"));
                }
                return data;
            }
        } finally {
            db.close();
        }
    }

    /**
     * 设备档案：与 /api/greenhouse-ext?action=devices 同口径。
     * total=设备档案数，bound=已绑定（按设备计，不按绑定行计），
     * unbound=未绑定，sensor/control=按设备类型拆分。
     */
    public JSONObject deviceStat() throws SQLException, JSONException {
        Db db = new Db(DB_NAME);
        try {
            Connection connection = db.getConnection();
            if (!tableExists(connection, "device_file")) {
                return unavailable("数据表 device_file 未创建，需先执行设备档案迁移");
            }
            JSONObject data = new JSONObject()
                    .put("available", true)
                    .put("status", "ok")
                    .put("readAt", LocalDateTime.now().format(READ_AT));
            String sql = "SELECT COUNT(*) AS total,"
                    + " COALESCE(SUM(CASE WHEN device_type='sensor' THEN 1 ELSE 0 END),0) AS sensor,"
                    + " COALESCE(SUM(CASE WHEN device_type='control' THEN 1 ELSE 0 END),0) AS control"
                    + " FROM device_file";
            try (PreparedStatement statement = connection.prepareStatement(sql);
                 ResultSet rs = statement.executeQuery()) {
                if (rs.next()) {
                    data.put("total", rs.getLong("total"));
                    data.put("sensor", rs.getLong("sensor"));
                    data.put("control", rs.getLong("control"));
                }
            }

            boolean bindingTable = tableExists(connection, "greenhouse_device_binding");
            data.put("bindingTable", bindingTable);
            long bound = 0;
            if (bindingTable) {
                // 按设备去重计数：异常重复绑定行不应把“已绑定设备数”放大。
                String boundSql = "SELECT COUNT(DISTINCT b.device_pk) AS bound"
                        + " FROM greenhouse_device_binding b"
                        + " JOIN device_file d ON d.id=b.device_pk";
                try (PreparedStatement statement = connection.prepareStatement(boundSql);
                     ResultSet rs = statement.executeQuery()) {
                    if (rs.next()) bound = rs.getLong("bound");
                }
            }
            long total = data.getLong("total");
            data.put("bound", bound);
            data.put("unbound", Math.max(total - bound, 0));
            return data;
        } finally {
            db.close();
        }
    }

    /**
     * 环境采样条数：与 EnvironmentServlet 列表同口径（is_deleted=0），按采样时间取范围。
     * 0 条是有效结果，照常返回 0；表未建才返回未接入。
     */
    public JSONObject samplingStat(LocalDate start, LocalDate end) throws SQLException, JSONException {
        Db db = new Db(DB_NAME);
        try {
            Connection connection = db.getConnection();
            if (!tableExists(connection, "environment_sample")) {
                return unavailable("环境采样表 environment_sample 未创建，需先执行 21_environment_sample.sql");
            }
            String sql = "SELECT COUNT(*) AS total,"
                    + " COALESCE(SUM(source='real'),0) AS real_count,"
                    + " COALESCE(SUM(source='manual'),0) AS manual_count,"
                    + " COALESCE(SUM(source='simulated'),0) AS simulated_count,"
                    + " MAX(sample_time) AS last_time"
                    + " FROM environment_sample"
                    + " WHERE is_deleted=0 AND sample_time>=? AND sample_time<?";
            try (PreparedStatement statement = connection.prepareStatement(sql)) {
                statement.setTimestamp(1, Timestamp.valueOf(start.atStartOfDay()));
                statement.setTimestamp(2, Timestamp.valueOf(end.plusDays(1).atStartOfDay()));
                try (ResultSet rs = statement.executeQuery()) {
                    JSONObject data = ok();
                    if (rs.next()) {
                        data.put("total", rs.getLong("total"));
                        data.put("real", rs.getLong("real_count"));
                        data.put("manual", rs.getLong("manual_count"));
                        data.put("simulated", rs.getLong("simulated_count"));
                        Timestamp last = rs.getTimestamp("last_time");
                        data.put("lastSampleAt", last == null ? JSONObject.NULL
                                : last.toLocalDateTime().format(READ_AT));
                    }
                    return data.put("timeBasis", "采样时间")
                            .put("dateFrom", start.toString())
                            .put("dateTo", end.toString());
                }
            }
        } finally {
            db.close();
        }
    }

    /**
     * 报警事件：与报警事件页统计同口径，按首次触发时间取范围。
     * active=未关闭（pending+processing），closed=已关闭；0 是有效结果。
     */
    public JSONObject alarmStat(LocalDate start, LocalDate end) throws SQLException, JSONException {
        Db db = new Db(DB_NAME);
        try {
            Connection connection = db.getConnection();
            if (!tableExists(connection, "alarm_event")) {
                return unavailable("报警事件表 alarm_event 未创建，需先执行 33_alarm_event.sql");
            }
            String sql = "SELECT COUNT(*) AS total,"
                    + " COALESCE(SUM(status='pending'),0) AS pending,"
                    + " COALESCE(SUM(status='processing'),0) AS processing,"
                    + " COALESCE(SUM(status='closed'),0) AS closed,"
                    + " COALESCE(SUM(close_reason='normal'),0) AS normal_closed,"
                    + " COALESCE(SUM(close_reason='invalid'),0) AS invalid_closed,"
                    + " MAX(last_triggered_at) AS last_time"
                    + " FROM alarm_event WHERE first_triggered_at>=? AND first_triggered_at<?";
            try (PreparedStatement statement = connection.prepareStatement(sql)) {
                statement.setTimestamp(1, Timestamp.valueOf(start.atStartOfDay()));
                statement.setTimestamp(2, Timestamp.valueOf(end.plusDays(1).atStartOfDay()));
                try (ResultSet rs = statement.executeQuery()) {
                    JSONObject data = ok();
                    if (rs.next()) {
                        long pending = rs.getLong("pending");
                        long processing = rs.getLong("processing");
                        data.put("total", rs.getLong("total"));
                        data.put("pending", pending);
                        data.put("processing", processing);
                        data.put("active", pending + processing);
                        data.put("closed", rs.getLong("closed"));
                        data.put("normalClosed", rs.getLong("normal_closed"));
                        data.put("invalidClosed", rs.getLong("invalid_closed"));
                        Timestamp last = rs.getTimestamp("last_time");
                        data.put("lastTriggeredAt", last == null ? JSONObject.NULL
                                : last.toLocalDateTime().format(READ_AT));
                    }
                    return data.put("timeBasis", "首次触发时间")
                            .put("dateFrom", start.toString())
                            .put("dateTo", end.toString());
                }
            }
        } finally {
            db.close();
        }
    }

    /**
     * 待办任务：与工作管理驾驶舱同口径（deleted_at IS NULL），按创建时间取范围。
     * 状态数与包屹恒的任务接口一致；overdue 统计未完成且已过截止时间。
     */
    public JSONObject todoStat(LocalDate start, LocalDate end) throws SQLException, JSONException {
        Db db = new Db(DB_NAME);
        try {
            Connection connection = db.getConnection();
            if (!tableExists(connection, "greenhouse_work_task")) {
                return unavailable("待办任务表 greenhouse_work_task 未创建，需先执行 71_work_tasks.sql");
            }
            String sql = "SELECT COUNT(*) AS total,"
                    + " COALESCE(SUM(status='pending'),0) AS pending,"
                    + " COALESCE(SUM(status='in_progress'),0) AS in_progress,"
                    + " COALESCE(SUM(status='completed'),0) AS completed,"
                    + " COALESCE(SUM(status<>'completed' AND due_at<NOW()),0) AS overdue,"
                    + " MAX(created_at) AS last_time"
                    + " FROM greenhouse_work_task"
                    + " WHERE deleted_at IS NULL AND created_at>=? AND created_at<?";
            try (PreparedStatement statement = connection.prepareStatement(sql)) {
                statement.setTimestamp(1, Timestamp.valueOf(start.atStartOfDay()));
                statement.setTimestamp(2, Timestamp.valueOf(end.plusDays(1).atStartOfDay()));
                try (ResultSet rs = statement.executeQuery()) {
                    JSONObject data = ok();
                    if (rs.next()) {
                        long total = rs.getLong("total");
                        long completed = rs.getLong("completed");
                        data.put("total", total);
                        data.put("pending", rs.getLong("pending"));
                        data.put("inProgress", rs.getLong("in_progress"));
                        data.put("completed", completed);
                        data.put("overdue", rs.getLong("overdue"));
                        Timestamp last = rs.getTimestamp("last_time");
                        data.put("lastCreatedAt", last == null ? JSONObject.NULL
                                : last.toLocalDateTime().format(READ_AT));
                    }
                    return data.put("timeBasis", "创建时间")
                            .put("dateFrom", start.toString())
                            .put("dateTo", end.toString());
                }
            }
        } finally {
            db.close();
        }
    }

    private JSONObject ok() throws JSONException {
        return new JSONObject()
                .put("available", true)
                .put("status", "ok")
                .put("readAt", LocalDateTime.now().format(READ_AT));
    }

    private boolean tableExists(Connection connection, String table) throws SQLException {
        String sql = "SELECT 1 FROM information_schema.TABLES"
                + " WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME=?";
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, table);
            try (ResultSet rs = statement.executeQuery()) {
                return rs.next();
            }
        }
    }

    private JSONObject unavailable(String reason) throws JSONException {
        return new JSONObject()
                .put("available", false)
                .put("status", "unavailable")
                .put("readAt", LocalDateTime.now().format(READ_AT))
                .put("reason", reason);
    }
}
