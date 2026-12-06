package greenhouse.greenhouse;

import device.dao.Db;
import jakarta.servlet.annotation.WebServlet;
import jakarta.servlet.http.*;
import java.io.IOException;
import java.sql.Connection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.json.*;

/** 当前档案映射与历史采样分开读取；只读，不修改采样、规则或报警。 */
@WebServlet("/api/greenhouse-mapping")
public class GreenhouseMappingServlet extends HttpServlet {
  protected void doGet(HttpServletRequest q, HttpServletResponse p) throws IOException {
    p.setContentType("application/json;charset=UTF-8");
    p.setHeader("Cache-Control", "no-store");
    var session = q.getSession(false);
    Object identity = session == null ? null : session.getAttribute("loginUser");
    if (!(identity instanceof Map)) {
      GreenhouseServlet.reply(p, 401, "请先登录", null);
      return;
    }
    if (!Set.of("1", "2", "3").contains(String.valueOf(((Map<?, ?>) identity).get("roleId")))) {
      GreenhouseServlet.reply(p, 403, "无查看权限", null);
      return;
    }
    try (Connection c = new Db("greenhouse_system").getConnection()) {
      c.setReadOnly(true);
      c.setAutoCommit(false);
      long id = Long.parseLong(q.getParameter("greenhouse_id"));
      if (id <= 0) throw new IllegalArgumentException();
      JSONArray houses =
          GreenhouseServlet.rows(
              c,
              "SELECT id,greenhouse_code,name,length,width,area,status,is_deleted FROM"
                  + " greenhouse_file WHERE id=?",
              List.of(id));
      if (houses.length() == 0 || houses.getJSONObject(0).getInt("is_deleted") != 0) {
        GreenhouseServlet.reply(p, 404, "大棚不存在或已删除", null);
        return;
      }
      JSONObject house = houses.getJSONObject(0);
      JSONArray devices =
          GreenhouseServlet.rows(
              c,
              "SELECT d.id device_pk,d.device_id"
                  + " device_code,d.device_name,d.device_type,b.greenhouse_id,b.metric_type,b.unit,b.control_purpose,b.bound_at"
                  + " FROM greenhouse_device_binding b JOIN device_file d ON d.id=b.device_pk WHERE"
                  + " b.greenhouse_id=? ORDER BY d.id",
              List.of(id));
      for (int i = 0; i < devices.length(); i++) {
        JSONObject d = devices.getJSONObject(i);
        boolean sensor = "sensor".equals(d.optString("device_type"));
        d.put(
            "sampling_allowed",
            "enabled".equals(house.getString("status"))
                && sensor
                && Set.of(
                        "air_temperature",
                        "air_humidity",
                        "soil_temperature",
                        "soil_moisture",
                        "illuminance")
                    .contains(d.optString("metric_type")));
        d.put("position_basis", "示意位置，未采集实际安装坐标");
      }
      c.commit();
      GreenhouseServlet.reply(
          p,
          200,
          "当前档案映射",
          new JSONObject()
              .put("greenhouse", house)
              .put("devices", devices)
              .put("dimensions_basis", "业务档案登记尺寸，现场尺寸待核验")
              .put("history_policy", "解绑和停用不改写历史采样或报警；当前显示须匹配当前绑定")
              .put("queried_at", java.time.OffsetDateTime.now().toString()));
    } catch (IllegalArgumentException e) {
      GreenhouseServlet.reply(p, 400, "大棚编号无效", null);
    } catch (Exception e) {
      getServletContext().log("greenhouse mapping", e);
      GreenhouseServlet.reply(p, 503, "映射读取失败，请重试", null);
    }
  }

  protected void doPost(HttpServletRequest q, HttpServletResponse p) throws IOException {
    GreenhouseServlet.reply(p, 405, "映射接口只读", null);
  }
}
