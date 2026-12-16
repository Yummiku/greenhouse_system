package greenhouse.weather;

import device.dao.Db;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import java.io.IOException;
import java.io.Writer;
import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * 天气管理接口（第15周，唐昕煜）。
 *
 * <p>范围：地区配置、一次获取并保存观测、历史查询（分页/排序/时间范围）、统计、详情、CSV 导出、
 * 人工测试记录。天气是棚外数据，与棚内环境采样分开存放，不写 environment_sample。
 *
 * <p>数据来源：正式接口地址从 WEB-INF/greenhouse.local.properties 的 greenhouse.weather.apiUrl
 * 读取；未配置或请求失败时不伪造 api 来源，观测记为 simulated/failed 并写明原因，
 * 同时把最近一次成功观测的时间一起返回，页面据此显示“缓存时间 + 失败原因”。
 */
public class WeatherServlet extends HttpServlet {

    private static final String DB = "greenhouse_system";
    private static final Set<String> ROLES = Set.of("1", "2", "3");
    private static final Set<String> WRITES = Set.of("save-region", "delete-region", "fetch", "manual-test");
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private static final int MAX_ROWS = 5000;

    @Override
    protected void doGet(HttpServletRequest request, HttpServletResponse response) throws IOException {
        run(request, response);
    }

    @Override
    protected void doPost(HttpServletRequest request, HttpServletResponse response) throws IOException {
        run(request, response);
    }

    private void run(HttpServletRequest q, HttpServletResponse p) throws IOException {
        q.setCharacterEncoding("UTF-8");
        p.setContentType("application/json;charset=UTF-8");
        p.setHeader("Cache-Control", "no-store");

        Map<?, ?> user = user(q);
        if (user == null) {
            reply(p, 401, "请先登录", null);
            return;
        }
        String role = String.valueOf(user.get("roleId"));
        if (!ROLES.contains(role)) {
            reply(p, 403, "角色无效", null);
            return;
        }
        String action = param(q, "action", "list");
        if (WRITES.contains(action) && "3".equals(role)) {
            reply(p, 403, "普通用户只读，天气维护需要管理员或负责人角色", null);
            return;
        }
        try (Connection c = new Db(DB).getConnection()) {
            switch (action) {
                case "regions" -> reply(p, 200, "成功", regions(c));
                case "save-region" -> reply(p, 200, "保存成功", saveRegion(c, q, user));
                case "delete-region" -> reply(p, 200, "已删除", deleteRegion(c, q));
                case "fetch" -> reply(p, 200, "获取完成", fetch(c, q, user));
                case "list" -> reply(p, 200, "成功", list(c, q));
                case "detail" -> reply(p, 200, "成功", detail(c, q));
                case "stats" -> reply(p, 200, "成功", stats(c, q));
                case "trend" -> reply(p, 200, "成功", trend(c, q));
                case "export" -> export(c, q, p);
                case "manual-list" -> reply(p, 200, "成功", manualList(c, q));
                case "manual-test" -> reply(p, 200, "已保存", manualTest(c, q, user));
                case "current" -> reply(p, 200, "成功", currentByLocation(c, q));
                case "location-history" -> reply(p, 200, "成功", locationHistory(c, q));
                default -> reply(p, 400, "未知操作", null);
            }
        } catch (IllegalArgumentException e) {
            reply(p, 400, e.getMessage(), null);
        } catch (SQLException e) {
            reply(p, 500, "数据库错误：" + e.getMessage(), null);
        } catch (Exception e) {
            reply(p, 500, "处理失败：" + e.getClass().getSimpleName()
                    + (e.getMessage() == null ? "" : " - " + e.getMessage()), null);
        }
    }

    // ---------------------------------------------------------------- 地区

    /**
     * 按访问者位置（坐标或手选城市）查当前天气，15 分钟缓存，失败时回退到该地上次成功结果。
     * 只把坐标四舍五入到两位小数做缓存键，不保存精确位置；手选城市单独标 manual=true。
     */
    private JSONObject currentByLocation(Connection c, HttpServletRequest q) throws Exception {
        String lat = param(q, "lat", "").trim(), lon = param(q, "lon", "").trim();
        String city = param(q, "city", "").trim();
        boolean manual = "1".equals(param(q, "manual", "0")) || !city.isEmpty();
        if (city.isEmpty() && (lat.isEmpty() || lon.isEmpty())) {
            throw new IllegalArgumentException("请提供坐标（lat、lon）或手选城市（city）");
        }
        double dlat = 0, dlon = 0;
        if (city.isEmpty()) {
            try {
                dlat = Double.parseDouble(lat);
                dlon = Double.parseDouble(lon);
            } catch (NumberFormatException e) {
                throw new IllegalArgumentException("坐标格式不正确");
            }
            if (dlat < -90 || dlat > 90 || dlon < -180 || dlon > 180) {
                throw new IllegalArgumentException("坐标超出范围");
            }
        }
        String key = city.isEmpty()
                ? String.format(java.util.Locale.ROOT, "geo:%.2f,%.2f", dlat, dlon)
                : "city:" + city.toLowerCase();
        if (key.length() > 64) key = key.substring(0, 64);

        String base = city.isEmpty()
                ? property("greenhouse.weather.locationUrl")
                : property("greenhouse.weather.cityUrl");
        if (base == null) {
            base = city.isEmpty() ? "https://wttr.in/{lat},{lon}?format=j1" : "https://wttr.in/{city}?format=j1";
        }
        String url = city.isEmpty()
                ? base.replace("{lat}", String.format(java.util.Locale.ROOT, "%.4f", dlat))
                        .replace("{lon}", String.format(java.util.Locale.ROOT, "%.4f", dlon))
                : base.replace("{city}", java.net.URLEncoder.encode(city, java.nio.charset.StandardCharsets.UTF_8));

        Timestamp now = new Timestamp(System.currentTimeMillis());
        JSONObject cached = null;
        Timestamp fetched = null;
        boolean fresh = false;
        try (PreparedStatement s = c.prepareStatement(
                "SELECT region_name, temperature, humidity, weather_text, wind, observed_at, fetched_at, "
                        + "last_success_at, last_error, source, manual FROM weather_location_cache WHERE cache_key=?")) {
            s.setString(1, key);
            try (ResultSet r = s.executeQuery()) {
                if (r.next()) {
                    fetched = r.getTimestamp("fetched_at");
                    cached = new JSONObject()
                            .put("region_name", r.getString("region_name"))
                            .put("temperature", r.getBigDecimal("temperature"))
                            .put("humidity", r.getBigDecimal("humidity"))
                            .put("weather_text", r.getString("weather_text"))
                            .put("wind", r.getString("wind"))
                            .put("observed_at", str(r.getTimestamp("observed_at")))
                            .put("last_success_at", str(r.getTimestamp("last_success_at")))
                            .put("source", r.getString("source"));
                    fresh = fetched != null && (now.getTime() - fetched.getTime()) < 15 * 60 * 1000L;
                }
            }
        }
        // 15 分钟内直接返回缓存，不再打外部接口
        if (fresh && cached != null && cached.opt("temperature") != null) {
            String cachedName = cached.optString("region_name", city);
            return cached.put("cache_used", true).put("manual", manual)
                    .put("fetched_at", str(fetched)).put("ttl_minutes", 15)
                    .put("region_name", cachedName)
                    .put("region_id", regionIdByName(c, cachedName))
                    .put("error_message", JSONObject.NULL);
        }

        String regionName = cached == null ? null : cached.optString("region_name", null);
        String error = null;
        JSONObject got = null;
        try {
            JSONObject body = callApiBody(url);
            got = parseBody(body);
            regionName = areaName(c, body, city);
        } catch (Exception e) {
            error = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            if (error.length() > 200) error = error.substring(0, 200);
        }

        if (got != null) {
            Timestamp observed = parseObserved(got.optString("observed_at", null), now);
            BigDecimal t = new BigDecimal(String.valueOf(got.get("temperature")));
            BigDecimal h = new BigDecimal(String.valueOf(got.get("humidity")));
            try (PreparedStatement s = c.prepareStatement(
                    "INSERT INTO weather_location_cache (cache_key, region_name, temperature, humidity, weather_text, "
                            + "wind, observed_at, fetched_at, last_success_at, last_error, error_at, source, manual) "
                            + "VALUES (?,?,?,?,?,?,?,?,?,NULL,NULL,'api',?) "
                            + "ON DUPLICATE KEY UPDATE region_name=VALUES(region_name), temperature=VALUES(temperature), "
                            + "humidity=VALUES(humidity), weather_text=VALUES(weather_text), wind=VALUES(wind), "
                            + "observed_at=VALUES(observed_at), fetched_at=VALUES(fetched_at), "
                            + "last_success_at=VALUES(last_success_at), last_error=NULL, error_at=NULL, manual=VALUES(manual)")) {
                s.setString(1, key);
                s.setString(2, regionName);
                s.setBigDecimal(3, t);
                s.setBigDecimal(4, h);
                s.setString(5, got.optString("text", "—"));
                s.setString(6, got.optString("wind", "—"));
                s.setTimestamp(7, observed);
                s.setTimestamp(8, now);
                s.setTimestamp(9, now);
                s.setInt(10, manual ? 1 : 0);
                s.executeUpdate();
            }
            try (PreparedStatement s = c.prepareStatement(
                    "INSERT INTO weather_location_history (cache_key, region_name, observed_at, temperature, humidity, "
                            + "weather_text, wind, fetched_at, source) VALUES (?,?,?,?,?,?,?,?,'api') "
                            + "ON DUPLICATE KEY UPDATE temperature=VALUES(temperature), humidity=VALUES(humidity), "
                            + "weather_text=VALUES(weather_text), wind=VALUES(wind), fetched_at=VALUES(fetched_at)")) {
                s.setString(1, key);
                s.setString(2, regionName);
                s.setTimestamp(3, observed);
                s.setBigDecimal(4, t);
                s.setBigDecimal(5, h);
                s.setString(6, got.optString("text", "—"));
                s.setString(7, got.optString("wind", "—"));
                s.setTimestamp(8, now);
                s.executeUpdate();
            }
            return new JSONObject().put("region_name", regionName).put("region_id", regionIdByName(c, regionName))
                    .put("temperature", t).put("humidity", h)
                    .put("weather_text", got.optString("text", "—")).put("wind", got.optString("wind", "—"))
                    .put("observed_at", TIME.format(observed.toLocalDateTime()))
                    .put("fetched_at", TIME.format(now.toLocalDateTime()))
                    .put("last_success_at", TIME.format(now.toLocalDateTime()))
                    .put("source", "api").put("cache_used", false).put("manual", manual)
                    .put("ttl_minutes", 15).put("error_message", JSONObject.NULL);
        }

        // 失败：记录失败，保留上次成功数据
        try (PreparedStatement s = c.prepareStatement(
                "INSERT INTO weather_location_cache (cache_key, region_name, fetched_at, last_error, error_at, manual) "
                        + "VALUES (?,?,?,?,?,?) ON DUPLICATE KEY UPDATE last_error=VALUES(last_error), "
                        + "error_at=VALUES(error_at), manual=VALUES(manual)")) {
            s.setString(1, key);
            s.setString(2, regionName);
            s.setTimestamp(3, now);
            s.setString(4, error);
            s.setTimestamp(5, now);
            s.setInt(6, manual ? 1 : 0);
            s.executeUpdate();
        }
        if (cached != null && cached.opt("temperature") != null) {
            String cachedName = cached.optString("region_name", regionName);
            return cached.put("cache_used", true).put("manual", manual)
                    .put("fetched_at", str(fetched)).put("ttl_minutes", 15)
                    .put("region_id", regionIdByName(c, cachedName))
                    .put("error_message", error);
        }
        return new JSONObject().put("region_name", regionName).put("region_id", regionIdByName(c, regionName))
                .put("temperature", JSONObject.NULL)
                .put("humidity", JSONObject.NULL).put("weather_text", JSONObject.NULL).put("wind", JSONObject.NULL)
                .put("observed_at", JSONObject.NULL).put("fetched_at", JSONObject.NULL)
                .put("last_success_at", JSONObject.NULL).put("source", "api").put("cache_used", false)
                .put("manual", manual).put("ttl_minutes", 15).put("unavailable", true)
                .put("error_message", error);
    }

    /** 已配置地区的中文名 → id；没匹配到返回 null。 */
    private Long regionIdByName(Connection c, String name) throws SQLException {
        if (name == null || name.isBlank()) return null;
        try (PreparedStatement s = c.prepareStatement(
                "SELECT id FROM weather_region WHERE region_name=? ORDER BY enabled DESC, id LIMIT 1")) {
            s.setString(1, name);
            try (ResultSet r = s.executeQuery()) {
                return r.next() ? r.getLong(1) : null;
            }
        }
    }

    /** 按位置查历史：坐标/城市 → 与 current 同一缓存键；默认近 24 小时。 */
    private JSONObject locationHistory(Connection c, HttpServletRequest q) throws Exception {
        String lat = param(q, "lat", "").trim(), lon = param(q, "lon", "").trim();
        String city = param(q, "city", "").trim();
        if (city.isEmpty() && (lat.isEmpty() || lon.isEmpty())) {
            throw new IllegalArgumentException("请提供坐标（lat、lon）或手选城市（city）");
        }
        String key;
        if (city.isEmpty()) {
            try {
                double dlat = Double.parseDouble(lat), dlon = Double.parseDouble(lon);
                if (dlat < -90 || dlat > 90 || dlon < -180 || dlon > 180) throw new IllegalArgumentException("坐标超出范围");
                key = String.format(java.util.Locale.ROOT, "geo:%.2f,%.2f", dlat, dlon);
            } catch (NumberFormatException e) {
                throw new IllegalArgumentException("坐标格式不正确");
            }
        } else {
            key = "city:" + city.toLowerCase();
        }
        if (key.length() > 64) key = key.substring(0, 64);
        int hours = (int) Math.min(720, Math.max(1, longParam(q, "hours", 24)));
        Timestamp from = new Timestamp(System.currentTimeMillis() - hours * 3600_000L);
        JSONArray items = new JSONArray();
        String regionName = null;
        try (PreparedStatement s = c.prepareStatement(
                "SELECT region_name, observed_at, temperature, humidity, weather_text, wind, fetched_at, source "
                        + "FROM weather_location_history WHERE cache_key=? AND observed_at>=? "
                        + "ORDER BY observed_at DESC LIMIT 200")) {
            s.setString(1, key);
            s.setTimestamp(2, from);
            try (ResultSet r = s.executeQuery()) {
                while (r.next()) {
                    regionName = r.getString("region_name");
                    items.put(new JSONObject()
                            .put("observed_at", str(r.getTimestamp("observed_at")))
                            .put("temperature", r.getBigDecimal("temperature"))
                            .put("humidity", r.getBigDecimal("humidity"))
                            .put("weather_text", r.getString("weather_text"))
                            .put("wind", r.getString("wind"))
                            .put("fetched_at", str(r.getTimestamp("fetched_at")))
                            .put("source", r.getString("source")));
                }
            }
        }
        return new JSONObject().put("region_name", regionName).put("region_id", regionIdByName(c, regionName))
                .put("hours", hours).put("items", items);
    }

    private JSONObject callApiBody(String url) throws Exception {
        HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
        HttpRequest req = HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofSeconds(8))
                .header("User-Agent", "greenhouse-system/1.0")
                .header("Accept", "application/json")
                .GET().build();
        HttpResponse<String> resp = client.send(req, HttpResponse.BodyHandlers.ofString());
        if (resp.statusCode() != 200) throw new IllegalStateException("接口返回 HTTP " + resp.statusCode());
        return new JSONObject(resp.body());
    }

    private JSONObject parseBody(JSONObject body) throws Exception {
        Object temperature = pick(body, property("greenhouse.weather.temperaturePath"), "temperature");
        Object humidity = pick(body, property("greenhouse.weather.humidityPath"), "humidity");
        if (temperature == null || humidity == null) {
            throw new IllegalStateException("接口返回里找不到温度或湿度字段，请检查字段路径配置");
        }
        Object text = pick(body, property("greenhouse.weather.textPath"), "text");
        Object wind = pick(body, property("greenhouse.weather.windPath"), "wind");
        return new JSONObject().put("temperature", temperature).put("humidity", humidity)
                .put("text", text == null ? "—" : translateText(String.valueOf(text)))
                .put("wind", wind == null ? "—" : translateWind(String.valueOf(wind)))
                .put("observed_at", pick(body, property("greenhouse.weather.timePath"), null));
    }

    /** 地区名：优先用我们配置里的中文地区名（按坐标就近匹配），匹配不到再用天气接口返回的地名。 */
    private String areaName(Connection c, JSONObject body, String city) throws SQLException {
        double lat = 999, lon = 999;
        try {
            Object a = pick(body, property("greenhouse.weather.areaLatPath"), null);
            Object o = pick(body, property("greenhouse.weather.areaLonPath"), null);
            if (a != null && o != null) {
                lat = Double.parseDouble(String.valueOf(a));
                lon = Double.parseDouble(String.valueOf(o));
            }
        } catch (Exception ignored) {
            lat = 999;
        }
        if (lat < 900) {
            try (PreparedStatement s = c.prepareStatement(
                    "SELECT region_name, latitude, longitude FROM weather_region WHERE enabled=1 "
                            + "AND latitude IS NOT NULL AND longitude IS NOT NULL")) {
                double best = 0.6;
                String name = null;
                try (ResultSet r = s.executeQuery()) {
                    while (r.next()) {
                        double d = Math.abs(r.getBigDecimal("latitude").doubleValue() - lat)
                                + Math.abs(r.getBigDecimal("longitude").doubleValue() - lon);
                        if (d < best) {
                            best = d;
                            name = r.getString("region_name");
                        }
                    }
                }
                if (name != null) return name;
            }
        }
        Object area = pick(body, property("greenhouse.weather.areaPath"), null);
        if (area != null && !String.valueOf(area).isBlank()) return String.valueOf(area);
        return city == null || city.isBlank() ? "当前所在地" : city;
    }

    private Timestamp parseObserved(String raw, Timestamp fallback) {
        if (raw != null && !raw.isBlank()) {
            try {
                java.time.LocalDateTime t = java.time.LocalDateTime.parse(raw.trim(),
                        DateTimeFormatter.ofPattern("yyyy-MM-dd hh:mm a", java.util.Locale.ENGLISH));
                return Timestamp.valueOf(t);
            } catch (Exception ignored) {
                // 时间格式对不上就用当前时间
            }
        }
        return fallback;
    }

    private JSONArray regions(Connection c) throws SQLException, JSONException {
        JSONArray out = new JSONArray();
        try (PreparedStatement s = c.prepareStatement(
                "SELECT id, region_code, region_name, latitude, longitude, enabled, updated_at "
                        + "FROM weather_region ORDER BY id")) {
            try (ResultSet r = s.executeQuery()) {
                while (r.next()) {
                    out.put(new JSONObject()
                            .put("id", r.getLong("id"))
                            .put("region_code", r.getString("region_code"))
                            .put("region_name", r.getString("region_name"))
                            .put("latitude", r.getBigDecimal("latitude"))
                            .put("longitude", r.getBigDecimal("longitude"))
                            .put("enabled", r.getInt("enabled") == 1)
                            .put("updated_at", str(r.getTimestamp("updated_at"))));
                }
            }
        }
        return out;
    }

    private JSONObject saveRegion(Connection c, HttpServletRequest q, Map<?, ?> user) throws SQLException, JSONException {
        long id = longParam(q, "id", 0);
        String code = required(q, "region_code").toUpperCase();
        String name = required(q, "region_name");
        BigDecimal lat = decimal(q, "latitude");
        BigDecimal lon = decimal(q, "longitude");
        boolean enabled = "1".equals(param(q, "enabled", "1"));
        if (code.length() > 32 || name.length() > 100) throw new IllegalArgumentException("地区编号或名称过长");
        long uid = operatorId(user);
        if (id > 0) {
            try (PreparedStatement s = c.prepareStatement(
                    "UPDATE weather_region SET region_code=?, region_name=?, latitude=?, longitude=?, "
                            + "enabled=?, updated_by=? WHERE id=?")) {
                s.setString(1, code);
                s.setString(2, name);
                s.setBigDecimal(3, lat);
                s.setBigDecimal(4, lon);
                s.setInt(5, enabled ? 1 : 0);
                s.setLong(6, uid);
                s.setLong(7, id);
                if (s.executeUpdate() == 0) throw new IllegalArgumentException("地区不存在");
            }
            return new JSONObject().put("id", id);
        }
        try (PreparedStatement s = c.prepareStatement(
                "INSERT INTO weather_region (region_code, region_name, latitude, longitude, enabled, created_by, updated_by) "
                        + "VALUES (?,?,?,?,?,?,?)", PreparedStatement.RETURN_GENERATED_KEYS)) {
            s.setString(1, code);
            s.setString(2, name);
            s.setBigDecimal(3, lat);
            s.setBigDecimal(4, lon);
            s.setInt(5, enabled ? 1 : 0);
            s.setLong(6, uid);
            s.setLong(7, uid);
            s.executeUpdate();
            try (ResultSet k = s.getGeneratedKeys()) {
                k.next();
                return new JSONObject().put("id", k.getLong(1));
            }
        } catch (SQLException e) {
            if ("23000".equals(e.getSQLState())) throw new IllegalArgumentException("地区编号已存在");
            throw e;
        }
    }

    private JSONObject deleteRegion(Connection c, HttpServletRequest q) throws SQLException, JSONException {
        long id = longParam(q, "id", 0);
        if (id <= 0) throw new IllegalArgumentException("缺少地区ID");
        try (PreparedStatement s = c.prepareStatement("DELETE FROM weather_region WHERE id=?")) {
            s.setLong(1, id);
            if (s.executeUpdate() == 0) throw new IllegalArgumentException("地区不存在");
        }
        return new JSONObject().put("id", id);
    }

    // ---------------------------------------------------------------- 获取与保存

    private JSONObject fetch(Connection c, HttpServletRequest q, Map<?, ?> user) throws SQLException, JSONException {
        long regionId = longParam(q, "region_id", 0);
        if (regionId <= 0) throw new IllegalArgumentException("请选择地区");
        String apiUrl = apiUrl();
        String source = apiUrl == null ? "simulated" : "api";
        String status;
        String error = null;
        BigDecimal temperature;
        BigDecimal humidity;
        String text;
        String wind;

        if (apiUrl == null) {
            // 没有正式接口：明确标为模拟，不冒充 api 来源
            status = "simulated";
            temperature = simulatedTemp(regionId);
            humidity = simulatedHumidity(regionId);
            text = "模拟观测（未配置正式接口）";
            wind = "—";
        } else {
            try {
                JSONObject got = callApi(apiUrl);
                temperature = new BigDecimal(String.valueOf(got.get("temperature")));
                humidity = new BigDecimal(String.valueOf(got.get("humidity")));
                text = String.valueOf(got.optString("text", "—"));
                wind = String.valueOf(got.optString("wind", "—"));
                status = "ok";
            } catch (Exception e) {
                // 失败也留一条记录，页面能显示失败原因和上次成功时间
                status = "failed";
                error = (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage());
                if (error.length() > 200) error = error.substring(0, 200);
                temperature = null;
                humidity = null;
                text = null;
                wind = null;
            }
        }

        Timestamp now = new Timestamp(System.currentTimeMillis());
        Timestamp observed = Timestamp.valueOf(
                LocalDateTime.now().withSecond(0).withNano(0));
        // 同一分钟里先成功、后失败时，失败不能把成功观测覆盖掉：
        // 失败只写日志；观测行只在没有成功记录时才写一条失败占位。
        boolean failed = "failed".equals(status);
        try (PreparedStatement s = c.prepareStatement(
                failed
                        ? "INSERT IGNORE INTO weather_observation (region_id, observed_at, temperature, humidity, "
                                + "weather_text, wind, source, fetch_status, error_message, fetched_at) "
                                + "VALUES (?,?,?,?,?,?,?,?,?,?)"
                        : "INSERT INTO weather_observation (region_id, observed_at, temperature, humidity, "
                                + "weather_text, wind, source, fetch_status, error_message, fetched_at) "
                                + "VALUES (?,?,?,?,?,?,?,?,?,?) "
                                + "ON DUPLICATE KEY UPDATE temperature=VALUES(temperature), "
                                + "humidity=VALUES(humidity), weather_text=VALUES(weather_text), "
                                + "wind=VALUES(wind), source=VALUES(source), fetch_status=VALUES(fetch_status), "
                                + "error_message=VALUES(error_message), fetched_at=VALUES(fetched_at)")) {
            s.setLong(1, regionId);
            s.setTimestamp(2, observed);
            s.setBigDecimal(3, temperature);
            s.setBigDecimal(4, humidity);
            s.setString(5, text);
            s.setString(6, wind);
            s.setString(7, source);
            s.setString(8, status);
            s.setString(9, error);
            s.setTimestamp(10, now);
            s.executeUpdate();
        }

        try (PreparedStatement s = c.prepareStatement(
                "INSERT INTO weather_fetch_log (region_id, observed_at, status, error_message) VALUES (?,?,?,?)")) {
            s.setLong(1, regionId);
            s.setTimestamp(2, observed);
            s.setString(3, status);
            s.setString(4, error);
            s.executeUpdate();
        }

        JSONObject lastOk = lastSuccess(c, regionId);
        return new JSONObject()
                .put("region_id", regionId)
                .put("observed_at", str(observed))
                .put("source", source)
                .put("fetch_status", status)
                .put("error_message", error)
                .put("temperature", temperature)
                .put("humidity", humidity)
                .put("weather_text", text)
                .put("wind", wind)
                .put("last_success_at", lastOk == null ? null : lastOk.opt("fetched_at"))
                .put("cache_used", "failed".equals(status) && lastOk != null);
    }

    private JSONObject lastSuccess(Connection c, long regionId) throws SQLException, JSONException {
        try (PreparedStatement s = c.prepareStatement(
                "SELECT temperature, humidity, fetched_at FROM weather_observation "
                        + "WHERE region_id=? AND fetch_status IN ('ok','simulated') ORDER BY observed_at DESC LIMIT 1")) {
            s.setLong(1, regionId);
            try (ResultSet r = s.executeQuery()) {
                if (!r.next()) return null;
                return new JSONObject()
                        .put("temperature", r.getBigDecimal("temperature"))
                        .put("humidity", r.getBigDecimal("humidity"))
                        .put("fetched_at", str(r.getTimestamp("fetched_at")));
            }
        }
    }

    /** 读取本机配置；键不存在时返回 null。 */
    private String property(String key) {
        try {
            java.util.Properties p = new java.util.Properties();
            String path = getServletContext().getRealPath("/WEB-INF/greenhouse.local.properties");
            if (path == null) return null;
            try (java.io.Reader r = java.nio.file.Files.newBufferedReader(java.nio.file.Path.of(path),
                    java.nio.charset.StandardCharsets.UTF_8)) {
                p.load(r);
            }
            String v = p.getProperty(key, "").trim();
            return v.isEmpty() ? null : v;
        } catch (Exception e) {
            return null;
        }
    }

    /** 最近一次取数失败（按地区），页面用来显示“上次失败时间 + 原因”。 */
    private JSONObject lastFailure(Connection c, long regionId) throws SQLException, JSONException {
        String sql = "SELECT region_id, observed_at, error_message, created_at FROM weather_fetch_log "
                + "WHERE status='failed'" + (regionId > 0 ? " AND region_id=?" : "")
                + " ORDER BY created_at DESC LIMIT 1";
        try (PreparedStatement s = c.prepareStatement(sql)) {
            if (regionId > 0) {
                s.setLong(1, regionId);
            }
            try (ResultSet r = s.executeQuery()) {
                if (!r.next()) {
                    return null;
                }
                return new JSONObject()
                        .put("region_id", r.getLong("region_id"))
                        .put("observed_at", str(r.getTimestamp("observed_at")))
                        .put("error_message", r.getString("error_message"))
                        .put("created_at", str(r.getTimestamp("created_at")));
            }
        }
    }

    private String apiUrl() {
        return property("greenhouse.weather.apiUrl");
    }

    /**
     * 请求天气接口并按配置的路径取字段。
     *
     * <p>不同服务返回结构差别很大：wttr.in 在 current_condition[0].temp_C，
     * 和风天气在 now.temp，通用接口直接给 temperature。因此字段路径做成配置项，
     * 不写死在某一个服务上：
     *
     * <pre>
     * greenhouse.weather.temperaturePath=current_condition[0].temp_C
     * greenhouse.weather.humidityPath=current_condition[0].humidity
     * greenhouse.weather.textPath=current_condition[0].weatherDesc[0].value
     * greenhouse.weather.windPath=current_condition[0].winddir16Point
     * </pre>
     */
    private JSONObject callApi(String url) throws Exception {
        HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
        HttpRequest req = HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofSeconds(8))
                .header("User-Agent", "greenhouse-system/1.0")
                .header("Accept", "application/json")
                .GET().build();
        HttpResponse<String> resp = client.send(req, HttpResponse.BodyHandlers.ofString());
        if (resp.statusCode() != 200) throw new IllegalStateException("接口返回 HTTP " + resp.statusCode());
        JSONObject body = new JSONObject(resp.body());

        Object temperature = pick(body, property("greenhouse.weather.temperaturePath"), "temperature");
        Object humidity = pick(body, property("greenhouse.weather.humidityPath"), "humidity");
        if (temperature == null || humidity == null) {
            throw new IllegalStateException("接口返回里找不到温度或湿度字段，请检查字段路径配置");
        }
        Object text = pick(body, property("greenhouse.weather.textPath"), "text");
        Object wind = pick(body, property("greenhouse.weather.windPath"), "wind");
        JSONObject out = new JSONObject();
        out.put("temperature", temperature);
        out.put("humidity", humidity);
        out.put("text", text == null ? "—" : translateText(String.valueOf(text)));
        out.put("wind", wind == null ? "—" : translateWind(String.valueOf(wind)));
        return out;
    }


    /** wttr.in 等外部源返回英文天气现象，转成中文再入库，避免页面出现英文。 */
    private static String translateText(String raw) {
        String v = raw == null ? "" : raw.trim();
        String lower = v.toLowerCase();
        java.util.Map<String, String> dict = new java.util.LinkedHashMap<>();
        dict.put("sunny", "晴");
        dict.put("clear", "晴");
        dict.put("partly cloudy", "多云");
        dict.put("cloudy", "阴");
        dict.put("overcast", "阴");
        dict.put("mist", "薄雾");
        dict.put("fog", "雾");
        dict.put("haze", "霾");
        dict.put("smoky haze", "烟霾");
        dict.put("patchy rain nearby", "零星小雨");
        dict.put("light drizzle", "毛毛雨");
        dict.put("light rain", "小雨");
        dict.put("moderate rain", "中雨");
        dict.put("heavy rain", "大雨");
        dict.put("light snow", "小雪");
        dict.put("moderate snow", "中雪");
        dict.put("heavy snow", "大雪");
        dict.put("thundery outbreaks possible", "可能有雷阵雨");
        dict.put("thunderstorm", "雷阵雨");
        for (java.util.Map.Entry<String, String> e : dict.entrySet()) {
            if (lower.contains(e.getKey())) return e.getValue();
        }
        return v;
    }

    private static String translateWind(String raw) {
        String v = raw == null ? "" : raw.trim().toUpperCase();
        java.util.Map<String, String> dict = new java.util.HashMap<>();
        dict.put("N", "北风");
        dict.put("NE", "东北风");
        dict.put("E", "东风");
        dict.put("SE", "东南风");
        dict.put("S", "南风");
        dict.put("SW", "西南风");
        dict.put("W", "西风");
        dict.put("NW", "西北风");
        dict.put("NNE", "北偏东风");
        dict.put("ENE", "东偏北风");
        dict.put("ESE", "东偏南风");
        dict.put("SSE", "南偏东风");
        dict.put("SSW", "南偏西风");
        dict.put("WSW", "西偏南风");
        dict.put("WNW", "西偏北风");
        dict.put("NNW", "北偏西风");
        return dict.getOrDefault(v, raw);
    }

    /** 按 a.b[0].c 形式取字段；路径为空时退回同名字段。 */
    private Object pick(JSONObject body, String path, String fallbackKey) {
        if (path == null || path.isEmpty()) {
            Object v = body.opt(fallbackKey);
            return v == JSONObject.NULL ? null : v;
        }
        Object current = body;
        for (String segment : path.split("\\.")) {
            if (current == null) return null;
            String name = segment;
            int index = -1;
            int bracket = segment.indexOf('[');
            if (bracket >= 0) {
                name = segment.substring(0, bracket);
                index = Integer.parseInt(segment.substring(bracket + 1, segment.indexOf(']')));
            }
            if (current instanceof JSONObject obj) {
                current = obj.opt(name);
                if (current == JSONObject.NULL) return null;
            } else {
                return null;
            }
            if (index >= 0) {
                if (!(current instanceof JSONArray arr) || index >= arr.length()) return null;
                current = arr.opt(index);
                if (current == JSONObject.NULL) return null;
            }
        }
        return current;
    }

    private BigDecimal simulatedTemp(long regionId) {
        // 固定的演示曲线：按小时起伏，避免每次刷新都变，便于核对
        int hour = LocalDateTime.now().getHour();
        double base = 12.0 + 8.0 * Math.sin((hour - 6) / 24.0 * 2 * Math.PI);
        return BigDecimal.valueOf(Math.round(base * 10) / 10.0);
    }

    private BigDecimal simulatedHumidity(long regionId) {
        int hour = LocalDateTime.now().getHour();
        double base = 70.0 - 20.0 * Math.sin((hour - 6) / 24.0 * 2 * Math.PI);
        return BigDecimal.valueOf(Math.round(base * 10) / 10.0);
    }

    // ---------------------------------------------------------------- 查询

    private JSONObject list(Connection c, HttpServletRequest q) throws SQLException, JSONException {
        long regionId = longParam(q, "region_id", 0);
        String from = param(q, "from", "");
        String to = param(q, "to", "");
        String source = param(q, "source", "");
        int page = Math.max(1, intParam(q, "page", 1));
        int size = Math.min(200, Math.max(1, intParam(q, "size", 20)));
        String sort = "asc".equalsIgnoreCase(param(q, "sort", "desc")) ? "ASC" : "DESC";

        List<Object> args = new ArrayList<>();
        StringBuilder where = new StringBuilder(" WHERE 1=1");
        if (regionId > 0) {
            where.append(" AND o.region_id=?");
            args.add(regionId);
        }
        if (!from.isEmpty()) {
            where.append(" AND o.observed_at>=?");
            args.add(Timestamp.valueOf(from + " 00:00:00"));
        }
        if (!to.isEmpty()) {
            where.append(" AND o.observed_at<=?");
            args.add(Timestamp.valueOf(to + " 23:59:59"));
        }
        if (!source.isEmpty()) {
            where.append(" AND o.source=?");
            args.add(source);
        }

        long total;
        try (PreparedStatement s = c.prepareStatement(
                "SELECT COUNT(*) FROM weather_observation o" + where)) {
            bind(s, args);
            try (ResultSet r = s.executeQuery()) {
                r.next();
                total = r.getLong(1);
            }
        }
        JSONArray rows = new JSONArray();
        try (PreparedStatement s = c.prepareStatement(
                "SELECT o.id, o.region_id, r.region_name, o.observed_at, o.temperature, o.humidity, "
                        + "o.weather_text, o.wind, o.source, o.fetch_status, o.error_message, o.fetched_at "
                        + "FROM weather_observation o LEFT JOIN weather_region r ON r.id=o.region_id"
                        + where + " ORDER BY o.observed_at " + sort + " LIMIT ?,?")) {
            bind(s, args);
            s.setInt(args.size() + 1, (page - 1) * size);
            s.setInt(args.size() + 2, size);
            try (ResultSet r = s.executeQuery()) {
                while (r.next()) {
                    rows.put(new JSONObject()
                            .put("id", r.getLong("id"))
                            .put("region_id", r.getLong("region_id"))
                            .put("region_name", r.getString("region_name"))
                            .put("observed_at", str(r.getTimestamp("observed_at")))
                            .put("temperature", r.getBigDecimal("temperature"))
                            .put("humidity", r.getBigDecimal("humidity"))
                            .put("weather_text", r.getString("weather_text"))
                            .put("wind", r.getString("wind"))
                            .put("source", r.getString("source"))
                            .put("fetch_status", r.getString("fetch_status"))
                            .put("error_message", r.getString("error_message"))
                            .put("fetched_at", str(r.getTimestamp("fetched_at"))));
                }
            }
        }
        return new JSONObject().put("total", total).put("page", page).put("size", size).put("rows", rows)
                .put("last_failure", lastFailure(c, regionId));
    }

    private JSONObject detail(Connection c, HttpServletRequest q) throws SQLException, JSONException {
        long id = longParam(q, "id", 0);
        try (PreparedStatement s = c.prepareStatement(
                "SELECT o.*, r.region_code, r.region_name FROM weather_observation o "
                        + "LEFT JOIN weather_region r ON r.id=o.region_id WHERE o.id=?")) {
            s.setLong(1, id);
            try (ResultSet r = s.executeQuery()) {
                if (!r.next()) throw new IllegalArgumentException("记录不存在");
                return new JSONObject()
                        .put("id", r.getLong("id"))
                        .put("region_code", r.getString("region_code"))
                        .put("region_name", r.getString("region_name"))
                        .put("observed_at", str(r.getTimestamp("observed_at")))
                        .put("temperature", r.getBigDecimal("temperature"))
                        .put("humidity", r.getBigDecimal("humidity"))
                        .put("weather_text", r.getString("weather_text"))
                        .put("wind", r.getString("wind"))
                        .put("source", r.getString("source"))
                        .put("fetch_status", r.getString("fetch_status"))
                        .put("error_message", r.getString("error_message"))
                        .put("fetched_at", str(r.getTimestamp("fetched_at")));
            }
        }
    }

    private JSONObject stats(Connection c, HttpServletRequest q) throws SQLException, JSONException {
        String from = param(q, "from", LocalDate.now().minusDays(6).toString());
        String to = param(q, "to", LocalDate.now().toString());
        JSONArray byRegion = new JSONArray();
        try (PreparedStatement s = c.prepareStatement(
                "SELECT r.id, r.region_name, COUNT(o.id) AS cnt, ROUND(AVG(o.temperature),1) AS t_avg, "
                        + "ROUND(AVG(o.humidity),1) AS h_avg FROM weather_region r "
                        + "LEFT JOIN weather_observation o ON o.region_id=r.id AND o.observed_at BETWEEN ? AND ? "
                        + "GROUP BY r.id, r.region_name ORDER BY r.id")) {
            s.setTimestamp(1, Timestamp.valueOf(from + " 00:00:00"));
            s.setTimestamp(2, Timestamp.valueOf(to + " 23:59:59"));
            try (ResultSet r = s.executeQuery()) {
                while (r.next()) {
                    byRegion.put(new JSONObject()
                            .put("region_id", r.getLong("id"))
                            .put("region_name", r.getString("region_name"))
                            .put("count", r.getLong("cnt"))
                            .put("temperature_avg", r.getBigDecimal("t_avg"))
                            .put("humidity_avg", r.getBigDecimal("h_avg")));
                }
            }
        }
        JSONArray byDay = new JSONArray();
        try (PreparedStatement s = c.prepareStatement(
                "SELECT DATE(o.observed_at) d, COUNT(*) cnt, ROUND(AVG(o.temperature),1) t_avg "
                        + "FROM weather_observation o WHERE o.observed_at BETWEEN ? AND ? "
                        + "GROUP BY DATE(o.observed_at) ORDER BY d")) {
            s.setTimestamp(1, Timestamp.valueOf(from + " 00:00:00"));
            s.setTimestamp(2, Timestamp.valueOf(to + " 23:59:59"));
            try (ResultSet r = s.executeQuery()) {
                while (r.next()) {
                    byDay.put(new JSONObject()
                            .put("day", r.getString("d"))
                            .put("count", r.getLong("cnt"))
                            .put("temperature_avg", r.getBigDecimal("t_avg")));
                }
            }
        }
        return new JSONObject().put("from", from).put("to", to)
                .put("by_region", byRegion).put("by_day", byDay);
    }

    private JSONObject trend(Connection c, HttpServletRequest q) throws SQLException, JSONException {
        long regionId = longParam(q, "region_id", 0);
        int hours = Math.min(168, Math.max(1, intParam(q, "hours", 24)));
        Timestamp since = new Timestamp(System.currentTimeMillis() - hours * 3600_000L);
        JSONArray points = new JSONArray();
        try (PreparedStatement s = c.prepareStatement(
                "SELECT observed_at, temperature, humidity FROM weather_observation "
                        + "WHERE region_id=? AND observed_at>=? ORDER BY observed_at")) {
            s.setLong(1, regionId);
            s.setTimestamp(2, since);
            try (ResultSet r = s.executeQuery()) {
                while (r.next()) {
                    points.put(new JSONObject()
                            .put("time", str(r.getTimestamp("observed_at")))
                            .put("temperature", r.getBigDecimal("temperature"))
                            .put("humidity", r.getBigDecimal("humidity")));
                }
            }
        }
        return new JSONObject().put("region_id", regionId).put("hours", hours).put("points", points);
    }

    private void export(Connection c, HttpServletRequest q, HttpServletResponse p) throws Exception {
        JSONObject data = list(c, q);
        JSONArray rows = data.getJSONArray("rows");
        p.setContentType("text/csv;charset=UTF-8");
        p.setHeader("Content-Disposition", "attachment; filename=weather_export.csv");
        Writer w = p.getWriter();
        w.write('\uFEFF');
        w.write("地区,观测时间,温度(C),湿度(%),天气,风向,来源,状态,失败原因,获取时间\n");
        for (int i = 0; i < rows.length(); i++) {
            JSONObject o = rows.getJSONObject(i);
            w.write(String.join(",",
                    csv(o.optString("region_name")), csv(o.optString("observed_at")),
                    csv(o.opt("temperature")), csv(o.opt("humidity")),
                    csv(o.optString("weather_text")), csv(o.optString("wind")),
                    csv(o.optString("source")), csv(o.optString("fetch_status")),
                    csv(o.optString("error_message")), csv(o.optString("fetched_at"))));
            w.write("\n");
        }
        w.flush();
    }

    private JSONArray manualList(Connection c, HttpServletRequest q) throws SQLException, JSONException {
        long regionId = longParam(q, "region_id", 0);
        JSONArray out = new JSONArray();
        String sql = "SELECT m.id, m.region_id, r.region_name, m.tested_at, m.temperature, m.humidity, "
                + "m.weather_text, m.note, m.created_at FROM weather_manual_test m "
                + "LEFT JOIN weather_region r ON r.id=m.region_id"
                + (regionId > 0 ? " WHERE m.region_id=?" : "") + " ORDER BY m.tested_at DESC LIMIT 100";
        try (PreparedStatement s = c.prepareStatement(sql)) {
            if (regionId > 0) s.setLong(1, regionId);
            try (ResultSet r = s.executeQuery()) {
                while (r.next()) {
                    out.put(new JSONObject()
                            .put("id", r.getLong("id"))
                            .put("region_name", r.getString("region_name"))
                            .put("tested_at", str(r.getTimestamp("tested_at")))
                            .put("temperature", r.getBigDecimal("temperature"))
                            .put("humidity", r.getBigDecimal("humidity"))
                            .put("weather_text", r.getString("weather_text"))
                            .put("note", r.getString("note"))
                            .put("created_at", str(r.getTimestamp("created_at"))));
                }
            }
        }
        return out;
    }

    private JSONObject manualTest(Connection c, HttpServletRequest q, Map<?, ?> user) throws SQLException, JSONException {
        long regionId = longParam(q, "region_id", 0);
        if (regionId <= 0) throw new IllegalArgumentException("请选择地区");
        String testedAt = param(q, "tested_at", LocalDateTime.now().format(TIME));
        try (PreparedStatement s = c.prepareStatement(
                "INSERT INTO weather_manual_test (region_id, tested_at, temperature, humidity, weather_text, note, created_by) "
                        + "VALUES (?,?,?,?,?,?,?)", PreparedStatement.RETURN_GENERATED_KEYS)) {
            s.setLong(1, regionId);
            s.setTimestamp(2, Timestamp.valueOf(testedAt));
            s.setBigDecimal(3, decimal(q, "temperature"));
            s.setBigDecimal(4, decimal(q, "humidity"));
            s.setString(5, param(q, "weather_text", null));
            s.setString(6, param(q, "note", null));
            s.setLong(7, operatorId(user));
            s.executeUpdate();
            try (ResultSet k = s.getGeneratedKeys()) {
                k.next();
                return new JSONObject().put("id", k.getLong(1));
            }
        }
    }

    // ---------------------------------------------------------------- 工具

    private Map<?, ?> user(HttpServletRequest q) {
        HttpSession s = q.getSession(false);
        Object v = s == null ? null : s.getAttribute("loginUser");
        return v instanceof Map ? (Map<?, ?>) v : null;
    }

    private long operatorId(Map<?, ?> user) {
        // 登录会话里账号主键的键名是 id；以前读 userId，取不到就写成了 0
        Object v = user.get("id");
        if (v == null) {
            v = user.get("userId");
        }
        if (v instanceof Number n) return n.longValue();
        try {
            return Long.parseLong(String.valueOf(v));
        } catch (Exception e) {
            return 0L;
        }
    }

    private static String param(HttpServletRequest q, String name, String def) {
        String v = q.getParameter(name);
        return v == null ? def : v.trim();
    }

    private static String required(HttpServletRequest q, String name) {
        String v = param(q, name, "");
        if (v.isEmpty()) throw new IllegalArgumentException("缺少参数：" + name);
        return v;
    }

    private static long longParam(HttpServletRequest q, String name, long def) {
        String v = param(q, name, "");
        if (v.isEmpty()) return def;
        try {
            return Long.parseLong(v);
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("参数格式错误：" + name);
        }
    }

    private static int intParam(HttpServletRequest q, String name, int def) {
        String v = param(q, name, "");
        if (v.isEmpty()) return def;
        try {
            return Integer.parseInt(v);
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("参数格式错误：" + name);
        }
    }

    private static BigDecimal decimal(HttpServletRequest q, String name) {
        String v = param(q, name, "");
        if (v.isEmpty()) return null;
        try {
            return new BigDecimal(v);
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("参数格式错误：" + name);
        }
    }

    private static String str(Timestamp t) {
        return t == null ? null : t.toLocalDateTime().format(TIME);
    }

    private static String csv(Object v) {
        if (v == null || v == JSONObject.NULL) return "";
        String s = String.valueOf(v).replace("\"", "\"\"");
        return s.contains(",") || s.contains("\"") || s.contains("\n") ? "\"" + s + "\"" : s;
    }

    private static void bind(PreparedStatement s, List<Object> args) throws SQLException {
        for (int i = 0; i < args.size(); i++) s.setObject(i + 1, args.get(i));
    }

    private static void reply(HttpServletResponse p, int status, String message, Object data) throws IOException {
        p.setStatus(status);
        JSONObject body = new JSONObject();
        try {
            body.put("result_code", status == 200 ? 0 : status);
            body.put("result_msg", message);
            if (data != null) body.put("data", data);
        } catch (JSONException ignored) {
            // 结果对象都是本类构造的基本类型，不会序列化失败
        }
        p.getWriter().write(body.toString());
    }
}
