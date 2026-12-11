package com.icar03.hotspot;

import android.content.ContentProviderClient;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.net.ConnectivityManager;
import android.net.wifi.WifiConfiguration;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.widget.Toast;

import java.io.File;
import java.io.FileOutputStream;
import java.lang.reflect.Method;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;

/**
 * iCar 03 车机热点控制核心。
 * 主通道：反射 WifiManager 隐藏 API（Android 9 上只需 CHANGE_WIFI_STATE）。
 * 所有操作都写日志（界面 + logcat + 外部文件），便于开发期反馈。
 */
public final class HotspotCtl {

    public static final String TAG = "ICAR03_HS";
    public static final String PREFS = "icar03_hotspot";
    public static final String KEY_MODE = "mode";   // none | off | on（下次上电恢复的策略）
    /** 本次手动接管：暂停自动保持，真实下次上电时清除，KEY_MODE 本身不被覆盖。 */
    public static final String KEY_MANUAL_ONCE = "manual_once";
    public static final String KEY_SSID = "ssid";
    public static final String KEY_PASS = "pass";
    /** 开机后车机把热点名称/密码随机化，置位后强制重写一次。 */
    public static final String KEY_FORCE_CREDS = "force_creds";

    /** 用户指定的固定预设：名称 iCar 03、密码 1~9（123456789，9 位满足 WPA2）。 */
    public static final String DEFAULT_SSID = "iCar 03";
    public static final String DEFAULT_PASS = "123456789";
    private static final String KEY_PRESET_DONE = "preset_v2";

    /** 首次运行把预设写进本机 SharedPreferences；之后用户改过的值不再被覆盖。 */
    public static void ensurePreset(Context c) {
        SharedPreferences p = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        if (!p.getBoolean(KEY_PRESET_DONE, false)) {
            p.edit().putString(KEY_SSID, DEFAULT_SSID)
                    .putString(KEY_PASS, DEFAULT_PASS)
                    .putBoolean(KEY_PRESET_DONE, true).commit();
            log(c, "PRESET", "已预置热点名称 [" + DEFAULT_SSID + "] / 密码（明文保存）");
        }
    }
    // 通过系统「WLAN 热点」设置页读回并缓存的真实信息（反射读不到，走无障碍）
    public static final String KEY_INFO_SSID = "info_ssid";
    public static final String KEY_INFO_SEC = "info_sec";
    public static final String KEY_INFO_PASS_MASK = "info_pass_mask";
    public static final String KEY_INFO_STATE = "info_state";
    public static final String KEY_INFO_TIME = "info_time";

    private static final StringBuilder BUF = new StringBuilder();
    private static File logFile;
    public static Listener listener;
    /** 一旦确认反射需要签名级权限，就不再重复尝试（省 2 秒、避免日志刷屏）。 */
    private static volatile boolean reflectionBlocked;

    public interface Listener {
        void onLog(String line);
    }

    private HotspotCtl() {
    }

    /* ---------------- 日志与反馈 ---------------- */

    private static void initFile(Context c) {
        if (logFile != null) {
            return;
        }
        try {
            File d = c.getExternalFilesDir(null);
            if (d != null) {
                d.mkdirs();
                logFile = new File(d, "hotspot_log.txt");
            }
        } catch (Throwable ignored) {
        }
    }

    public static String logPath(Context c) {
        initFile(c);
        return logFile == null ? "(外部存储不可用)" : logFile.getAbsolutePath();
    }

    public static synchronized String text() {
        return BUF.toString();
    }

    public static synchronized void clearLog() {
        BUF.setLength(0);
    }

    public static void log(Context c, String tag, String msg) {
        String line;
        try {
            line = new SimpleDateFormat("HH:mm:ss").format(new Date()) + " [" + tag + "] " + msg;
        } catch (Throwable t) {
            line = "[" + tag + "] " + msg;
        }
        synchronized (BUF) {
            BUF.append(line).append('\n');
            if (BUF.length() > 100000) {
                BUF.delete(0, 20000);
            }
        }
        Log.i(TAG, line);
        initFile(c);
        if (logFile != null) {
            try {
                FileOutputStream f = new FileOutputStream(logFile, true);
                f.write((line + "\n").getBytes("UTF-8"));
                f.close();
            } catch (Throwable ignored) {
            }
        }
        Listener l = listener;
        if (l != null) {
            try {
                l.onLog(line);
            } catch (Throwable ignored) {
            }
        }
    }

    /** 每次操作写一个单行结果文件，方便用 adb shell cat 直接读成功与否。 */
    public static void writeResult(Context c, String cmd, boolean ok, String msg) {
        initFile(c);
        if (logFile == null) {
            return;
        }
        try {
            File f = new File(logFile.getParentFile(), "last_result.txt");
            FileOutputStream o = new FileOutputStream(f, false);
            o.write(("[" + new SimpleDateFormat("yyyy-MM-dd HH:mm:ss").format(new Date()) + "] "
                    + cmd + " = " + (ok ? "OK" : "FAIL") + " | " + msg + "\n").getBytes("UTF-8"));
            o.close();
        } catch (Throwable ignored) {
        }
    }

    public static void toast(final Context c, final String msg) {
        try {
            new Handler(Looper.getMainLooper()).post(new Runnable() {
                public void run() {
                    Toast.makeText(c.getApplicationContext(), msg, Toast.LENGTH_LONG).show();
                }
            });
        } catch (Throwable ignored) {
        }
    }

    /* ---------------- 反射辅助 ---------------- */

    private static Method findNoArg(Class<?> cls, String name) {
        Class<?> c = cls;
        while (c != null) {
            Method[] ms = c.getDeclaredMethods();
            for (int i = 0; i < ms.length; i++) {
                if (ms[i].getName().equals(name) && ms[i].getParameterTypes().length == 0) {
                    return ms[i];
                }
            }
            c = c.getSuperclass();
        }
        return null;
    }

    private static Method[] findByName(Class<?> cls, String name) {
        ArrayList<Method> out = new ArrayList<Method>();
        Class<?> c = cls;
        while (c != null) {
            Method[] ms = c.getDeclaredMethods();
            for (int i = 0; i < ms.length; i++) {
                if (ms[i].getName().equals(name)) {
                    out.add(ms[i]);
                }
            }
            c = c.getSuperclass();
        }
        return out.toArray(new Method[0]);
    }

    private static String sig(Method m) {
        StringBuilder s = new StringBuilder("(");
        Class<?>[] p = m.getParameterTypes();
        for (int i = 0; i < p.length; i++) {
            if (i > 0) {
                s.append(", ");
            }
            s.append(p[i].getSimpleName());
        }
        return s.append(")").toString();
    }

    public static String brief(Throwable t) {
        if (t == null) {
            return "";
        }
        Throwable r = t;
        while (r.getCause() != null && r.getCause() != r) {
            r = r.getCause();
        }
        String m = r.getMessage();
        return r.getClass().getSimpleName() + (m == null ? "" : (": " + m));
    }

    private static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (Throwable ignored) {
        }
    }

    private static String join(String[] a) {
        if (a == null || a.length == 0) {
            return "[]";
        }
        StringBuilder s = new StringBuilder("[");
        for (int i = 0; i < a.length; i++) {
            if (i > 0) {
                s.append(", ");
            }
            s.append(a[i]);
        }
        return s.append("]").toString();
    }

    private static String unquote(String s) {
        if (s == null) {
            return "(null)";
        }
        if (s.length() >= 2 && s.startsWith("\"") && s.endsWith("\"")) {
            return s.substring(1, s.length() - 1);
        }
        return s;
    }

    private static String mask(String s) {
        if (s == null) {
            return "(null)";
        }
        if (s.equals("null") || s.length() == 0) {
            return "(未设置)";
        }
        return "已设置(" + s.length() + "位, 不显示明文)";
    }

    /* ---------------- 状态读取 ---------------- */

    public static String[] tethered(Context c) {
        try {
            ConnectivityManager cm = (ConnectivityManager) c.getSystemService(Context.CONNECTIVITY_SERVICE);
            Method m = findNoArg(cm.getClass(), "getTetheredIfaces");
            if (m == null) {
                m = findNoArg(ConnectivityManager.class, "getTetheredIfaces");
            }
            if (m != null) {
                m.setAccessible(true);
                Object r = m.invoke(cm);
                if (r instanceof String[]) {
                    return (String[]) r;
                }
            }
        } catch (Throwable ignored) {
        }
        return new String[0];
    }

    public static int apState(Context c) {
        try {
            WifiManager wm = (WifiManager) c.getApplicationContext().getSystemService(Context.WIFI_SERVICE);
            Method m = findNoArg(wm.getClass(), "getWifiApState");
            if (m != null) {
                m.setAccessible(true);
                Object r = m.invoke(wm);
                if (r instanceof Integer) {
                    return ((Integer) r).intValue();
                }
            }
        } catch (Throwable ignored) {
        }
        return -1;
    }

    public static boolean isOn(Context c) {
        String[] t = tethered(c);
        for (int i = 0; i < t.length; i++) {
            String s = t[i];
            if (s != null && (s.indexOf("wlan") >= 0 || s.indexOf("softap") >= 0)) {
                return true;
            }
        }
        int st = apState(c);
        // 12 = ENABLING，仍在启动中，不能算“已开启”
        return st == 13;
    }

    public static WifiConfiguration config(Context c) {
        try {
            WifiManager wm = (WifiManager) c.getApplicationContext().getSystemService(Context.WIFI_SERVICE);
            Method m = findNoArg(wm.getClass(), "getWifiApConfiguration");
            if (m != null) {
                m.setAccessible(true);
                Object r = m.invoke(wm);
                if (r instanceof WifiConfiguration) {
                    return (WifiConfiguration) r;
                }
            }
        } catch (Throwable ignored) {
        }
        return null;
    }


    /** 诊断用：把读取热点配置失败的真实原因暴露出来。 */
    public static String configDebug(Context c) {
        try {
            WifiManager wm = (WifiManager) c.getApplicationContext().getSystemService(Context.WIFI_SERVICE);
            Method m = findNoArg(wm.getClass(), "getWifiApConfiguration");
            if (m == null) {
                return "方法不存在";
            }
            m.setAccessible(true);
            Object v = m.invoke(wm);
            if (v == null) {
                return "返回 null";
            }
            if (v instanceof WifiConfiguration) {
                return "正常 / SSID = " + unquote(((WifiConfiguration) v).SSID);
            }
            return "返回类型 " + v.getClass().getName() + "（非 WifiConfiguration）";
        } catch (Throwable t) {
            return "调用失败：" + brief(t);
        }
    }

    /** 保存从系统 WLAN 热点页读回的信息，供界面显示与输入框预填。 */
    public static void setCachedInfo(Context c, String ssid, String sec, String passMask, boolean on) {
        SharedPreferences p = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        SharedPreferences.Editor e = p.edit();
        if (ssid != null && ssid.length() > 0) {
            e.putString(KEY_INFO_SSID, ssid);
        }
        if (sec != null && sec.length() > 0) {
            e.putString(KEY_INFO_SEC, sec);
        }
        if (passMask != null && passMask.length() > 0) {
            e.putString(KEY_INFO_PASS_MASK, passMask);
        }
        e.putBoolean(KEY_INFO_STATE, on);
        e.putString(KEY_INFO_TIME, new SimpleDateFormat("MM-dd HH:mm:ss").format(new Date()));
        e.commit();
        log(c, "READ", "已缓存系统热点信息：名称=" + ssid + " 安全性=" + sec
                + " 密码=" + mask(passMask) + " 状态=" + (on ? "开启" : "关闭"));
    }

    public static String cachedInfoText(Context c) {
        SharedPreferences p = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        String ssid = p.getString(KEY_INFO_SSID, "");
        if (ssid.length() == 0) {
            return "尚未读取（点「从系统读取热点信息」）";
        }
        return ssid + " / " + p.getString(KEY_INFO_SEC, "?")
                + " / 密码 " + p.getString(KEY_INFO_PASS_MASK, "?")
                + " / " + p.getString(KEY_INFO_TIME, "");
    }

    public static String statusText(Context c) {
        StringBuilder s = new StringBuilder();
        int st = apState(c);
        s.append("状态：").append(isOn(c) ? "热点已开启" : "热点已关闭")
                .append("  (AP state=").append(st).append(")\n");
        s.append("网络接口：").append(join(tethered(c))).append('\n');
        s.append("上电策略：").append(mode(c))
                .append(" / 本次手动：").append(isManualOnce(c) ? "是（暂停自动保持）" : "否").append('\n');
        WifiConfiguration cfg = config(c);
        if (cfg != null && cfg.SSID != null) {
            s.append("反射读到名称：").append(unquote(cfg.SSID)).append('\n');
            s.append("反射读到密码：").append(mask(cfg.preSharedKey)).append('\n');
        } else {
            s.append("系统热点信息：").append(cachedInfoText(c)).append('\n');
        }
        return s.toString().trim();
    }

    /* ---------------- 核心控制 ---------------- */

    public static final class Result {
        public boolean ok;
        public String sig = "";
        public String err = "";
        public String tried = "";
        public Object value;
    }

    private static Result invokeSetEnabled(Context c, boolean enable, WifiConfiguration cfg) {
        Result r = new Result();
        StringBuilder tried = new StringBuilder();
        try {
            WifiManager wm = (WifiManager) c.getApplicationContext().getSystemService(Context.WIFI_SERVICE);
            String[] names = enable
                    ? new String[]{"startSoftAp", "setWifiApEnabled"}
                    : new String[]{"stopSoftAp", "setWifiApEnabled"};
            for (int n = 0; n < names.length; n++) {
                String name = names[n];
                Method[] ms = findByName(WifiManager.class, name);
                if (ms.length == 0) {
                    tried.append(name).append("(不存在) ");
                    continue;
                }
                for (int i = 0; i < ms.length; i++) {
                    Method m = ms[i];
                    Class<?>[] ps = m.getParameterTypes();
                    Object[] args = new Object[ps.length];
                    boolean usable = true;
                    boolean hasBool = false;
                    for (int j = 0; j < ps.length; j++) {
                        Class<?> p = ps[j];
                        if (p == boolean.class || p == Boolean.class) {
                            args[j] = Boolean.valueOf(enable);
                            hasBool = true;
                        } else if (p == WifiConfiguration.class) {
                            args[j] = cfg;
                        } else if (p == String.class) {
                            args[j] = null;
                        } else if (p == int.class || p == Integer.class) {
                            args[j] = Integer.valueOf(0);
                        } else {
                            usable = false;
                            break;
                        }
                    }
                    if (!usable) {
                        continue;
                    }
                    if (name.equals("setWifiApEnabled") && !hasBool) {
                        continue;
                    }
                    if (name.equals("stopSoftAp") && ps.length != 0) {
                        continue;
                    }
                    r.sig = name + sig(m);
                    try {
                        m.setAccessible(true);
                        Object v = m.invoke(wm, args);
                        r.value = v;
                        r.ok = !(v instanceof Boolean) || ((Boolean) v).booleanValue();
                        r.err = r.ok ? "" : "方法返回 false";
                        r.tried = tried.toString();
                        return r;
                    } catch (Throwable t) {
                        tried.append(name).append(sig(m)).append(" -> ").append(brief(t)).append("; ");
                        r.sig = name + sig(m);
                    }
                }
            }
            r.err = tried.toString();
        } catch (Throwable t) {
            r.err = brief(t);
        }
        r.tried = tried.toString();
        return r;
    }

    public static Result applyConfig(Context c, String ssid, String pass) {
        Result r = new Result();
        if (ssid == null || ssid.length() == 0) {
            r.err = "热点名称为空";
            return r;
        }
        if (pass != null && pass.length() > 0 && pass.length() < 8) {
            r.err = "WPA2 密码至少 8 位";
            return r;
        }
        try {
            WifiConfiguration conf = new WifiConfiguration();
            conf.SSID = ssid;
            if (pass == null || pass.length() == 0) {
                conf.preSharedKey = null;
                conf.allowedKeyManagement.set(0);   // KeyMgmt.NONE
            } else {
                conf.preSharedKey = pass;
                conf.allowedKeyManagement.set(4);   // KeyMgmt.WPA2_PSK
            }
            conf.allowedAuthAlgorithms.set(0);      // AuthAlgorithm.OPEN

            WifiManager wm = (WifiManager) c.getApplicationContext().getSystemService(Context.WIFI_SERVICE);
            Method[] ms = findByName(WifiManager.class, "setWifiApConfiguration");
            if (ms.length == 0) {
                r.err = "WifiManager 中不存在 setWifiApConfiguration";
                return r;
            }
            Throwable last = null;
            for (int i = 0; i < ms.length; i++) {
                Method m = ms[i];
                Class<?>[] ps = m.getParameterTypes();
                Object[] args = new Object[ps.length];
                boolean usable = true;
                boolean hasConf = false;
                for (int j = 0; j < ps.length; j++) {
                    Class<?> p = ps[j];
                    if (p == WifiConfiguration.class) {
                        args[j] = conf;
                        hasConf = true;
                    } else if (p == String.class) {
                        args[j] = null;
                    } else if (p == int.class || p == Integer.class) {
                        args[j] = Integer.valueOf(0);
                    } else if (p == boolean.class || p == Boolean.class) {
                        args[j] = Boolean.TRUE;
                    } else {
                        usable = false;
                        break;
                    }
                }
                if (!usable || !hasConf) {
                    continue;
                }
                r.sig = sig(m);
                try {
                    m.setAccessible(true);
                    Object v = m.invoke(wm, args);
                    r.value = v;
                    r.ok = !(v instanceof Boolean) || ((Boolean) v).booleanValue();
                    if (!r.ok) {
                        r.err = "方法返回 false";
                    }
                    return r;
                } catch (Throwable t) {
                    last = t;
                    r.err = brief(t);
                }
            }
            if (last != null) {
                r.err = brief(last);
            }
        } catch (Throwable t) {
            r.err = brief(t);
        }
        return r;
    }

    /**
     * 开启/关闭热点。返回是否达到目标状态。
     * quiet=true 用于守护轮询，不刷屏、不弹 Toast。
     *
     * 本机实测（S56_HQX / Android 9）AP 与 STA 可同时工作（wlan0 连 5GHz + wlan1 发 5GHz AP），
     * 所以不再断开 Wi-Fi。开启失败多数是系统热点残留在“半启动/启动失败”状态，
     * 处理办法：先 stop 清残状态，再 start，失败则重试，最后才走无障碍兜底。
     */
    /** 串行化：GuardService 与手动命令可能同时触发，避免两个 UI 写入/开关互相踩踏。 */
    public static synchronized boolean turn(Context c, boolean enable, boolean quiet) {
        String op = enable ? "ON" : "OFF";
        String word = enable ? "开启" : "关闭";
        if (!quiet) {
            log(c, op, "==== 开始" + word + "热点 ====");
            log(c, op, "操作前状态：" + (isOn(c) ? "开启" : "关闭")
                    + "（AP state=" + apState(c) + "）");
        }
        boolean forceCreds = enable && hasForceCredentials(c);
        if (isOn(c) == enable && !(apState(c) == 12) && !forceCreds) {
            if (!quiet) {
                log(c, op, "已处于目标状态，无需操作 → [OK]");
            }
            return true;
        }

        WifiConfiguration cfg = null;
        if (enable) {
            SharedPreferences p = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
            String ssid = p.getString(KEY_SSID, "");
            cfg = config(c);
            // 清掉上一次失败留下的半启动状态；同时也让「改名称」不会触发系统重启热点
            silentTurn(c, false);
            sleep(1200);
            if (ssid.length() > 0) {
                if (A11yService.active()) {
                    applyPresetCredentials(c);
                } else {
                    Result cr = applyConfig(c, ssid, p.getString(KEY_PASS, ""));
                    log(c, "CONF", "无障碍未连接，尝试反射写入 " + cr.sig + " → "
                            + (cr.ok ? "成功" : "失败（本机需签名权限）"));
                }
                sleep(500);
            }
        }

        boolean handled = false;

        // 通道 A2（首选，完全静默）：ConnectivityManager 隐藏 API
        // 前提：adb shell appops set com.icar03.hotspot WRITE_SETTINGS allow
        int attempts = enable ? 3 : 1;
        for (int i = 0; i < attempts && !handled; i++) {
            Result sr = silentTurn(c, enable);
            if (!sr.ok) {
                if (!quiet) {
                    String oneLine = sr.err.replace('\n', ' ');
                    log(c, op, "通道A2 静默不可用："
                            + oneLine.substring(0, Math.min(140, oneLine.length())) + " → 降级其它通道");
                }
                break;
            }
            int wait = enable ? 7 : 5;
            for (int j = 0; j < wait; j++) {
                sleep(1000);
                if (isOn(c) == enable) {
                    break;
                }
            }
            if (isOn(c) == enable) {
                handled = true;
                log(c, op, "通道A2 静默 " + sr.sig + " → [OK] 已" + word + "，全程未打开任何界面");
            } else {
                log(c, op, "通道A2 第 " + (i + 1) + " 次调用成功但状态未变化（AP state="
                        + apState(c) + "）" + (i + 1 < attempts ? "，清理后重试" : " → 降级其它通道"));
                if (enable && i + 1 < attempts) {
                    silentTurn(c, false);
                    sleep(1500);
                }
            }
        }

        // 通道 A：WifiManager 隐藏 API（本机需 NETWORK_STACK 签名权限，通常不可用）
        if (!handled && !reflectionBlocked) {
            Result r = invokeSetEnabled(c, enable, cfg);
            if (!quiet) {
                log(c, op, "通道A 反射 " + (r.sig.length() > 0 ? r.sig : "(无可用方法)") + " → "
                        + (r.ok ? "调用成功" : "调用失败"));
            }
            handled = r.ok;
            if (!r.ok && (r.err.indexOf("enforce") >= 0 || r.err.indexOf("Permission") >= 0
                    || r.err.indexOf("SecurityException") >= 0)) {
                reflectionBlocked = true;
                log(c, op, "通道A 判定为永久不可用：需要签名级 NETWORK_STACK 权限");
            }
        }

        // 通道 B（最后兜底）：无障碍点击系统热点开关，会短暂显示设置页
        // 若系统正在启动（state=12），先等它自己完成，避免又把开关点回去
        if (!handled && enable && apState(c) == 12) {
            log(c, op, "系统热点正在启动（state=12），先等待其完成");
            for (int i = 0; i < 6; i++) {
                sleep(1000);
                if (isOn(c)) {
                    handled = true;
                    log(c, op, "等待后热点已开启 → [OK]");
                    break;
                }
            }
        }
        if (!handled) {
            if (A11yService.active()) {
                log(c, op, "通道B 无障碍 → 自动点击系统热点开关（目标：" + word + "）");
                A11yService.requestToggle(c, enable);
            } else if (!quiet) {
                boolean opened = openTetherSettings(c);
                log(c, op, "通道B 不可用（无障碍未启用）→ 打开热点设置页："
                        + (opened ? "成功（请手动点开关）" : "失败"));
            } else {
                log(c, op, "通道B 不可用：无障碍未启用，无法自动纠正");
            }
        }

        // 最多等 10 秒（守护 quiet 模式等 4 秒），轮询最终状态，给出真实结论
        int maxWait = quiet ? 4 : 10;
        for (int i = 0; i < maxWait; i++) {
            sleep(1000);
            if (isOn(c) == enable) {
                break;
            }
        }
        boolean after = isOn(c);
        boolean success = (after == enable);
        if (!quiet || !success) {
            log(c, op, "最终验证：热点 = " + (after ? "开启" : "关闭")
                    + "（AP state=" + apState(c) + "） → 结论：" + (success ? "[OK] 成功" + word : "[FAIL] 未能" + word));
        }
        if (success && enable) {
            setForceCredentials(c, false);
            SharedPreferences p = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
            String fixed = p.getString(KEY_SSID, "");
            if (fixed.length() > 0 && !quiet) {
                log(c, "CONF", "本次热点名称应为「" + fixed + "」；若手机搜到的是随机名，说明 UI 写入被系统覆盖");
            }
        }
        if (!quiet) {
            toast(c, success ? ("热点已" + word) : (word + "失败，详见诊断日志"));
        }
        return success;
    }

    /** 进入本次手动状态；可在 UI 线程先执行，避免点击与热点广播竞争。 */
    public static void prepareManualOnce(Context c) {
        setManualOnce(c, true);
        try {
            c.stopService(new Intent(c, GuardService.class));
        } catch (Throwable t) {
            log(c, "ONCE", "停止守护服务失败（状态广播仍会被本次手动标记拦截）：" + brief(t));
        }
    }

    /** 仅本次手动开关：保留上电策略，暂停守护，真实重启后由 BootReceiver 恢复。 */
    public static boolean turnOnce(Context c, boolean enable, boolean quiet) {
        prepareManualOnce(c);
        log(c, "ONCE", "执行本次" + (enable ? "开启" : "关闭")
                + "；上电策略保持为 " + mode(c) + "，下次上电恢复");
        // turn() 串行化保证：若自动纠正已经在执行，手动操作会在它之后取得最终状态。
        return turn(c, enable, quiet);
    }

    /* ---------------- 通道 A2：ConnectivityManager 隐藏 API（静默） ---------------- */
    /*
     * 车机系统设置 APP（WifiHotspotManager.startWifiAp）正是反射
     * ConnectivityManager.mService 的 startTethering/stopTethering 来开关热点。
     * 它的权限要求与 WifiManager.stopSoftAp()（需 NETWORK_STACK）不同，
     * 若第三方也能调，就可以完全不弹系统设置界面。
     */

    private static Object connectivityService(Context c) throws Exception {
        ConnectivityManager cm = (ConnectivityManager) c.getApplicationContext()
                .getSystemService(Context.CONNECTIVITY_SERVICE);
        java.lang.reflect.Field f = ConnectivityManager.class.getDeclaredField("mService");
        f.setAccessible(true);
        return f.get(cm);
    }

    /** 只探测方法签名 + 做一次幂等的 stopTethering 调用，验证权限是否被放行。 */
    public static Result probeConnectivity(Context c) {
        Result r = new Result();
        StringBuilder sb = new StringBuilder();
        try {
            Object svc = connectivityService(c);
            if (svc == null) {
                r.err = "mService 为空";
                return r;
            }
            Class<?> cls = svc.getClass();
            sb.append("service=").append(cls.getName()).append("; ");
            for (Method m : cls.getMethods()) {
                String n = m.getName();
                if (n.equals("startTethering") || n.equals("stopTethering")) {
                    sb.append(n).append(sig(m)).append("; ");
                }
            }
            r.sig = sb.toString();
            Method stop = cls.getMethod("stopTethering", int.class, String.class);
            stop.setAccessible(true);
            stop.invoke(svc, Integer.valueOf(0), c.getPackageName());
            r.ok = true;
            r.err = "stopTethering 调用成功，未抛权限异常 → 静默通道可能可用";
        } catch (Throwable t) {
            r.ok = false;
            r.err = "探测/调用失败：" + brief(t);
        }
        r.tried = sb.toString();
        return r;
    }

    /** 通过 ConnectivityManager 隐藏 API 静默开关热点，不打开任何界面。 */
    public static Result silentTurn(Context c, boolean enable) {
        Result r = new Result();
        try {
            Object svc = connectivityService(c);
            if (svc == null) {
                r.err = "mService 为空";
                return r;
            }
            Class<?> cls = svc.getClass();
            if (enable) {
                Method m = cls.getMethod("startTethering", int.class,
                        android.os.ResultReceiver.class, boolean.class, String.class);
                r.sig = "startTethering(int,ResultReceiver,boolean,String)";
                m.setAccessible(true);
                m.invoke(svc, Integer.valueOf(0), null, Boolean.FALSE, c.getPackageName());
            } else {
                Method m = cls.getMethod("stopTethering", int.class, String.class);
                r.sig = "stopTethering(int,String)";
                m.setAccessible(true);
                m.invoke(svc, Integer.valueOf(0), c.getPackageName());
            }
            r.ok = true;
        } catch (Throwable t) {
            r.err = brief(t);
        }
        return r;
    }

    /* ---------------- 兜底 / 其它通道探测 ---------------- */

    public static boolean openTetherSettings(Context c) {
        String[] acts = {
                "com.android.settings.WIFI_TETHER_SETTINGS",
                "android.settings.TETHER_SETTINGS",
                "android.settings.WIFI_AP_SETTINGS",
                "android.settings.WIRELESS_SETTINGS"
        };
        for (int i = 0; i < acts.length; i++) {
            try {
                Intent in = new Intent(acts[i]);
                in.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                c.startActivity(in);
                return true;
            } catch (Throwable ignored) {
            }
        }
        return false;
    }

    public static String shizukuStatus(Context c) {
        try {
            c.getPackageManager().getPackageInfo("moe.shizuku.privileged.api", 0);
        } catch (Throwable t) {
            return "未安装";
        }
        ContentProviderClient cl = null;
        try {
            cl = c.getContentResolver().acquireContentProviderClient("moe.shizuku.privileged.api.shizuku");
            if (cl != null) {
                return "已安装且 Provider 可连接（可作为备用特权通道）";
            }
            return "已安装但 Provider 不可连接（可能未激活）";
        } catch (Throwable t) {
            return "已安装，探测异常：" + brief(t);
        } finally {
            if (cl != null) {
                try {
                    cl.release();
                } catch (Throwable ignored) {
                }
            }
        }
    }

    /* ---------------- 完整诊断 ---------------- */

    public static void diagnose(Context c) {
        log(c, "DIAG", "========== 完整诊断开始 ==========");
        log(c, "DIAG", "设备 " + Build.MODEL + " / Android " + Build.VERSION.RELEASE
                + " (SDK " + Build.VERSION.SDK_INT + ")");

        String[] perms = {
                "android.permission.ACCESS_WIFI_STATE",
                "android.permission.CHANGE_WIFI_STATE",
                "android.permission.ACCESS_NETWORK_STATE",
                "android.permission.CHANGE_NETWORK_STATE",
                "android.permission.RECEIVE_BOOT_COMPLETED",
                "android.permission.FOREGROUND_SERVICE",
                "android.permission.WRITE_SECURE_SETTINGS"
        };
        for (int i = 0; i < perms.length; i++) {
            boolean g = c.checkCallingOrSelfPermission(perms[i]) == PackageManager.PERMISSION_GRANTED;
            log(c, "PERM", perms[i].replace("android.permission.", "") + " = " + (g ? "已授予" : "未授予"));
        }

        log(c, "DIAG", "--- 当前状态 ---");
        String[] lines = statusText(c).split("\n");
        for (int i = 0; i < lines.length; i++) {
            log(c, "STATE", lines[i]);
        }
        log(c, "STATE", "getWifiApConfiguration 诊断：" + configDebug(c));

        log(c, "DIAG", "--- WifiManager 中与热点相关的隐藏方法 ---");
        try {
            Method[] all = WifiManager.class.getDeclaredMethods();
            int n = 0;
            for (int i = 0; i < all.length; i++) {
                String nm = all[i].getName();
                if (nm.indexOf("Ap") >= 0 || nm.indexOf("ap") >= 0
                        || nm.indexOf("SoftAp") >= 0 || nm.indexOf("Tether") >= 0) {
                    log(c, "API", nm + sig(all[i]));
                    n++;
                }
            }
            if (n == 0) {
                log(c, "API", "（未发现热点相关方法）");
            }
        } catch (Throwable t) {
            log(c, "API", "枚举失败：" + brief(t));
        }

        Method[] se = findByName(WifiManager.class, "setWifiApEnabled");
        Method[] sc = findByName(WifiManager.class, "setWifiApConfiguration");
        log(c, "DIAG", "setWifiApEnabled 可用签名数 = " + se.length);
        for (int i = 0; i < se.length; i++) {
            log(c, "API", "  setWifiApEnabled" + sig(se[i]));
        }
        log(c, "DIAG", "setWifiApConfiguration 可用签名数 = " + sc.length);
        for (int i = 0; i < sc.length; i++) {
            log(c, "API", "  setWifiApConfiguration" + sig(sc[i]));
        }
        Method[] stop = findByName(WifiManager.class, "stopSoftAp");
        Method[] start = findByName(WifiManager.class, "startSoftAp");
        log(c, "DIAG", "stopSoftAp 签名数 = " + stop.length + " / startSoftAp 签名数 = " + start.length);
        for (int i = 0; i < stop.length; i++) {
            log(c, "API", "  stopSoftAp" + sig(stop[i]));
        }
        for (int i = 0; i < start.length; i++) {
            log(c, "API", "  startSoftAp" + sig(start[i]));
        }
        boolean canWrite = (stop.length > 0 && start.length > 0) || se.length > 0;
        log(c, "DIAG", "结论：" + (canWrite
                ? "存在开关 API（stopSoftAp/startSoftAp），请点「关闭热点」实测是否被系统权限拒绝"
                : "不存在任何开关 API，需要 Shizuku / 无障碍 / 系统设置页兜底"));
        log(c, "DIAG", "提示：setWifiApConfiguration 可写 = " + (sc.length > 0 ? "是（可自定义名称密码）" : "否"));

        log(c, "DIAG", "--- 备用通道 ---");
        log(c, "DIAG", "Shizuku：" + shizukuStatus(c));
        try {
            String a = android.provider.Settings.Secure.getString(c.getContentResolver(),
                    "enabled_accessibility_services");
            log(c, "DIAG", "系统已启用无障碍服务：" + (a == null ? "(无)" : a));
        } catch (Throwable t) {
            log(c, "DIAG", "无障碍状态读取失败：" + brief(t));
        }
        try {
            Intent in = new Intent("com.android.settings.WIFI_TETHER_SETTINGS");
            PackageManager pm = c.getPackageManager();
            log(c, "DIAG", "系统热点设置页 resolveActivity = "
                    + (pm.resolveActivity(in, 0) == null ? "不可解析" : "可解析"));
        } catch (Throwable t) {
            log(c, "DIAG", "设置页探测失败：" + brief(t));
        }

        SharedPreferences p = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        log(c, "DIAG", "当前守护模式 = " + p.getString(KEY_MODE, "none")
                + " / 本次手动 = " + p.getBoolean(KEY_MANUAL_ONCE, false)
                + " / 设定名称 = " + (p.getString(KEY_SSID, "").length() == 0 ? "(未设置)" : p.getString(KEY_SSID, "")));
        log(c, "DIAG", "日志文件 = " + logPath(c));
        log(c, "DIAG", "========== 诊断结束 ==========");
    }

    /* ---------------- 偏好 ---------------- */

    public static void setMode(Context c, String mode) {
        SharedPreferences p = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        boolean wasManual = p.getBoolean(KEY_MANUAL_ONCE, false);
        p.edit().putString(KEY_MODE, mode).putBoolean(KEY_MANUAL_ONCE, false).commit();
        log(c, "MODE", "上电策略已设为 " + mode + (wasManual ? "，本次手动已结束" : ""));
    }

    public static String mode(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_MODE, "none");
    }

    public static void setManualOnce(Context c, boolean active) {
        c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putBoolean(KEY_MANUAL_ONCE, active).commit();
        log(c, "ONCE", active ? "进入本次手动：暂停自动保持，上电策略不变"
                : "结束本次手动：恢复上电策略");
    }

    public static boolean isManualOnce(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getBoolean(KEY_MANUAL_ONCE, false);
    }

    public static void setForceCredentials(Context c, boolean force) {
        c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putBoolean(KEY_FORCE_CREDS, force).commit();
    }

    public static boolean hasForceCredentials(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getBoolean(KEY_FORCE_CREDS, false);
    }

    /**
     * 通过系统「WLAN 热点」设置界面把预设名称/密码写进车机。
     * 反射 setWifiApConfiguration 需要 NETWORK_STACK 签名权限，本机必然失败，
     * 无障碍 UI 是唯一可行通道（约 6 秒，会短暂显示系统设置页）。
     */
    public static boolean applyPresetCredentials(Context c) {
        SharedPreferences p = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        String ssid = p.getString(KEY_SSID, "");
        String pass = p.getString(KEY_PASS, "");
        if (ssid.length() == 0) {
            return false;
        }
        for (int i = 0; i < 20 && !A11yService.active(); i++) {
            sleep(500);
        }
        if (!A11yService.active()) {
            log(c, "CONF", "无障碍未连接，无法固定名称/密码（请开启「iCar03 热点控制」无障碍服务）");
            return false;
        }
        log(c, "CONF", "正在通过系统热点页把名称/密码固定为「" + ssid + "」…");
        if (!A11yService.setCredentialsViaUi(c, ssid, pass)) {
            log(c, "CONF", "启动界面写入失败");
            return false;
        }
        boolean ok = A11yService.awaitSetCredentials(16000);
        log(c, "CONF", ok ? "已固定：热点名称 = " + ssid + "，密码 " + pass.length() + " 位"
                : "固定失败（超时或控件未找到），本次沿用车机默认名称");
        return ok;
    }

    public static void setCredentials(Context c, String ssid, String pass) {
        c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putString(KEY_SSID, ssid).putString(KEY_PASS, pass).commit();
        log(c, "CONF", "已记住热点名称 " + ssid + " / 密码长度 " + (pass == null ? 0 : pass.length()));
    }
}
