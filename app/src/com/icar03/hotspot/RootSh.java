package com.icar03.hotspot;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.util.Random;

/**
 * root 命令通道：直连厂商 busybox telnetd（127.0.0.1:23，无认证、root 身份）。
 *
 * 走的是和 /oemdata/xbin/su 完全相同的通路，但不需要 App 去 exec 二进制
 * （避免 untrusted_app 对 /oemdata 的 exec 权限不确定性），纯 Java Socket 完成。
 *
 * 协议：用两个不同的随机标记包住命令输出。telnetd 会把上行输入回显一遍，
 * 因此标记会出现 4 次（回显 2 次 + 输出 2 次）；取「最后一次出现」的位置正好
 * 落在输出区，天然跳过回显。IAC(0xff) 协商字节必须剥掉，否则标记串会被撕碎。
 */
final class RootSh {

    static final int PORT = 23;

    /** su 通道的 shell 环境里没有 PATH，必须显式给。 */
    static final String ENV =
            "export PATH=/system/bin:/vendor/bin:/oemdata/xbin\n";

    static final class Out {
        /** 通道是否连通（false = telnetd 没起来或被防火墙挡了） */
        final boolean linked;
        /** 命令退出码；-1 = 没拿到 */
        final int code;
        /** 过滤后的标准输出 */
        final String text;

        Out(boolean linked, int code, String text) {
            this.linked = linked;
            this.code = code;
            this.text = text == null ? "" : text;
        }

        boolean ok() {
            return linked && code == 0;
        }

        /** 从输出里取 key=value 的 value。 */
        String value(String key) {
            String[] lines = text.split("\n");
            for (int i = 0; i < lines.length; i++) {
                String s = lines[i].trim();
                if (s.startsWith(key + "=")) {
                    return s.substring(key.length() + 1).trim();
                }
            }
            return "";
        }

        String brief() {
            if (!linked) {
                return "root 通道不通（127.0.0.1:23 连不上）";
            }
            if (code == 0) {
                return "ok";
            }
            String t = text.trim();
            if (t.length() > 160) {
                t = t.substring(0, 160);
            }
            return "exit=" + code + (t.length() == 0 ? "" : " " + t);
        }
    }

    private RootSh() {
    }

    static Out run(String cmd) {
        // 8 秒是够的，但 pm 首次调用要拉起 app_process，实测能拖到 10 秒以上
        return run(cmd, 15000);
    }

    static Out run(String cmd, int timeoutMs) {
        if (cmd == null || cmd.trim().length() == 0) {
            return new Out(false, -1, "空命令");
        }
        Random r = new Random();
        String begin = "SUXB" + (100000 + r.nextInt(899999));
        String end = "SUXE" + (100000 + r.nextInt(899999));

        Socket s = new Socket();
        try {
            s.connect(new InetSocketAddress("127.0.0.1", PORT), 3000);
            s.setSoTimeout(1200);
            OutputStream os = s.getOutputStream();
            String pkt = ENV
                    + "echo " + begin + "\n"
                    + cmd + "\n"
                    + "echo RC=$?\n"
                    + "echo " + end + "\n"
                    + "exit\n";
            os.write(pkt.getBytes("UTF-8"));
            os.flush();

            InputStream in = s.getInputStream();
            ByteArrayOutputStream buf = new ByteArrayOutputStream();
            byte[] tmp = new byte[8192];
            long deadline = System.currentTimeMillis() + timeoutMs;
            while (System.currentTimeMillis() < deadline) {
                int n;
                try {
                    n = in.read(tmp);
                } catch (java.net.SocketTimeoutException te) {
                    // 空闲：若结束标记已经落地就收工，否则再等一轮
                    String partial = decode(buf.toByteArray());
                    if (partial.lastIndexOf(end) >= 0
                            && partial.lastIndexOf(end) > partial.lastIndexOf(begin)) {
                        break;
                    }
                    continue;
                } catch (Throwable tr) {
                    break;
                }
                if (n <= 0) {
                    break;
                }
                buf.write(tmp, 0, n);
            }
            return parse(decode(buf.toByteArray()), begin, end);
        } catch (Throwable t) {
            return new Out(false, -1, HotspotCtl.brief(t));
        } finally {
            try {
                s.close();
            } catch (Throwable ignored) {
            }
        }
    }

    private static Out parse(String all, String begin, String end) {
        int ib = all.lastIndexOf(begin);
        int ie = all.lastIndexOf(end);
        if (ib < 0 || ie <= ib) {
            // 没抓到闭环标记：命令大概把 shell 弄崩了，原样返回便于排查
            return new Out(true, -1, all.trim());
        }
        String body = all.substring(ib + begin.length(), ie);
        int code = -1;
        StringBuilder out = new StringBuilder();
        String[] lines = body.split("\n");
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i];
            String t = line.trim();
            if (t.startsWith("RC=")) {
                try {
                    code = Integer.parseInt(t.substring(3).trim());
                } catch (Throwable ignored) {
                }
                continue;
            }
            // 去掉 telnetd 的提示符 ":/ # "
            int bar = t.indexOf(":/ #");
            if (bar == 0) {
                t = t.substring(4).trim();
            }
            if (t.length() == 0) {
                continue;
            }
            out.append(t).append('\n');
        }
        return new Out(true, code, out.toString());
    }

    /** 剥掉 IAC 协商字节与 \r，还原成纯文本。 */
    private static String decode(byte[] raw) {
        int len = raw.length;
        StringBuilder sb = new StringBuilder(len);
        for (int i = 0; i < len; i++) {
            int c = raw[i] & 0xff;
            if (c == 0xff) {
                if (i + 1 < len) {
                    int t = raw[i + 1] & 0xff;
                    if (t == 0xfa) {                 // IAC SB ... IAC SE
                        int j = i + 2;
                        while (j + 1 < len
                                && !((raw[j] & 0xff) == 0xff && (raw[j + 1] & 0xff) == 0xf0)) {
                            j++;
                        }
                        i = j + 1;
                    } else if (t >= 0xfb && t <= 0xfe) {  // WILL/WONT/DO/DONT + option
                        i += 2;
                    } else {
                        i += 1;
                    }
                }
                continue;
            }
            if (c == '\r') {
                continue;
            }
            sb.append((char) c);
        }
        return sb.toString();
    }
}
