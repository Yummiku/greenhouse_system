package greenhouse.dashboard.dao;

import device.dao.Db;
import org.json.JSONException;
import org.json.JSONObject;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;

/**
 * 驾驶舱只读指标：只做聚合查询，不写业务表。
 * 口径与对应模块列表保持一致，与模块负责人核对不一致时以模块接口为准，不另立一套口径。
 * 业务表尚未迁移时返回 available=false 并给出原因，不抛 500、也不用 0 冒充数据。
 * 采样与报警本周尚未提供接口，这里不查相关表，由驾驶舱标为未接入。
 */
public class MetricDao {

    private static final String DB_NAME = "greenhouse_system";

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
                JSONObject data = new JSONObject().put("available", true);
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
            JSONObject data = new JSONObject().put("available", true);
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
                .put("reason", reason);
    }
}
