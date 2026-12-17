package cyou.guojiale.musefluid.server;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.Notification;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.pm.PackageInstaller;
import android.graphics.drawable.Icon;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.CookieManager;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/** COUI 风格主界面：注册(邀请码)→WebView 登录 Muse→上传 Cookie→胶囊审批。
 *  管理员邀请码注册后显示内置管理后台（用户列表/在线状态，看不到 Cookie）。 */
public class MainActivity extends Activity {
    static final int VERSION_CODE = 4;
    static final String VERSION_NAME = "1.2";

    private boolean dark;
    private int cBg, cCard, cText, cSub, cDivider, cAccent, cPressed, cChip;
    private static final int GREEN = Color.parseColor("#00B578");
    private static final int RED = Color.parseColor("#FA2C19");

    private TextView statusValue, accountValue, roleBadge, adminList, webToggle, serviceBtn;
    private View adminCard, dotView;
    private EditText serverInput, nameInput, passInput, inviteInput;
    private WebView webView;
    private FrameLayout webContainer;
    private boolean webExpanded = false;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final Runnable ticker = new Runnable() {
        @Override public void run() { refreshStatus(); ui.postDelayed(this, 3000); }
    };

    private int dp(float v) { return Math.round(v * getResources().getDisplayMetrics().density); }

    private GradientDrawable round(int color, float r) {
        GradientDrawable g = new GradientDrawable(); g.setColor(color); g.setCornerRadius(dp(r)); return g;
    }
    private RippleDrawable boundedRipple(int ripple, int content, float r) {
        return new RippleDrawable(ColorStateList.valueOf(ripple),
                content == 0 ? null : round(content, r), round(Color.WHITE, r));
    }
    private TextView text(String s, float sp, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setText(s); t.setTextSize(sp); t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }
    private LinearLayout.LayoutParams lp(int w, int h) { return new LinearLayout.LayoutParams(w, h); }
    private LinearLayout.LayoutParams lpM(int t, int b) {
        LinearLayout.LayoutParams p = lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        p.topMargin = dp(t); p.bottomMargin = dp(b); return p;
    }

    private void initPalette() {
        dark = (getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
                == Configuration.UI_MODE_NIGHT_YES;
        if (dark) {
            cBg = Color.BLACK; cCard = Color.parseColor("#1C1C1E"); cText = Color.WHITE;
            cSub = Color.parseColor("#98989F"); cDivider = Color.parseColor("#2C2C2E");
            cAccent = Color.parseColor("#3D8BFF"); cPressed = Color.parseColor("#2C2C2E");
            cChip = Color.parseColor("#2C2C2E");
        } else {
            cBg = Color.parseColor("#F2F3F5"); cCard = Color.WHITE;
            cText = Color.parseColor("#1A1A18"); cSub = Color.parseColor("#8A8A8E");
            cDivider = Color.parseColor("#E6E8EB"); cAccent = Color.parseColor("#0A59F7");
            cPressed = Color.parseColor("#EDEEF0"); cChip = Color.parseColor("#EDEEF0");
        }
    }

    private LinearLayout card() {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setBackground(round(cCard, 20));
        c.setPadding(dp(16), dp(6), dp(16), dp(6));
        return c;
    }
    private TextView sectionTitle(String s) {
        TextView t = text(s, 13, cSub, false);
        t.setPadding(dp(16), dp(18), 0, dp(8));
        return t;
    }
    private View divider() {
        View v = new View(this); v.setBackgroundColor(cDivider);
        LinearLayout.LayoutParams p = lp(ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(0.33f)));
        p.leftMargin = dp(0); v.setLayoutParams(p); return v;
    }
    private LinearLayout row(String label, View right) {
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.HORIZONTAL); r.setGravity(Gravity.CENTER_VERTICAL);
        r.setMinimumHeight(dp(52));
        TextView l = text(label, 16, cText, false);
        r.addView(l, lp(0, ViewGroup.LayoutParams.WRAP_CONTENT));
        ((LinearLayout.LayoutParams) l.getLayoutParams()).weight = 1;
        if (right != null) r.addView(right);
        return r;
    }
    private TextView valueText(String s) { return text(s, 14, cSub, false); }
    private TextView capsuleBtn(String s, boolean primary, View.OnClickListener click) {
        TextView b = text(s, 16, primary ? Color.WHITE : cAccent, true);
        b.setGravity(Gravity.CENTER);
        b.setPadding(dp(20), dp(13), dp(20), dp(13));
        b.setBackground(boundedRipple(primary ? Color.parseColor("#3D8BFF") : cPressed,
                primary ? cAccent : cChip, 999));
        b.setClickable(true); b.setOnClickListener(click);
        return b;
    }
    private EditText input(String hint, boolean password) {
        EditText e = new EditText(this);
        e.setHint(hint); e.setTextSize(15); e.setTextColor(cText);
        e.setHintTextColor(cSub); e.setSingleLine(true);
        e.setBackground(round(cChip, 14));
        e.setPadding(dp(14), dp(12), dp(14), dp(12));
        if (password) e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        return e;
    }
    private void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_LONG).show(); }
    private void bg(Runnable r) { new Thread(r).start(); }

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        initPalette();
        if (Build.VERSION.SDK_INT >= 33 &&
                checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 1);
        }
        buildUi();
        refreshStatus();
        checkUpdate(false);
    }
    @Override protected void onResume() { super.onResume(); ui.post(ticker); }
    @Override protected void onPause() { super.onPause(); ui.removeCallbacks(ticker); }

    private void buildUi() {
        SharedPreferences p = Api.prefs(this);
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(cBg);
        scroll.setFillViewport(true);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(16), dp(28), dp(16), dp(32));
        scroll.addView(root);

        // 头部
        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL); head.setGravity(Gravity.CENTER_VERTICAL);
        TextView icon = text("🛡", 26, cText, false);
        icon.setGravity(Gravity.CENTER);
        icon.setBackground(round(cCard, 16));
        head.addView(icon, lp(dp(52), dp(52)));
        LinearLayout titles = new LinearLayout(this);
        titles.setOrientation(LinearLayout.VERTICAL);
        titles.setPadding(dp(14), 0, 0, 0);
        titles.addView(text("Muse 流体云 · 服务器版", 22, cText, true));
        titles.addView(text("服务器监听审批，胶囊上批准/拒绝 · v" + VERSION_NAME, 13, cSub, false));
        head.addView(titles);
        root.addView(head, lpM(0, 4));

        // 状态
        root.addView(sectionTitle("状态"));
        LinearLayout statusCard = card();
        dotView = new View(this);
        dotView.setBackground(round(GREEN, 999));
        LinearLayout statusRight = new LinearLayout(this);
        statusRight.setOrientation(LinearLayout.HORIZONTAL); statusRight.setGravity(Gravity.CENTER_VERTICAL);
        statusRight.addView(dotView, lp(dp(9), dp(9)));
        statusValue = valueText("未启动"); statusValue.setPadding(dp(8), 0, 0, 0);
        statusRight.addView(statusValue);
        statusCard.addView(row("监听服务", statusRight));
        statusCard.addView(divider());
        accountValue = valueText("未注册");
        statusCard.addView(row("账号", accountValue));
        root.addView(statusCard);
        serviceBtn = capsuleBtn("启动监听", true, v -> toggleService());
        root.addView(serviceBtn, lpM(12, 0));

        // 服务器与账号
        root.addView(sectionTitle("服务器与账号"));
        LinearLayout accCard = card();
        serverInput = input("服务器地址", false);
        serverInput.setText(Api.server(this));
        accCard.addView(serverInput, lpM(10, 6));
        nameInput = input("用户名（2 字以上）", false);
        nameInput.setText(p.getString("name", ""));
        accCard.addView(nameInput, lpM(0, 6));
        passInput = input("密码（8 位以上）", true);
        accCard.addView(passInput, lpM(0, 6));
        inviteInput = input("邀请码（注册时填）", false);
        accCard.addView(inviteInput, lpM(0, 10));
        LinearLayout btnRow = new LinearLayout(this);
        btnRow.setOrientation(LinearLayout.HORIZONTAL);
        TextView reg = capsuleBtn("注册", true, v -> register());
        TextView login = capsuleBtn("登录", false, v -> login());
        btnRow.addView(reg, lp(0, ViewGroup.LayoutParams.WRAP_CONTENT));
        ((LinearLayout.LayoutParams) reg.getLayoutParams()).weight = 1;
        LinearLayout.LayoutParams lp2 = lp(0, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp2.weight = 1; lp2.leftMargin = dp(10);
        btnRow.addView(login, lp2);
        accCard.addView(btnRow, lpM(0, 12));
        root.addView(accCard);

        // Muse 登录
        root.addView(sectionTitle("Muse 登录（服务器监听）"));
        LinearLayout webCard = card();
        TextView tip = text("在下方网页登录 muse.ai（手机号/邮箱+验证码），登录成功后点「上传会话到服务器」。Cookie 加密存服务器，不存密码；后台看不到你的 Cookie。", 13, cSub, false);
        tip.setPadding(0, dp(10), 0, dp(10));
        webCard.addView(tip);
        webContainer = new FrameLayout(this);
        webContainer.setBackground(round(cChip, 14));
        webView = new WebView(this);
        webView.getSettings().setJavaScriptEnabled(true);
        webView.getSettings().setDomStorageEnabled(true);
        CookieManager.getInstance().setAcceptCookie(true);
        CookieManager.getInstance().setAcceptThirdPartyCookies(webView, true);
        webView.setWebViewClient(new WebViewClient());
        webView.loadUrl("https://muse.ai/");
        webContainer.addView(webView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(320)));
        webCard.addView(webContainer, lpM(0, 10));
        LinearLayout webBtns = new LinearLayout(this);
        webBtns.setOrientation(LinearLayout.HORIZONTAL);
        webToggle = capsuleBtn("放大网页", false, v -> toggleWeb());
        TextView upload = capsuleBtn("上传会话到服务器", true, v -> uploadCookie());
        webBtns.addView(webToggle, lp(0, ViewGroup.LayoutParams.WRAP_CONTENT));
        ((LinearLayout.LayoutParams) webToggle.getLayoutParams()).weight = 1;
        LinearLayout.LayoutParams lp3 = lp(0, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp3.weight = 1; lp3.leftMargin = dp(10);
        webBtns.addView(upload, lp3);
        webCard.addView(webBtns, lpM(0, 6));
        TextView cancel = capsuleBtn("取消登录（删除服务器会话）", false, v -> cancelLogin());
        cancel.setTextColor(RED);
        webCard.addView(cancel, lpM(0, 12));
        root.addView(webCard);

        // 管理后台（仅管理员邀请码注册可见）
        adminCard = buildAdminCard();
        root.addView(adminCard);

        // 其他
        root.addView(sectionTitle("其他"));
        LinearLayout other = card();
        other.addView(row("测试胶囊通知", chevron(v -> testNotification())));
        other.addView(divider());
        other.addView(row("检查更新", chevron(v -> checkUpdate(true))));
        other.addView(divider());
        other.addView(row("保活设置（电池/自启动）", chevron(v -> openKeepAlive())));
        root.addView(other);
        TextView note = text("使用前请在系统设置开启「流体云显示实时通知」，并允许本应用通知。审批出现时胶囊会显示具体站点/动作，点「允许一次」或「拒绝」即可，不用打开 Muse。", 12, cSub, false);
        note.setPadding(dp(16), dp(14), dp(16), 0);
        root.addView(note);

        setContentView(scroll);
    }

    private TextView chevron(View.OnClickListener c) {
        TextView t = text("›", 22, cSub, false);
        t.setPadding(dp(16), dp(8), dp(4), dp(8));
        t.setClickable(true); t.setOnClickListener(c);
        return t;
    }

    private View buildAdminCard() {
        LinearLayout wrap = new LinearLayout(this);
        wrap.setOrientation(LinearLayout.VERTICAL);
        wrap.addView(sectionTitle("管理后台（管理员）"));
        LinearLayout c = card();
        roleBadge = text("管理员", 12, Color.WHITE, true);
        roleBadge.setBackground(round(cAccent, 999));
        roleBadge.setPadding(dp(10), dp(3), dp(10), dp(3));
        c.addView(row("当前角色", roleBadge));
        c.addView(divider());
        adminList = text("点下方按钮刷新用户列表", 14, cSub, false);
        adminList.setPadding(0, dp(12), 0, dp(12));
        c.addView(adminList);
        TextView refresh = capsuleBtn("刷新用户列表", true, v -> loadAdminUsers());
        c.addView(refresh, lpM(0, 12));
        TextView privacy = text("只能查看用户与在线状态，无法查看或导出任何用户 Cookie。", 12, cSub, false);
        privacy.setPadding(0, 0, 0, dp(12));
        c.addView(privacy);
        wrap.addView(c);
        wrap.setVisibility(View.GONE);
        return wrap;
    }

    private void refreshStatus() {
        boolean running = PollService.running;
        statusValue.setText(running ? PollService.lastEvent : "未启动");
        dotView.setBackground(round(running ? GREEN : Color.parseColor("#C7C7CC"), 999));
        serviceBtn.setText(running ? "停止监听" : "启动监听");
        SharedPreferences p = Api.prefs(this);
        String name = p.getString("name", "");
        accountValue.setText(Api.loggedIn(this)
                ? name + (Api.isAdmin(this) ? " · 管理员" : " · 普通用户")
                : "未注册/登录");
        adminCard.setVisibility(Api.isAdmin(this) ? View.VISIBLE : View.GONE);
    }

    private void toggleService() {
        Intent i = new Intent(this, PollService.class);
        if (PollService.running) { stopService(i); }
        else {
            if (!Api.loggedIn(this)) { toast("先注册/登录账号"); return; }
            if (Build.VERSION.SDK_INT >= 26) startForegroundService(i); else startService(i);
        }
        ui.postDelayed(this::refreshStatus, 600);
    }

    private boolean saveServer() {
        String s = serverInput.getText().toString().trim();
        if (!s.startsWith("http")) { toast("服务器地址要以 https:// 开头"); return false; }
        Api.prefs(this).edit().putString("server", s).apply();
        return true;
    }

    private void register() {
        if (!saveServer()) return;
        String name = nameInput.getText().toString().trim();
        String pw = passInput.getText().toString();
        String invite = inviteInput.getText().toString().trim();
        bg(() -> {
            try {
                JSONObject body = new JSONObject().put("name", name).put("password", pw).put("invite", invite);
                Api.Result r = Api.request(this, "POST", "/api/register", body, 15000);
                ui.post(() -> {
                    if (r.ok()) {
                        saveAccount(name, r.json);
                        toast("admin".equals(r.json.optString("role"))
                                ? "注册成功，你是管理员，管理后台已出现" : "注册成功");
                        refreshStatus();
                    } else toast("注册失败：" + r.error());
                });
            } catch (Exception e) { ui.post(() -> toast("连不上服务器")); }
        });
    }

    private void login() {
        if (!saveServer()) return;
        String name = nameInput.getText().toString().trim();
        String pw = passInput.getText().toString();
        bg(() -> {
            try {
                JSONObject body = new JSONObject().put("name", name).put("password", pw);
                Api.Result r = Api.request(this, "POST", "/api/login", body, 15000);
                ui.post(() -> {
                    if (r.ok()) { saveAccount(name, r.json); toast("登录成功"); refreshStatus(); }
                    else toast("登录失败：" + r.error());
                });
            } catch (Exception e) { ui.post(() -> toast("连不上服务器")); }
        });
    }

    private void saveAccount(String name, JSONObject json) {
        Api.prefs(this).edit()
                .putString("name", name)
                .putString("api_key", json.optString("api_key"))
                .putString("role", json.optString("role", "user"))
                .apply();
    }

    private void uploadCookie() {
        if (!Api.loggedIn(this)) { toast("先注册/登录账号"); return; }
        String cookie = CookieManager.getInstance().getCookie("https://muse.ai/");
        if (cookie == null || cookie.isEmpty()) { toast("还没登录 muse.ai，先在网页里登录"); return; }
        bg(() -> {
            try {
                JSONObject body = new JSONObject().put("cookie", cookie);
                Api.Result r = Api.request(this, "POST", "/api/session/cookie", body, 30000);
                ui.post(() -> toast(r.ok() ? "会话已上传，服务器开始监听审批" : "上传失败：" + r.error()));
            } catch (Exception e) { ui.post(() -> toast("连不上服务器")); }
        });
    }

    private void cancelLogin() {
        new AlertDialog.Builder(this)
                .setTitle("取消登录？")
                .setMessage("服务器将立即删除你的加密 Cookie 并关闭监听会话。")
                .setNegativeButton("再想想", null)
                .setPositiveButton("确认取消", (d, w) -> bg(() -> {
                    try {
                        Api.Result r = Api.request(this, "POST", "/api/session/logout", new JSONObject().put("confirm", true), 15000);
                        ui.post(() -> toast(r.ok() ? "已取消登录，服务器会话已删除" : "失败：" + r.error()));
                    } catch (Exception e) { ui.post(() -> toast("连不上服务器")); }
                })).show();
    }

    private void loadAdminUsers() {
        adminList.setText("加载中…");
        bg(() -> {
            try {
                Api.Result r = Api.request(this, "GET", "/api/admin/users", null, 15000);
                ui.post(() -> {
                    if (!r.ok()) { adminList.setText("加载失败：" + r.error()); return; }
                    JSONArray users = r.json.optJSONArray("users");
                    StringBuilder sb = new StringBuilder();
                    SimpleDateFormat fmt = new SimpleDateFormat("MM-dd HH:mm", Locale.CHINA);
                    if (users != null) for (int i = 0; i < users.length(); i++) {
                        JSONObject u = users.optJSONObject(i);
                        if (u == null) continue;
                        sb.append(u.optBoolean("online") ? "🟢 " : "⚪ ")
                          .append(u.optString("name"))
                          .append("admin".equals(u.optString("role")) ? "（管理员）" : "")
                          .append(u.optBoolean("has_session") ? " · 已登录 Muse" : " · 未登录 Muse")
                          .append(" · 审批 ").append(u.optInt("approval_count")).append(" 次");
                        long seen = u.optLong("last_seen", 0);
                        if (seen > 0) sb.append(" · 最近 ").append(fmt.format(new Date(seen * 1000)));
                        sb.append("\n");
                    }
                    adminList.setText(sb.length() == 0 ? "暂无用户" : sb.toString().trim());
                });
            } catch (Exception e) { ui.post(() -> adminList.setText("连不上服务器")); }
        });
    }

    private void toggleWeb() {
        webExpanded = !webExpanded;
        int h = dp(webExpanded ? 560 : 320);
        webView.setLayoutParams(new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, h));
        webToggle.setText(webExpanded ? "缩小网页" : "放大网页");
    }

    private void testNotification() {
        Intent i = new Intent(this, PollService.class);
        if (Build.VERSION.SDK_INT >= 26) startForegroundService(i); else startService(i);
        ui.postDelayed(() -> {
            // 直接发一条同款审批通知验证胶囊（不触发服务器决定）
            Notification.Builder b = new Notification.Builder(this, PollService.CH_APPROVAL)
                    .setSmallIcon(R.drawable.ic_shield)
                    .setContentTitle("测试：允许连接 example.org")
                    .setContentText("这是测试通知，验证流体云胶囊与按钮显示。")
                    .setStyle(new Notification.BigTextStyle()
                            .bigText("这是测试通知，验证流体云胶囊与按钮显示。"))
                    .setSubText("审批请求 · 服务器版")
                    .setCategory(Notification.CATEGORY_STATUS)
                    .setVisibility(Notification.VISIBILITY_PUBLIC)
                    .setOnlyAlertOnce(false)
                    .setWhen(System.currentTimeMillis()).setShowWhen(true)
                    .setOngoing(true).setAutoCancel(false)
                    .addAction(new Notification.Action.Builder(
                            Icon.createWithResource(this, R.drawable.ic_check), "允许一次",
                            testAction(PollService.ACTION_APPROVE, 21)).build())
                    .addAction(new Notification.Action.Builder(
                            Icon.createWithResource(this, R.drawable.ic_close), "拒绝",
                            testAction(PollService.ACTION_DENY, 22)).build());
            if (Build.VERSION.SDK_INT >= 36) {
                try { b.setRequestPromotedOngoing(true); b.setShortCriticalText("example.org"); }
                catch (Throwable ignored) {}
            }
            getSystemService(NotificationManager.class).notify(99, b.build());
            // 30 秒未点击自动收起胶囊：降级普通通知保留按钮，不消失
            ui.postDelayed(() -> {
                Notification.Builder b2 = new Notification.Builder(this, PollService.CH_APPROVAL)
                        .setSmallIcon(R.drawable.ic_shield)
                        .setContentTitle("测试：允许连接 example.org")
                        .setContentText("这是测试通知，验证流体云胶囊与按钮显示。")
                        .setStyle(new Notification.BigTextStyle()
                                .bigText("这是测试通知，验证流体云胶囊与按钮显示。"))
                        .setSubText("审批请求 · 服务器版")
                        .setCategory(Notification.CATEGORY_STATUS)
                        .setVisibility(Notification.VISIBILITY_PUBLIC)
                        .setOnlyAlertOnce(true)
                        .setOngoing(true).setAutoCancel(false)
                        .addAction(new Notification.Action.Builder(
                                Icon.createWithResource(this, R.drawable.ic_check), "允许一次",
                                testAction(PollService.ACTION_APPROVE, 21)).build())
                        .addAction(new Notification.Action.Builder(
                                Icon.createWithResource(this, R.drawable.ic_close), "拒绝",
                                testAction(PollService.ACTION_DENY, 22)).build());
                getSystemService(NotificationManager.class).notify(99, b2.build());
            }, 30000);
        }, 800);
        toast("测试通知已发，看胶囊是否出现");
    }

    private void openKeepAlive() {
        try {
            Intent i = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.parse("package:" + getPackageName()));
            startActivity(i);
            toast("在应用信息里允许自启动、电池设为无限制");
        } catch (Exception e) { toast("打开设置失败"); }
    }


    private PendingIntent testAction(String action, int code) {
        Intent i = new Intent(action).setPackage(getPackageName()).putExtra("test", true);
        return PendingIntent.getBroadcast(this, code, i,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    /** 一键更新：App 内下载 APK 后用 PackageInstaller 直接调系统安装确认。 */
    private void downloadAndInstall(String apkUrl) {
        // 未知来源权限检查
        if (Build.VERSION.SDK_INT >= 26 && !getPackageManager().canRequestPackageInstalls()) {
            toast("请先允许本 App 安装未知应用");
            startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:" + getPackageName())));
            return;
        }
        toast("正在下载更新…");
        bg(() -> {
            try {
                HttpURLConnection c = (HttpURLConnection) new URL(apkUrl).openConnection();
                c.setConnectTimeout(10000); c.setReadTimeout(30000);
                byte[] data;
                try (java.io.InputStream in = c.getInputStream();
                     java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream()) {
                    byte[] buf = new byte[16384]; int n;
                    while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                    data = out.toByteArray();
                }
                PackageInstaller pi = getPackageManager().getPackageInstaller();
                PackageInstaller.SessionParams params = new PackageInstaller.SessionParams(
                        PackageInstaller.SessionParams.MODE_FULL_INSTALL);
                int sessionId = pi.createSession(params);
                try (PackageInstaller.Session session = pi.openSession(sessionId)) {
                    try (java.io.OutputStream out = session.openWrite("update.apk", 0, data.length)) {
                        out.write(data); session.fsync(out);
                    }
                    Intent status = new Intent(this, InstallReceiver.class);
                    PendingIntent pi2 = PendingIntent.getBroadcast(this, sessionId, status,
                            PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_MUTABLE);
                    session.commit(pi2.getIntentSender());
                }
            } catch (Exception e) {
                ui.post(() -> toast("更新下载失败：" + e.getMessage()));
            }
        });
    }

    private void checkUpdate(boolean manual) {
        bg(() -> {
            try {
                HttpURLConnection c = (HttpURLConnection) new URL(Api.UPDATE_URL).openConnection();
                c.setConnectTimeout(8000); c.setReadTimeout(8000);
                StringBuilder sb = new StringBuilder();
                try (BufferedReader r = new BufferedReader(
                        new InputStreamReader(c.getInputStream(), StandardCharsets.UTF_8))) {
                    String line; while ((line = r.readLine()) != null) sb.append(line);
                }
                JSONObject j = new JSONObject(sb.toString());
                int code = j.optInt("versionCode", 0);
                ui.post(() -> {
                    if (code > VERSION_CODE) {
                        new AlertDialog.Builder(this)
                                .setIcon(R.mipmap.ic_launcher)
                                .setTitle("发现新版本 " + j.optString("versionName"))
                                .setMessage(j.optString("notes", ""))
                                .setNegativeButton("稍后", null)
                                .setPositiveButton("一键更新", (d, w) -> downloadAndInstall(j.optString("apk")))
                                .show();
                    } else if (manual) toast("已是最新版本");
                });
            } catch (Exception e) { if (manual) ui.post(() -> toast("检查更新失败")); }
        });
    }
}
