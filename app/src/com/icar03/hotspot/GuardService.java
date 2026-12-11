package com.icar03.hotspot;

import android.app.Notification;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.wifi.WifiConfiguration;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;

import java.lang.reflect.Method;

/** 常驻守护：每 3 秒把热点状态拉回用户设定的目标。 */
public class GuardService extends Service {

    private HandlerThread worker;
    private Handler handler;
    private volatile boolean running;
    private int ticks;

    private final Runnable tick = new Runnable() {
        public void run() {
            if (!running) {
                return;
            }
            try {
                check();
            } catch (Throwable t) {
                HotspotCtl.log(GuardService.this, "GUARD", "巡检异常：" + HotspotCtl.brief(t));
            }
            handler.postDelayed(this, 30000);
        }
    };

    @Override
    public void onCreate() {
        super.onCreate();
        // 巡检放在独立线程：turn() 会同步等待兜底结果，不能阻塞主线程
        worker = new HandlerThread("icar03-guard");
        worker.start();
        handler = new Handler(worker.getLooper());
        foregroundNotify();
        running = true;
        HotspotCtl.log(this, "GUARD", "服务启动，目标模式 = " + HotspotCtl.mode(this)
                + "，本次手动 = " + HotspotCtl.isManualOnce(this));
        handler.post(tick);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (!running) {
            running = true;
            handler.post(tick);
        }
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        running = false;
        if (handler != null) {
            handler.removeCallbacks(tick);
        }
        if (worker != null) {
            worker.quit();
        }
        HotspotCtl.log(this, "GUARD", "服务停止");
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    private void check() {
        if (HotspotCtl.isManualOnce(this)) {
            HotspotCtl.log(this, "GUARD", "本次手动生效中，暂停自动保持并退出；下次上电恢复原策略");
            stopSelf();
            return;
        }
        String mode = HotspotCtl.mode(this);
        if (mode.equals("none")) {
            HotspotCtl.log(this, "GUARD", "模式已关闭，服务自行退出");
            stopSelf();
            return;
        }
        boolean on = HotspotCtl.isOn(this);
        boolean want = mode.equals("on");
        if (want && HotspotCtl.hasForceCredentials(this)) {
            HotspotCtl.log(this, "GUARD", "检测到开机重置标记 → 重新固定名称/密码并拉起热点");
            boolean ok = HotspotCtl.turn(this, true, true);
            HotspotCtl.log(this, "GUARD", "开机固定结果 = " + (ok ? "[OK]" : "[FAIL] 详见日志"));
            return;
        }
        // 无障碍已连接时由系统广播事件驱动；但只有「状态确实达标」才退出。
        // 开机瞬间点击失败时不能提前退出，否则会像 v0.4 那样彻底漏掉。
        if (A11yService.active()) {
            if (on == want) {
                HotspotCtl.log(this, "GUARD", "事件驱动已接管且状态符合目标 → 巡检服务自行退出，零轮询");
                stopSelf();
            } else {
                HotspotCtl.log(this, "GUARD", "事件驱动已接管但状态仍不符目标（热点="
                        + (on ? "开" : "关") + " 目标=" + (want ? "开" : "关")
                        + "）→ 补触发纠正链，巡检暂不退出");
                A11yService.scheduleBootCheck(getApplicationContext(), 0);
            }
            return;
        }
        ticks++;

        if (on != want) {
            HotspotCtl.log(this, "GUARD", "热点=" + (on ? "开" : "关")
                    + " 目标=" + (want ? "开" : "关") + " → 执行纠正");
            boolean ok = HotspotCtl.turn(this, want, true);
            HotspotCtl.log(this, "GUARD", "纠正结果 = " + (ok ? "[OK] 成功" : "[FAIL] 失败（详见诊断）"));
        } else if (ticks % 20 == 0) {
            HotspotCtl.log(this, "GUARD", "巡检正常：热点=" + (on ? "开" : "关") + "，与目标一致");
        }

    }

    private void foregroundNotify() {
        try {
            Notification.Builder b = new Notification.Builder(this);
            if (Build.VERSION.SDK_INT >= 26) {
                try {
                    Class<?> chCls = Class.forName("android.app.NotificationChannel");
                    Object ch = chCls.getConstructor(String.class, CharSequence.class, int.class)
                            .newInstance("icar03_hs", "热点守护", Integer.valueOf(2));
                    Object nm = getSystemService(Context.NOTIFICATION_SERVICE);
                    Method create = nm.getClass().getMethod("createNotificationChannel", chCls);
                    create.invoke(nm, ch);
                    Method setCh = Notification.Builder.class.getMethod("setChannelId", String.class);
                    setCh.invoke(b, "icar03_hs");
                } catch (Throwable t) {
                    HotspotCtl.log(this, "GUARD", "通知渠道创建失败：" + HotspotCtl.brief(t));
                }
            }
            b.setContentTitle("iCar03 热点守护");
            b.setContentText("正在维持热点目标状态");
            b.setSmallIcon(android.R.drawable.stat_sys_warning);
            startForeground(1, b.build());
        } catch (Throwable t) {
            HotspotCtl.log(this, "GUARD", "前台通知失败：" + HotspotCtl.brief(t));
        }
    }
}
