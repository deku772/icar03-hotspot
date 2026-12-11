package com.icar03.hotspot;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Process;

/**
 * root 通道的开关策略。
 *
 * 背景：车机 /vendor 与 /system 在块层只读，唯一常驻的 root 入口是
 * mount_nfs.sh 拉起的 busybox telnetd（[::]:23，无认证）。App 无法修改它，
 * 只能用 iptables 控制谁能连。
 *
 * 两档：
 *   open   —— 外部（局域网/蜂窝）一律 DROP，回环全开。adb shell su、PC 脚本都可用。
 *   locked —— 再叠一条 OUTPUT owner 规则：只有本 App 自己的 uid 能连回环 23，
 *             其它应用与 adb 全部 REJECT。本 App 始终豁免，保证还能改回来。
 *
 * 注意：两道 iptables 规则都不持久，重启由 BootReceiver 按存档重放。
 */
final class RootCtl {

    static final String PREFS = HotspotCtl.PREFS;
    static final String KEY_STATE = "root_state";
    static final String OPEN = "open";
    static final String LOCKED = "locked";
    /** Root 禁用开机自启热点的接收器（pm disable-user）。 */
    static final String KEY_BOOT_DISABLED = "root_boot_disabled";

    private static final String CHAIN = "ICAR03_ROOT";
    // 逆向确认的开机自启热点链路里的两个接收器
    private static final String BOOT_RCVR_1 =
            "com.chery.carsettings/com.chery.systemsettingmodule.Receiver.BootBroadcastReceiver";
    private static final String BOOT_RCVR_2 =
            "com.chery.carsettings/com.chery.carsettingmodule.receiver.BootReceiver";

    private RootCtl() {
    }

    static String state(Context c) {
        SharedPreferences p = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        String v = p.getString(KEY_STATE, OPEN);
        return LOCKED.equals(v) ? LOCKED : OPEN;
    }

    static void setState(Context c, String v) {
        c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().putString(KEY_STATE, LOCKED.equals(v) ? LOCKED : OPEN).commit();
    }

    private static int myUid() {
        try {
            return Process.myUid();
        } catch (Throwable t) {
            return -1;
        }
    }

    /** 重放完整策略（幂等）。返回策略落地后的状态。 */
    static RootSh.Out apply(String mode) {
        int uid = myUid();
        if (uid <= 0) {
            return new RootSh.Out(false, -1, "拿不到自身 uid");
        }
        StringBuilder sb = new StringBuilder();
        sb.append("iptables -N ").append(CHAIN).append(" 2>/dev/null\n");
        sb.append("iptables -C OUTPUT -p tcp -d 127.0.0.1 --dport 23 -j ").append(CHAIN)
                .append(" 2>/dev/null || iptables -I OUTPUT 1 -p tcp -d 127.0.0.1 --dport 23 -j ")
                .append(CHAIN).append('\n');
        sb.append("iptables -F ").append(CHAIN).append('\n');
        // 外部封堵：IPv4 + IPv6 都要，telnetd 监听的是 [::]:23
        sb.append("iptables -C INPUT ! -i lo -p tcp --dport 23 -j DROP 2>/dev/null"
                + " || iptables -I INPUT 1 ! -i lo -p tcp --dport 23 -j DROP\n");
        sb.append("ip6tables -C INPUT ! -i lo -p tcp --dport 23 -j DROP 2>/dev/null"
                + " || ip6tables -I INPUT 1 ! -i lo -p tcp --dport 23 -j DROP\n");
        if (LOCKED.equals(mode)) {
            sb.append("iptables -A ").append(CHAIN)
                    .append(" -m owner ! --uid-owner ").append(uid).append(" -j REJECT\n");
        }
        sb.append("iptables -S ").append(CHAIN).append(" 2>&1\n");
        RootSh.Out o = RootSh.run(sb.toString());
        return o;
    }

    /**
     * 开机重放：telnetd 由 mount_nfs.sh 在 late_start 拉起，BOOT_COMPLETED 时
     * 未必就绪，所以先探活再落规则。
     *
     * @return true = 规则已经下发
     */
    static boolean applyWithRetry(Context c, long timeoutMs) {
        String mode = state(c);
        long deadline = System.currentTimeMillis() + timeoutMs;
        int attempt = 0;
        while (System.currentTimeMillis() < deadline) {
            attempt++;
            RootSh.Out o = RootSh.run("echo PING\n", 5000);
            if (o.linked) {
                apply(mode);
                HotspotCtl.log(c, "ROOT", "root 策略已重放：" + mode + "（第 " + attempt + " 次连上通道）");
                return true;
            }
            try {
                Thread.sleep(3000L);
            } catch (InterruptedException ie) {
                return false;
            }
        }
        HotspotCtl.log(c, "ROOT", "root 通道 " + attempt + " 次都没连上，策略未重放");
        return false;
    }

    /** Root 禁用开机自启热点：pm disable-user 两个接收器。 */
    static RootSh.Out disableBootAutoStart() {
        StringBuilder sb = new StringBuilder();
        sb.append("pm disable-user --user 0 ").append(BOOT_RCVR_1).append('\n');
        sb.append("pm disable-user --user 0 ").append(BOOT_RCVR_2).append('\n');
        sb.append("pm list packages -d 2>&1 | head -5\n");
        return RootSh.run(sb.toString());
    }

    /** Root 恢复开机自启热点：pm enable 两个接收器。 */
    static RootSh.Out enableBootAutoStart() {
        StringBuilder sb = new StringBuilder();
        sb.append("pm enable ").append(BOOT_RCVR_1).append('\n');
        sb.append("pm enable ").append(BOOT_RCVR_2).append('\n');
        return RootSh.run(sb.toString());
    }

    static boolean isBootAutoStartDisabled(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getBoolean(KEY_BOOT_DISABLED, false);
    }

    static void setBootAutoStartDisabled(Context c, boolean v) {
        c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().putBoolean(KEY_BOOT_DISABLED, v).commit();
    }

    static final class Status {
        boolean locked;
        boolean ext4;
        boolean ext6;
        boolean linked;
        String raw = "";

        String text() {
            if (!linked) {
                return "通道不通";
            }
            return locked ? "仅本应用" : "开放";
        }
    }

    /** 现场查询真实规则（几百毫秒，必须放后台线程）。 */
    static Status status() {
        Status st = new Status();
        // 用 iptables -S 拿规则原文，在 Java 侧判断，不依赖 grep 的退出码
        String cmd = "iptables -S " + CHAIN + " 2>&1\n"
                + "E4=0; iptables -C INPUT ! -i lo -p tcp --dport 23 -j DROP 2>/dev/null && E4=1\n"
                + "E6=0; ip6tables -C INPUT ! -i lo -p tcp --dport 23 -j DROP 2>/dev/null && E6=1\n"
                + "echo EXT4=$E4\n"
                + "echo EXT6=$E6\n";
        RootSh.Out o = RootSh.run(cmd, 12000);
        st.linked = o.linked;
        st.raw = o.text;
        st.locked = o.text.contains("-j REJECT");
        st.ext4 = "1".equals(o.value("EXT4"));
        st.ext6 = "1".equals(o.value("EXT6"));
        return st;
    }
}
