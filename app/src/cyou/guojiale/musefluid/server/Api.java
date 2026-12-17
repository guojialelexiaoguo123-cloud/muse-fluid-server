package cyou.guojiale.musefluid.server;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

/** 服务器 API 客户端：地址/账号/API Key/角色存 SharedPreferences。 */
public class Api {
    public static final String DEFAULT_SERVER = "https://muse.guojiale.cyou";
    public static final String UPDATE_URL =
            "https://blog.guojiale.cyou/downloads/muse-fluid-server-latest.json";

    public static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("musefluid_server", Context.MODE_PRIVATE);
    }
    public static String server(Context c) {
        String s = prefs(c).getString("server", DEFAULT_SERVER);
        return s.endsWith("/") ? s.substring(0, s.length() - 1) : s;
    }
    public static String apiKey(Context c) { return prefs(c).getString("api_key", ""); }
    public static String role(Context c) { return prefs(c).getString("role", ""); }
    public static boolean isAdmin(Context c) { return "admin".equals(role(c)); }
    public static boolean loggedIn(Context c) { return !apiKey(c).isEmpty(); }

    public static class Result {
        public int code; public JSONObject json;
        Result(int c, JSONObject j) { code = c; json = j; }
        public boolean ok() { return code >= 200 && code < 300; }
        public String error() { return json != null ? json.optString("error", "请求失败 " + code) : "请求失败 " + code; }
    }

    public static Result request(Context c, String method, String path, JSONObject body, int timeoutMs) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(server(c) + path).openConnection();
        conn.setRequestMethod(method);
        conn.setConnectTimeout(10000);
        conn.setReadTimeout(timeoutMs);
        conn.setRequestProperty("Accept", "application/json");
        conn.setUseCaches(false);
        conn.setRequestProperty("Cache-Control", "no-cache");
        String key = apiKey(c);
        if (!key.isEmpty()) conn.setRequestProperty("X-API-Key", key);
        if (body != null) {
            conn.setDoOutput(true);
            conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            try (OutputStream os = conn.getOutputStream()) {
                os.write(body.toString().getBytes(StandardCharsets.UTF_8));
            }
        }
        int code = conn.getResponseCode();
        InputStream in = code >= 400 ? conn.getErrorStream() : conn.getInputStream();
        StringBuilder sb = new StringBuilder();
        if (in != null) {
            try (BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
                String line; while ((line = r.readLine()) != null) sb.append(line);
            }
        }
        JSONObject json = sb.length() > 0 ? new JSONObject(sb.toString()) : new JSONObject();
        return new Result(code, json);
    }
}
