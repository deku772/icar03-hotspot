#!/usr/bin/env bash
# iCar 03 热点控制 APP —— 车机侧操作助手
# 仅使用 Git Bash；所有 adb 命令都在同一条 shell 内完成，避免连接被回收。
# 用法: ./icar03_app.sh <命令> [参数...]

set -u
DEV="${DEV:-10.181.20.197:5555}"
ADB_DEFAULT="/c/Users/23725/AppData/Local/Microsoft/WinGet/Packages/Google.PlatformTools_Microsoft.Winget.Source_8wekyb3d8bbwe/platform-tools/adb.exe"
ADB="${ADB:-$ADB_DEFAULT}"
APK="${APK:-C:/Users/23725/WorkBuddy/icar03/hotspot-app/iCar03-HotspotControl-v0.9.apk}"
PKG="com.icar03.hotspot"
COMP="$PKG/.CmdReceiver"
A11Y="$PKG/.A11yService"
BACKUP="C:/Users/23725/WorkBuddy/icar03/a11y_backup.txt"
LOGDIR="/sdcard/Android/data/$PKG/files"

if [ ! -x "$ADB" ]; then echo "找不到 adb：$ADB"; exit 1; fi
export MSYS_NO_PATHCONV=1
"$ADB" connect "$DEV" >/dev/null 2>&1
s() { "$ADB" -s "$DEV" shell "$@" 2>&1; }

current_a11y() { s settings get secure enabled_accessibility_services | tr -d '\r\n'; }
cmd() { s "am broadcast -n $COMP -a $PKG.CMD --es cmd $1 ${2:-}" | head -2; }

case "${1:-help}" in

  install)
    echo "=== 安装 $APK ==="
    "$ADB" -s "$DEV" install -r "$APK" 2>&1 | tail -3
    echo "=== 重新绑定无障碍 ==="
    OLD="$(current_a11y)"
    echo "$OLD" > "$BACKUP"
    BASE="$(echo "$OLD" | sed "s|:$A11Y||g")"
    s "settings put secure enabled_accessibility_services '$BASE'" >/dev/null 2>&1
    sleep 1
    s "settings put secure enabled_accessibility_services '$BASE:$A11Y'" >/dev/null 2>&1
    s "settings put secure accessibility_enabled 1" >/dev/null 2>&1
    sleep 3
    s "appops set $PKG WRITE_SETTINGS allow" >/dev/null 2>&1
    echo "已授予 WRITE_SETTINGS AppOp（静默开关热点的前提）"
    s "am start -n $PKG/.MainActivity" | head -2
    cmd a11y >/dev/null
    echo "=== 完成。用 ./icar03_app.sh log 看结果 ==="
    ;;

  grant)
    s "appops set $PKG WRITE_SETTINGS allow" >/dev/null 2>&1
    echo "WRITE_SETTINGS AppOp：$(s "appops get $PKG WRITE_SETTINGS")"
    echo "（静默开关热点的前提；重装 APP 后需重新执行）"
    ;;

  a11y-on)
    OLD="$(current_a11y)"; echo "$OLD" > "$BACKUP"
    BASE="$(echo "$OLD" | sed "s|:$A11Y||g")"
    s "settings put secure enabled_accessibility_services '$BASE:$A11Y'" >/dev/null 2>&1
    s "settings put secure accessibility_enabled 1" >/dev/null 2>&1
    sleep 2
    cmd a11y
    ;;

  a11y-off)
    OLD="$(current_a11y)"
    BASE="$(echo "$OLD" | sed "s|:$A11Y||g")"
    s "settings put secure enabled_accessibility_services '$BASE'" >/dev/null 2>&1
    echo "已移除 $A11Y"
    if [ -f "$BACKUP" ]; then echo "最初备份：$(cat "$BACKUP")"; fi
    ;;

  off|on|once-off|once-on|status|diag|a11y|read|dump|guard-off|guard-on|guard-none|root-boot-disable|root-boot-enable|carlink-on|carlink-off|clear|probe|silent-on|silent-off)
    cmd "$1"
    ;;

  setui)
    # ./icar03_app.sh setui "iCar03-AP" "12345678"
    SSID="${2:-}"; PASS="${3:-}"
    if [ -z "$SSID" ]; then echo "用法: $0 setui <名称> <密码>"; exit 1; fi
    s "am broadcast -n $COMP -a $PKG.CMD --es cmd setui --es ssid '$SSID' --es pass '$PASS'" | head -2
    ;;

  set)
    SSID="${2:-}"; PASS="${3:-}"
    s "am broadcast -n $COMP -a $PKG.CMD --es cmd set --es ssid '$SSID' --es pass '$PASS'" | head -2
    ;;

  log)
    N="${2:-40}"
    echo "=== 最近 $N 行日志 ==="
    s "tail -$N $LOGDIR/hotspot_log.txt"
    ;;

  grep)
    K="${2:-CARLINK}"
    echo "=== 含 [$K] 的日志 ==="
    s "grep -F '$K' $LOGDIR/hotspot_log.txt" | tail -40
    ;;

  result)
    echo "=== 最后一次操作结果 ==="
    s "cat $LOGDIR/last_result.txt"
    ;;

  sysstate)
    echo "=== 热点开关（系统侧） ==="
    s "dumpsys wifi | grep -iE 'current StateMachine mode|mApInterfaceName'" | head -4
    s "dumpsys connectivity | grep -A3 'Tether state:'" | head -4
    ;;

  shot)
    OUT="${2:-C:/Users/23725/WorkBuddy/icar03/car-rom/screen.png}"
    s "screencap -p /sdcard/_icar03_screen.png" >/dev/null
    "$ADB" -s "$DEV" pull /sdcard/_icar03_screen.png "$OUT" 2>&1 | tail -1
    echo "截图: $OUT"
    ;;

  carlink-test)
    echo "=== 启动 CarLink，验证自动关热点 ==="
    s "am start -n com.syncore.carlink/.main.MainActivity" | head -2
    sleep 9
    "$0" result
    "$0" grep CARLINK
    "$0" sysstate
    ;;

  help|*)
    cat <<'EOF'
iCar 03 热点控制助手（Git Bash）

  ./icar03_app.sh install              安装/升级 APK、重绑无障碍、授予 WRITE_SETTINGS
  ./icar03_app.sh grant                 单独重新授予 WRITE_SETTINGS AppOp（静默前提）
  ./icar03_app.sh probe                 探测静默通道是否可用
  ./icar03_app.sh a11y-on / a11y-off   启用 / 移除无障碍服务（保留原有服务）
  ./icar03_app.sh off | on             关闭 / 开启热点（不暂停已有守护策略）
  ./icar03_app.sh once-off | once-on   仅本次关闭 / 开启，下次上电恢复原策略
  ./icar03_app.sh root-boot-disable     Root 禁用开机自启热点（pm disable-user）
  ./icar03_app.sh root-boot-enable      Root 恢复开机自启热点
  ./icar03_app.sh status | diag        状态 / 完整诊断
  ./icar03_app.sh read                 从系统热点页读回名称/安全性/密码并预填
  ./icar03_app.sh setui "名称" "密码"  通过系统界面写入名称和密码
  ./icar03_app.sh guard-off            永久关闭（事件驱动：系统一开热点就立刻关，零轮询）
  ./icar03_app.sh guard-on             永久开启
  ./icar03_app.sh guard-none           恢复系统默认
  ./icar03_app.sh carlink-on | -off    打开 CarLink 时自动关热点 开/关
  ./icar03_app.sh carlink-test         启动 CarLink 并验证自动关热点
  ./icar03_app.sh log [行数]           看日志
  ./icar03_app.sh grep [关键字]        过滤日志（如 A11Y / READ / SETUI / NODE）
  ./icar03_app.sh result               最后一次操作的成功/失败
  ./icar03_app.sh sysstate             系统侧热点真实状态
  ./icar03_app.sh shot [输出路径]      车机截图
  ./icar03_app.sh dump                 导出当前界面控件树到日志
EOF
    ;;
esac
