package com.icar03.hotspot;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

/**
 * 三页侧栏界面（v1.7）：
 *   热点控制 —— 本次开关 / 上电策略 / Root 加固、预设名称密码
 *   语音唤醒 —— 停用/恢复腾讯语音引擎（com.tencent.supercar*）
 *   Root 权限 —— 开放/收紧厂商 telnetd 后门通道（127.0.0.1:23）
 *
 * 视觉沿用 Icar03 仓库 UiKit.java 规范：
 *   left #EBF3F3F3 / card #4DA4A6BD / accent #FF5C66BF /
 *   body1 31.75sp / body2 27.25sp / caption2 22.75sp / corner 20dp。
 *
 * 说明：2 秒定时只刷新热点页文字，不是控制轮询；语音/root 页的状态查询是
 * root 通道命令（几百毫秒），只在进入页面和点按钮时各跑一次，绝不轮询。
 */
public class MainActivity extends Activity {

    private static final String PAGE_HOTSPOT = "hotspot";
    private static final String PAGE_VOICE = "voice";
    private static final String PAGE_ROOT = "root";

    private final Handler ui = new Handler();
    private boolean alive;

    private String page = PAGE_HOTSPOT;
    private LinearLayout navHost;
    private LinearLayout contentHost;

    // 热点页
    private TextView statusValue;
    private TextView modeValue;
    private TextView ssidValue;
    private TextView passValue;
    private TextView btnOff;
    private TextView btnOn;
    private TextView btnOnceOff;
    private TextView btnOnceOn;
    private boolean hotspotBusy;
    private TextView btnRootDisable;
    private TextView rootDisableValue;

    // 语音页
    private TextView voiceValue;
    private TextView voiceDetail;
    private boolean voiceBusy;

    // root 页
    private TextView rootValue;
    private TextView rootDetail;
    private boolean rootBusy;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        alive = true;
        try {
            requestWindowFeature(android.view.Window.FEATURE_NO_TITLE);
        } catch (Throwable ignored) {
        }
        try {
            if (getActionBar() != null) {
                getActionBar().hide();
            }
        } catch (Throwable ignored) {
        }
        getWindow().setSoftInputMode(
                android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN);

        // 内置预设：iCar 03 / 123456789，只写一次，之后用户改过的值不会被覆盖
        HotspotCtl.ensurePreset(this);

        setContentView(buildRoot());
        View anchor = findViewById(android.R.id.content);
        anchor.setFocusable(true);
        anchor.setFocusableInTouchMode(true);
        anchor.requestFocus();

        setPage(PAGE_HOTSPOT);
    }

    @Override
    protected void onResume() {
        super.onResume();
        alive = true;
        refresh();
        ui.removeCallbacks(refreshLoop);
        ui.post(refreshLoop);
    }

    @Override
    protected void onDestroy() {
        alive = false;
        ui.removeCallbacks(refreshLoop);
        super.onDestroy();
    }

    /** 仅刷新界面文字，不涉及热点控制。 */
    private final Runnable refreshLoop = new Runnable() {
        public void run() {
            if (!alive) {
                return;
            }
            refresh();
            ui.postDelayed(this, 2000);
        }
    };

    /* ---------------- 布局骨架 ---------------- */

    private View buildRoot() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.HORIZONTAL);
        root.setLayoutParams(new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        navHost = new LinearLayout(this);
        navHost.setOrientation(LinearLayout.VERTICAL);
        navHost.setBackgroundColor(0xEBF3F3F3);
        navHost.setPadding(dp(36), dp(56), dp(24), dp(36));
        navHost.setLayoutParams(new LinearLayout.LayoutParams(dp(345),
                ViewGroup.LayoutParams.MATCH_PARENT));
        root.addView(navHost);

        ScrollView sv = new ScrollView(this);
        GradientDrawable bg = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0xF6FCFBFC, 0xF9FDFDFD, 0xFFFFFFFF});
        sv.setBackground(bg);
        sv.setLayoutParams(new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.MATCH_PARENT, 1f));

        contentHost = new LinearLayout(this);
        contentHost.setOrientation(LinearLayout.VERTICAL);
        contentHost.setPadding(dp(48), dp(32), dp(48), dp(32));
        sv.addView(contentHost, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        root.addView(sv);
        return root;
    }

    private void buildSidebar() {
        navHost.removeAllViews();

        TextView brand = text("iCar 03", 31.75f, 0xFF5C66BF, true);
        brand.setPadding(0, 0, 0, dp(8));
        navHost.addView(brand);
        navHost.addView(text("热点 · 语音 · Root", 22.75f, 0x8F000000, false));

        String[] keys = new String[]{PAGE_HOTSPOT, PAGE_VOICE, PAGE_ROOT};
        String[] labels = new String[]{"热点控制", "语音唤醒", "Root 权限"};
        for (int i = 0; i < keys.length; i++) {
            navHost.addView(navItem(keys[i], labels[i], i == 0));
        }

        TextView note = text("上电策略跨重启保持，\n本次操作仅当次有效。", 22.75f, 0x8F000000, false);
        note.setLineSpacing(dp(6), 1f);
        LinearLayout.LayoutParams np = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        np.topMargin = dp(40);
        note.setLayoutParams(np);
        navHost.addView(note);
    }

    private TextView navItem(final String key, String label, boolean first) {
        final boolean on = key.equals(page);
        TextView t = text(label, 27.25f, on ? 0xFF5C66BF : 0xCC000000, on);
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(20));
        bg.setColor(on ? 0x334DA4A6 : 0x00000000);
        t.setBackground(bg);
        t.setPadding(dp(24), dp(20), dp(24), dp(20));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = first ? dp(56) : dp(14);
        t.setLayoutParams(lp);
        t.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                if (!key.equals(page)) {
                    setPage(key);
                }
            }
        });
        return t;
    }

    private void setPage(String p) {
        page = p;
        // 换页时清空上一页的控件引用，避免后台回调写到已销毁的视图上
        statusValue = null;
        modeValue = null;
        ssidValue = null;
        passValue = null;
        btnOff = null;
        btnOn = null;
        btnOnceOff = null;
        btnOnceOn = null;
        btnRootDisable = null;
        rootDisableValue = null;
        voiceValue = null;
        voiceDetail = null;
        rootValue = null;
        rootDetail = null;

        buildSidebar();
        contentHost.removeAllViews();
        if (PAGE_VOICE.equals(p)) {
            buildVoicePage(contentHost);
        } else if (PAGE_ROOT.equals(p)) {
            buildRootPage(contentHost);
        } else {
            buildHotspotPage(contentHost);
        }
        refresh();
        if (PAGE_VOICE.equals(p)) {
            queryVoice();
        } else if (PAGE_ROOT.equals(p)) {
            queryRoot();
        }
    }

    /* ---------------- 热点页 ---------------- */

    private void buildHotspotPage(LinearLayout c) {
        c.addView(pageHead(new HotspotIcon(this), "热点控制"));

        TextView onceLabel = label("本次操作（暂停自动保持，下次上电恢复原策略）");
        onceLabel.setPadding(0, 0, 0, dp(10));
        c.addView(onceLabel);
        LinearLayout onceRow = new LinearLayout(this);
        onceRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams orp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(104));
        orp.bottomMargin = dp(16);
        onceRow.setLayoutParams(orp);

        btnOnceOff = button("本次关闭", 0x4DA4A6BD);
        LinearLayout.LayoutParams olp1 = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.MATCH_PARENT, 1f);
        olp1.rightMargin = dp(12);
        btnOnceOff.setLayoutParams(olp1);
        btnOnceOff.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                turnOnce(false);
            }
        });
        onceRow.addView(btnOnceOff);

        btnOnceOn = button("本次开启", 0x4DA4A6BD);
        LinearLayout.LayoutParams olp2 = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.MATCH_PARENT, 1f);
        olp2.leftMargin = dp(12);
        btnOnceOn.setLayoutParams(olp2);
        btnOnceOn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                turnOnce(true);
            }
        });
        onceRow.addView(btnOnceOn);
        c.addView(onceRow);

        TextView policyLabel = label("上电策略（持续自动保持；点选后立即恢复守护）");
        policyLabel.setPadding(0, 0, 0, dp(10));
        c.addView(policyLabel);
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(104));
        rp.bottomMargin = dp(20);
        row.setLayoutParams(rp);

        btnOff = button("永久关闭", 0xFF5C66BF);
        LinearLayout.LayoutParams lp1 = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.MATCH_PARENT, 1f);
        lp1.rightMargin = dp(12);
        btnOff.setLayoutParams(lp1);
        btnOff.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                choose("off");
            }
        });
        row.addView(btnOff);

        btnOn = button("永久开启", 0xFF5C66BF);
        LinearLayout.LayoutParams lp2 = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.MATCH_PARENT, 1f);
        lp2.leftMargin = dp(12);
        btnOn.setLayoutParams(lp2);
        btnOn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                choose("on");
            }
        });
        row.addView(btnOn);
        c.addView(row);

        LinearLayout status = panel();
        status.addView(label("当前状态"));
        statusValue = text("读取中…", 31.75f, 0xFF16A34A, true);
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sp.topMargin = dp(8);
        sp.bottomMargin = dp(6);
        statusValue.setLayoutParams(sp);
        status.addView(statusValue);
        modeValue = text("—", 22.75f, 0x8F000000, false);
        modeValue.setLineSpacing(dp(4), 1f);
        status.addView(modeValue);
        c.addView(status);

        LinearLayout preset = panel();
        preset.addView(label("预设信息（点击可修改 · 密码明文）"));
        ssidValue = presetRow(preset, "名称", false);
        passValue = presetRow(preset, "密码", true);
        c.addView(preset);

        TextView sysSettings = button("打开系统热点设置", 0xFF5C66BF);
        LinearLayout.LayoutParams ss = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(96));
        ss.bottomMargin = dp(18);
        sysSettings.setLayoutParams(ss);
        sysSettings.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                openSystemHotspotSettings();
            }
        });
        c.addView(sysSettings);

        LinearLayout foot = new LinearLayout(this);
        foot.setOrientation(LinearLayout.HORIZONTAL);
        TextView reset = text("恢复系统默认", 22.75f, 0xFF5C66BF, false);
        reset.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                if (hotspotBusy) {
                    return;
                }
                HotspotCtl.setMode(MainActivity.this, "none");
                stopService(new Intent(MainActivity.this, GuardService.class));
                toast("已恢复系统默认，不再自动保持热点状态");
                refresh();
            }
        });
        foot.addView(reset);
        TextView ver = text("v1.7 · 热点 + 语音 + root", 22.75f, 0x8F000000, false);
        ver.setLayoutParams(new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        ver.setGravity(Gravity.RIGHT);
        foot.addView(ver);
        c.addView(foot);
        setHotspotControlsEnabled(!hotspotBusy);
    }

    private void refresh() {
        if (PAGE_HOTSPOT.equals(page)) {
            refreshHotspot();
        }
    }

    private void refreshHotspot() {
        if (statusValue == null) {
            return;
        }
        boolean on = HotspotCtl.isOn(this);
        statusValue.setText(on ? "已开启" : "已关闭");
        statusValue.setTextColor(on ? 0xFFCA8A04 : 0xFF16A34A);

        String mode = HotspotCtl.mode(this);
        boolean manual = HotspotCtl.isManualOnce(this);
        String policy = "off".equals(mode) ? "永久关闭"
                : "on".equals(mode) ? "永久开启" : "系统默认（不干预）";
        modeValue.setText(manual
                ? "本次手动中：自动保持已暂停\n下次上电恢复：" + policy
                : "上电策略：" + policy + "（跨重启保持）");

        SharedPreferences p = getSharedPreferences(HotspotCtl.PREFS, Context.MODE_PRIVATE);
        // 密码明文展示，不做任何掩码 / 圆点
        if (ssidValue != null) {
            ssidValue.setText(p.getString(HotspotCtl.KEY_SSID, HotspotCtl.DEFAULT_SSID));
        }
        if (passValue != null) {
            passValue.setText(p.getString(HotspotCtl.KEY_PASS, HotspotCtl.DEFAULT_PASS));
        }
        if (btnOff != null) {
            btnOff.setBackground(cardBg(!manual && "off".equals(mode) ? 0xFF5C66BF : 0x4DA4A6BD));
        }
        if (btnOn != null) {
            btnOn.setBackground(cardBg(!manual && "on".equals(mode) ? 0xFF5C66BF : 0x4DA4A6BD));
        }
        if (btnOnceOff != null) {
            btnOnceOff.setBackground(cardBg(manual && !on ? 0xFF5C66BF : 0x4DA4A6BD));
        }
        if (btnOnceOn != null) {
            btnOnceOn.setBackground(cardBg(manual && on ? 0xFF5C66BF : 0x4DA4A6BD));
        }
        if (btnRootDisable != null) {
            boolean bootDisabled = RootCtl.isBootAutoStartDisabled(this);
            btnRootDisable.setText(bootDisabled ? "恢复开机自启" : "禁用开机自启");
            btnRootDisable.setBackground(cardBg(bootDisabled ? 0xFF5C66BF : 0x4DA4A6BD));
        }
        if (rootDisableValue != null) {
            boolean bootDisabled = RootCtl.isBootAutoStartDisabled(this);
            rootDisableValue.setText(bootDisabled
                    ? "已禁用开机自启：系统不会自动拉起热点（需 root 通道，重启保持）"
                    : "未禁用：开机后系统仍会自动开启热点（事件驱动兜底会关闭）");
        }
    }

    private void setHotspotControlsEnabled(boolean enabled) {
        TextView[] buttons = new TextView[]{btnOnceOff, btnOnceOn, btnOff, btnOn};
        for (int i = 0; i < buttons.length; i++) {
            if (buttons[i] != null) {
                buttons[i].setEnabled(enabled);
                buttons[i].setAlpha(enabled ? 1f : 0.55f);
            }
        }
    }

    /** 永久策略：结束本次手动，记住选择并立即执行。 */
    private void choose(final String mode) {
        if (hotspotBusy) {
            return;
        }
        HotspotCtl.setMode(this, mode);
        try {
            startService(new Intent(this, GuardService.class));
        } catch (Throwable ignored) {
        }
        performHotspotTurn(mode.equals("on"), false);
    }

    /** 本次操作：先暂停自动保持，再执行开关；KEY_MODE 保持不变。 */
    private void turnOnce(final boolean want) {
        if (hotspotBusy) {
            return;
        }
        HotspotCtl.prepareManualOnce(this);
        performHotspotTurn(want, true);
    }

    private void performHotspotTurn(final boolean want, final boolean once) {
        hotspotBusy = true;
        setHotspotControlsEnabled(false);
        toast((once ? "本次" : "正在") + (want ? "开启热点…" : "静默关闭热点…"));
        refresh();
        new Thread(new Runnable() {
            public void run() {
                final boolean ok = HotspotCtl.turn(MainActivity.this, want, true);
                ui.post(new Runnable() {
                    public void run() {
                        hotspotBusy = false;
                        setHotspotControlsEnabled(true);
                        refresh();
                        String result = ok ? (want ? "热点已开启" : "热点已静默关闭")
                                : "操作未生效，详见日志";
                        toast(ok && once ? result + "，仅本次有效" : result);
                    }
                });
            }
        }, once ? "icar03-ui-turn-once" : "icar03-ui-turn-policy").start();
    }

    /** Root 加固：切换开机自启热点的禁用状态。 */
    private void toggleRootBootDisable() {
        if (hotspotBusy) {
            return;
        }
        final boolean currentlyDisabled = RootCtl.isBootAutoStartDisabled(this);
        hotspotBusy = true;
        setHotspotControlsEnabled(false);
        toast(currentlyDisabled ? "正在恢复开机自启…" : "正在禁用开机自启…");
        refresh();
        new Thread(new Runnable() {
            public void run() {
                RootSh.Out o = currentlyDisabled
                        ? RootCtl.enableBootAutoStart()
                        : RootCtl.disableBootAutoStart();
                final boolean ok = o.linked && o.code == 0;
                if (ok) {
                    RootCtl.setBootAutoStartDisabled(MainActivity.this, !currentlyDisabled);
                }
                ui.post(new Runnable() {
                    public void run() {
                        hotspotBusy = false;
                        setHotspotControlsEnabled(true);
                        refresh();
                        if (ok) {
                            toast(currentlyDisabled ? "已恢复开机自启" : "已禁用开机自启，热点不再自动开启");
                        } else {
                            toast("操作失败：" + (o.linked ? "exit=" + o.code : "root 通道不通"));
                        }
                    }
                });
            }
        }, "icar03-root-boot").start();
    }

    /* ---------------- 语音页 ---------------- */

    private void buildVoicePage(LinearLayout c) {
        c.addView(pageHead(new MicIcon(this), "语音唤醒"));

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(110));
        rp.bottomMargin = dp(20);
        row.setLayoutParams(rp);

        TextView off = button("关闭语音", 0x4DA4A6BD);
        LinearLayout.LayoutParams lp1 = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.MATCH_PARENT, 1f);
        lp1.rightMargin = dp(12);
        off.setLayoutParams(lp1);
        off.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                setVoice(false);
            }
        });
        row.addView(off);

        TextView on = button("开启语音", 0xFF5C66BF);
        LinearLayout.LayoutParams lp2 = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.MATCH_PARENT, 1f);
        lp2.leftMargin = dp(12);
        on.setLayoutParams(lp2);
        on.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                setVoice(true);
            }
        });
        row.addView(on);
        c.addView(row);

        LinearLayout status = panel();
        status.addView(label("当前状态"));
        voiceValue = text("查询中…", 31.75f, 0xFFCA8A04, true);
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sp.topMargin = dp(8);
        sp.bottomMargin = dp(6);
        voiceValue.setLayoutParams(sp);
        status.addView(voiceValue);
        voiceDetail = text("—", 22.75f, 0x8F000000, false);
        status.addView(voiceDetail);
        c.addView(status);

        LinearLayout info = panel();
        info.addView(label("说明"));
        TextView t = text(
                "停用对象：com.tencent.supercar / com.tencent.supercaragent\n"
                        + "停用即刻生效并写入系统（enabled=3），重启后仍然停用。\n"
                        + "两个包都是 PERSISTENT，正在跑的进程杀不掉，内存要等下次上电"
                        + "才彻底释放（约 385 MB）。\n"
                        + "重新开启即时生效，无需重启。",
                22.75f, 0xCC000000, false);
        t.setLineSpacing(dp(8), 1f);
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tp.topMargin = dp(10);
        t.setLayoutParams(tp);
        info.addView(t);
        c.addView(info);
    }

    private void queryVoice() {
        final TextView v = voiceValue;
        final TextView d = voiceDetail;
        if (v == null) {
            return;
        }
        new Thread(new Runnable() {
            public void run() {
                final VoiceCtl.State st = VoiceCtl.status();
                ui.post(new Runnable() {
                    public void run() {
                        renderVoice(st, v, d, false);
                    }
                });
            }
        }, "icar03-voice-q").start();
    }

    private void renderVoice(VoiceCtl.State st, TextView v, TextView d, boolean toastIt) {
        if (v == null || v != voiceValue) {
            return;
        }
        if (!st.linked) {
            v.setText("查询失败");
            v.setTextColor(0xFFDC2626);
            d.setText("root 通道不通：127.0.0.1:23 连不上（可在 Root 权限页检查）");
            return;
        }
        v.setText(st.text());
        v.setTextColor(st.allDisabled() ? 0xFF16A34A : 0xFFCA8A04);
        d.setText(st.allDisabled()
                ? "已停用 · 引擎不再加载，重启车机后释放 ≈385 MB"
                : (st.noneDisabled() ? "语音引擎在运行 · 常驻 ≈453 MB"
                        : "有包没停干净，可再点一次关闭语音"));
        if (toastIt) {
            toast(st.allDisabled() ? "语音已停用（下次上电释放内存）"
                    : (st.noneDisabled() ? "语音已开启" : "部分生效，详见状态"));
        }
    }

    private void setVoice(final boolean enable) {
        if (voiceBusy || voiceValue == null) {
            return;
        }
        voiceBusy = true;
        voiceValue.setText(enable ? "正在开启…" : "正在停用…");
        voiceValue.setTextColor(0xFF5C66BF);
        toast(enable ? "正在恢复语音引擎…" : "正在停用语音引擎…");
        new Thread(new Runnable() {
            public void run() {
                RootSh.Out o = enable ? VoiceCtl.enable() : VoiceCtl.disable();
                final VoiceCtl.State st = VoiceCtl.status();
                ui.post(new Runnable() {
                    public void run() {
                        voiceBusy = false;
                        renderVoice(st, voiceValue, voiceDetail, true);
                        if (!o.linked) {
                            toast("root 通道不通，命令没发出去");
                        }
                    }
                });
            }
        }, "icar03-voice-set").start();
    }

    /* ---------------- Root 页 ---------------- */

    private void buildRootPage(LinearLayout c) {
        c.addView(pageHead(new KeyIcon(this), "Root 权限"));

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(110));
        rp.bottomMargin = dp(20);
        row.setLayoutParams(rp);

        TextView off = button("关闭 root", 0x4DA4A6BD);
        LinearLayout.LayoutParams lp1 = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.MATCH_PARENT, 1f);
        lp1.rightMargin = dp(12);
        off.setLayoutParams(lp1);
        off.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                setRoot(false);
            }
        });
        row.addView(off);

        TextView on = button("开启 root", 0xFF5C66BF);
        LinearLayout.LayoutParams lp2 = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.MATCH_PARENT, 1f);
        lp2.leftMargin = dp(12);
        on.setLayoutParams(lp2);
        on.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                setRoot(true);
            }
        });
        row.addView(on);
        c.addView(row);

        LinearLayout status = panel();
        status.addView(label("当前状态"));
        rootValue = text("查询中…", 31.75f, 0xFFCA8A04, true);
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sp.topMargin = dp(8);
        sp.bottomMargin = dp(6);
        rootValue.setLayoutParams(sp);
        status.addView(rootValue);
        rootDetail = text("—", 22.75f, 0x8F000000, false);
        status.addView(rootDetail);
        c.addView(status);

        LinearLayout info = panel();
        info.addView(label("说明"));
        TextView t = text(
                "root 通道来自厂商自带的 busybox telnetd（127.0.0.1:23，无认证、"
                        + "直接 root）。/vendor 与 /system 块层只读，删不掉这个服务，"
                        + "只能用防火墙决定谁能连。\n\n"
                        + "开启 root：本机所有程序都能连（adb shell 里的 "
                        + "/oemdata/xbin/su、PC 脚本）。\n"
                        + "关闭 root：只有本应用能连，其它应用与 adb 一律拒绝；"
                        + "本应用始终豁免，随时能改回来。\n\n"
                        + "局域网与蜂窝侧的 23 端口两档都封死（IPv4+IPv6）。"
                        + "规则不写盘，重启由本应用自动重放。",
                22.75f, 0xCC000000, false);
        t.setLineSpacing(dp(8), 1f);
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tp.topMargin = dp(10);
        t.setLayoutParams(tp);
        info.addView(t);

        TextView hint = text("提示：关闭 root 后若本应用被卸载，将无法再从 adb 取回 root，"
                + "需重启车机（规则不持久）。", 22.75f, 0xFFCA8A04, false);
        hint.setLineSpacing(dp(6), 1f);
        LinearLayout.LayoutParams hp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        hp.topMargin = dp(16);
        hint.setLayoutParams(hp);
        info.addView(hint);
        c.addView(info);
    }

    private void queryRoot() {
        final TextView v = rootValue;
        final TextView d = rootDetail;
        if (v == null) {
            return;
        }
        new Thread(new Runnable() {
            public void run() {
                final RootCtl.Status st = RootCtl.status();
                ui.post(new Runnable() {
                    public void run() {
                        renderRoot(st, v, d, false);
                    }
                });
            }
        }, "icar03-root-q").start();
    }

    private void renderRoot(RootCtl.Status st, TextView v, TextView d, boolean toastIt) {
        if (v == null || v != rootValue) {
            return;
        }
        if (!st.linked) {
            v.setText("通道不通");
            v.setTextColor(0xFFDC2626);
            d.setText("127.0.0.1:23 连不上：telnetd 未启动，或规则把本应用也挡了");
            return;
        }
        v.setText(st.locked ? "已关闭" : "已开启");
        v.setTextColor(st.locked ? 0xFF16A34A : 0xFFCA8A04);
        String ext = st.ext4 && st.ext6 ? "已封禁 IPv4+IPv6"
                : st.ext4 ? "仅封禁 IPv4（IPv6 未封）"
                : "未封禁！外部可直连 23";
        d.setText((st.locked ? "仅本应用可用" : "本机全开：adb / 其它应用都能连")
                + " · 外部：" + ext);
        if (toastIt) {
            toast(st.locked ? "root 通道已收紧，仅本应用可用" : "root 通道已开启，本机全开");
        }
    }

    private void setRoot(final boolean open) {
        if (rootBusy || rootValue == null) {
            return;
        }
        rootBusy = true;
        rootValue.setText(open ? "正在开启…" : "正在关闭…");
        rootValue.setTextColor(0xFF5C66BF);
        toast(open ? "正在开放 root 通道…" : "正在收紧 root 通道…");
        final String mode = open ? RootCtl.OPEN : RootCtl.LOCKED;
        new Thread(new Runnable() {
            public void run() {
                RootSh.Out o = RootCtl.apply(mode);
                final RootCtl.Status st = RootCtl.status();
                if (o.linked && st.linked && st.locked == !open) {
                    RootCtl.setState(MainActivity.this, mode);
                }
                ui.post(new Runnable() {
                    public void run() {
                        rootBusy = false;
                        renderRoot(st, rootValue, rootDetail, true);
                    }
                });
            }
        }, "icar03-root-set").start();
    }

    /* ---------------- 通用控件 ---------------- */

    private View pageHead(View icon, String title) {
        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams hp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        hp.bottomMargin = dp(20);
        head.setLayoutParams(hp);
        head.addView(icon, new LinearLayout.LayoutParams(dp(88), dp(88)));
        TextView t = text(title, 31.75f, 0xFF000000, true);
        t.setPadding(dp(20), 0, 0, 0);
        head.addView(t);
        return head;
    }

    private TextView text(String s, float sp, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTextColor(color);
        t.setIncludeFontPadding(false);
        if (bold) {
            t.setTypeface(Typeface.DEFAULT_BOLD);
        }
        return t;
    }

    private TextView label(String s) {
        return text(s, 22.75f, 0x8F000000, false);
    }

    private GradientDrawable cardBg(int color) {
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(dp(20));
        g.setColor(color);
        return g;
    }

    private int dp(float v) {
        return (int) (TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v,
                getResources().getDisplayMetrics()) + 0.5f);
    }

    /** 紧凑卡片：高度随内容，按钮置顶后状态与预设也能首屏显示。 */
    private LinearLayout panel() {
        LinearLayout p = new LinearLayout(this);
        p.setOrientation(LinearLayout.VERTICAL);
        p.setBackground(cardBg(0x4DA4A6BD));
        p.setPadding(dp(29), dp(20), dp(29), dp(20));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(18);
        p.setLayoutParams(lp);
        return p;
    }

    /** 卡内一行：标签 + 明文值，整行可点。 */
    private TextView presetRow(LinearLayout parent, String label, final boolean isPass) {
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(0, dp(14), 0, dp(6));
        r.addView(text(label, 22.75f, 0x8F000000, false),
                new LinearLayout.LayoutParams(dp(120), ViewGroup.LayoutParams.WRAP_CONTENT));
        TextView v = text("—", 27.25f, 0xFF000000, true);
        r.addView(v, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        r.setOnClickListener(new View.OnClickListener() {
            public void onClick(View view) {
                openEdit(isPass);
            }
        });
        parent.addView(r);
        return v;
    }

    private TextView button(String s, int color) {
        TextView b = text(s, 31.75f, 0xFFFFFFFF, true);
        b.setGravity(Gravity.CENTER);
        b.setBackground(cardBg(color));
        return b;
    }

    /** 自绘的 WiFi 热点图标：三条弧线 + 中心圆点，不依赖任何 drawable 资源。 */
    static final class HotspotIcon extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);

        HotspotIcon(Context c) {
            super(c);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float w = getWidth();
            float h = getHeight();
            float cx = w / 2f;
            float cy = h * 0.80f;
            p.setColor(0xFF5C66BF);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeCap(Paint.Cap.ROUND);
            p.setStrokeWidth(h * 0.075f);
            for (int i = 0; i < 3; i++) {
                float r = h * (0.18f + i * 0.22f);
                RectF oval = new RectF(cx - r, cy - r, cx + r, cy + r);
                canvas.drawArc(oval, 225f, 90f, false, p);
            }
            p.setStyle(Paint.Style.FILL);
            canvas.drawCircle(cx, cy, h * 0.075f, p);
        }
    }

    /** 自绘麦克风图标：胶囊 + 支架弧 + 底座横线。 */
    static final class MicIcon extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);

        MicIcon(Context c) {
            super(c);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float w = getWidth();
            float h = getHeight();
            float cx = w / 2f;
            p.setColor(0xFF5C66BF);
            p.setStyle(Paint.Style.FILL);
            float cw = w * 0.22f;
            float ch = h * 0.42f;
            RectF cap = new RectF(cx - cw / 2f, h * 0.10f, cx + cw / 2f, h * 0.10f + ch);
            canvas.drawRoundRect(cap, cw / 2f, cw / 2f, p);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeCap(Paint.Cap.ROUND);
            p.setStrokeWidth(h * 0.065f);
            float r = w * 0.26f;
            canvas.drawArc(new RectF(cx - r, h * 0.34f, cx + r, h * 0.34f + 2 * r),
                    0f, 180f, false, p);
            canvas.drawLine(cx, h * 0.86f, cx, h * 0.92f, p);
            canvas.drawLine(cx - w * 0.18f, h * 0.93f, cx + w * 0.18f, h * 0.93f, p);
        }
    }

    /** 自绘钥匙图标：圆环 + 齿柄，代表 root 通道。 */
    static final class KeyIcon extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);

        KeyIcon(Context c) {
            super(c);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float w = getWidth();
            float h = getHeight();
            p.setColor(0xFF5C66BF);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeCap(Paint.Cap.ROUND);
            p.setStrokeWidth(h * 0.08f);
            float r = w * 0.20f;
            canvas.drawCircle(w * 0.30f, h * 0.32f, r, p);
            Path path = new Path();
            path.moveTo(w * 0.42f, h * 0.46f);
            path.lineTo(w * 0.78f, h * 0.82f);
            canvas.drawPath(path, p);
            canvas.drawLine(w * 0.66f, h * 0.86f, w * 0.76f, h * 0.76f, p);
            canvas.drawLine(w * 0.78f, h * 0.72f, w * 0.86f, h * 0.80f, p);
        }
    }

    /* ---------------- 行为 ---------------- */

    /** 修改预设值：明文输入，保存后通过系统设置界面写入车机一次。 */
    private void openEdit(final boolean isPass) {
        SharedPreferences p = getSharedPreferences(HotspotCtl.PREFS, Context.MODE_PRIVATE);
        final String cur = p.getString(isPass ? HotspotCtl.KEY_PASS : HotspotCtl.KEY_SSID, "");
        final EditText ed = new EditText(this);
        ed.setText(cur);
        ed.setInputType(InputType.TYPE_CLASS_TEXT
                | InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD);
        ed.setSingleLine(true);
        ed.setSelectAllOnFocus(true);
        ed.setTextSize(TypedValue.COMPLEX_UNIT_SP, 27.25f);

        new AlertDialog.Builder(this)
                .setTitle(isPass ? "热点密码（明文）" : "热点名称")
                .setView(ed)
                .setNegativeButton("取消", null)
                .setPositiveButton("保存并写入车机", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int which) {
                        final String val = ed.getText().toString().trim();
                        if (val.length() == 0) {
                            toast("不能为空");
                            return;
                        }
                        if (isPass && val.length() < 8) {
                            toast("WPA2 密码至少 8 位");
                            return;
                        }
                        SharedPreferences q = getSharedPreferences(
                                HotspotCtl.PREFS, Context.MODE_PRIVATE);
                        String ssid = isPass
                                ? q.getString(HotspotCtl.KEY_SSID, HotspotCtl.DEFAULT_SSID) : val;
                        String pass = isPass
                                ? val : q.getString(HotspotCtl.KEY_PASS, HotspotCtl.DEFAULT_PASS);
                        HotspotCtl.setCredentials(MainActivity.this, ssid, pass);
                        boolean ok = A11yService.setCredentialsViaUi(MainActivity.this, ssid, pass);
                        refresh();
                        toast(ok ? "已保存，正在写入车机（会显示一次设置页）"
                                : "已保存到本机；无障碍未连接，未能写入车机");
                    }
                })
                .show();
    }

    /** 直连系统热点设置页；多个 action 逐个尝试，覆盖不同 ROM 的入口差异。 */
    private void openSystemHotspotSettings() {
        String[] actions = new String[]{
                "com.android.settings.WIFI_TETHER_SETTINGS",
                "android.settings.TETHER_SETTINGS"
        };
        android.content.pm.PackageManager pm = getPackageManager();
        for (int i = 0; i < actions.length; i++) {
            Intent in = new Intent(actions[i]).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            if (pm.resolveActivity(in, 0) != null) {
                try {
                    startActivity(in);
                    return;
                } catch (Throwable ignored) {
                }
            }
        }
        toast("本车机未找到系统热点设置入口");
    }

    private void toast(final String s) {
        ui.post(new Runnable() {
            public void run() {
                Toast.makeText(MainActivity.this, s, Toast.LENGTH_SHORT).show();
            }
        });
    }
}
