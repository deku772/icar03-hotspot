package com.icar03.hotspot;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/**
 * 开发期命令接口。
 * 用法（Git Bash / adb）：
 *   adb shell am broadcast -a com.icar03.hotspot.CMD --es cmd off
 * 每次命令都会写 /sdcard/Android/data/com.icar03.hotspot/files/last_result.txt
 * 和 hotspot_log.txt，便于反馈成功与否。
 */
public class CmdReceiver extends BroadcastReceiver {

    public static final String ACTION = "com.icar03.hotspot.CMD";
    public static final String EXTRA_CMD = "cmd";

    @Override
    public void onReceive(final Context c, final Intent in) {
        final PendingResult pr = goAsync();
        final String cmd = in == null ? "" : String.valueOf(in.getStringExtra(EXTRA_CMD));
        new Thread(new Runnable() {
            public void run() {
                try {
                    runCmd(c, in, cmd);
                } catch (Throwable t) {
                    result(c, cmd, false, "异常：" + HotspotCtl.brief(t));
                } finally {
                    pr.finish();
                }
            }
        }, "icar03-cmd").start();
    }

    private void runCmd(Context c, Intent in, String cmd) {
        HotspotCtl.log(c, "CMD", "==== 收到命令 [" + cmd + "] ====");
        if (cmd.equals("off")) {
            boolean ok = HotspotCtl.turn(c, false, false);
            result(c, cmd, ok, ok ? "热点已关闭"
                    : "反射关闭失败" + (A11yService.active() ? "，已自动转无障碍兜底（稍后看 A11Y 日志）"
                            : "，无障碍未启用（见 A11Y 提示）"));
        } else if (cmd.equals("on")) {
            boolean ok = HotspotCtl.turn(c, true, false);
            result(c, cmd, ok, ok ? "热点已开启"
                    : "反射开启失败" + (A11yService.active() ? "，已自动转无障碍兜底（稍后看 A11Y 日志）"
                            : "，无障碍未启用（见 A11Y 提示）"));
        } else if (cmd.equals("once-off") || cmd.equals("once-on")) {
            boolean want = cmd.equals("once-on");
            boolean ok = HotspotCtl.turnOnce(c, want, false);
            result(c, cmd, ok, (ok ? "本次已" + (want ? "开启" : "关闭") : "本次操作未生效")
                    + "；上电策略保持为 " + HotspotCtl.mode(c) + "，下次上电恢复");
        } else if (cmd.equals("status")) {
            String s = HotspotCtl.statusText(c);
            String[] ls = s.split("\n");
            for (int i = 0; i < ls.length; i++) {
                HotspotCtl.log(c, "STATE", ls[i]);
            }
            result(c, cmd, true, (HotspotCtl.isOn(c) ? "热点当前开启" : "热点当前关闭")
                    + " | 上电策略=" + HotspotCtl.mode(c)
                    + " | 本次手动=" + HotspotCtl.isManualOnce(c));
        } else if (cmd.equals("diag")) {
            HotspotCtl.diagnose(c);
            result(c, cmd, true, "诊断完成");
        } else if (cmd.equals("a11y")) {
            A11yService.report(c);
            result(c, cmd, A11yService.active(),
                    A11yService.active() ? "无障碍已连接" : "无障碍未连接（需用 ADB 启用）");
        } else if (cmd.equals("guard-off") || cmd.equals("guard-on") || cmd.equals("guard-none")) {
            String mode = cmd.substring(6);
            HotspotCtl.setMode(c, mode);
            if (!mode.equals("none")) {
                c.startService(new Intent(c, GuardService.class));
            }
            result(c, cmd, true, "守护模式 = " + mode
                    + (mode.equals("none") ? ""
                    : (A11yService.active() ? "（事件驱动：热点状态广播即时纠正，零轮询）"
                            : "（无障碍未连接，暂时 30 秒兜底巡检）")));
        } else if (cmd.equals("carlink-on") || cmd.equals("carlink-off")) {
            boolean v = cmd.equals("carlink-on");
            c.getSharedPreferences(HotspotCtl.PREFS, Context.MODE_PRIVATE)
                    .edit().putBoolean(A11yService.KEY_CARLINK, v).commit();
            HotspotCtl.log(c, "MODE", "CarLink 启动即关热点 = " + (v ? "开启" : "关闭")
                    + "（需无障碍服务已启用）");
            A11yService.report(c);
            result(c, cmd, true, "CarLink 触发 = " + v);
        } else if (cmd.equals("dump")) {
            boolean ok = A11yService.dumpUi(c);
            result(c, cmd, ok, ok ? "控件树已写入日志（NODE 标签）" : "无障碍未连接");
        } else if (cmd.equals("read")) {
            boolean ok = A11yService.readInfo(c);
            result(c, cmd, ok, ok ? "正在读取系统热点页，约 3 秒后看 READ/NODE 日志"
                    : "无障碍未连接，只能用缓存值");
        } else if (cmd.equals("setui")) {
            String ssid = in == null ? null : in.getStringExtra("ssid");
            String pass = in == null ? null : in.getStringExtra("pass");
            if (ssid == null || ssid.length() == 0) {
                ssid = c.getSharedPreferences(HotspotCtl.PREFS, Context.MODE_PRIVATE)
                        .getString(HotspotCtl.KEY_SSID, "");
            }
            if (pass == null) {
                pass = c.getSharedPreferences(HotspotCtl.PREFS, Context.MODE_PRIVATE)
                        .getString(HotspotCtl.KEY_PASS, "");
            }
            boolean ok = A11yService.setCredentialsViaUi(c, ssid, pass);
            result(c, cmd, ok, ok ? "正在通过系统界面写入名称/密码，约 4 秒后看 SETUI 日志"
                    : "无障碍未连接");
        } else if (cmd.equals("set")) {
            String ssid = in == null ? null : in.getStringExtra("ssid");
            String pass = in == null ? null : in.getStringExtra("pass");
            if (ssid == null || ssid.length() == 0) {
                result(c, cmd, false, "缺少 --es ssid 名称");
                return;
            }
            HotspotCtl.setCredentials(c, ssid, pass);
            HotspotCtl.Result r = HotspotCtl.applyConfig(c, ssid, pass);
            result(c, cmd, r.ok, r.ok
                    ? "名称/密码写入成功：" + ssid + "（重开热点后生效）"
                    : "写入失败：" + r.err);
        } else if (cmd.equals("probe")) {
            HotspotCtl.Result r = HotspotCtl.probeConnectivity(c);
            HotspotCtl.log(c, "PROBE", "反射通道：" + r.sig);
            HotspotCtl.log(c, "PROBE", "结论：" + r.err);
            result(c, cmd, r.ok, r.err);
        } else if (cmd.equals("silent-off") || cmd.equals("silent-on")) {
            boolean want = cmd.equals("silent-on");
            HotspotCtl.Result r = HotspotCtl.silentTurn(c, want);
            HotspotCtl.log(c, "SILENT", "静默" + (want ? "开" : "关") + "调用 "
                    + r.sig + " → " + (r.ok ? "调用成功" : "失败：" + r.err));
            for (int i = 0; i < 4; i++) {
                try {
                    Thread.sleep(1000L);
                } catch (InterruptedException ignored) {
                }
                if (HotspotCtl.isOn(c) == want) {
                    break;
                }
            }
            boolean ok = HotspotCtl.isOn(c) == want;
            HotspotCtl.log(c, "SILENT", "状态验证：热点=" + (HotspotCtl.isOn(c) ? "开" : "关")
                    + " → " + (ok ? "[OK] 静默生效" : "[FAIL] 未生效"));
            result(c, cmd, ok, ok ? "静默" + (want ? "开启" : "关闭") + "成功"
                    : (r.ok ? "调用成功但状态未变化" : "调用失败：" + r.err));
        } else if (cmd.equals("root-open") || cmd.equals("root-locked")) {
            boolean open = cmd.equals("root-open");
            RootSh.Out o = RootCtl.apply(open ? RootCtl.OPEN : RootCtl.LOCKED);
            RootCtl.Status st = RootCtl.status();
            boolean ok = o.linked && st.linked && st.locked == !open;
            if (ok) {
                RootCtl.setState(c, open ? RootCtl.OPEN : RootCtl.LOCKED);
            }
            result(c, cmd, ok, "root 通道 = " + st.text()
                    + " | 外部 IPv4=" + st.ext4 + " IPv6=" + st.ext6
                    + (ok ? "" : " | " + o.brief()));
        } else if (cmd.equals("root-status")) {
            RootCtl.Status st = RootCtl.status();
            result(c, cmd, st.linked, "root 通道 = " + st.text()
                    + " | 外部 IPv4=" + st.ext4 + " IPv6=" + st.ext6
                    + " | 存档 = " + RootCtl.state(c));
        } else if (cmd.equals("root-raw")) {
            RootCtl.Status st = RootCtl.status();
            HotspotCtl.log(c, "ROOT", "raw: " + st.raw.replace("\n", " ⏎ "));
            result(c, cmd, st.linked, "raw 已写入日志");
        } else if (cmd.equals("root-boot-disable")) {
            RootSh.Out o = RootCtl.disableBootAutoStart();
            boolean ok = o.linked && o.code == 0;
            if (ok) {
                RootCtl.setBootAutoStartDisabled(c, true);
            }
            result(c, cmd, ok, ok ? "已禁用开机自启热点（需重启生效）"
                    : (o.linked ? "pm 失败：exit=" + o.code : "root 通道不通"));
        } else if (cmd.equals("root-boot-enable")) {
            RootSh.Out o = RootCtl.enableBootAutoStart();
            boolean ok = o.linked && o.code == 0;
            if (ok) {
                RootCtl.setBootAutoStartDisabled(c, false);
            }
            result(c, cmd, ok, ok ? "已恢复开机自启热点" : "root 通道不通");
        } else if (cmd.equals("voice-on") || cmd.equals("voice-off")) {
            boolean on = cmd.equals("voice-on");
            RootSh.Out o = on ? VoiceCtl.enable() : VoiceCtl.disable();
            VoiceCtl.State st = VoiceCtl.status();
            boolean ok = on ? st.noneDisabled() : st.allDisabled();
            result(c, cmd, ok, "语音 = " + st.text()
                    + (o.linked ? "" : " | 通道不通：" + o.brief()));
        } else if (cmd.equals("voice-status")) {
            VoiceCtl.State st = VoiceCtl.status();
            result(c, cmd, st.linked, "语音 = " + st.text()
                    + " | 停用包数 = " + st.disabled);
        } else if (cmd.equals("clear")) {
            HotspotCtl.clearLog();
            result(c, cmd, true, "日志已清空");
        } else {
            result(c, cmd, false, "未知命令。可用：off | on | once-off | once-on | status | diag | a11y | "
                    + "guard-off | guard-on | guard-none | root-boot-disable | root-boot-enable | "
                    + "root-open | root-locked | root-status | voice-on | voice-off | "
                    + "voice-status | clear");
        }
    }

    private static void result(Context c, String cmd, boolean ok, String msg) {
        String line = "[RESULT] " + cmd + " = " + (ok ? "OK" : "FAIL") + " | " + msg;
        HotspotCtl.log(c, "CMD", line);
        HotspotCtl.writeResult(c, cmd, ok, msg);
    }
}
