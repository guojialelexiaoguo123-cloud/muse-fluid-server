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
import android.widget.ImageView;
import android.widget.ProgressBar;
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
    static final int VERSION_CODE = 8;
    static final String VERSION_NAME = "1.7";

    private boolean dark;
    private int cBg, cCard, cText, cSub, cDivider, cAccent, cPressed, cChip;
    private static final int GREEN = Color.parseColor("#00B578");
    private static final int RED = Color.parseColor("#FA2C19");

    private TextView statusValue, accountValue, museValue, roleBadge, adminList, adminUpdated, webToggle, serviceBtn, uploadBtn, cancelBtn, loggedBanner, reloginBtn, webTip;
    private View webBtnsRow;
    private View adminCard, dotView, accWrap, relayBox;
    private boolean accountSettingsVisible = false;
    private EditText serverInput, nameInput, passInput, inviteInput, identityInput, codeInput;
    private TextView relayStatus;
    private WebView webView;
    private FrameLayout webContainer;
    private boolean webExpanded = false;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private int tickCount = 0;
    private final Runnable ticker = new Runnable() {
        @Override public void run() {
            refreshStatus();
            if (++tickCount % 2 == 0) { syncMe(); if (Api.isAdmin(MainActivity.this)) loadAdminUsers(true); }
            ui.postDelayed(this, 2500);
        }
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
    @Override protected void onResume() { super.onResume(); ui.post(ticker); if (Api.isAdmin(this)) loadAdminUsers(true); }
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
        statusCard.addView(divider());
        museValue = valueText("未登录");
        statusCard.addView(row("Muse 登录", museValue));
        root.addView(statusCard);
        serviceBtn = capsuleBtn("启动监听", true, v -> toggleService());
        root.addView(serviceBtn, lpM(12, 0));

        // 服务器与账号（登录后隐藏，收进「其他-账号设置」）
        accWrap = new LinearLayout(this);
        ((LinearLayout) accWrap).setOrientation(LinearLayout.VERTICAL);
        ((LinearLayout) accWrap).addView(sectionTitle("服务器与账号"));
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
        ((LinearLayout) accWrap).addView(accCard);
        root.addView(accWrap);

        // Muse 登录
        root.addView(sectionTitle("Muse 登录（服务器监听）"));
        LinearLayout webCard = card();
        webTip = text("在服务器浏览器里登录 Muse：填手机号/邮箱，点「发送验证码」，收到验证码后填入点「登录」。登录凭据只存在服务器上你自己的浏览器里，后台看不到。", 13, cSub, false);
        webTip.setPadding(0, dp(10), 0, dp(10));
        webCard.addView(webTip);
        loggedBanner = text("✅ 已登录 Muse · 服务器监听审批中", 16, GREEN, true);
        loggedBanner.setGravity(Gravity.CENTER);
        loggedBanner.setBackground(round(cChip, 14));
        loggedBanner.setPadding(dp(14), dp(14), dp(14), dp(14));
        loggedBanner.setVisibility(View.GONE);
        webCard.addView(loggedBanner, lpM(10, 10));
        reloginBtn = capsuleBtn("重新登录", true, v -> {
            Api.prefs(this).edit().putBoolean("muse_logged_in", false).apply(); refreshLoginUi();
        });
        reloginBtn.setVisibility(View.GONE);
        webCard.addView(reloginBtn, lpM(0, 6));
        relayBox = new LinearLayout(this);
        ((LinearLayout) relayBox).setOrientation(LinearLayout.VERTICAL);
        identityInput = input("手机号或邮箱", false);
        ((LinearLayout) relayBox).addView(identityInput, lpM(10, 6));
        TextView sendCodeBtn = capsuleBtn("发送验证码", true, v -> relaySendCode());
        ((LinearLayout) relayBox).addView(sendCodeBtn, lpM(0, 6));
        codeInput = input("验证码", false);
        codeInput.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
        ((LinearLayout) relayBox).addView(codeInput, lpM(0, 6));
        TextView relayLoginBtn = capsuleBtn("登录 Muse（服务器）", true, v -> relayLogin());
        ((LinearLayout) relayBox).addView(relayLoginBtn, lpM(0, 6));
        relayStatus = text("", 13, cSub, false);
        relayStatus.setPadding(0, dp(4), 0, dp(8));
        ((LinearLayout) relayBox).addView(relayStatus);
        webCard.addView(relayBox);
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
        webContainer.setVisibility(View.GONE);
        webCard.addView(webContainer, lpM(0, 10));
        LinearLayout webBtns = new LinearLayout(this); webBtnsRow = webBtns;
        webBtns.setOrientation(LinearLayout.HORIZONTAL);
        webToggle = capsuleBtn("备用：网页登录", false, v -> { webContainer.setVisibility(webContainer.getVisibility() == View.VISIBLE ? View.GONE : View.VISIBLE); });
        uploadBtn = capsuleBtn("上传会话到服务器", true, v -> uploadCookie()); TextView upload = uploadBtn;
        webBtns.addView(webToggle, lp(0, ViewGroup.LayoutParams.WRAP_CONTENT));
        ((LinearLayout.LayoutParams) webToggle.getLayoutParams()).weight = 1;
        LinearLayout.LayoutParams lp3 = lp(0, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp3.weight = 1; lp3.leftMargin = dp(10);
        webBtns.addView(upload, lp3);
        webCard.addView(webBtns, lpM(0, 6));
        cancelBtn = text("取消登录（删除服务器会话）", 13, RED, false);
        cancelBtn.setGravity(Gravity.CENTER);
        cancelBtn.setPadding(dp(14), dp(10), dp(14), dp(14));
        cancelBtn.setClickable(true); cancelBtn.setOnClickListener(v -> cancelLogin());
        webCard.addView(cancelBtn, lpM(0, 6));
        root.addView(webCard);

        // 管理后台（仅管理员邀请码注册可见）
        adminCard = buildAdminCard();
        root.addView(adminCard);

        // 其他
        root.addView(sectionTitle("其他"));
        LinearLayout other = card();
        other.addView(actionRow("测试胶囊通知", v -> testNotification()));
        other.addView(divider());
        other.addView(actionRow("检查更新", v -> checkUpdate(true)));
        other.addView(divider());
        other.addView(actionRow("保活设置（电池/自启动）", v -> openKeepAlive()));
        other.addView(divider());
        other.addView(actionRow("账号设置", v -> { accountSettingsVisible = !accountSettingsVisible; refreshLoginUi(); }));
        root.addView(other);
        TextView note = text("使用前请在系统设置开启「流体云显示实时通知」，并允许本应用通知。审批出现时胶囊会显示具体站点/动作，点「允许一次」或「拒绝」即可，不用打开 Muse。", 12, cSub, false);
        note.setPadding(dp(16), dp(14), dp(16), 0);
        root.addView(note);

        setContentView(scroll);
    }

    // 功能行：整行可点，箭头只是装饰
    private LinearLayout actionRow(String label, View.OnClickListener click) {
        TextView chev = text("›", 22, cSub, false);
        chev.setPadding(dp(16), dp(8), dp(4), dp(8));
        chev.setClickable(false); chev.setFocusable(false);
        LinearLayout r = row(label, chev);
        r.setBackground(boundedRipple(cPressed, 0, 12));
        r.setClickable(true); r.setFocusable(true);
        r.setOnClickListener(click);
        return r;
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
        TextView refresh = capsuleBtn("刷新用户列表", true, v -> loadAdminUsers(false));
        c.addView(refresh, lpM(0, 12));
        adminUpdated = text("", 12, cSub, false);
        adminUpdated.setPadding(0, 0, 0, dp(8)); c.addView(adminUpdated);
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
        refreshLoginUi();
    }

    private void refreshLoginUi() {
        boolean logged = Api.prefs(this).getBoolean("muse_logged_in", false);
        if (museValue != null) {
            museValue.setText(logged ? "✅ 已登录" : "未登录");
            museValue.setTextColor(logged ? GREEN : cSub);
        }
        if (loggedBanner == null) return;
        loggedBanner.setVisibility(logged ? View.VISIBLE : View.GONE);
        reloginBtn.setVisibility(logged ? View.VISIBLE : View.GONE);
        webTip.setVisibility(logged ? View.GONE : View.VISIBLE);
        if (relayBox != null) relayBox.setVisibility(logged ? View.GONE : View.VISIBLE);
        if (logged) webContainer.setVisibility(View.GONE);
        webBtnsRow.setVisibility(logged ? View.GONE : View.VISIBLE);
        cancelBtn.setVisibility(logged ? View.VISIBLE : View.GONE);
        if (accWrap != null) accWrap.setVisibility(
                (!logged || !Api.loggedIn(this) || accountSettingsVisible) ? View.VISIBLE : View.GONE);
    }

    /** 同步服务器真实登录状态（/api/me），界面以服务器为准。 */
    private void syncMe() {
        if (!Api.loggedIn(this)) return;
        bg(() -> {
            try {
                Api.Result r = Api.request(this, "GET", "/api/me?t=" + System.currentTimeMillis(), null, 10000);
                if (r.ok()) {
                    boolean logged = r.json.optBoolean("muse_logged_in") || r.json.optBoolean("has_session");
                    Api.prefs(this).edit().putBoolean("muse_logged_in", logged).apply();
                    ui.post(this::refreshLoginUi);
                }
            } catch (Exception ignored) {}
        });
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
                        refreshStatus(); if (Api.isAdmin(this)) loadAdminUsers(true);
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
                    if (r.ok()) { saveAccount(name, r.json); toast("登录成功"); refreshStatus(); if (Api.isAdmin(this)) loadAdminUsers(true); }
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

    private void relaySendCode() {
        if (!Api.loggedIn(this)) { toast("先注册/登录账号"); return; }
        String identity = identityInput.getText().toString().trim();
        if (identity.isEmpty()) { toast("先填手机号或邮箱"); return; }
        relayStatus.setText("正在打开服务器登录页…");
        bg(() -> {
            try {
                Api.Result r1 = Api.request(this, "POST", "/api/session/login/start", new JSONObject(), 60000);
                if (!r1.ok()) { ui.post(() -> relayStatus.setText("打开登录页失败：" + r1.error())); return; }
                ui.post(() -> relayStatus.setText("正在发送验证码…"));
                Api.Result r = Api.request(this, "POST", "/api/session/login/identity",
                        new JSONObject().put("identity", identity), 60000);
                ui.post(() -> relayStatus.setText(r.ok()
                        ? "验证码已发送，填入后点「登录 Muse（服务器）」"
                        : "发送失败：" + r.error()));
            } catch (Exception e) { ui.post(() -> relayStatus.setText("连不上服务器")); }
        });
    }

    private void relayLogin() {
        if (!Api.loggedIn(this)) { toast("先注册/登录账号"); return; }
        String code = codeInput.getText().toString().trim();
        if (code.isEmpty()) { toast("先填验证码"); return; }
        relayStatus.setText("正在登录，等服务器浏览器完成…");
        bg(() -> {
            try {
                Api.Result r = Api.request(this, "POST", "/api/session/login/code",
                        new JSONObject().put("code", code), 90000);
                ui.post(() -> {
                    if (r.ok()) {
                        Api.prefs(this).edit().putBoolean("muse_logged_in", true).apply();
                        relayStatus.setText("✅ 已登录，服务器开始监听审批");
                        refreshLoginUi();
                        if (Api.isAdmin(this)) loadAdminUsers(true);
                    } else relayStatus.setText("登录失败，检查验证码后重试");
                });
            } catch (Exception e) { ui.post(() -> relayStatus.setText("连不上服务器")); }
        });
    }

    private void uploadCookie() {
        if (!Api.loggedIn(this)) { toast("先注册/登录账号"); return; }
        String cookie = CookieManager.getInstance().getCookie("https://muse.ai/");
        if (cookie == null || cookie.isEmpty()) { toast("还没登录 muse.ai，先在网页里登录"); return; }
        bg(() -> {
            try {
                JSONObject body = new JSONObject().put("cookie", cookie);
                Api.Result r = Api.request(this, "POST", "/api/session/cookie", body, 30000);
                ui.post(() -> { toast(r.ok() ? "会话已上传，服务器开始监听审批" : "上传失败：" + r.error()); if (r.ok()) { Api.prefs(this).edit().putBoolean("muse_logged_in", true).apply(); refreshLoginUi(); if (Api.isAdmin(this)) loadAdminUsers(true); } });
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
                        ui.post(() -> { toast(r.ok() ? "已取消登录，服务器会话已删除" : "失败：" + r.error()); if (r.ok()) { Api.prefs(this).edit().putBoolean("muse_logged_in", false).apply(); refreshLoginUi(); if (Api.isAdmin(this)) loadAdminUsers(true); } });
                    } catch (Exception e) { ui.post(() -> toast("连不上服务器")); }
                })).show();
    }

    private void loadAdminUsers(boolean silent) {
        if (!silent) adminList.setText("加载中…");
        bg(() -> {
            try {
                Api.Result r = Api.request(this, "GET", "/api/admin/users?t=" + System.currentTimeMillis(), null, 15000);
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
                          .append((u.optBoolean("muse_logged_in") || u.optBoolean("has_session")) ? " · 已登录 Muse" : " · 未登录 Muse")
                          .append(" · 审批 ").append(u.optInt("approval_count")).append(" 次");
                        long seen = u.optLong("last_seen", 0);
                        if (seen > 0) sb.append(" · 最近 ").append(fmt.format(new Date(seen * 1000)));
                        sb.append("\n");
                    }
                    adminList.setText(sb.length() == 0 ? "暂无用户" : sb.toString().trim());
                    adminUpdated.setText("每 5 秒自动刷新 · 最后刷新 " + new SimpleDateFormat("HH:mm:ss", Locale.CHINA).format(new Date()));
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

    /** 一键更新：多线程下载（4 线程分片）+ App 内进度条，下载完调系统安装确认。 */
    private void downloadAndInstall(String apkUrl, ProgressBar bar, TextView status, AlertDialog dialog) {
        if (Build.VERSION.SDK_INT >= 26 && !getPackageManager().canRequestPackageInstalls()) {
            toast("请先允许本 App 安装未知应用");
            startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:" + getPackageName())));
            return;
        }
        bar.setVisibility(View.VISIBLE); status.setVisibility(View.VISIBLE);
        status.setText("正在连接…");
        long t0 = System.currentTimeMillis();
        bg(() -> {
            try {
                byte[] data = downloadMulti(apkUrl, (done, total) -> ui.post(() -> {
                    int pct = total > 0 ? (int) (done * 100 / total) : 0;
                    bar.setProgress(pct);
                    double sec = Math.max(0.1, (System.currentTimeMillis() - t0) / 1000.0);
                    status.setText("下载中 " + pct + "% · " + (done / 1024) + "/" + (total / 1024)
                            + " KB · " + String.format(Locale.CHINA, "%.0f", done / 1024 / sec) + " KB/s");
                }));
                ui.post(() -> status.setText("下载完成，正在打开安装确认…"));
                PackageInstaller pi = getPackageManager().getPackageInstaller();
                PackageInstaller.SessionParams params = new PackageInstaller.SessionParams(
                        PackageInstaller.SessionParams.MODE_FULL_INSTALL);
                int sessionId = pi.createSession(params);
                try (PackageInstaller.Session session = pi.openSession(sessionId)) {
                    try (java.io.OutputStream out = session.openWrite("update.apk", 0, data.length)) {
                        out.write(data); session.fsync(out);
                    }
                    Intent st = new Intent(this, InstallReceiver.class);
                    PendingIntent pi2 = PendingIntent.getBroadcast(this, sessionId, st,
                            PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_MUTABLE);
                    session.commit(pi2.getIntentSender());
                }
                ui.post(dialog::dismiss);
            } catch (Exception e) {
                ui.post(() -> status.setText("更新下载失败：" + e.getMessage()));
            }
        });
    }

    private interface ProgressCb { void on(long done, long total); }

    /** 4 线程 Range 分片下载；服务器不支持 Range 时自动单线程。 */
    private byte[] downloadMulti(String url, ProgressCb cb) throws Exception {
        HttpURLConnection head = (HttpURLConnection) new URL(url).openConnection();
        head.setRequestMethod("HEAD"); head.setConnectTimeout(10000); head.setReadTimeout(15000);
        long total = head.getContentLengthLong();
        boolean ranges = "bytes".equalsIgnoreCase(head.getHeaderField("Accept-Ranges"));
        head.disconnect();
        if (total <= 0 || !ranges || total < 256 * 1024) {
            HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
            c.setConnectTimeout(10000); c.setReadTimeout(30000);
            try (java.io.InputStream in = c.getInputStream();
                 java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream()) {
                byte[] buf = new byte[16384]; int n; long done = 0;
                while ((n = in.read(buf)) > 0) { out.write(buf, 0, n); done += n; cb.on(done, Math.max(total, done)); }
                return out.toByteArray();
            }
        }
        int threads = 4;
        byte[][] parts = new byte[threads][];
        java.util.concurrent.atomic.AtomicLong done = new java.util.concurrent.atomic.AtomicLong();
        java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newFixedThreadPool(threads);
        java.util.List<java.util.concurrent.Future<?>> futs = new java.util.ArrayList<>();
        long chunk = (total + threads - 1) / threads;
        for (int i = 0; i < threads; i++) {
            final int idx = i; final long from = i * chunk; final long to = Math.min(total - 1, from + chunk - 1);
            futs.add(pool.submit(() -> {
                HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
                c.setConnectTimeout(10000); c.setReadTimeout(30000);
                c.setRequestProperty("Range", "bytes=" + from + "-" + to);
                try (java.io.InputStream in = c.getInputStream();
                     java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream()) {
                    byte[] buf = new byte[16384]; int n;
                    while ((n = in.read(buf)) > 0) { out.write(buf, 0, n); cb.on(done.addAndGet(n), total); }
                    parts[idx] = out.toByteArray();
                } catch (Exception e) { throw new RuntimeException(e); }
                return null;
            }));
        }
        pool.shutdown();
        for (java.util.concurrent.Future<?> f : futs) f.get();
        java.io.ByteArrayOutputStream all = new java.io.ByteArrayOutputStream((int) total);
        for (byte[] part : parts) all.write(part);
        return all.toByteArray();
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
                        LinearLayout box = new LinearLayout(this);
                        box.setOrientation(LinearLayout.VERTICAL);
                        box.setPadding(dp(24), dp(22), dp(24), dp(18));
                        LinearLayout head = new LinearLayout(this);
                        head.setOrientation(LinearLayout.HORIZONTAL); head.setGravity(Gravity.CENTER_VERTICAL);
                        ImageView iv = new ImageView(this);
                        iv.setImageResource(R.mipmap.ic_launcher);
                        head.addView(iv, lp(dp(52), dp(52)));
                        LinearLayout tt = new LinearLayout(this);
                        tt.setOrientation(LinearLayout.VERTICAL); tt.setPadding(dp(14), 0, 0, 0);
                        tt.addView(text("发现新版本", 18, cText, true));
                        TextView ver = text("v" + VERSION_NAME + " → v" + j.optString("versionName"), 13, cAccent, true);
                        ver.setBackground(round(cChip, 999)); ver.setPadding(dp(10), dp(3), dp(10), dp(3));
                        tt.addView(ver, lpM(6, 0));
                        head.addView(tt); box.addView(head);
                        TextView notes = text(j.optString("notes", ""), 14, cSub, false);
                        notes.setPadding(0, dp(16), 0, dp(6)); box.addView(notes);
                        ProgressBar bar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
                        bar.setMax(100); bar.setVisibility(View.GONE);
                        box.addView(bar, lpM(10, 4));
                        TextView status = text("", 13, cSub, false);
                        status.setVisibility(View.GONE); box.addView(status);
                        AlertDialog dialog = new AlertDialog.Builder(this).setView(box).create();
                        LinearLayout btns = new LinearLayout(this);
                        btns.setOrientation(LinearLayout.HORIZONTAL); btns.setPadding(0, dp(16), 0, 0);
                        TextView later = capsuleBtn("稍后", false, v -> dialog.dismiss());
                        TextView now = capsuleBtn("一键更新", true,
                                v -> downloadAndInstall(j.optString("apk"), bar, status, dialog));
                        btns.addView(later, lp(0, ViewGroup.LayoutParams.WRAP_CONTENT));
                        ((LinearLayout.LayoutParams) later.getLayoutParams()).weight = 1;
                        LinearLayout.LayoutParams lpB = lp(0, ViewGroup.LayoutParams.WRAP_CONTENT);
                        lpB.weight = 1; lpB.leftMargin = dp(10); btns.addView(now, lpB);
                        box.addView(btns);
                        dialog.show();
                        if (dialog.getWindow() != null)
                            dialog.getWindow().setBackgroundDrawable(round(cCard, 24));
                    } else if (manual) toast("已是最新版本");
                });
            } catch (Exception e) { if (manual) ui.post(() -> toast("检查更新失败")); }
        });
    }
}
