package greenhouse.environment.external;

import java.awt.Desktop;
import java.io.BufferedReader;
import java.io.Console;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.CookieManager;
import java.net.CookiePolicy;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.json.JSONArray;
import org.json.JSONObject;

/** Interactive image-CAPTCHA login. The scheduled puller remains non-interactive. */
public final class ExternalSessionLogin {
    private ExternalSessionLogin() {}

    public static void main(String[] args) {
        try {
            run(args);
        } catch (ExternalSamplePuller.AuthRequired e) {
            System.err.println("AUTH_REQUIRED: " + e.getMessage());
            System.exit(3);
        } catch (Exception e) {
            System.err.println("LOGIN_FAILED: " + e.getMessage());
            System.exit(1);
        }
    }

    private static void run(String[] args) throws Exception {
        Path configFile = null;
        boolean openImage = true;
        for (int i = 0; i < args.length; i++) {
            if ("--config".equals(args[i]) && i + 1 < args.length) configFile = Path.of(args[++i]);
            else if ("--no-open".equals(args[i])) openImage = false;
            else throw new IllegalArgumentException("Use --config <local fetch config> [--no-open]");
        }
        if (configFile == null) throw new IllegalArgumentException("--config is required");
        configFile = configFile.toAbsolutePath().normalize();
        Path base = configFile.getParent();
        JSONObject config = new JSONObject(Files.readString(configFile, StandardCharsets.UTF_8).replaceFirst("^\\uFEFF", ""));
        JSONObject login = config.getJSONObject("login");
        URI source = URI.create(required(config, "source_url"));
        URI page = URI.create(required(login, "page_url"));
        URI captcha = URI.create(required(login, "captcha_url"));
        URI submit = URI.create(required(login, "url"));
        requireSameOrigin(source, page, captcha, submit);
        Path cookieFile = base.resolve(required(config, "cookie_file")).normalize();
        String username = credential(login.optString("username_env", "GH_TESTFOOD_USERNAME"), false);
        String password = credential(login.optString("password_env", "GH_TESTFOOD_PASSWORD"), true);

        CookieManager cookies = new CookieManager(null, CookiePolicy.ACCEPT_ORIGINAL_SERVER);
        HttpClient client = HttpClient.newBuilder().cookieHandler(cookies)
                .connectTimeout(Duration.ofSeconds(10)).followRedirects(HttpClient.Redirect.NEVER).build();
        HttpResponse<byte[]> pageResponse = client.send(get(page).build(), HttpResponse.BodyHandlers.ofByteArray());
        requireSuccess(pageResponse.statusCode(), "login page");
        HttpResponse<byte[]> imageResponse = client.send(get(captcha).header("Referer", page.toString()).build(),
                HttpResponse.BodyHandlers.ofByteArray());
        requireSuccess(imageResponse.statusCode(), "CAPTCHA image");
        String imageType = imageResponse.headers().firstValue("Content-Type").orElse("").toLowerCase(java.util.Locale.ROOT);
        if (!imageType.startsWith("image/") || imageResponse.body().length == 0 || imageResponse.body().length > 2_000_000)
            throw new IOException("CAPTCHA endpoint did not return a supported image");
        String suffix = imageType.contains("png") ? ".png" : imageType.contains("gif") ? ".gif" : ".jpg";
        Path image = Files.createTempFile("greenhouse-captcha-", suffix);
        String code;
        try {
            Files.write(image, imageResponse.body());
            System.out.println("CAPTCHA_IMAGE " + image);
            if (openImage && Desktop.isDesktopSupported()) {
                try { Desktop.getDesktop().open(image.toFile()); }
                catch (IOException | UnsupportedOperationException e) { System.out.println("Open the CAPTCHA_IMAGE file manually."); }
            }
            System.out.print("Enter CAPTCHA (blank cancels): ");
            System.out.flush();
            Console console = System.console();
            String entered = console == null
                    ? new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8)).readLine()
                    : console.readLine();
            code = entered == null ? "" : entered.trim();
            if (code.isEmpty()) throw new ExternalSamplePuller.AuthRequired("Login cancelled; existing Cookie was kept");
            int length = login.optInt("captcha_length", 4);
            if (length < 1 || length > 32 || code.length() != length)
                throw new ExternalSamplePuller.AuthRequired("CAPTCHA length is invalid; run login again for a new image");
        } finally {
            try { Files.deleteIfExists(image); }
            catch (IOException e) {
                image.toFile().deleteOnExit();
                System.out.println("Temporary CAPTCHA cleanup deferred until the image viewer releases it.");
            }
        }

        JSONObject params = login.optJSONObject("form_params");
        params = params == null ? new JSONObject() : new JSONObject(params.toString());
        params.put(login.optString("username_field", "j_username"), username);
        params.put(login.optString("password_field", "j_password"), password);
        params.put(login.optString("captcha_field", "checkCode"), code);
        HttpResponse<String> result = client.send(HttpRequest.newBuilder(submit).timeout(Duration.ofSeconds(25))
                .header("Referer", page.toString())
                .header("Content-Type", "application/x-www-form-urlencoded;charset=UTF-8")
                .POST(HttpRequest.BodyPublishers.ofString(encode(params), StandardCharsets.UTF_8)).build(),
                HttpResponse.BodyHandlers.ofString());
        int status = result.statusCode();
        if (status == 401 || status == 403)
            throw new ExternalSamplePuller.AuthRequired("Login rejected; check credentials and request a new CAPTCHA");
        if (status / 100 != 2 && status / 100 != 3) throw new IOException("Login submission HTTP " + status);
        String location = result.headers().firstValue("Location").orElse("");
        if (!location.isBlank()) requireSameOrigin(source, submit.resolve(location));
        if (location.toLowerCase(java.util.Locale.ROOT).contains("loginfailure"))
            throw new ExternalSamplePuller.AuthRequired("Login rejected; check credentials and request a new CAPTCHA");

        // A redirect/HTTP 200 alone is not proof of login. Read a protected data
        // request through the same CookieManager, without uploading any samples.
        JSONObject probe = ExternalSamplePuller.fetch(client, config, base, true,
                config.optJSONObject("pagination"), 0, 1);
        Object rows = ExternalSamplePuller.pick(probe, config.optString("rows_path", "aaData"));
        if (!(rows instanceof JSONArray)) throw new IOException("Protected data probe did not return the configured rows array");
        List<String> values = new ArrayList<>();
        for (var header : cookies.get(source, Map.of()).entrySet()) {
            if ("Cookie".equalsIgnoreCase(header.getKey())) values.addAll(header.getValue());
        }
        String cookie = String.join("; ", values);
        if (cookie.isBlank() || cookie.contains("\r") || cookie.contains("\n"))
            throw new IOException("No usable session Cookie was returned");
        writeCookie(cookieFile, cookie);
        System.out.println("LOGIN_OK: protected data read verified; Cookie updated. The next scheduled pull can resume.");
    }

    private static HttpRequest.Builder get(URI uri) {
        return HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(25)).GET();
    }

    private static void requireSuccess(int status, String step) throws IOException {
        if (status / 100 != 2) throw new IOException(step + " HTTP " + status);
    }

    private static void requireSameOrigin(URI source, URI... targets) {
        if (source.getHost() == null || source.getUserInfo() != null ||
                !("http".equalsIgnoreCase(source.getScheme()) || "https".equalsIgnoreCase(source.getScheme())))
            throw new IllegalArgumentException("A valid HTTP(S) source_url is required");
        for (URI target : targets) {
            if (target.getUserInfo() != null || !source.getScheme().equalsIgnoreCase(target.getScheme()) ||
                    !source.getHost().equalsIgnoreCase(target.getHost() == null ? "" : target.getHost()) ||
                    port(source) != port(target))
                throw new IllegalArgumentException("Login, CAPTCHA and data endpoints must share the configured origin");
        }
    }

    private static int port(URI uri) {
        return uri.getPort() >= 0 ? uri.getPort() : "https".equalsIgnoreCase(uri.getScheme()) ? 443 : 80;
    }

    private static String credential(String environment, boolean password) throws IOException {
        String value = System.getenv(environment);
        if (value != null && !value.isBlank()) return value;
        Console console = System.console();
        if (console == null) throw new IOException("No interactive console; set credential environment variable " + environment);
        if (password) {
            char[] entered = console.readPassword("Platform password: ");
            if (entered == null || entered.length == 0) throw new IOException("Password is required");
            value = new String(entered);
            java.util.Arrays.fill(entered, '\0');
        } else value = console.readLine("Platform username: ");
        if (value == null || value.isBlank()) throw new IOException("Platform credentials are required");
        return value;
    }

    private static String encode(JSONObject params) {
        List<String> fields = new ArrayList<>();
        var keys = params.keys();
        while (keys.hasNext()) {
            String key = String.valueOf(keys.next());
            fields.add(URLEncoder.encode(key, StandardCharsets.UTF_8) + "=" +
                    URLEncoder.encode(params.optString(key, ""), StandardCharsets.UTF_8));
        }
        return String.join("&", fields);
    }

    private static void writeCookie(Path destination, String cookie) throws IOException {
        Path parent = destination.toAbsolutePath().getParent();
        Files.createDirectories(parent);
        Path temporary = Files.createTempFile(parent, "platform-cookie-", ".txt");
        try {
            Files.writeString(temporary, cookie, StandardCharsets.UTF_8);
            try { Files.move(temporary, destination, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING); }
            catch (AtomicMoveNotSupportedException e) { Files.move(temporary, destination, StandardCopyOption.REPLACE_EXISTING); }
        } finally { Files.deleteIfExists(temporary); }
    }

    private static String required(JSONObject config, String field) {
        String value = config.optString(field, "");
        if (value.isBlank()) throw new IllegalArgumentException("Missing configuration field: " + field);
        return value;
    }
}
