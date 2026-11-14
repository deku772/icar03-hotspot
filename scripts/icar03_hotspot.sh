#!/usr/bin/env bash
# iCar 03 车机热点诊断 / 关闭 / 防开机自启工具（Git Bash 专用，勿用 PowerShell）
#
# 实测环境：S56_HQX，Android 9 (API 28)，无 root，cmd wifi 被拒。
# 因此关闭热点走「打开系统热点设置页 -> 自动定位开关 -> 点击」，不依赖 cmd wifi / root。
#
# 用法： ./icar03_hotspot.sh check
# 自定义车机地址： DEV=10.181.20.197:5555 ./icar03_hotspot.sh check
# 自定义 adb：     ADB=/path/to/adb ./icar03_hotspot.sh check

set -u
DEV="${DEV:-10.181.20.197:5555}"
ADB="${ADB:-adb}"
PKG="com.syncore.carlink"
RECEIVER="$PKG/.app.broadcastreceiver.CarLinkBroadcastReceiver"
CARLINK_MAIN="$PKG/.main.MainActivity"
TETHER_ACTION="com.android.settings.WIFI_TETHER_SETTINGS"

die()  { echo "[错误] $*" >&2; exit 1; }
line() { echo "------------------------------------------------------------"; }

find_adb() {
  if ! command -v "$ADB" >/dev/null 2>&1 && [ ! -x "$ADB" ]; then
    for p in \
      "/c/Program Files/Google/Platform-Tools/adb.exe" \
      "/c/Program Files (x86)/Android/android-sdk/platform-tools/adb.exe" \
      /c/Users/*/AppData/Local/Microsoft/WinGet/Packages/Google.PlatformTools_*/platform-tools/adb.exe
    do
      [ -x "$p" ] && { ADB="$p"; break; }
    done
  fi
  command -v "$ADB" >/dev/null 2>&1 || [ -x "$ADB" ] || \
    die "找不到 adb。请安装 Android SDK Platform-Tools，或用 ADB=/path/to/adb 指定。"
}

need_adb() {
  find_adb
  "$ADB" connect "$DEV" >/dev/null 2>&1
  st=$("$ADB" devices | awk -v d="$DEV" '$1==d && $2=="device" {print $1}')
  [ -n "$st" ] || die "车机未连接：请确认车机与电脑在同一网络、USB/网络调试已开启。当前目标 $DEV"
  echo "[设备] $st"
}

# 把整条命令当作一个字符串交给车机 shell（管道、引号都安全）
sh() { "$ADB" -s "$DEV" shell "$*"; }

ui_dump() {
  local out i
  for i in 1 2 3; do
    sh "uiautomator dump --compressed /sdcard/icar_ui.xml" >/dev/null 2>&1
    out=$(sh "cat /sdcard/icar_ui.xml")
    case "$out" in *"<hierarchy"*) printf '%s' "$out"; return 0;; esac
    sleep 1
  done
  return 1
}

# 从控件节点里取 bounds 中心点，回显 "x y"
center_of() {
  local node="$1" nums
  nums=$(printf '%s' "$node" | grep -o 'bounds="[^"]*"' | grep -o '[0-9]*' | tr '\n' ' ')
  set -- $nums
  [ "$#" -ge 4 ] || return 1
  echo "$(( ($1+$3)/2 )) $(( ($2+$4)/2 ))"
}

hotspot_on() {
  sh "dumpsys connectivity | grep -A4 'Tether state:'" | grep -q 'wlan1'
}

show_status() {
  if hotspot_on; then echo "[热点] 开启（wlan1 正在共享网络）"; else echo "[热点] 关闭"; fi
  sh "dumpsys wifi | sed -n '/Dump of SoftApManager/,/Dump of ClientModeManager/p'" | \
    grep -iE 'current StateMachine|mApInterfaceName|mApConfig.SSID' | head -5
  echo -n "[空闲自动关闭] soft_ap_timeout_enabled = "
  sh "settings get global soft_ap_timeout_enabled"
}

do_check() {
  need_adb
  line; echo "1) 系统信息"; line
  sh "getprop ro.product.model; getprop ro.build.version.release; getprop ro.build.version.sdk"
  line; echo "2) 热点状态"; line
  show_status
  line; echo "3) 相关安装包"; line
  sh "pm list packages | grep -iE 'carlink|miauto|chery.carsettings|shizuku'" | head -20
  line; echo "4) 开机广播接收器（前两个是系统热点与 CarLink 的嫌疑源）"; line
  sh "cmd package query-receivers --brief -a android.intent.action.BOOT_COMPLETED | grep -iE 'carlink|chery.carsettings'" | head -10
  line; echo "5) 系统热点设置页入口"; line
  sh "cmd package resolve-activity --brief -a $TETHER_ACTION" | tail -1
  line; echo "6) 最近的 tethering 事件（看开机后几秒谁拉起 wlan1）"; line
  sh "dumpsys connectivity | grep -iE 'CMD_TETHER_REQUESTED|SET master tether settings' | head -6"
  line; echo "诊断完毕。若热点为开启，执行 ./icar03_hotspot.sh off 一键关闭。"
}

# 打开 AOSP「WLAN 热点」设置页 —— 这就是 MiAuto「前往系统设置关闭车载热点」按钮做的事
do_settings() {
  need_adb
  sh "am start -a $TETHER_ACTION" >/dev/null 2>&1
  echo "已在车机屏幕打开「WLAN 热点」设置页。"
}

# 找到页面上的 switch_widget，按当前状态点击（on: 只在关时开；off: 只在开时关）
tap_switch() {
  local want="$1" ui node checked xy
  sh "am start -a $TETHER_ACTION" >/dev/null 2>&1
  sleep 1
  ui=$(ui_dump) || die "读不到车机界面（uiautomator 未就绪）"
  node=$(printf '%s' "$ui" | grep -o '<node[^>]*switch_widget[^>]*/>' | head -1)
  [ -n "$node" ] || die "没找到热点开关。请执行 settings 在车机屏幕上手动关闭。"
  checked=$(printf '%s' "$node" | grep -o 'checked="[^"]*"' | head -1)
  xy=$(center_of "$node") || die "无法解析开关坐标"
  case "$want:$checked" in
    off:*true*|on:*false*)
      sh "input tap $xy" >/dev/null
      sleep 2
      ;;
    off:*) echo "热点已经是关闭状态，无需操作。" ;;
    on:*)  echo "热点已经是开启状态，无需操作。" ;;
  esac
}

do_off() {
  need_adb
  tap_switch off
  echo ">> 复查："
  show_status
}

do_on() {
  need_adb
  tap_switch on
  echo ">> 复查："
  show_status
}

# 无 root 也能持久生效的兜底：系统自带「无客户端时自动关闭热点」
do_timeout_on() {
  need_adb
  sh "settings put global soft_ap_timeout_enabled 1" >/dev/null
  echo "已开启 soft_ap_timeout_enabled=1：热点在无设备连接时会被系统自动关掉。"
}
do_timeout_off() {
  need_adb
  sh "settings put global soft_ap_timeout_enabled 0" >/dev/null
  echo "已恢复 soft_ap_timeout_enabled=0。"
}

# 常驻守护：发现热点被拉起就关掉（Ctrl+C 退出；适合停车后挂在电脑上）
do_watch() {
  need_adb
  echo ">> 每 10 秒检查一次，热点一开就关。Ctrl+C 退出。"
  while true; do
    if hotspot_on; then
      echo "$(date '+%H:%M:%S') 检测到热点开启 -> 关闭"
      tap_switch off >/dev/null 2>&1
    else
      echo "$(date '+%H:%M:%S') 热点未开启"
    fi
    sleep 10
  done
}

# 呼出全屏版 CarLink 的隐藏设置面板（三连击连接码标题，间隔 < 550ms）
do_panel() {
  need_adb
  sh "am start -n $CARLINK_MAIN" >/dev/null
  sleep 2
  ui=$(ui_dump) || die "读不到车机界面"
  node=$(printf '%s' "$ui" | grep -o '<node[^>]*tv_pin_code_hint[^>]*/>' | head -1)
  [ -n "$node" ] || die "没找到 CarLink 首页的连接码标题（请先把 App 切到首页）"
  xy=$(center_of "$node") || die "无法解析坐标"
  sh "input tap $xy; sleep 0.2; input tap $xy; sleep 0.2; input tap $xy" >/dev/null
  echo "已三连击，隐藏设置面板应已弹出。"
  echo "请在车机屏幕上：取消勾选「开机自启」-> 保留「全屏显示」-> 点「确定」。"
  echo "面板里还有：显示模式 / 导航栏显示 / 投屏DPI / WIFI信道 等。"
}

# 可逆：禁用 CarLink 自身开机接收器（注意：实测不是系统热点的主因）
do_boot_off() {
  need_adb
  sh "pm disable --user 0 $RECEIVER"
  echo "已禁用 CarLink 开机接收器。恢复：./icar03_hotspot.sh boot-on"
}
do_boot_on() {
  need_adb
  sh "pm enable --user 0 $RECEIVER"
}

usage() {
  cat <<'EOF'
用法（在 Git Bash 里运行，不要用 PowerShell）：
  ./icar03_hotspot.sh check          诊断：热点状态、系统、接收器、设置页
  ./icar03_hotspot.sh off            一键关闭车机热点（自动定位开关并点击）
  ./icar03_hotspot.sh on             一键重新打开车机热点
  ./icar03_hotspot.sh settings       只在车机屏幕打开「WLAN 热点」设置页
  ./icar03_hotspot.sh panel          三连击呼出全屏版 CarLink 的隐藏设置面板
  ./icar03_hotspot.sh timeout-on     开启系统「空闲自动关闭热点」（持久、无需 root）
  ./icar03_hotspot.sh timeout-off    关闭上面的兜底
  ./icar03_hotspot.sh watch          常驻监测：热点一被拉起就关（Ctrl+C 退出）
  ./icar03_hotspot.sh boot-off       禁用 CarLink 自身开机接收器（可逆，非热点主因）
  ./icar03_hotspot.sh boot-on        恢复上面的接收器

实测结论：车机开机约 6 秒由系统拉起热点（SSID ee9826957a08），与 CarLink / MiAuto 无关；
CarLink 的「开机自启」本来就是关闭的。关掉热点后请熄火再上电复测是否复发，
若复发就用 timeout-on + watch，或在确认风险后单独禁用 com.chery.carsettings 的开机接收器。
EOF
}

case "${1:-help}" in
  check)        do_check ;;
  off)          do_off ;;
  on)           do_on ;;
  settings)     do_settings ;;
  panel)        do_panel ;;
  timeout-on)   do_timeout_on ;;
  timeout-off)  do_timeout_off ;;
  watch)        do_watch ;;
  boot-off)     do_boot_off ;;
  boot-on)      do_boot_on ;;
  status)       need_adb; show_status ;;
  *)            usage ;;
esac
