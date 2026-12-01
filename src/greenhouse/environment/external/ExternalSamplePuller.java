package greenhouse.environment.external;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * 第14周 外部平台真实数据读取适配器（唐昕煜）。
 *
 * <p>用途：教师提供的第三方农业物联网平台只提供网页/HTTP 接口、没有本项目采集凭据时，
 * 用本程序按平台允许的方式只读拉取一条（或一批）真实指标，转换成
 * {@code /api/environment/ingest} 的报文写入本系统，采样 {@code source=real}。
 *
 * <p>设计原则（对应《第14周工作分工与实施指导》第三节）：
 * <ul>
 *   <li>只读：只发 GET 拉取，不改外部平台任何数据；不做登录抓取，不走验证码；</li>
 *   <li>可追溯：sample_key 固定前缀 {@code ext:<平台>:<设备编号>:<采样时间>}，重复拉取同一条只算 duplicated；</li>
 *   <li>不伪造：拉不到、字段缺失、时间格式不对都直接失败退出，不生成假数值、不偷偷改成模拟来源；</li>
 *   <li>凭据不入库：collector_key 与平台令牌只从本机配置文件读取。</li>
 * </ul>
 *
 * <p>用法：
 * <pre>
 * java -cp "WEB-INF/classes;WEB-INF/lib/json.jar" greenhouse.environment.external.ExternalSamplePuller --config external-fetch.json [--dry-run]
 * </pre>
 *
 * <p>配置示例见 {@code docs/environment/external-fetch.example.json}。
 * 字段缺失或类型不符时程序以非 0 退出码失败，避免“静默成功”。
 */
public final class ExternalSamplePuller {

    private static final DateTimeFormatter INGEST_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private static final DateTimeFormatter KEY_TIME = DateTimeFormatter.ofPattern("yyyyMMddHHmmss");

    public static void main(String[] args) {
        try {
            run(args);
        } catch (Exception e) {
            System.err.println("失败：" + e.getMessage());
            System.exit(1);
        }
    }

    private static void run(String[] args) throws Exception {
        String configPath = null;
        boolean dryRun = false;
        for (int i = 0; i < args.length; i++) {
            if ("--config".equals(args[i]) && i + 1 < args.length) {
                configPath = args[++i];
            } else if ("--dry-run".equals(args[i])) {
                dryRun = true;
            }
        }
        if (configPath == null) {
            throw new IllegalArgumentException("缺少 --config <配置文件>");
        }
        JSONObject config = new JSONObject(Files.readString(Path.of(configPath), StandardCharsets.UTF_8));

        String platform = required(config, "platform");
        String sourceUrl = required(config, "source_url");
        String deviceCode = required(config, "device_code");
        String metricType = required(config, "metric_type");
        long greenhouseId = config.getLong("greenhouse_id");
        int devicePk = config.getInt("device_pk");
        String unit = config.optString("unit", "");
        String source = config.optString("source", "real");
        if (!"real".equals(source)) {
            throw new IllegalArgumentException("外部平台拉取只允许 source=real；模拟数据请用 Qt 或演示脚本");
        }

        // 1) 只读拉取
        JSONObject body = fetch(sourceUrl, config);
        String valuePath = config.optString("value_path", "value");
        String timePath = config.optString("time_path", "time");
        Object rawValue = pick(body, valuePath);
        Object rawTime = pick(body, timePath);
        if (rawValue == null || rawTime == null) {
            throw new IllegalStateException("响应里找不到 " + valuePath + " / " + timePath
                    + "，请核对字段映射；不会用默认值代替真实读数");
        }
        double value;
        try {
            value = Double.parseDouble(rawValue.toString().trim());
        } catch (NumberFormatException e) {
            throw new IllegalStateException("数值不是数字：" + rawValue);
        }
        LocalDateTime sampleTime = parseTime(rawTime.toString());
        String sampleTimeText = sampleTime.format(INGEST_TIME);
        String sampleKey = "ext:" + platform + ":" + deviceCode + ":" + sampleTime.format(KEY_TIME);

        JSONObject sample = new JSONObject()
                .put("sample_key", sampleKey)
                .put("metric_type", metricType)
                .put("value", value)
                .put("sample_time", sampleTimeText);
        JSONObject payload = new JSONObject()
                .put("greenhouse_id", greenhouseId)
                .put("device_pk", devicePk)
                .put("source", source)
                .put("samples", new JSONArray().put(sample));

        System.out.println("平台=" + platform + " 设备=" + deviceCode + " 指标=" + metricType
                + (unit.isEmpty() ? "" : " 单位=" + unit) + " 值=" + value + " 采样时间=" + sampleTimeText);
        System.out.println("sample_key=" + sampleKey);
        if (dryRun) {
            System.out.println("[dry-run] 未提交，报文：" + payload);
            return;
        }

        // 2) 写入本系统采集入口
        String ingestUrl = required(config, "ingest_url");
        String collectorKey = required(config, "collector_key");
        JSONObject result = post(ingestUrl, collectorKey, payload);
        System.out.println("上传结果：" + result);

        JSONObject data = result.optJSONObject("data");
        if (data == null) {
            throw new IllegalStateException("采集入口未返回 data：" + result);
        }
        int accepted = data.optInt("accepted");
        int duplicated = data.optInt("duplicated");
        JSONArray items = data.optJSONArray("items");
        if (items != null && items.length() > 0) {
            System.out.println("逐条回执：" + items.getJSONObject(0));
        }
        if (accepted + duplicated == 0) {
            throw new IllegalStateException("本条真实样本未被系统接收（accepted=0, duplicated=0），请看上面的逐条原因");
        }
        System.out.println("完成：" + (accepted > 0 ? "首次入库" : "重复读取未新增"));
    }

    private static JSONObject fetch(String url, JSONObject config) throws IOException, InterruptedException, JSONException {
        HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofSeconds(20))
                .header("Accept", "application/json")
                .GET();
        String authHeader = config.optString("auth_header", "");
        String authValue = config.optString("auth_value", "");
        if (!authHeader.isEmpty() && !authValue.isEmpty()) {
            builder.header(authHeader, authValue);
        }
        HttpResponse<String> response = client.send(builder.build(), HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() / 100 != 2) {
            throw new IOException("平台返回 HTTP " + response.statusCode() + "：" + brief(response.body()));
        }
        return new JSONObject(response.body());
    }

    private static JSONObject post(String url, String collectorKey, JSONObject payload)
            throws IOException, InterruptedException, JSONException {
        HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
        HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofSeconds(20))
                .header("Content-Type", "application/json;charset=UTF-8")
                .header("X-Collector-Key", collectorKey)
                .POST(HttpRequest.BodyPublishers.ofString(payload.toString(), StandardCharsets.UTF_8))
                .build();
        HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());
        String body = response.body();
        if (body == null || body.isBlank()) {
            throw new IOException("采集入口无响应体，HTTP " + response.statusCode());
        }
        return new JSONObject(body);
    }

    /** 极简路径取值：a.b[0].c */
    static Object pick(Object root, String path) {
        Object current = root;
        for (String part : split(path)) {
            if (current == null) return null;
            if (part.startsWith("[")) {
                int index = Integer.parseInt(part.replace("[", "").replace("]", ""));
                if (!(current instanceof JSONArray array) || index < 0 || index >= array.length()) return null;
                current = array.opt(index);
            } else {
                if (!(current instanceof JSONObject object)) return null;
                current = object.opt(part);
            }
        }
        return current;
    }

    static List<String> split(String path) {
        List<String> parts = new ArrayList<>();
        StringBuilder buffer = new StringBuilder();
        for (char ch : path.toCharArray()) {
            if (ch == '.' || ch == '[') {
                if (buffer.length() > 0) {
                    parts.add(buffer.toString());
                    buffer.setLength(0);
                }
                if (ch == '[') buffer.append('[');
            } else if (ch == ']') {
                buffer.append(']');
                parts.add(buffer.toString());
                buffer.setLength(0);
            } else {
                buffer.append(ch);
            }
        }
        if (buffer.length() > 0) parts.add(buffer.toString());
        return parts;
    }

    private static LocalDateTime parseTime(String text) {
        String t = text.trim().replace('T', ' ');
        if (t.length() == 16) t = t + ":00";
        try {
            return LocalDateTime.parse(t, INGEST_TIME);
        } catch (RuntimeException e) {
            throw new IllegalStateException("采样时间无法解析：" + text + "（要求 yyyy-MM-dd HH:mm:ss）");
        }
    }

    private static String required(JSONObject config, String key) {
        String value = config.optString(key, "");
        if (value.isBlank()) {
            throw new IllegalArgumentException("配置缺少字段 " + key);
        }
        return value;
    }

    private static String brief(String text) {
        if (text == null) return "";
        return text.length() <= 200 ? text : text.substring(0, 200) + "...";
    }

    private ExternalSamplePuller() {
    }
}
