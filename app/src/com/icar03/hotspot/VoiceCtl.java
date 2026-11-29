package com.icar03.hotspot;

/**
 * 腾讯语音引擎开关（语音唤醒 / 语音助手）。
 *
 * 两个包都是 PERSISTENT：kill -9 会被 AMS 立刻拉起，进程名永远在，
 * 只有 pm disable-user 能让语音引擎不再加载（PSS 从 453 MB 掉到 68 MB）。
 * 状态由 PackageManager 持久化（enabled=3），重启后保持。
 *
 * 这两个命令需要 root（pm 内部走 IPackageManager.setApplicationEnabledSetting，
 * shell 用户只对部分包有权限），因此统一经 RootSh 通道执行。
 */
final class VoiceCtl {

    static final String[] PKGS = new String[]{
            "com.tencent.supercar",
            "com.tencent.supercaragent"
    };

    private VoiceCtl() {
    }

    /** 停用：先 disable 再 force-stop，避免引擎在切换瞬间重新拉起。 */
    static RootSh.Out disable() {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < PKGS.length; i++) {
            sb.append("pm disable-user --user 0 ").append(PKGS[i]).append('\n');
        }
        for (int i = 0; i < PKGS.length; i++) {
            sb.append("am force-stop --user 0 ").append(PKGS[i]).append('\n');
        }
        return RootSh.run(sb.toString(), 30000);
    }

    /** 恢复：enable 后引擎在下次被绑定时加载，无需重启。 */
    static RootSh.Out enable() {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < PKGS.length; i++) {
            sb.append("pm enable ").append(PKGS[i]).append('\n');
        }
        return RootSh.run(sb.toString(), 30000);
    }

    static final class State {
        boolean linked;
        /** 被停用的腾讯语音包数量（0 = 语音在工作，2 = 已全停） */
        int disabled;
        String raw = "";

        boolean allDisabled() {
            return linked && disabled >= 2;
        }

        boolean noneDisabled() {
            return linked && disabled == 0;
        }

        String text() {
            if (!linked) {
                return "查询失败";
            }
            if (disabled >= 2) {
                return "已停用";
            }
            if (disabled == 0) {
                return "已启用";
            }
            return "部分停用（" + disabled + "/2）";
        }
    }

    static State status() {
        State st = new State();
        RootSh.Out o = RootSh.run("pm list packages -d\n", 30000);
        st.linked = o.linked;
        st.raw = o.text;
        int n = 0;
        String[] lines = o.text.split("\n");
        for (int i = 0; i < lines.length; i++) {
            String s = lines[i].trim();
            if (!s.startsWith("package:")) {
                continue;
            }
            String pkg = s.substring(8).trim();
            for (int k = 0; k < PKGS.length; k++) {
                if (PKGS[k].equals(pkg)) {
                    n++;
                }
            }
        }
        st.disabled = o.linked ? n : -1;
        return st;
    }
}
