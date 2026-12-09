package greenhouse.greenhouse;

import java.util.Map;

/** 与采样入口一致：启用棚、传感器、单指标及标准单位全部满足才允许采样。 */
final class MappingSamplingPolicy {
  private static final Map<String, String> UNITS = Map.of(
      "air_temperature", "℃", "air_humidity", "%", "soil_temperature", "℃",
      "soil_moisture", "%", "illuminance", "lx");

  static String reason(String status, String type, String metric, String unit) {
    if (!"enabled".equals(status)) return "大棚已停用";
    if (!"sensor".equals(type)) return "控制或未知类型设备不能作为采样源";
    String expected = UNITS.get(metric);
    if (expected == null) return "绑定指标无效";
    if (!expected.equals(unit)) return "绑定单位与指标标准单位不一致";
    return "";
  }
}
