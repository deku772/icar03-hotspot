package com.icar03.hotspot;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Build;

import java.lang.reflect.Method;

/** 开机后拉起守护服务；系统约在开机 6 秒后才自动开热点，由守护持续巡检兜住。 */
public class BootReceiver extends BroadcastReceiver {

    @Override
    public void onReceive(Context c, Intent intent) {
        String action = intent == null ? "" : String.valueOf(intent.getAction());
        String mode = HotspotCtl.mode(c);
        HotspotCtl.log(c, "BOOT", "收到 " + action + "，守护模式 = " + mode);

        // iptables 规则不写盘，开机必须重放：外部封堵 + 用户选的 root 档位。
        // 这段和热点模式无关，独立线程跑，不能放在下面的 early-return 之后。
        final Context app = c.getApplicationContext();
        new Thread(new Runnable() {
            public void run() {
                RootCtl.applyWithRetry(app, 180000L);
            }
        }, "icar03-boot-root").start();

        if (mode.equals("none")) {
            return;
        }
        // 车机每次启动都会随机化热点名称/密码，开机后必须重写回预设值
        HotspotCtl.setForceCredentials(c, true);
        HotspotCtl.log(c, "BOOT", "已标记：开机后重新固定热点名称/密码");
        Intent s = new Intent(c, GuardService.class);
        boolean started = false;
        try {
            if (Build.VERSION.SDK_INT >= 26) {
                Method m = Context.class.getMethod("startForegroundService", Intent.class);
                m.invoke(c, s);
            } else {
                c.startService(s);
            }
            started = true;
        } catch (Throwable t) {
            HotspotCtl.log(c, "BOOT", "前台服务方式启动失败：" + HotspotCtl.brief(t));
            try {
                c.startService(s);
                started = true;
            } catch (Throwable t2) {
                HotspotCtl.log(c, "BOOT", "普通方式启动也失败：" + HotspotCtl.brief(t2));
            }
        }
        HotspotCtl.log(c, "BOOT", started
                ? "守护已启动，将持续把热点拉回目标状态"
                : "守护启动失败，请打开 APP 手动启用永久模式");
        // 开机阶段系统设置页/无障碍服务可能还没就绪，事件驱动第一次点击常失败：
        // 延迟 20 秒做一次自检补触发（只跑一次，不是轮询）。
        A11yService.scheduleBootCheck(c.getApplicationContext(), 20000);
    }
}
