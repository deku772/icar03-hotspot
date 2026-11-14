package com.icar03.hotspot;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.text.InputType;
import android.text.method.ScrollingMovementMethod;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.lang.reflect.Method;

/**
 * 界面按 Icar03 仓库「模式 A」规范实现：
 * 见 UiKit.java / res/values/{colors,dimens,styles}.xml
 *  day: left #EBF3F3F3, card #4DA4A6BD, accent #FF5C66BF,
 *       body1 31.75sp / body2 27.25sp / caption2 22.75sp,
 *       card 143dp, infoRow 126dp, corner 20dp, seg 95dp
 */
public class MainActivity extends Activity {

    private final Handler ui = new Handler();
    private boolean alive;

    private TextView[] values = new TextView[5];
    private TextView reportView;
    private EditText ssidEdit;
    private EditText passEdit;
    private IcarSwitch carlinkSwitch;
    private LinearLayout segTrack;
    private TextView[] segCells = new TextView[3];
    private View focusAnchor;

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
        setContentView(buildRoot());
        // 阻止 EditText 在启动时抢焦点，避免 ScrollView 一上来就滚到中段
        if (focusAnchor != null) {
            focusAnchor.setFocusable(true);
            focusAnchor.setFocusableInTouchMode(true);
            focusAnchor.requestFocus();
        }
        getWindow().setSoftInputMode(
                android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN);
        reportView.setText(HotspotCtl.text());
        HotspotCtl.listener = new HotspotCtl.Listener() {
            public void onLog(final String line) {
                if (!alive) {
                    return;
                }
                ui.post(new Runnable() {
                    public void run() {
                        if (reportView != null) {
                            reportView.append(line + "\n");
                        }
                    }
                });
            }
        };
        restoreInputs();
        HotspotCtl.log(this, "APP", "iCar 03 热点控制 v0.3 启动（Icar03 模式 A 界面）");
        updateStatus();
        if (!HotspotCtl.mode(this).equals("none")) {
            startGuardService();
        }
        runTask("启动自动诊断", new Runnable() {
            public void run() {
                HotspotCtl.diagnose(MainActivity.this);
            }
        });
        ui.postDelayed(refreshLoop, 2000);
    }

    @Override
    protected void onDestroy() {
        alive = false;
        HotspotCtl.listener = null;
        ui.removeCallbacks(refreshLoop);
        super.onDestroy();
    }

    private final Runnable refreshLoop = new Runnable() {
        public void run() {
            if (!alive) {
                return;
            }
            updateStatus();
            ui.postDelayed(this, 2500);
        }
    };

    /* ================= 布局骨架 ================= */

    private View buildRoot() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.HORIZONTAL);
        GradientDrawable bg = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0xF6FCFBFC, 0xF9FDFDFD, 0xFFFFFFFF});
        root.setBackground(bg);

        root.addView(buildNav(), new LinearLayout.LayoutParams(dp(345),
                ViewGroup.LayoutParams.MATCH_PARENT));

        ScrollView sv = new ScrollView(this);
        sv.setFillViewport(true);
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(48), dp(44), dp(41), dp(48));
        focusAnchor = content;
        sv.addView(content, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        root.addView(sv, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.MATCH_PARENT, 1f));

        buildStatusSection(content);
        buildGuardSection(content);
        buildCredentialSection(content);
        buildDiagSection(content);
        return root;
    }

    private View buildNav() {
        LinearLayout nav = new LinearLayout(this);
        nav.setOrientation(LinearLayout.VERTICAL);
        nav.setBackgroundColor(0xEBF3F3F3);
        nav.setPadding(dp(29), dp(46), dp(29), dp(30));

        View bar = new View(this);
        GradientDrawable bd = new GradientDrawable();
        bd.setColor(0xFF5C66BF);
        bd.setCornerRadius(dp(3));
        bar.setBackground(bd);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(dp(8), dp(48));
        blp.bottomMargin = dp(22);
        nav.addView(bar, blp);

        TextView t = text("iCar 03", 31.75f, 0xFF000000, true);
        nav.addView(t);
        TextView st = text("热点控制", 22.75f, 0x8F000000, false);
        st.setPadding(0, dp(6), 0, dp(40));
        nav.addView(st);

        nav.addView(navItem("热点状态"));
        nav.addView(navItem("守护模式"));
        nav.addView(navItem("名称与密码"));
        nav.addView(navItem("诊断与反馈"));

        TextView tip = text("v0.3 · 开发诊断版\n所有操作写入日志文件\n可通过 ADB 广播命令触发",
                22.75f, 0xB2000000, false);
        tip.setLineSpacing(dp(6), 1f);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(60);
        nav.addView(tip, lp);
        return nav;
    }

    private View navItem(String s) {
        TextView v = text("·  " + s, 27.25f, 0xFF000000, false);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(95));
        v.setGravity(Gravity.CENTER_VERTICAL);
        v.setLayoutParams(lp);
        return v;
    }

    /* ================= 各分区 ================= */

    private void buildStatusSection(LinearLayout c) {
        c.addView(groupTitle("热点状态"));
        c.addView(groupDesc("反射读取被系统签名权限拦截，以下信息由无障碍服务从车机「WLAN 热点」页读回并本地缓存。"));
        values[0] = c.findViewById(addInfoRow(c, "当前状态", "读取中…"));
        values[1] = c.findViewById(addInfoRow(c, "热点名称", "—"));
        values[2] = c.findViewById(addInfoRow(c, "安全性", "—"));
        values[3] = c.findViewById(addInfoRow(c, "密码", "—"));
        values[4] = c.findViewById(addInfoRow(c, "控制通道", "—"));
        c.addView(actionCard("从系统读取热点信息", "读回名称 / 安全性 / 密码并自动预填输入框",
                new Runnable() {
                    public void run() {
                        boolean ok = A11yService.readInfo(MainActivity.this);
                        toast(ok ? "正在读取，约 3 秒后刷新" : "无障碍未连接，请点下方「① 启用无障碍」");
                    }
                }));
        c.addView(actionCard("① 启用无障碍（一键打开系统设置）",
                "在列表里找到「iCar03 热点控制」并打开；这是自动关热点的必要通道",
                new Runnable() {
                    public void run() {
                        try {
                            startActivity(new Intent(
                                    android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS)
                                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                            HotspotCtl.log(MainActivity.this, "UI", "已打开系统无障碍设置页");
                            toast("请勾选「iCar03 热点控制」后返回");
                        } catch (Throwable t) {
                            HotspotCtl.log(MainActivity.this, "UI",
                                    "打开无障碍设置失败：" + HotspotCtl.brief(t));
                        }
                    }
                }));
        c.addView(actionCard("② 显示 ADB 一键启用命令",
                "车机连电脑时可直接执行；同时把命令写进日志方便复制",
                new Runnable() {
                    public void run() {
                        String s = "adb shell settings put secure enabled_accessibility_services "
                                + "\"$(adb shell settings get secure enabled_accessibility_services)"
                                + ":com.icar03.hotspot/.A11yService\"";
                        HotspotCtl.log(MainActivity.this, "ADBCMD", s);
                        HotspotCtl.log(MainActivity.this, "ADBCMD",
                                "或直接用电脑上的 ./icar03_app.sh install");
                        toast("命令已写入日志区，可长按复制");
                    }
                }));
    }

    private void buildGuardSection(final LinearLayout c) {
        c.addView(groupTitle("守护模式"));
        c.addView(groupDesc("永久关闭 = 事件驱动：系统广播一通知热点开启就立刻关掉，"
                + "不定时轮询、不占资源；仅当无障碍未连接时才启用 30 秒兜底巡检。"));
        segTrack = segmented(new String[]{"跟随系统", "永久关闭", "永久开启"},
                segIndex(HotspotCtl.mode(this)), new Runnable[]{
                        new Runnable() {
                            public void run() {
                                setGuard("none");
                            }
                        },
                        new Runnable() {
                            public void run() {
                                setGuard("off");
                            }
                        },
                        new Runnable() {
                            public void run() {
                                setGuard("on");
                            }
                        }});
        c.addView(segTrack);

        carlinkSwitch = new IcarSwitch(this);
        c.addView(switchCard("打开 CarLink 时自动关闭热点",
                "检测到 com.syncore.carlink 进入前台，检查热点并在已开启时关闭",
                A11yService.carlinkEnabled(this), carlinkSwitch,
                new IcarSwitch.OnCheckedChangeListener() {
                    public void onCheckedChanged(boolean checked) {
                        getSharedPreferences(HotspotCtl.PREFS, Context.MODE_PRIVATE)
                                .edit().putBoolean(A11yService.KEY_CARLINK, checked).commit();
                        HotspotCtl.log(MainActivity.this, "MODE",
                                "CarLink 启动即关热点 = " + checked);
                    }
                }));

        c.addView(actionCard("立即关闭热点", "检测当前状态；反射不可用则自动点击系统开关",
                new Runnable() {
                    public void run() {
                        HotspotCtl.turn(MainActivity.this, false, false);
                    }
                }));
        c.addView(actionCard("立即开启热点", "按下方设定的名称与密码开启",
                new Runnable() {
                    public void run() {
                        HotspotCtl.turn(MainActivity.this, true, false);
                    }
                }));
    }

    private void buildCredentialSection(LinearLayout c) {
        c.addView(groupTitle("热点名称与密码"));
        c.addView(groupDesc("输入值保存在本机并自动预填。写入车机需通过系统设置界面（系统要求签名权限，反射不可用）。"));
        c.addView(inputLabel("热点名称（SSID）"));
        ssidEdit = inputCard("热点名称（SSID）", "例如 iCar03-AP");
        c.addView(ssidEdit);
        c.addView(inputLabel("热点密码（WPA2，至少 8 位）"));
        passEdit = inputCard("热点密码（WPA2，至少 8 位）", "留空表示不修改密码");
        c.addView(passEdit);
        c.addView(actionCard("保存到本机（预填）", "仅记住，不改动车机设置",
                new Runnable() {
                    public void run() {
                        HotspotCtl.setCredentials(MainActivity.this,
                                ssidEdit.getText().toString().trim(),
                                passEdit.getText().toString().trim());
                        toast("已记住名称与密码，下次启动自动预填");
                    }
                }));
        c.addView(actionCard("写入车机系统", "自动打开热点设置页并填入名称 / 密码",
                new Runnable() {
                    public void run() {
                        String s = ssidEdit.getText().toString().trim();
                        String p = passEdit.getText().toString().trim();
                        HotspotCtl.setCredentials(MainActivity.this, s, p);
                        boolean ok = A11yService.setCredentialsViaUi(MainActivity.this, s, p);
                        toast(ok ? "正在通过系统界面写入，约 4 秒后看日志" : "无障碍未连接");
                    }
                }));
    }

    private void buildDiagSection(LinearLayout c) {
        c.addView(groupTitle("诊断与反馈"));
        c.addView(actionCard("完整诊断", "权限 / API / 通道 / 当前状态，全部写入日志",
                new Runnable() {
                    public void run() {
                        HotspotCtl.diagnose(MainActivity.this);
                        A11yService.report(MainActivity.this);
                    }
                }));
        c.addView(actionCard("导出当前界面控件树", "替代车机上不稳定的 uiautomator dump",
                new Runnable() {
                    public void run() {
                        A11yService.dumpUi(MainActivity.this);
                    }
                }));
        c.addView(actionCard("打开系统热点设置页", "手动检查用",
                new Runnable() {
                    public void run() {
                        HotspotCtl.openTetherSettings(MainActivity.this);
                    }
                }));
        c.addView(actionCard("清空日志区", "同时显示日志文件路径",
                new Runnable() {
                    public void run() {
                        HotspotCtl.clearLog();
                        HotspotCtl.log(MainActivity.this, "LOG",
                                "日志文件 = " + HotspotCtl.logPath(MainActivity.this));
                    }
                }));

        reportView = new TextView(this);
        reportView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18);
        reportView.setTypeface(Typeface.MONOSPACE);
        reportView.setTextColor(0xFF000000);
        reportView.setBackgroundColor(0x4DA4A6BD);
        reportView.setPadding(dp(20), dp(18), dp(20), dp(18));
        reportView.setMovementMethod(new ScrollingMovementMethod());
        reportView.setTextIsSelectable(true);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(420));
        lp.topMargin = dp(20);
        GradientDrawable r = new GradientDrawable();
        r.setCornerRadius(dp(20));
        r.setColor(0x4DA4A6BD);
        reportView.setBackground(r);
        c.addView(reportView, lp);
    }

    /* ================= 规范控件 ================= */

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

    private GradientDrawable card() {
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(dp(20));
        g.setColor(0x4DA4A6BD);
        return g;
    }

    private int dp(float v) {
        return (int) (TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v,
                getResources().getDisplayMetrics()) + 0.5f);
    }

    private View groupTitle(String s) {
        TextView t = text(s, 27.25f, 0xFF000000, true);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(40);
        lp.bottomMargin = dp(20);
        t.setLayoutParams(lp);
        t.setId(View.generateViewId());
        return t;
    }

    private View groupDesc(String s) {
        TextView t = text(s, 22.75f, 0x8F000000, false);
        t.setLineSpacing(dp(5), 1f);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(20);
        t.setLayoutParams(lp);
        return t;
    }

    private int addInfoRow(LinearLayout parent, String label, String value) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setBackground(card());
        row.setPadding(dp(29), dp(16), dp(29), dp(16));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(126));
        lp.bottomMargin = dp(20);
        row.setLayoutParams(lp);

        TextView l = text(label, 22.75f, 0x8F000000, false);
        row.addView(l, new LinearLayout.LayoutParams(dp(220), ViewGroup.LayoutParams.WRAP_CONTENT));
        TextView v = text(value, 27.25f, 0xFF000000, false);
        row.addView(v, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        parent.addView(row);
        int id = View.generateViewId();
        v.setId(id);
        return id;
    }

    private View actionCard(String title, String desc, final Runnable onClick) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.HORIZONTAL);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setBackground(card());
        card.setPadding(dp(29), dp(20), dp(29), dp(20));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(143));
        lp.bottomMargin = dp(29);
        card.setLayoutParams(lp);

        View icon = new View(this);
        GradientDrawable bar = new GradientDrawable();
        bar.setCornerRadius(dp(3));
        bar.setColor(0xFF5C66BF);
        icon.setBackground(bar);
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(dp(8), dp(48));
        ilp.rightMargin = dp(24);
        card.addView(icon, ilp);

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.addView(text(title, 27.25f, 0xFF000000, false));
        col.addView(text(desc, 22.75f, 0x8F000000, false));
        card.addView(col, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView arrow = text("›", 31.75f, 0xFF5C66BF, false);
        card.addView(arrow);
        card.setClickable(true);
        card.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                runTask(title, onClick);
            }
        });
        return card;
    }

    private View switchCard(String title, String desc, boolean checked,
                            final IcarSwitch sw, final IcarSwitch.OnCheckedChangeListener ls) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.HORIZONTAL);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setBackground(card());
        card.setPadding(dp(29), dp(20), dp(29), dp(20));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(143));
        lp.bottomMargin = dp(29);
        card.setLayoutParams(lp);

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.addView(text(title, 27.25f, 0xFF000000, false));
        col.addView(text(desc, 22.75f, 0x8F000000, false));
        card.addView(col, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        sw.setChecked(checked);
        sw.setOnCheckedChangeListener(ls);
        card.addView(sw, new LinearLayout.LayoutParams(dp(73), dp(41)));
        card.setClickable(true);
        card.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                sw.toggle();
            }
        });
        return card;
    }

    private LinearLayout segmented(String[] labels, int selected, final Runnable[] onSelect) {
        LinearLayout track = new LinearLayout(this);
        track.setOrientation(LinearLayout.HORIZONTAL);
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(dp(20));
        g.setColor(0x4DA4A6BD);
        track.setBackground(g);
        int pad = dp(7);
        track.setPadding(pad, pad, pad, pad);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(95));
        lp.bottomMargin = dp(20);
        track.setLayoutParams(lp);

        for (int i = 0; i < labels.length; i++) {
            final int idx = i;
            final boolean on = (i == selected);
            final TextView cell = text(labels[i], 27.25f,
                    on ? 0xFFFFFFFF : 0xB2000000, on);
            cell.setGravity(Gravity.CENTER);
            cell.setSingleLine(true);
            if (on) {
                GradientDrawable b = new GradientDrawable();
                b.setCornerRadius(dp(14));
                b.setColor(0xFF5C66BF);
                cell.setBackground(b);
            }
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.MATCH_PARENT, 1f);
            if (i > 0) {
                clp.leftMargin = pad;
            }
            cell.setLayoutParams(clp);
            cell.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    if (onSelect != null && idx < onSelect.length && onSelect[idx] != null) {
                        onSelect[idx].run();
                    }
                    selectSegment(idx);
                }
            });
            segCells[i] = cell;
            track.addView(cell);
        }
        return track;
    }

    private void selectSegment(int idx) {
        for (int i = 0; i < segCells.length; i++) {
            TextView cell = segCells[i];
            if (cell == null) {
                continue;
            }
            boolean on = (i == idx);
            cell.setTextColor(on ? 0xFFFFFFFF : 0xB2000000);
            cell.setTypeface(on ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
            if (on) {
                GradientDrawable b = new GradientDrawable();
                b.setCornerRadius(dp(14));
                b.setColor(0xFF5C66BF);
                cell.setBackground(b);
            } else {
                cell.setBackgroundColor(0x00000000);
            }
        }
    }

    private View inputLabel(String s) {
        TextView t = text(s, 22.75f, 0x8F000000, false);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(8);
        t.setLayoutParams(lp);
        return t;
    }

    private EditText inputCard(String label, String hint) {
        EditText e = new EditText(this);
        e.setHint(hint);
        e.setSingleLine(true);
        e.setTextSize(TypedValue.COMPLEX_UNIT_SP, 27.25f);
        e.setTextColor(0xFF000000);
        e.setHintTextColor(0xB2000000);
        e.setPadding(dp(29), dp(16), dp(29), dp(16));
        e.setBackground(card());
        e.setInputType(InputType.TYPE_CLASS_TEXT);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(126));
        lp.bottomMargin = dp(20);
        e.setLayoutParams(lp);
        e.setContentDescription(label);
        return e;
    }

    /* ================= 状态与交互 ================= */

    private void updateStatus() {
        try {
            SharedPreferences p = getSharedPreferences(HotspotCtl.PREFS, Context.MODE_PRIVATE);
            boolean on = HotspotCtl.isOn(this);
            values[0].setText(on ? "已开启" : "已关闭");
            values[0].setTextColor(on ? 0xFFCA8A04 : 0xFF16A34A);
            values[1].setText(p.getString(HotspotCtl.KEY_INFO_SSID, "未读取"));
            values[2].setText(p.getString(HotspotCtl.KEY_INFO_SEC, "未读取"));
            values[3].setText(p.getString(HotspotCtl.KEY_INFO_PASS_MASK, "未读取"));
            values[4].setText(A11yService.active()
                    ? "无障碍已连接 · 事件驱动就绪"
                    : "未连接 → 点下方「① 启用无障碍」");
            values[4].setTextColor(A11yService.active() ? 0xFF16A34A : 0xFFDC2626);
        } catch (Throwable t) {
            HotspotCtl.log(this, "UI", "刷新状态失败：" + HotspotCtl.brief(t));
        }
    }

    private void restoreInputs() {
        SharedPreferences p = getSharedPreferences(HotspotCtl.PREFS, Context.MODE_PRIVATE);
        ssidEdit.setText(p.getString(HotspotCtl.KEY_SSID, ""));
        passEdit.setText(p.getString(HotspotCtl.KEY_PASS, ""));
    }

    private int segIndex(String mode) {
        if (mode.equals("off")) {
            return 1;
        }
        if (mode.equals("on")) {
            return 2;
        }
        return 0;
    }

    private void setGuard(final String mode) {
        HotspotCtl.setMode(this, mode);
        if (mode.equals("none")) {
            stopService(new Intent(this, GuardService.class));
            HotspotCtl.log(this, "MODE", "守护已停止，恢复系统默认");
            toast("已恢复系统默认");
            return;
        }
        startGuardService();
        HotspotCtl.log(this, "MODE", "守护模式 = " + (mode.equals("off") ? "永久关闭" : "永久开启"));
        toast("守护已启动，每 3 秒巡检");
        runTask("立即应用 " + mode, new Runnable() {
            public void run() {
                HotspotCtl.turn(MainActivity.this, mode.equals("on"), false);
            }
        });
    }

    private void startGuardService() {
        Intent i = new Intent(this, GuardService.class);
        try {
            if (android.os.Build.VERSION.SDK_INT >= 26) {
                Method m = Context.class.getMethod("startForegroundService", Intent.class);
                m.invoke(this, i);
            } else {
                startService(i);
            }
        } catch (Throwable t) {
            try {
                startService(i);
            } catch (Throwable t2) {
                HotspotCtl.log(this, "GUARD", "启动守护失败：" + HotspotCtl.brief(t2));
            }
        }
    }

    private void runTask(final String name, final Runnable task) {
        HotspotCtl.log(this, "UI", "点击：" + name);
        new Thread(new Runnable() {
            public void run() {
                try {
                    task.run();
                } catch (Throwable t) {
                    HotspotCtl.log(MainActivity.this, "UI", "任务异常：" + HotspotCtl.brief(t));
                }
                ui.post(new Runnable() {
                    public void run() {
                        updateStatus();
                    }
                });
            }
        }).start();
    }

    private void toast(final String s) {
        ui.post(new Runnable() {
            public void run() {
                Toast.makeText(MainActivity.this, s, Toast.LENGTH_LONG).show();
            }
        });
    }

    /* ================= 规范开关（IcarSwitch 等价实现） ================= */

    static final class IcarSwitch extends View {
        interface OnCheckedChangeListener {
            void onCheckedChanged(boolean checked);
        }

        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF r = new RectF();
        private boolean checked;
        private OnCheckedChangeListener ls;

        IcarSwitch(Context c) {
            super(c);
            setClickable(true);
            setOnClickListener(new OnClickListener() {
                public void onClick(View v) {
                    toggle();
                }
            });
        }

        boolean isChecked() {
            return checked;
        }

        void setChecked(boolean v) {
            checked = v;
            invalidate();
        }

        void setOnCheckedChangeListener(OnCheckedChangeListener l) {
            ls = l;
        }

        void toggle() {
            setChecked(!checked);
            if (ls != null) {
                ls.onCheckedChanged(checked);
            }
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float w = getWidth();
            float h = getHeight();
            float rad = h / 2f;
            p.setColor(checked ? 0xFF5C66BF : 0x33A5ABAF);
            r.set(0, 0, w, h);
            canvas.drawRoundRect(r, rad, rad, p);
            p.setColor(0xFFFFFFFF);
            float d = h - dp(8);
            float cx = checked ? w - rad : rad;
            canvas.drawCircle(cx, h / 2f, d / 2f, p);
        }

        private float dp(float v) {
            return TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v,
                    getResources().getDisplayMetrics());
        }
    }
}
