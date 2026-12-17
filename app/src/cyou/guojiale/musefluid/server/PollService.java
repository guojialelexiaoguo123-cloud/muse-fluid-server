package cyou.guojiale.musefluid.server;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.drawable.Icon;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;

import org.json.JSONArray;
import org.json.JSONObject;

/** 前台服务长轮询服务器审批；抓到推流体云胶囊，按钮批准/拒绝回传服务器注入点击。 */
public class PollService extends Service {
    static final String CH_KEEP = "keep_v1";
    static final String CH_APPROVAL = "approval_v1";
    static final int NID_KEEP = 1, NID_APPROVAL = 2;
    static final String ACTION_APPROVE = "cyou.guojiale.musefluid.server.APPROVE";
    static final String ACTION_DENY = "cyou.guojiale.musefluid.server.DENY";
    public static volatile boolean running = false;
    public static volatile String lastEvent = "未启动";

    private volatile boolean stop = false;
    private Thread thread;
    private PowerManager.WakeLock wake;
    private String currentId = "", currentSummary = "";
    private final Handler ui = new Handler(Looper.getMainLooper());

    private final BroadcastReceiver receiver = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) {
            String a = i.getAction();
            if (ACTION_APPROVE.equals(a)) decide("approve");
            else if (ACTION_DENY.equals(a)) decide("reject");
        }
    };

    @Override public IBinder onBind(Intent i) { return null; }

    @Override public void onCreate() {
        super.onCreate();
        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel(CH_KEEP, "监听服务",
                NotificationManager.IMPORTANCE_LOW));
        NotificationChannel ap = new NotificationChannel(CH_APPROVAL, "审批请求",
                NotificationManager.IMPORTANCE_HIGH);
        ap.setDescription("Muse 审批流体云胶囊");
        nm.createNotificationChannel(ap);
        IntentFilter f = new IntentFilter();
        f.addAction(ACTION_APPROVE); f.addAction(ACTION_DENY);
        registerReceiver(receiver, f, Context.RECEIVER_NOT_EXPORTED);
        PowerManager pm = getSystemService(PowerManager.class);
        wake = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "musefluid:poll");
        wake.setReferenceCounted(false);
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (thread == null || !thread.isAlive()) {
            stop = false; running = true;
            startForeground(NID_KEEP, keepNotification("正在监听服务器审批…"));
            if (!wake.isHeld()) wake.acquire();
            thread = new Thread(this::pollLoop, "approval-poll");
            thread.start();
        }
        return START_STICKY;
    }

    @Override public void onDestroy() {
        stop = true; running = false; lastEvent = "已停止";
        try { unregisterReceiver(receiver); } catch (Exception ignored) {}
        if (wake != null && wake.isHeld()) wake.release();
        super.onDestroy();
    }

    private PendingIntent openApp() {
        Intent i = new Intent(this, MainActivity.class);
        i.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
        return PendingIntent.getActivity(this, 0, i,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    private Notification keepNotification(String text) {
        return new Notification.Builder(this, CH_KEEP)
                .setSmallIcon(R.drawable.ic_shield)
                .setContentTitle("Muse 流体云 · 服务器版")
                .setContentText(text)
                .setContentIntent(openApp())
                .setOngoing(true)
                .setCategory(Notification.CATEGORY_SERVICE)
                .build();
    }

    private void pollLoop() {
        while (!stop) {
            try {
                if (!Api.loggedIn(this)) { lastEvent = "未注册/登录"; sleep(5000); continue; }
                Api.Result r = Api.request(this, "GET", "/api/approvals/poll", null, 40000);
                if (r.ok()) {
                    lastEvent = "监听中 " + new java.text.SimpleDateFormat("HH:mm:ss",
                            java.util.Locale.CHINA).format(new java.util.Date());
                    JSONArray arr = r.json.optJSONArray("approvals");
                    if (arr != null) {
                        for (int i = 0; i < arr.length(); i++) {
                            JSONObject a = arr.getJSONObject(i);
                            currentId = a.optString("id");
                            currentSummary = a.optString("summary", "Muse 需要批准");
                            postApproval(currentSummary, a.optString("short", "待批准"));
                        }
                    }
                } else {
                    lastEvent = "轮询失败 " + r.code;
                    sleep(5000);
                }
            } catch (Exception e) {
                lastEvent = "连接服务器失败，重试中";
                sleep(5000);
            }
        }
    }

    private void sleep(long ms) { try { Thread.sleep(ms); } catch (InterruptedException ignored) {} }

    private PendingIntent actionIntent(String action, int code) {
        Intent i = new Intent(action).setPackage(getPackageName());
        return PendingIntent.getBroadcast(this, code, i,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    /** 与本地版相同：不用 CATEGORY_CALL，避免 ColorOS 通话模板吞按钮。 */
    public void postApproval(String summary, String shortText) {
        String title = summary.length() > 28 ? summary.substring(0, 28) : summary;
        Notification.Builder b = new Notification.Builder(this, CH_APPROVAL)
                .setSmallIcon(R.drawable.ic_shield)
                .setContentTitle(title)
                .setContentText(summary)
                .setSubText("审批请求 · 服务器版")
                .setStyle(new Notification.BigTextStyle().bigText(summary)
                        .setSummaryText("点下方按钮批准或拒绝"))
                .setContentIntent(openApp())
                .setOngoing(true).setAutoCancel(false)
                .setCategory(Notification.CATEGORY_STATUS)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .addAction(new Notification.Action.Builder(
                        Icon.createWithResource(this, R.drawable.ic_check), "允许一次",
                        actionIntent(ACTION_APPROVE, 11)).build())
                .addAction(new Notification.Action.Builder(
                        Icon.createWithResource(this, R.drawable.ic_close), "拒绝",
                        actionIntent(ACTION_DENY, 12)).build());
        if (Build.VERSION.SDK_INT >= 36) {
            try {
                b.setRequestPromotedOngoing(true);
                b.setShortCriticalText(shortText == null || shortText.isEmpty() ? "待批准" : shortText);
            } catch (Throwable ignored) {}
        }
        getSystemService(NotificationManager.class).notify(NID_APPROVAL, b.build());
    }

    private void decide(String decision) {
        final String id = currentId;
        new Thread(() -> {
            String result;
            try {
                JSONObject body = new JSONObject().put("id", id).put("decision", decision);
                Api.Result r = Api.request(this, "POST", "/api/approvals/decide", body, 20000);
                result = r.ok() ? ("approve".equals(decision) ? "已批准" : "已拒绝")
                        : "操作失败：" + r.json.optString("note", r.error());
            } catch (Exception e) {
                result = "操作失败：连不上服务器";
            }
            lastEvent = result;
            Notification n = new Notification.Builder(this, CH_APPROVAL)
                    .setSmallIcon(R.drawable.ic_shield)
                    .setContentTitle(result)
                    .setContentText(currentSummary)
                    .setContentIntent(openApp())
                    .setAutoCancel(true)
                    .build();
            NotificationManager nm = getSystemService(NotificationManager.class);
            nm.notify(NID_APPROVAL, n);
            ui.postDelayed(() -> nm.cancel(NID_APPROVAL), 4000);
        }).start();
    }
}
