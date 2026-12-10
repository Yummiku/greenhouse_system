package greenhouse.greenhouse;

import static greenhouse.greenhouse.GreenhouseServlet.*;

import jakarta.servlet.http.*;
import java.sql.*;
import java.util.*;
import org.json.*;

/** 设备档案维护；当前绑定和历史引用不能因档案删除而失去关联。 */
final class DeviceFileActions {
  static boolean used(Connection c, long id) throws SQLException, JSONException {
    JSONArray columns =
        rows(
            c,
            "SELECT TABLE_NAME,COLUMN_NAME FROM information_schema.COLUMNS WHERE"
                + " TABLE_SCHEMA=DATABASE() AND (COLUMN_NAME='device_pk' OR COLUMN_NAME LIKE"
                + " '%\\_device_pk')",
            List.of());
    for (int i = 0; i < columns.length(); i++) {
      JSONObject col = columns.getJSONObject(i);
      String table = col.getString("TABLE_NAME"), field = col.getString("COLUMN_NAME");
      if (!table.matches("[A-Za-z0-9_]+") || !field.matches("[A-Za-z0-9_]+")) continue;
      if (rows(c, "SELECT 1 FROM `" + table + "` WHERE `" + field + "`=? LIMIT 1", List.of(id))
              .length()
          > 0) return true;
    }
    JSONArray refs =
        rows(
            c,
            "SELECT TABLE_NAME,COLUMN_NAME FROM information_schema.KEY_COLUMN_USAGE WHERE"
                + " REFERENCED_TABLE_SCHEMA=DATABASE() AND REFERENCED_TABLE_NAME='device_file' AND"
                + " REFERENCED_COLUMN_NAME='id'",
            List.of());
    for (int i = 0; i < refs.length(); i++) {
      JSONObject ref = refs.getJSONObject(i);
      String table = ref.getString("TABLE_NAME"), field = ref.getString("COLUMN_NAME");
      if (table.matches("[A-Za-z0-9_]+")
          && field.matches("[A-Za-z0-9_]+")
          && rows(c, "SELECT 1 FROM `" + table + "` WHERE `" + field + "`=? LIMIT 1", List.of(id))
                  .length()
              > 0) return true;
    }
    return false;
  }

  static void write(Connection c, HttpServletRequest q, HttpServletResponse p, String action)
      throws SQLException, JSONException, java.io.IOException {
    long id = Long.parseLong(q.getParameter("device_pk"));
    if (id <= 0) throw new IllegalArgumentException("设备编号无效");
    c.setAutoCommit(false);
    try {
      JSONArray found =
          rows(
              c,
              "SELECT id,device_id,device_name,device_type FROM device_file WHERE id=? FOR UPDATE",
              List.of(id));
      if (found.length() == 0) throw new IllegalArgumentException("设备不存在");
      JSONObject old = found.getJSONObject(0);
      boolean history = used(c, id);
      if (action.equals("device_delete")) {
        if (history) {
          c.rollback();
          reply(p, 409, "设备存在绑定或业务历史，不能删除；请保留档案", null);
          return;
        }
        execute(c, "DELETE FROM device_file WHERE id=?", List.of(id));
      } else {
        String code = q.getParameter("device_code"),
            name = q.getParameter("device_name"),
            type = q.getParameter("device_type");
        if (code == null
            || name == null
            || code.isBlank()
            || name.isBlank()
            || code.strip().length() > 255
            || name.strip().length() > 255
            || !Set.of("sensor", "control").contains(type == null ? "" : type))
          throw new IllegalArgumentException("请填写有效编号、名称和设备类型");
        code = code.strip();
        name = name.strip();
        if (history
            && (!code.equals(old.getString("device_id"))
                || !type.equals(old.getString("device_type")))) {
          c.rollback();
          reply(p, 409, "已有绑定或历史的设备不能修改业务编号或类型，可修改名称", null);
          return;
        }
        execute(
            c,
            "UPDATE device_file SET device_id=?,device_name=?,device_type=? WHERE id=?",
            List.of(code, name, type, id));
      }
      c.commit();
      reply(p, 200, action.equals("device_delete") ? "未使用设备已删除" : "设备已保存", null);
    } catch (SQLException | JSONException | RuntimeException e) {
      c.rollback();
      throw e;
    } finally {
      c.setAutoCommit(true);
    }
  }
}
