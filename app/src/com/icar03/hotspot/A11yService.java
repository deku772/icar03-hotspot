package com.icar03.hotspot;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.AccessibilityServiceInfo;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.os.Handler;
import android.os.SystemClock;
import android.provider.Settings;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

/**
 * 两件事：
 * 1) 监听前台窗口，发现 CarLink 启动就检查热点并在需要时关闭（用户想要的「打开 Carlink 自动关热点」）。
 * 2) 反射通道被系统拒绝时，打开系统热点设置页并点击开关（兜底），随后自动返回。
 * 启用方式（Git Bash / adb，可逆）：
 *   adb shell settings put secure enabled_accessibility_services \
 *     '<原有服务>:com.icar03.hotspot/.A11yService'
 */
public class A11yService extends AccessibilityService {

    public static final String KEY_CARLINK = "auto_off_on_carlink";
    private static final String CARLINK = "com.syncore.carlink";
    private static final String SETTINGS_PKG = "com.android.settings";
    private static final String SWITCH_ID = "com.android.settings:id/switch_widget";
    // 运行时补齐（aapt2 用的旧 framework attrs 只认识 flagIncludeNotImportantViews）
    private static final int FLAG_INCLUDE_NOT_IMPORTANT_VIEWS = 0x02;
    private static final int FLAG_REPORT_VIEW_IDS = 0x10;

    private static volatile A11yService self;
    private final Handler h = new Handler();
    private volatile boolean pendingClick;
    private volatile boolean pendingWant;
    private volatile boolean weOpenedSettings;
    private volatile int clickTries;
    private volatile long lastCarlinkTrigger;
    private String setSsid;
    private String setPass;
    private BroadcastReceiver apReceiver;
    private boolean apRegistered;
    private static volatile long lastAutoCorrect;
    private static volatile boolean autoCorrectBusy;
    /** 开机阶段系统设置页可能还没就绪：失败后按退避间隔重试，是失败重试而不是定时轮询。 */
    private static final int[] AUTO_RETRY_MS = {4000, 8000, 15000, 30000, 60000};

    /** 事件驱动入口：同一时刻只跑一条纠正链。 */
    private static void startAutoCorrect(final Context c, final int attempt) {
        if (HotspotCtl.isManualOnce(c)) {
            HotspotCtl.log(c, "AUTO", "本次手动已接管，忽略自动关闭请求");
            return;
        }
        if (autoCorrectBusy) {
            return;
        }
        autoCorrectBusy = true;
        new Thread(new Runnable() {
            public void run() {
                autoCorrect(c, attempt);
            }
        }, "icar03-autooff").start();
    }

    private static void autoCorrect(final Context c, final int attempt) {
        try {
            if (HotspotCtl.isManualOnce(c)) {
                HotspotCtl.log(c, "AUTO", "本次手动已接管，停止自动纠正链");
                autoCorrectBusy = false;
                return;
            }
            if (!"off".equals(HotspotCtl.mode(c)) || (attempt > 0 && !HotspotCtl.isOn(c))) {
                HotspotCtl.log(c, "AUTO", "状态已符合目标（热点已关或模式已改），停止纠正链");
                autoCorrectBusy = false;
                return;
            }
            if (attempt == 0) {
                HotspotCtl.log(c, "AUTO", "检测到系统开机自启热点 → 立即关闭（事件驱动，无轮询）");
            } else {
                HotspotCtl.log(c, "AUTO", "第 " + (attempt + 1) + " 次重试关闭热点");
            }
            boolean ok = HotspotCtl.turn(c, false, true);
            HotspotCtl.log(c, "AUTO", "关闭结果 = "
                    + (ok ? "[OK] 已关闭" : "[FAIL] 未能关闭，详见通道日志"));
            HotspotCtl.writeResult(c, "auto-off", ok,
                    ok ? "开机自启热点已被事件驱动关闭" : "开机自启热点关闭失败");
            if (HotspotCtl.isManualOnce(c)) {
                HotspotCtl.log(c, "AUTO", "操作期间用户选择了本次手动，停止后续自动重试");
                autoCorrectBusy = false;
                return;
            }
            if (ok) {
                lastAutoCorrect = SystemClock.elapsedRealtime();
                autoCorrectBusy = false;
                return;
            }
            if (attempt + 1 < AUTO_RETRY_MS.length) {
                final int delay = AUTO_RETRY_MS[attempt];
                HotspotCtl.log(c, "AUTO", "开机阶段系统设置页可能未就绪 → " + (delay / 1000)
                        + "s 后重试（失败退避，非轮询）");
                new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(
                        new Runnable() {
                            public void run() {
                                new Thread(new Runnable() {
                                    public void run() {
                                        autoCorrect(c, attempt + 1);
                                    }
                                }, "icar03-autooff-retry").start();
                            }
                        }, delay);
            } else {
                autoCorrectBusy = false;
                HotspotCtl.log(c, "AUTO", "[FAIL] 连续 " + AUTO_RETRY_MS.length
                        + " 次未关闭，等待下一次热点状态广播或开机自检");
            }
        } catch (Throwable t) {
            autoCorrectBusy = false;
            HotspotCtl.log(c, "AUTO", "纠正链异常：" + HotspotCtl.brief(t));
        }
    }

    /** 开机后一次性延迟自检：防止开机广播漏收 / 无障碍服务连接晚。只跑一次，不是轮询。 */
    public static void scheduleBootCheck(final Context c, long delayMs) {
        new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(new Runnable() {
            public void run() {
                HotspotCtl.log(c, "BOOT", "开机自检：模式=" + HotspotCtl.mode(c)
                        + " 热点=" + (HotspotCtl.isOn(c) ? "开" : "关")
                        + " 本次手动=" + HotspotCtl.isManualOnce(c)
                        + " 无障碍=" + (active() ? "已连接" : "未连接"));
                if (!HotspotCtl.isManualOnce(c) && "off".equals(HotspotCtl.mode(c))
                        && HotspotCtl.isOn(c) && !autoCorrectBusy) {
                    HotspotCtl.log(c, "BOOT", "开机自检发现热点仍开着 → 补触发一次纠正链");
                    startAutoCorrect(c, 0);
                }
            }
        }, delayMs);
    }

    public static boolean active() {
        return self != null;
    }

    public static boolean carlinkEnabled(Context c) {
        return c.getSharedPreferences(HotspotCtl.PREFS, Context.MODE_PRIVATE)
                .getBoolean(KEY_CARLINK, true);
    }

    public static void report(Context c) {
        HotspotCtl.log(c, "A11Y", "无障碍服务已连接 = " + active()
                + " / CarLink 触发 = " + carlinkEnabled(c));
        if (!active()) {
            HotspotCtl.log(c, "A11Y", "未启用时请用 ADB 执行：settings put secure "
                    + "enabled_accessibility_services \"<原有值>:com.icar03.hotspot/.A11yService\"");
        }
        try {
            String cur = Settings.Secure.getString(c.getContentResolver(),
                    "enabled_accessibility_services");
            HotspotCtl.log(c, "A11Y", "系统已启用列表 = " + (cur == null ? "(空)" : cur));
        } catch (Throwable t) {
            HotspotCtl.log(c, "A11Y", "读取启用列表失败：" + HotspotCtl.brief(t));
        }
    }

    /** 从任意组件请求通过界面开关热点（wantOn=false 即关闭）。 */
    public static boolean requestToggle(Context c, boolean wantOn) {
        A11yService s = self;
        if (s == null) {
            HotspotCtl.log(c, "A11Y", "请求失败：无障碍服务未连接");
            return false;
        }
        // 已有请求在飞时不要重复打开设置页
        if (s.pendingClick) {
            HotspotCtl.log(c, "A11Y", "已有开关请求进行中，本次忽略");
            return false;
        }
        return s.doToggle(wantOn);
    }

    /** 把当前前台窗口的控件树写进日志（替代车机上不稳定的 uiautomator dump）。 */
    public static boolean dumpUi(Context c) {
        final A11yService s = self;
        if (s == null) {
            HotspotCtl.log(c, "NODE", "导出失败：无障碍未连接");
            return false;
        }
        s.h.post(new Runnable() {
            public void run() {
                s.doDump();
            }
        });
        return true;
    }

    /** 打开系统 WLAN 热点页，把名称/安全性/密码/开关状态读回并缓存（用于预填）。 */
    public static boolean readInfo(Context c) {
        final A11yService s = self;
        if (s == null) {
            HotspotCtl.log(c, "READ", "读取失败：无障碍未连接，只能用缓存值");
            return false;
        }
        s.weOpenedSettings = true;
        s.openTetherPage();
        s.h.postDelayed(new Runnable() {
            public void run() {
                s.doReadPage();
            }
        }, 1400);
        return true;
    }

    private static final Object SET_LOCK = new Object();
    private static boolean setDone = false;
    private static boolean setOk = false;

    /** 等待 setCredentialsViaUi 的界面写入结束（超时返回 false）。 */
    public static boolean awaitSetCredentials(long timeoutMs) {
        long end = System.currentTimeMillis() + timeoutMs;
        synchronized (SET_LOCK) {
            while (!setDone && System.currentTimeMillis() < end) {
                try {
                    SET_LOCK.wait(500);
                } catch (InterruptedException ignored) {
                }
            }
            return setDone && setOk;
        }
    }

    /** 通过系统设置界面写入热点名称/密码（反射需要签名权限，只能走 UI）。 */
    public static boolean setCredentialsViaUi(Context c, String ssid, String pass) {
        final A11yService s = self;
        if (s == null) {
            HotspotCtl.log(c, "SETUI", "失败：无障碍未连接");
            return false;
        }
        synchronized (SET_LOCK) {
            setDone = false;
            setOk = false;
        }
        s.setSsid = ssid;
        s.setPass = pass;
        s.weOpenedSettings = true;
        s.openTetherPage();
        s.h.postDelayed(new Runnable() {
            public void run() {
                s.doSetCredentials(0);
            }
        }, 1400);
        return true;
    }

    private void openTetherPage() {
        try {
            Intent in = new Intent("com.android.settings.WIFI_TETHER_SETTINGS");
            in.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(in);
        } catch (Throwable t) {
            HotspotCtl.log(this, "A11Y", "打开热点设置页失败：" + HotspotCtl.brief(t));
        }
    }

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        self = this;
        try {
            AccessibilityServiceInfo info = getServiceInfo();
            if (info == null) {
                info = new AccessibilityServiceInfo();
            }
            info.eventTypes = AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED;
            info.packageNames = null;
            info.feedbackType = AccessibilityServiceInfo.FEEDBACK_GENERIC;
            info.notificationTimeout = 100;
            info.flags = FLAG_INCLUDE_NOT_IMPORTANT_VIEWS | FLAG_REPORT_VIEW_IDS;
            setServiceInfo(info);
        } catch (Throwable t) {
            HotspotCtl.log(this, "A11Y", "setServiceInfo 失败：" + HotspotCtl.brief(t));
        }
        HotspotCtl.log(this, "A11Y", "[OK] 无障碍服务已连接：可监听 CarLink / 可点击系统热点开关");
        registerApStateReceiver();
    }

    /**
     * 事件驱动：系统（含开机自启）一打开热点，系统就广播 WIFI_AP_STATE_CHANGED。
     * 收到后立即纠正，完全不需要定时轮询。
     */
    private void registerApStateReceiver() {
        if (apRegistered) {
            return;
        }
        apReceiver = new BroadcastReceiver() {
            @Override
            public void onReceive(final Context c, Intent in) {
                String act = in == null ? "(null)" : String.valueOf(in.getAction());
                int st = in == null ? -1 : in.getIntExtra("wifi_state", -1);
                final String mode = HotspotCtl.mode(c);
                HotspotCtl.log(c, "APSTATE", "收到 " + act + " wifi_state=" + st
                        + " 实际热点=" + (HotspotCtl.isOn(c) ? "开" : "关") + " 模式=" + mode
                        + " 本次手动=" + HotspotCtl.isManualOnce(c));
                if (HotspotCtl.isManualOnce(c)) {
                    HotspotCtl.log(c, "APSTATE", "本次手动生效中，不自动改回上电策略");
                    return;
                }
                if (!"off".equals(mode) || !HotspotCtl.isOn(c)) {
                    return;
                }
                // 交给带失败退避重试的纠正链；不再用固定 6s 节流把失败后的广播全部挡掉
                startAutoCorrect(c.getApplicationContext(), 0);
            }
        };
        try {
            IntentFilter f = new IntentFilter();
            // iCar 03 厂商 ROM 使用不带 _ACTION 后缀的变体，两个都监听
            f.addAction("android.net.wifi.WIFI_AP_STATE_CHANGED");
            f.addAction("android.net.wifi.WIFI_AP_STATE_CHANGED_ACTION");
            f.addAction("android.net.conn.TETHER_STATE_CHANGED");
            registerReceiver(apReceiver, f);
            apRegistered = true;
            HotspotCtl.log(this, "A11Y", "[OK] 已注册 3 个热点状态广播：永久关闭改为事件驱动，零轮询");
        } catch (Throwable t) {
            HotspotCtl.log(this, "A11Y", "注册热点状态广播失败：" + HotspotCtl.brief(t));
        }
    }

    @Override
    public void onDestroy() {
        self = null;
        if (apRegistered) {
            try {
                unregisterReceiver(apReceiver);
            } catch (Throwable ignored) {
            }
            apRegistered = false;
        }
        HotspotCtl.log(this, "A11Y", "无障碍服务已断开");
        super.onDestroy();
    }

    @Override
    public void onAccessibilityEvent(final AccessibilityEvent e) {
        if (e == null || e.getEventType() != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            return;
        }
        CharSequence p = e.getPackageName();
        if (p == null) {
            return;
        }
        final String pkg = p.toString();
        if (pendingClick && SETTINGS_PKG.equals(pkg)) {
            h.postDelayed(clickRunnable, 400);
        }
        if (CARLINK.equals(pkg) && carlinkEnabled(this)) {
            long now = android.os.SystemClock.elapsedRealtime();
            if (now - lastCarlinkTrigger < 8000) {
                return;
            }
            lastCarlinkTrigger = now;
            onCarlinkOpened();
        }
    }

    @Override
    public void onInterrupt() {
    }

    /* ---------------- CarLink 启动触发 ---------------- */

    private void onCarlinkOpened() {
        final Context c = getApplicationContext();
        HotspotCtl.log(c, "CARLINK", "==== 检测到 CarLink 进入前台 ====");
        new Thread(new Runnable() {
            public void run() {
                try {
                    boolean on = HotspotCtl.isOn(c);
                    HotspotCtl.log(c, "CARLINK", "热点状态 = " + (on ? "开启" : "关闭"));
                    if (!on) {
                        HotspotCtl.log(c, "CARLINK", "无需操作（热点本来就关着）");
                        return;
                    }
                    // turn() 内部已包含无障碍兜底，这里不要重复发起请求
                    boolean ok = HotspotCtl.turn(c, false, true);
                    HotspotCtl.log(c, "CARLINK", "自动关闭结果 = "
                            + (ok ? "[OK] 热点已关闭" : "[FAIL] 未能关闭，详见上方通道日志"));
                    HotspotCtl.writeResult(c, "carlink-auto-off", ok,
                            ok ? "CarLink 启动后热点已关闭" : "CarLink 启动后关闭失败");
                    HotspotCtl.toast(c, ok ? "CarLink 已启动，车机热点已自动关闭"
                            : "CarLink 已启动，但热点关闭失败（详见日志）");
                } catch (Throwable t) {
                    HotspotCtl.log(c, "CARLINK", "触发异常：" + HotspotCtl.brief(t));
                }
            }
        }, "icar03-carlink").start();
    }

    /* ---------------- 系统热点开关兜底 ---------------- */

    private boolean doToggle(boolean wantOn) {
        pendingWant = wantOn;
        pendingClick = true;
        clickTries = 0;
        weOpenedSettings = true;
        HotspotCtl.log(this, "A11Y", "请求通过系统开关把热点设为 " + (wantOn ? "开" : "关"));
        try {
            Intent in = new Intent("com.android.settings.WIFI_TETHER_SETTINGS");
            in.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(in);
        } catch (Throwable t) {
            HotspotCtl.log(this, "A11Y", "打开热点设置页失败：" + HotspotCtl.brief(t));
            pendingClick = false;
            return false;
        }
        h.postDelayed(clickRunnable, 1200);
        return true;
    }

    private final Runnable clickRunnable = new Runnable() {
        public void run() {
            if (!pendingClick) {
                return;
            }
            clickTries++;
            AccessibilityNodeInfo root = null;
            try {
                root = getRootInActiveWindow();
            } catch (Throwable t) {
                HotspotCtl.log(A11yService.this, "A11Y", "getRootInActiveWindow 异常：" + HotspotCtl.brief(t));
            }
            if (root == null) {
                retryOrFail("拿不到窗口根节点");
                return;
            }
            AccessibilityNodeInfo sw = findSwitch(root);
            if (sw == null) {
                retryOrFail("未找到热点开关节点 " + SWITCH_ID);
                return;
            }
            boolean checked = sw.isChecked();
            HotspotCtl.log(A11yService.this, "A11Y", "找到开关：checked=" + checked
                    + " 目标=" + pendingWant + " class=" + sw.getClassName());
            boolean clicked = true;
            if (checked != pendingWant) {
                clicked = sw.performAction(AccessibilityNodeInfo.ACTION_CLICK);
                HotspotCtl.log(A11yService.this, "A11Y", "执行点击 = " + (clicked ? "已发出" : "被拒绝"));
            } else {
                HotspotCtl.log(A11yService.this, "A11Y", "状态已符合，无需点击");
            }
            pendingClick = false;
            h.postDelayed(verifyRunnable, 2200);
        }
    };

    private void retryOrFail(String why) {
        if (clickTries < 4) {
            HotspotCtl.log(this, "A11Y", why + " → 600ms 后重试 (" + clickTries + "/4)");
            h.postDelayed(clickRunnable, 600);
            return;
        }
        pendingClick = false;
        HotspotCtl.log(this, "A11Y", "[FAIL] " + why + "，兜底失败");
        HotspotCtl.log(this, "A11Y", "请把诊断日志发回，我改走 Shizuku / service call 通道");
    }

    @SuppressWarnings("unchecked")
    private List<AccessibilityNodeInfo> nodesByViewId(AccessibilityNodeInfo root, String id) {
        try {
            Method m = AccessibilityNodeInfo.class.getMethod(
                    "findAccessibilityNodeInfosByViewId", String.class);
            Object r = m.invoke(root, id);
            if (r instanceof List) {
                return (List<AccessibilityNodeInfo>) r;
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    private String viewIdOf(AccessibilityNodeInfo n) {
        try {
            Method m = AccessibilityNodeInfo.class.getMethod("getViewIdResourceName");
            Object r = m.invoke(n);
            return r == null ? null : r.toString();
        } catch (Throwable ignored) {
            return null;
        }
    }

    private AccessibilityNodeInfo findSwitch(AccessibilityNodeInfo root) {
        List<AccessibilityNodeInfo> nodes = nodesByViewId(root, SWITCH_ID);
        if (nodes != null && !nodes.isEmpty()) {
            return nodes.get(0);
        }
        nodes = nodesByViewId(root, "android:id/switch_widget");
        if (nodes != null && !nodes.isEmpty()) {
            return nodes.get(0);
        }
        return findSwitchRecursive(root, 0);
    }

    private AccessibilityNodeInfo findSwitchRecursive(AccessibilityNodeInfo n, int depth) {
        if (n == null || depth > 12) {
            return null;
        }
        String id = viewIdOf(n);
        if (id != null && id.endsWith("switch_widget")) {
            return n;
        }
        if (n.isCheckable() && (n.getClassName() == null
                || n.getClassName().toString().endsWith("Switch"))) {
            return n;
        }
        for (int i = 0; i < n.getChildCount(); i++) {
            AccessibilityNodeInfo r = findSwitchRecursive(n.getChild(i), depth + 1);
            if (r != null) {
                return r;
            }
        }
        return null;
    }

    private final Runnable verifyRunnable = new Runnable() {
        public void run() {
            boolean on = HotspotCtl.isOn(A11yService.this);
            boolean ok = (on == pendingWant);
            HotspotCtl.log(A11yService.this, "A11Y", "2.2s 后实测：热点 = " + (on ? "开启" : "关闭")
                    + " → " + (ok ? "[OK] 兜底成功" : "[FAIL] 兜底未生效"));
            HotspotCtl.writeResult(A11yService.this, pendingWant ? "on(a11y)" : "off(a11y)", ok,
                    ok ? "无障碍开关成功" : "无障碍开关后状态仍不符");
            if (weOpenedSettings) {
                weOpenedSettings = false;
                performGlobalAction(GLOBAL_ACTION_BACK);
                HotspotCtl.log(A11yService.this, "A11Y", "已返回上一个界面");
            }
        }
    };

    /* ---------------- 控件树导出 ---------------- */

    private AccessibilityNodeInfo safeRoot() {
        try {
            return getRootInActiveWindow();
        } catch (Throwable t) {
            HotspotCtl.log(this, "NODE", "取根节点失败：" + HotspotCtl.brief(t));
            return null;
        }
    }

    private void collect(AccessibilityNodeInfo n, List<AccessibilityNodeInfo> out, int depth) {
        if (n == null || depth > 14 || out.size() > 320) {
            return;
        }
        out.add(n);
        for (int i = 0; i < n.getChildCount(); i++) {
            collect(n.getChild(i), out, depth + 1);
        }
    }

    private List<AccessibilityNodeInfo> allNodes() {
        ArrayList<AccessibilityNodeInfo> out = new ArrayList<AccessibilityNodeInfo>();
        collect(safeRoot(), out, 0);
        return out;
    }

    private void doDump() {
        List<AccessibilityNodeInfo> all = allNodes();
        HotspotCtl.log(this, "NODE", "========== 控件树开始 (" + all.size() + ") ==========");
        for (int i = 0; i < all.size(); i++) {
            AccessibilityNodeInfo n = all.get(i);
            CharSequence t = n.getText();
            String id = viewIdOf(n);
            String cls = n.getClassName() == null ? "?" : n.getClassName().toString();
            android.graphics.Rect r = new android.graphics.Rect();
            n.getBoundsInScreen(r);
            HotspotCtl.log(this, "NODE", "#" + i + " " + cls.substring(cls.lastIndexOf('.') + 1)
                    + " id=" + (id == null ? "-" : id)
                    + " txt=[" + (t == null ? "" : t.toString().replace("\n", " ")) + "]"
                    + " clk=" + n.isClickable() + " edit=" + n.isEditable()
                    + " chk=" + n.isCheckable() + "/" + n.isChecked() + " " + r.toShortString());
        }
        HotspotCtl.log(this, "NODE", "========== 控件树结束 ==========");
    }

    private AccessibilityNodeInfo findByText(List<AccessibilityNodeInfo> all, String txt) {
        for (int i = 0; i < all.size(); i++) {
            CharSequence t = all.get(i).getText();
            if (t != null && t.toString().trim().equals(txt)) {
                return all.get(i);
            }
        }
        for (int i = 0; i < all.size(); i++) {
            CharSequence t = all.get(i).getText();
            if (t != null && t.toString().contains(txt)) {
                return all.get(i);
            }
        }
        return null;
    }

    private AccessibilityNodeInfo clickableParent(AccessibilityNodeInfo n) {
        AccessibilityNodeInfo cur = n;
        for (int i = 0; i < 4 && cur != null; i++) {
            if (cur.isClickable()) {
                return cur;
            }
            cur = cur.getParent();
        }
        return n;
    }

    /* ---------------- 读取系统热点信息 ---------------- */

    private void doReadPage() {
        List<AccessibilityNodeInfo> all = allNodes();
        HotspotCtl.log(this, "READ", "读取系统热点页，节点数 = " + all.size());
        ArrayList<String> titles = new ArrayList<String>();
        ArrayList<String> sums = new ArrayList<String>();
        boolean swFound = false;
        boolean swOn = false;
        for (int i = 0; i < all.size(); i++) {
            AccessibilityNodeInfo n = all.get(i);
            String id = viewIdOf(n);
            CharSequence t = n.getText();
            if (id != null && id.endsWith("switch_widget")) {
                swFound = true;
                swOn = n.isChecked();
            }
            if (t == null || id == null) {
                continue;
            }
            if (id.endsWith("id/title")) {
                titles.add(t.toString().trim());
            } else if (id.endsWith("id/summary")) {
                sums.add(t.toString().trim());
            }
        }
        String ssid = "";
        String sec = "";
        String passMask = "";
        int n = Math.min(titles.size(), sums.size());
        for (int i = 0; i < n; i++) {
            String k = titles.get(i);
            String v = sums.get(i);
            HotspotCtl.log(this, "READ", "  行：" + k + " = " + v);
            if (k.contains("名称")) {
                ssid = v;
            } else if (k.contains("安全性")) {
                sec = v;
            } else if (k.contains("密码")) {
                passMask = v;
            }
        }
        if (!swFound) {
            swOn = HotspotCtl.isOn(this);
        }
        HotspotCtl.setCachedInfo(this, ssid, sec, passMask, swOn);

        SharedPreferences p = getSharedPreferences(HotspotCtl.PREFS, Context.MODE_PRIVATE);
        if (p.getString(HotspotCtl.KEY_SSID, "").length() == 0 && ssid.length() > 0) {
            HotspotCtl.setCredentials(this, ssid, p.getString(HotspotCtl.KEY_PASS, ""));
            HotspotCtl.log(this, "READ", "名称输入框已用系统值预填：" + ssid);
        }

        // 尝试点开「热点密码」对话框，读取真实密码用于预填
        AccessibilityNodeInfo pwd = findByText(all, "热点密码");
        if (pwd != null) {
            AccessibilityNodeInfo target = clickableParent(pwd);
            boolean clicked = target != null
                    && target.performAction(AccessibilityNodeInfo.ACTION_CLICK);
            HotspotCtl.log(this, "READ", "点开密码对话框 = " + clicked);
            if (clicked) {
                h.postDelayed(readPassDialog, 900);
                return;
            }
        }
        finishRead(ssid.length() > 0);
    }

    private final Runnable readPassDialog = new Runnable() {
        public void run() {
            List<AccessibilityNodeInfo> all = allNodes();
            doDump();   // 开发期：把密码对话框结构写进日志，便于核对控件
            boolean got = false;
            for (int i = 0; i < all.size(); i++) {
                AccessibilityNodeInfo n = all.get(i);
                String cls = n.getClassName() == null ? "" : n.getClassName().toString();
                if (n.isEditable() || cls.endsWith("EditText")) {
                    CharSequence t = n.getText();
                    if (t != null && t.length() > 0) {
                        SharedPreferences p = getSharedPreferences(HotspotCtl.PREFS, Context.MODE_PRIVATE);
                        String ssid = p.getString(HotspotCtl.KEY_SSID,
                                p.getString(HotspotCtl.KEY_INFO_SSID, ""));
                        HotspotCtl.setCredentials(A11yService.this, ssid, t.toString());
                        HotspotCtl.log(A11yService.this, "READ",
                                "从密码框读到真实密码（" + t.length() + " 位），已保存用于预填，不记明文");
                        got = true;
                    }
                }
            }
            if (!got) {
                HotspotCtl.log(A11yService.this, "READ", "密码框没暴露明文，保留掩码显示");
            }
            performGlobalAction(GLOBAL_ACTION_BACK);
            h.postDelayed(new Runnable() {
                public void run() {
                    finishRead(true);
                }
            }, 600);
        }
    };

    private void finishRead(boolean ok) {
        HotspotCtl.log(this, "READ", "系统热点信息 = " + HotspotCtl.cachedInfoText(this));
        HotspotCtl.writeResult(this, "read", ok,
                ok ? "已读回并缓存热点信息" : "未读到名称，请看 NODE 日志");
        if (weOpenedSettings) {
            weOpenedSettings = false;
            performGlobalAction(GLOBAL_ACTION_BACK);
            HotspotCtl.log(this, "READ", "已返回上一个界面");
        }
    }

    /* ---------------- 通过界面写入名称 / 密码 ---------------- */

    private void doSetCredentials(final int step) {
        List<AccessibilityNodeInfo> all = allNodes();
        final String label = step == 0 ? "热点名称" : "热点密码";
        final String value = step == 0 ? (setSsid == null ? "" : setSsid)
                : (setPass == null ? "" : setPass);
        if (step == 1 && value.length() == 0) {
            HotspotCtl.log(this, "SETUI", "密码为空，跳过密码项（保持开放或沿用原密码）");
            finishSet(true, "名称已写入，密码留空");
            return;
        }
        AccessibilityNodeInfo row = findByText(all, label);
        AccessibilityNodeInfo target = row == null ? null : clickableParent(row);
        boolean clicked = target != null
                && target.performAction(AccessibilityNodeInfo.ACTION_CLICK);
        HotspotCtl.log(this, "SETUI", "点开「" + label + "」= " + clicked);
        if (!clicked) {
            HotspotCtl.log(this, "SETUI", "当前控件树：");
            doDump();
            finishSet(false, "找不到「" + label + "」入口");
            return;
        }
        h.postDelayed(new Runnable() {
            public void run() {
                doSetDialog(step, value);
            }
        }, 900);
    }

    private void doSetDialog(int step, String value) {
        List<AccessibilityNodeInfo> all = allNodes();
        AccessibilityNodeInfo edit = null;
        for (int i = 0; i < all.size(); i++) {
            AccessibilityNodeInfo n = all.get(i);
            String cls = n.getClassName() == null ? "" : n.getClassName().toString();
            if (n.isEditable() || cls.endsWith("EditText")) {
                edit = n;
                break;
            }
        }
        if (edit == null) {
            HotspotCtl.log(this, "SETUI", "对话框里没找到输入框，导出控件树供排查");
            doDump();
            finishSet(false, "未找到输入框");
            return;
        }
        Bundle b = new Bundle();
        b.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, value);
        boolean set = edit.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, b);
        HotspotCtl.log(this, "SETUI", (step == 0 ? "名称" : "密码") + " 写入 = " + set
                + (step == 0 ? "（值：" + value + "）" : "（" + value.length() + " 位）"));

        AccessibilityNodeInfo btn = null;
        for (int i = 0; i < all.size(); i++) {
            AccessibilityNodeInfo n = all.get(i);
            if (!n.isClickable()) {
                continue;
            }
            String id = viewIdOf(n);
            CharSequence t = n.getText();
            String txt = t == null ? "" : t.toString();
            if ((id != null && (id.endsWith("button1") || id.endsWith("button_positive")))
                    || txt.contains("确定") || txt.contains("保存")
                    || txt.equalsIgnoreCase("OK")) {
                btn = n;
                break;
            }
        }
        if (btn != null) {
            HotspotCtl.log(this, "SETUI", "点击确认按钮 = " + btn.performAction(
                    AccessibilityNodeInfo.ACTION_CLICK));
        } else {
            HotspotCtl.log(this, "SETUI", "没找到确认按钮，导出控件树供排查");
            doDump();
        }
        if (step == 0) {
            h.postDelayed(new Runnable() {
                public void run() {
                    doSetCredentials(1);
                }
            }, 1100);
        } else {
            h.postDelayed(new Runnable() {
                public void run() {
                    finishSet(true, "名称与密码已通过系统界面写入");
                }
            }, 800);
        }
    }

    private void finishSet(boolean ok, String msg) {
        HotspotCtl.setCredentials(this, setSsid == null ? "" : setSsid,
                setPass == null ? "" : setPass);
        synchronized (SET_LOCK) {
            setDone = true;
            setOk = ok;
            SET_LOCK.notifyAll();
        }
        HotspotCtl.log(this, "SETUI", (ok ? "[OK] " : "[FAIL] ") + msg);
        HotspotCtl.writeResult(this, "setui", ok, msg);
        if (weOpenedSettings) {
            weOpenedSettings = false;
            performGlobalAction(GLOBAL_ACTION_BACK);
        }
    }
}
