package greenhouse.environment.external;

import java.io.IOException;
import java.net.CookieManager;
import java.net.CookiePolicy;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONObject;

/** Read-only external fetch -> authenticated local ingest. No credential values are logged.
 * Exit 0=success/no data, 1=error, 2=partial rejection, 3=external authentication required.
 * Manual-cookie mode rereads local cookie file on each scheduled execution.
 * Optional form_login mode requires a documented login contract and no CAPTCHA.
 */
public final class ExternalSamplePuller {
    private static final DateTimeFormatter INGEST_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private static final DateTimeFormatter KEY_TIME = DateTimeFormatter.ofPattern("yyyyMMddHHmmss");
    static class AuthRequired extends IOException { AuthRequired(String s) { super(s); } }
    private static class PartialRejected extends IOException { PartialRejected(String s) { super(s); } }

    public static void main(String[] args) {
        try { run(args); }
        catch (AuthRequired e) { System.err.println("AUTH_REQUIRED: " + e.getMessage()); System.exit(3); }
        catch (PartialRejected e) { System.err.println("PARTIAL_REJECTED: " + e.getMessage()); System.exit(2); }
        catch (Exception e) { System.err.println("FAILED: " + e.getMessage()); System.exit(1); }
    }

    private static void run(String[] args) throws Exception {
        String configPath = null;
        boolean dryRun = false;
        int repeat = 1;
        int lookbackDays = 0;
        int maxPagesOverride = 0;
        String windowStart = null, windowEnd = null;
        for (int i=0;i<args.length;i++) {
            if ("--config".equals(args[i]) && i+1<args.length) configPath=args[++i];
            else if ("--dry-run".equals(args[i])) dryRun=true;
            else if ("--repeat".equals(args[i]) && i+1<args.length) repeat=Integer.parseInt(args[++i]);
            else if ("--lookback-days".equals(args[i]) && i+1<args.length) lookbackDays=Integer.parseInt(args[++i]);
            else if ("--max-pages".equals(args[i]) && i+1<args.length) maxPagesOverride=Integer.parseInt(args[++i]);
            else if ("--window-start".equals(args[i]) && i+1<args.length) windowStart=args[++i];
            else if ("--window-end".equals(args[i]) && i+1<args.length) windowEnd=args[++i];
            else throw new IllegalArgumentException("Unknown or incomplete argument: " + args[i]);
        }
        if(configPath==null || repeat<1 || repeat>100000) throw new IllegalArgumentException("Use --config <file> [--repeat 1..100000] [--dry-run]");
        Path file=Path.of(configPath).toAbsolutePath().normalize();
        JSONObject config=new JSONObject(Files.readString(file,StandardCharsets.UTF_8).replaceFirst("^\\uFEFF", ""));
        Path base=file.getParent();
        String platform=required(config,"platform"), deviceCode=required(config,"device_code"), metric=required(config,"metric_type");
        if(!"real".equals(config.optString("source","real"))) throw new IllegalArgumentException("External fetch requires source=real");
        // 补采用：命令行可以把回看天数和分页上限撑大，不用改配置文件
        if (lookbackDays > 0) {
            if (lookbackDays < 1 || lookbackDays > 366) throw new IllegalArgumentException("--lookback-days must be 1..366");
            config.put("lookback_days", lookbackDays);
        }
        // 分段补采：命令行直接给一个时间窗，覆盖配置里的 {window_start}/{window_end}
        // 时间窗参数允许用 - 分隔的 ISO 形式（yyyy-MM-ddTHH:mm:ss），这里统一成平台要的空格形式
        if (windowStart != null) config.put("window_start", normalizeTime(windowStart));
        if (windowEnd != null) config.put("window_end", normalizeTime(windowEnd));
        if (maxPagesOverride > 0) {
            if (maxPagesOverride < 1 || maxPagesOverride > 1000) throw new IllegalArgumentException("--max-pages must be 1..1000");
            JSONObject pg = config.optJSONObject("pagination");
            if (pg == null) {
                pg = new JSONObject();
                JSONObject params = config.optJSONObject("form_params");
                pg.put("size", Math.min(200, Math.max(1, repeat)));
                config.put("pagination", pg);
            }
            pg.put("max_pages", maxPagesOverride);
        }
        int batchSize=config.optInt("batch_size",200);
        if(batchSize<1 || batchSize>200) throw new IllegalArgumentException("batch_size must be 1..200");
        String mode=config.optString("authentication_mode","manual_cookie");
        if(!mode.equals("manual_cookie") && !mode.equals("form_login")) throw new IllegalArgumentException("Unknown authentication_mode");
        boolean formLogin=mode.equals("form_login");
        CookieManager cookies=new CookieManager(null,CookiePolicy.ACCEPT_ORIGINAL_SERVER);
        HttpClient client=HttpClient.newBuilder().cookieHandler(cookies).connectTimeout(Duration.ofSeconds(10)).followRedirects(HttpClient.Redirect.NEVER).build();
        if(formLogin) login(client,config.optJSONObject("login"));
        JSONArray all=new JSONArray();
        JSONObject pagination=config.optJSONObject("pagination");
        int pageSize=pagination==null?repeat:pagination.getInt("size");
        int maxPages=pagination==null?1:pagination.optInt("max_pages",20);
        if(pageSize<1 || pageSize>100000 || maxPages<1 || maxPages>1000) throw new IllegalArgumentException("Invalid pagination limits");
        String valuePath=config.optString("value_path","value"),timePath=config.optString("time_path","time");
        String previousFirst=null;
        for(int page=0;all.length()<repeat;page++) {
            if(page>=maxPages) throw new IOException("Pagination limit reached; narrow the time window or increase max_pages. No samples uploaded.");
            JSONObject body;
            try { body=fetch(client,config,base,formLogin,pagination,page,pageSize); }
            catch(AuthRequired e) {
                if(!formLogin) throw e;
                login(client,config.optJSONObject("login")); // bounded reauthentication: retry this request once
                body=fetch(client,config,base,true,pagination,page,pageSize);
            }
            int extracted=0;
            for(int i=0;i<pageSize && all.length()<repeat;i++) {
                Object rawValue=pick(body,valuePath.replace("{i}",String.valueOf(i)));
                Object rawTime=pick(body,timePath.replace("{i}",String.valueOf(i)));
                if(rawValue==null || rawTime==null) {
                    Object rows=pick(body,config.optString("rows_path","aaData"));
                    if(rows instanceof JSONArray array && i>=array.length()) break;
                    throw new IOException("Missing value/time mapping in an existing row; no samples uploaded");
                }
                double value=Double.parseDouble(rawValue.toString().trim());
                if(!Double.isFinite(value)) throw new IOException("Non-finite sample value");
                LocalDateTime time=parseTime(rawTime.toString());
                String key="ext:"+platform+":"+deviceCode+":"+time.format(KEY_TIME);
                if(i==0 && page>0 && key.equals(previousFirst)) throw new IOException("Pagination did not advance; no samples uploaded");
                if(i==0) previousFirst=key;
                all.put(new JSONObject().put("sample_key",key).put("metric_type",metric).put("value",value).put("sample_time",time.format(INGEST_TIME)));
                extracted++;
            }
            if(pagination==null || extracted<pageSize) break;
        }
        if(dryRun) { System.out.println("DRY_RUN samples="+all.length()+" "+all);return; }
        if(all.length()==0) { System.out.println("RESULT accepted=0 duplicated=0 rejected=0 status=NO_DATA");return; }
        String ingest=required(config,"ingest_url"),key=secret(config,"collector_key","collector_key_file",base);
        long accepted=0,duplicated=0,rejected=0;
        for(int offset=0;offset<all.length();offset+=batchSize) {
            JSONArray batch=new JSONArray();
            for(int i=offset;i<Math.min(offset+batchSize,all.length());i++) batch.put(all.getJSONObject(i));
            JSONObject payload=new JSONObject().put("greenhouse_id",config.getLong("greenhouse_id")).put("device_pk",config.getInt("device_pk")).put("source","real").put("samples",batch);
            JSONObject response=post(ingest,key,payload),data=response.optJSONObject("data");
            if(data==null) throw new IOException("Ingest response missing data");
            long a=data.getLong("accepted"),d=data.getLong("duplicated"),r=data.getLong("rejected");
            if(a<0 || d<0 || r<0 || a+d+r!=batch.length()) throw new IOException("Ingest receipt count mismatch");
            accepted+=a;duplicated+=d;rejected+=r;
            System.out.println("BATCH accepted="+a+" duplicated="+d+" rejected="+r);
            if(response.getInt("_http_status")/100!=2 || response.optInt("result_code",-1)!=0) {
                System.out.println("RESULT accepted="+accepted+" duplicated="+duplicated+" rejected="+rejected+" status=FAILED");
                throw new IOException("Ingest rejected request; HTTP "+response.getInt("_http_status"));
            }
        }
        System.out.println("RESULT accepted="+accepted+" duplicated="+duplicated+" rejected="+rejected+" status="+(rejected>0?"PARTIAL":"OK"));
        if(rejected>0) throw new PartialRejected("Some samples were rejected; inspect server receipts/logs. Accepted samples remain committed.");
    }

    private static String secret(JSONObject config,String value,String file,Path base) throws Exception {
        String path=config.optString(file,"");
        String text=path.isBlank()?required(config,value):Files.readString(base.resolve(path).normalize(),StandardCharsets.UTF_8).replaceFirst("^\\uFEFF", "").trim();
        if(text.isBlank() || text.contains("\n") || text.contains("\r")) throw new IOException("Credential must be a non-empty single line: "+file);
        return text;
    }
    private static String normalizeTime(String text) {
        String t = text.trim().replace('T', ' ');
        if (t.length() == 16) t = t + ":00";
        return t;
    }
    private static String form(JSONObject params,JSONObject config) throws Exception {
        StringBuilder out=new StringBuilder();
        if(params==null) return "";
        LocalDate today=LocalDate.now(ZoneId.of("Asia/Shanghai"));
        int days=config.optInt("lookback_days",2);
        if(days<1 || days>366) throw new IllegalArgumentException("lookback_days must be 1..366");
        var it=params.keys();
        while(it.hasNext()) {
            String k=String.valueOf(it.next()),v=params.optString(k,"");
            String ws=config.optString("window_start",""), we=config.optString("window_end","");
            if(!ws.isEmpty()) v=v.replace("{window_start}",ws); else v=v.replace("{window_start}",today.minusDays(days-1L)+" 00:00:00");
            if(!we.isEmpty()) v=v.replace("{window_end}",we); else v=v.replace("{window_end}",today+" 23:59:59");
            v=v.replace("{today_start}",today+" 00:00:00").replace("{today_end}",today+" 23:59:59");
            if(out.length()>0)out.append('&');
            out.append(URLEncoder.encode(k,StandardCharsets.UTF_8)).append('=').append(URLEncoder.encode(v,StandardCharsets.UTF_8));
        }
        return out.toString();
    }
    private static void login(HttpClient client,JSONObject login) throws Exception {
        if(login==null || login.optBoolean("captcha_required",true)) throw new AuthRequired("Interactive CAPTCHA login is required. Complete login manually and use manual_cookie mode.");
        String path=required(login,"success_path"),expected=required(login,"success_value");
        HttpRequest request=HttpRequest.newBuilder(URI.create(required(login,"url"))).timeout(Duration.ofSeconds(25))
            .header("Content-Type","application/x-www-form-urlencoded;charset=UTF-8")
            .POST(HttpRequest.BodyPublishers.ofString(form(login.optJSONObject("form_params"),login),StandardCharsets.UTF_8)).build();
        HttpResponse<String> response=client.send(request,HttpResponse.BodyHandlers.ofString());
        if(response.statusCode()/100!=2)throw new AuthRequired("Login failed; HTTP "+response.statusCode());
        try {
            Object actual=pick(new JSONObject(response.body()),path);
            if(actual==null || !expected.equals(actual.toString()))throw new AuthRequired("Login response did not match the configured success condition");
        } catch(org.json.JSONException e) { throw new AuthRequired("Login contract did not return expected JSON; check documentation/CAPTCHA"); }
    }
    static JSONObject fetch(HttpClient client,JSONObject config,Path base,boolean formLogin,JSONObject pagination,int page,int size) throws Exception {
        String url=required(config,"source_url");
        JSONObject params=new JSONObject(config.optJSONObject("form_params")==null?"{}":config.getJSONObject("form_params").toString());
        if(pagination!=null) { params.put(required(pagination,"start_param"),page*size);params.put(required(pagination,"length_param"),size); }
        String method=config.optString("request_method","GET").toUpperCase(java.util.Locale.ROOT);
        String encoded=form(params,config);
        if(method.equals("GET") && !encoded.isEmpty())url+=(url.contains("?")?"&":"?")+encoded;
        HttpRequest.Builder builder=HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(25)).header("Accept","application/json");
        JSONObject headers=config.optJSONObject("headers");
        if(headers!=null) { var it=headers.keys();while(it.hasNext()){String k=String.valueOf(it.next());if(k.equalsIgnoreCase("Cookie")&&(formLogin||!config.optString("cookie_file","").isBlank()))continue;builder.header(k,headers.getString(k));} }
        if(!formLogin && !config.optString("cookie_file","").isBlank())builder.header("Cookie",secret(config,"unused","cookie_file",base));
        if(!config.optString("auth_header","").isBlank())builder.header(config.getString("auth_header"),required(config,"auth_value"));
        if(method.equals("POST"))builder.header("Content-Type","application/x-www-form-urlencoded;charset=UTF-8").POST(HttpRequest.BodyPublishers.ofString(encoded,StandardCharsets.UTF_8));
        else if(method.equals("GET"))builder.GET();else throw new IllegalArgumentException("request_method must be GET or POST");
        HttpResponse<String> response=client.send(builder.build(),HttpResponse.BodyHandlers.ofString());
        int status=response.statusCode();
        String location=response.headers().firstValue("Location").orElse("").toLowerCase(java.util.Locale.ROOT);
        if(status==401 || status==403 || (status/100==3 && location.contains("login")))throw new AuthRequired("External session expired or access denied; update cookie_file after normal login");
        if(status/100!=2)throw new IOException("External HTTP "+status);
        String text=response.body()==null?"":response.body().strip();
        if(text.startsWith("\uFEFF")) text=text.substring(1).strip();
        if(text.startsWith("<"))throw new AuthRequired("External endpoint returned HTML/login page; normal login may be required");
        String responseType=response.headers().firstValue("Content-Type").orElse("unknown");
        String diagnostic="HTTP "+status+", Content-Type="+responseType+", characters="+text.length();
        if(!text.startsWith("{")) {
            String kind=text.isEmpty()?"EMPTY":text.startsWith("[")?"JSON_ARRAY":text.startsWith("\"")?"QUOTED_TEXT":"NON_OBJECT";
            saveDiagnostic(config,base,text);
            throw new IOException("Data query returned "+kind+"; "+diagnostic+". Verify the data URL, date/device/paging parameters and response format; login is not yet verified.");
        }
        JSONObject body;
        try { body=new JSONObject(text); }
        catch(org.json.JSONException e) {
            saveDiagnostic(config,base,text);
            throw new IOException("Data query returned malformed JSON; "+diagnostic+". Login is not yet verified.");
        }
        String expiredPath=config.optString("auth_expired_path","");
        if(!expiredPath.isBlank() && config.optString("auth_expired_value","401").equals(String.valueOf(pick(body,expiredPath))))throw new AuthRequired("External response indicates expired session");
        return body;
    }
    private static void saveDiagnostic(JSONObject config,Path base,String text) throws IOException {
        String destination=config.optString("diagnostic_file","");
        if(destination.isBlank())return;
        Path file=base.resolve(destination).normalize();
        Files.writeString(file,text.substring(0,Math.min(65536,text.length())),StandardCharsets.UTF_8);
        System.out.println("DATA_RESPONSE_SAVED "+file+" (body only, no request credentials or response headers)");
    }
    private static JSONObject post(String url,String key,JSONObject payload) throws Exception {
        HttpClient client=HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
        HttpRequest request=HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(25)).header("Content-Type","application/json;charset=UTF-8")
            .header("X-Collector-Key",key).POST(HttpRequest.BodyPublishers.ofString(payload.toString(),StandardCharsets.UTF_8)).build();
        HttpResponse<String> response=client.send(request,HttpResponse.BodyHandlers.ofString());
        JSONObject body;
        try {body=new JSONObject(response.body());}catch(org.json.JSONException e){throw new IOException("Ingest returned non-JSON; HTTP "+response.statusCode());}
        return body.put("_http_status",response.statusCode());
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

    private ExternalSamplePuller() {}
}
