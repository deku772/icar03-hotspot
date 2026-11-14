package com.icar03.hotspot;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Canvas;
import android.graphics.Paint;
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
 * 精简界面（v0.8）：顶部热点图标 + 开/关按钮，下面才是状态与预设信息。
 * 视觉沿用 Icar03 仓库 UiKit.java 规范：
 *   left #EBF3F3F3 / card #4DA4A6BD / accent #FF5C66BF /
 *   body1 31.75sp / body2 27.25sp / caption2 22.75sp / corner 20dp。
 *
 * 说明：这里的 2 秒定时只用于刷新界面文字，不是控制热点的轮询；
 * 实际控制由 A11yService 的热点状态广播事件驱动。
 */
public class MainActivity extends Activity {

    private final Handler ui = new Handler();
    private boolean alive;

    private TextView statusValue;
    private TextView modeValue;
    private TextView ssidValue;
    private TextView passValue;
    private TextView btnOff;
    private TextView btnOn;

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

        refresh();
        ui.post(refreshLoop);
    }

    @Override
    protected void onResume() {
        super.onResume();
        alive = true;
        refresh();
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

    /* ---------------- 布局 ---------------- */

    private View buildRoot() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.HORIZONTAL);
        root.setLayoutParams(new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        root.addView(buildNav());

        ScrollView sv = new ScrollView(this);
        GradientDrawable bg = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0xF6FCFBFC, 0xF9FDFDFD, 0xFFFFFFFF});
        sv.setBackground(bg);
        sv.setLayoutParams(new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.MATCH_PARENT, 1f));

        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(48), dp(32), dp(48), dp(32));
        sv.addView(content, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        buildContent(content);
        root.addView(sv);
        return root;
    }

    private View buildNav() {
        LinearLayout nav = new LinearLayout(this);
        nav.setOrientation(LinearLayout.VERTICAL);
        nav.setBackgroundColor(0xEBF3F3F3);
        nav.setPadding(dp(36), dp(56), dp(24), dp(36));
        nav.setLayoutParams(new LinearLayout.LayoutParams(dp(345),
                ViewGroup.LayoutParams.MATCH_PARENT));

        TextView brand = text("iCar 03", 31.75f, 0xFF5C66BF, true);
        brand.setPadding(0, 0, 0, dp(8));
        nav.addView(brand);
        nav.addView(text("热点控制", 22.75f, 0x8F000000, false));

        TextView current = text("热点控制", 27.25f, 0xFF5C66BF, true);
        GradientDrawable sel = new GradientDrawable();
        sel.setCornerRadius(dp(20));
        sel.setColor(0x334DA4A6);
        current.setBackground(sel);
        current.setPadding(dp(24), dp(20), dp(24), dp(20));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(56);
        current.setLayoutParams(lp);
        nav.addView(current);

        TextView note = text("开启 / 关闭选择会被记住，\n下次上电自动保持。", 22.75f, 0x8F000000, false);
        note.setLineSpacing(dp(6), 1f);
        LinearLayout.LayoutParams np = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        np.topMargin = dp(40);
        note.setLayoutParams(np);
        nav.addView(note);
        return nav;
    }

    private void buildContent(LinearLayout c) {
        // 顶部：WiFi 热点图标 + 标题
        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams hp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        hp.bottomMargin = dp(20);
        head.setLayoutParams(hp);
        HotspotIcon icon = new HotspotIcon(this);
        head.addView(icon, new LinearLayout.LayoutParams(dp(88), dp(88)));
        TextView title = text("热点控制", 31.75f, 0xFF000000, true);
        title.setPadding(dp(20), 0, 0, 0);
        head.addView(title);
        c.addView(head);

        // 开 / 关按钮放在最上面，抬手就能点到
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(110));
        rp.bottomMargin = dp(20);
        row.setLayoutParams(rp);

        btnOff = button("关闭热点");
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

        btnOn = button("开启热点");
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

        // 状态卡：开关状态 + 记住的选择
        LinearLayout status = panel();
        status.addView(text("当前状态", 22.75f, 0x8F000000, false));
        statusValue = text("读取中…", 31.75f, 0xFF16A34A, true);
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sp.topMargin = dp(8);
        sp.bottomMargin = dp(6);
        statusValue.setLayoutParams(sp);
        status.addView(statusValue);
        modeValue = text("—", 22.75f, 0x8F000000, false);
        status.addView(modeValue);
        c.addView(status);

        // 预设卡：名称 / 密码明文，点行可修改
        LinearLayout preset = panel();
        preset.addView(text("预设信息（点击可修改 · 密码明文）", 22.75f, 0x8F000000, false));
        ssidValue = presetRow(preset, "名称", false);
        passValue = presetRow(preset, "密码", true);
        c.addView(preset);

        LinearLayout foot = new LinearLayout(this);
        foot.setOrientation(LinearLayout.HORIZONTAL);
        TextView reset = text("恢复系统默认", 22.75f, 0xFF5C66BF, false);
        reset.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                HotspotCtl.setMode(MainActivity.this, "none");
                toast("已恢复系统默认，不再记住选择");
                refresh();
            }
        });
        foot.addView(reset);
        TextView ver = text("v0.8 · 关闭全程静默", 22.75f, 0x8F000000, false);
        ver.setLayoutParams(new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        ver.setGravity(Gravity.RIGHT);
        foot.addView(ver);
        c.addView(foot);
    }

    /* ---------------- 控件 ---------------- */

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

    private TextView button(String s) {
        TextView b = text(s, 31.75f, 0xFFFFFFFF, true);
        b.setGravity(Gravity.CENTER);
        b.setBackground(cardBg(0xFF5C66BF));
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

    /* ---------------- 行为 ---------------- */

    private void refresh() {
        boolean on = HotspotCtl.isOn(this);
        statusValue.setText(on ? "已开启" : "已关闭");
        statusValue.setTextColor(on ? 0xFFCA8A04 : 0xFF16A34A);

        String mode = HotspotCtl.mode(this);
        modeValue.setText("已记住：" + ("off".equals(mode) ? "永久关闭（下次上电自动关）"
                : "on".equals(mode) ? "永久开启" : "不干预（系统默认）"));

        SharedPreferences p = getSharedPreferences(HotspotCtl.PREFS, Context.MODE_PRIVATE);
        // 密码明文展示，不做任何掩码 / 圆点
        ssidValue.setText(p.getString(HotspotCtl.KEY_SSID, HotspotCtl.DEFAULT_SSID));
        passValue.setText(p.getString(HotspotCtl.KEY_PASS, HotspotCtl.DEFAULT_PASS));

        btnOff.setBackground(cardBg("off".equals(mode) ? 0xFF5C66BF : 0x4DA4A6BD));
        btnOn.setBackground(cardBg("on".equals(mode) ? 0xFF5C66BF : 0x4DA4A6BD));
    }

    /** 点开启/关闭：记住选择（跨重启）+ 立即执行（关闭走静默通道，不弹界面）。 */
    private void choose(final String mode) {
        HotspotCtl.setMode(this, mode);
        try {
            startService(new Intent(this, GuardService.class));
        } catch (Throwable ignored) {
        }
        final boolean want = mode.equals("on");
        toast(want ? "正在开启热点…" : "正在静默关闭热点…");
        refresh();
        new Thread(new Runnable() {
            public void run() {
                final boolean ok = HotspotCtl.turn(MainActivity.this, want, true);
                ui.post(new Runnable() {
                    public void run() {
                        refresh();
                        toast(ok ? (want ? "热点已开启" : "热点已静默关闭")
                                : "操作未生效，详见日志");
                    }
                });
            }
        }, "icar03-ui-turn").start();
    }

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

    private void toast(final String s) {
        ui.post(new Runnable() {
            public void run() {
                Toast.makeText(MainActivity.this, s, Toast.LENGTH_SHORT).show();
            }
        });
    }
}
