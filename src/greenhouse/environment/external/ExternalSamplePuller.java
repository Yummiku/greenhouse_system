package greenhouse.environment.external;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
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
 * 外部平台真实数据读取适配器（唐昕煜）。
 *
 * <p>用途：第三方农业物联网平台只提供网页与内部 Ajax 接口时，按页面实际发出的请求原样重放，
 * 取一条真实读数，转换成 {@code /api/environment/ingest} 的报文写入本系统，采样 source=real。
 *
 * <p>支持两种取数方式：
 * <ol>
 *   <li>GET：配置 {@code source_url}，可带 {@code headers}；</li>
 *   <li>POST 表单：配置 {@code request_method=POST} 与 {@code form_params}，
 *       用于 DataTables 这类 {@code envirData.eqId} + 时间范围的服务端查询接口。</li>
 * </ol>
 *
 * <p>可追溯与幂等：sample_key = {@code ext:<平台>:<设备编号>:<采样时间>}，同一时刻重复拉取只算 duplicated。
 * 拉不到、字段缺失、时间无法解析都直接失败退出，不生成数值、不改来源。
 *
 * <p>用法：
 * <pre>
 * java -cp "WEB-INF/classes;WEB-INF/lib/json.jar" greenhouse.environment.external.ExternalSamplePuller \
 *      --config external-fetch.json [--dry-run] [--repeat N]
 * </pre>
 * {@code --repeat N} 按接口返回顺序取前 N 条（默认 1 条），用于把一段历史数据落库。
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
        int repeat = 1;
        for (int i = 0; i < args.length; i++) {
            if ("--config".equals(args[i]) && i + 1 < args.length) {
                configPath = args[++i];
            } else if ("--dry-run".equals(args[i])) {
                dryRun = true;
            } else if ("--repeat".equals(args[i]) && i + 1 < args.length) {
                repeat = Math.max(1, Integer.parseInt(args[++i]));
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
            throw new IllegalArgumentException("外部平台拉取只允许 source=real");
        }

        JSONObject body = fetch(sourceUrl, config);
        String valuePath = config.optString("value_path", "value");
        String timePath = config.optString("time_path", "time");

        JSONArray samples = new JSONArray();
        List<String> rows = new ArrayList<>();
        for (int i = 0; i < repeat; i++) {
            String valueExpr = valuePath.replace("{i}", String.valueOf(i));
            String timeExpr = timePath.replace("{i}", String.valueOf(i));
            Object rawValue = pick(body, valueExpr);
            Object rawTime = pick(body, timeExpr);
            if (rawValue == null || rawTime == null) {
                if (i == 0) {
                    throw new IllegalStateException("响应里找不到 " + valueExpr + " / " + timeExpr
                            + "，请核对字段映射；不会用默认值代替真实读数");
                }
                break;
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
            samples.put(new JSONObject()
                    .put("sample_key", sampleKey)
                    .put("metric_type", metricType)
                    .put("value", value)
                    .put("sample_time", sampleTimeText));
            rows.add(sampleTimeText + " = " + value + unit);
        }

        System.out.println("平台=" + platform + " 设备=" + deviceCode + " 指标=" + metricType
                + (unit.isEmpty() ? "" : " 单位=" + unit) + " 条数=" + samples.length());
        rows.forEach(row -> System.out.println("  读数 " + row));
        System.out.println("首条 sample_key=" + samples.getJSONObject(0).getString("sample_key"));

        JSONObject payload = new JSONObject()
                .put("greenhouse_id", greenhouseId)
                .put("device_pk", devicePk)
                .put("source", source)
                .put("samples", samples);

        if (dryRun) {
            System.out.println("[dry-run] 未提交，报文：" + payload);
            return;
        }

        String ingestUrl = required(config, "ingest_url");
        String collectorKey = required(config, "collector_key");
        JSONObject result = post(ingestUrl, collectorKey, payload);
        System.out.println("上传结果：" + result);

        JSONObject data = result.optJSONObject("data");
        if (data == null) {
            throw new IllegalStateException("采集入口未返回 data：" + result);
        }
        System.out.println("计数：accepted=" + data.optInt("accepted")
                + " duplicated=" + data.optInt("duplicated")
                + " rejected=" + data.optInt("rejected"));
        JSONArray items = data.optJSONArray("items");
        if (items != null) {
            for (int i = 0; i < items.length(); i++) {
                System.out.println("  回执 " + items.getJSONObject(i));
            }
        }
        if (data.optInt("accepted") + data.optInt("duplicated") == 0) {
            throw new IllegalStateException("本条真实样本未被系统接收，请看上面的逐条原因");
        }
    }

    private static JSONObject fetch(String url, JSONObject config) throws Exception {
        HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofSeconds(25))
                .header("Accept", "application/json, text/html;q=0.9, */*;q=0.8");

        JSONObject headers = config.optJSONObject("headers");
        if (headers != null) {
            java.util.Iterator<String> it = headers.keys();
            while (it.hasNext()) {
                String key = it.next();
                builder.header(key, headers.optString(key, ""));
            }
        }
        String authHeader = config.optString("auth_header", "");
        String authValue = config.optString("auth_value", "");
        if (!authHeader.isEmpty() && !authValue.isEmpty()) {
            builder.header(authHeader, authValue);
        }

        String method = config.optString("request_method", "GET").toUpperCase();
        if ("POST".equals(method)) {
            JSONObject params = config.optJSONObject("form_params");
            StringBuilder form = new StringBuilder();
            if (params != null) {
                java.util.Iterator<String> it = params.keys();
                while (it.hasNext()) {
                    String key = it.next();
                    if (form.length() > 0) form.append('&');
                    form.append(URLEncoder.encode(key, StandardCharsets.UTF_8))
                        .append('=')
                        .append(URLEncoder.encode(params.optString(key, ""), StandardCharsets.UTF_8));
                }
            }
            builder.header("Content-Type", "application/x-www-form-urlencoded;charset=UTF-8")
                   .POST(HttpRequest.BodyPublishers.ofString(form.toString(), StandardCharsets.UTF_8));
        } else {
            builder.GET();
        }

        HttpResponse<String> response = client.send(builder.build(), HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() / 100 != 2) {
            throw new IOException("平台返回 HTTP " + response.statusCode() + "：" + brief(response.body()));
        }
        String text = response.body();
        if (text == null || text.isBlank()) {
            throw new IOException("平台返回空响应");
        }
        return new JSONObject(text);
    }

    private static JSONObject post(String url, String collectorKey, JSONObject payload) throws Exception {
        HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
        HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofSeconds(25))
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

    /** 极简路径取值：a.b[0].c，另支持用 {i} 表示序号占位。 */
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
