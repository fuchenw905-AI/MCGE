#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""B8 交付完整性静态自检：检测覆盖、处罚链生产接入、世界层视线、包序防火墙、灰度默认。"""
import os, sys, zipfile, re

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
os.chdir(ROOT)
passed, failed = 0, 0

def chk(name, cond):
    global passed, failed
    if cond: passed += 1; print("PASS " + name)
    else:    failed += 1; print("FAIL " + name)

def src(p):
    return open(p, encoding='utf-8').read()

suite  = src('MCGE/src/main/java/io/mcge/check/CheckSuite.java')
state  = src('MCGE/src/main/java/io/mcge/check/CheckState.java')
obs    = src('MCGE/src/main/java/io/mcge/check/Observation.java')
order  = src('MCGE/src/main/java/io/mcge/check/PacketOrderGuard.java')
adapt  = src('MCGE/src/adapter/java/io/mcge/adapter/packetevents/McgePacketListener.java')
plugin = src('MCGE-Server/src/main/java/io/mcge/bukkit/McgePlugin.java')
disp   = src('MCGE-Server/src/main/java/io/mcge/bukkit/McgeDispatch.java')
cmd    = src('MCGE-Server/src/main/java/io/mcge/bukkit/McgeCommand.java')
render = src('MCGE/src/main/java/io/mcge/render/BanReasonRenderer.java')
chain  = src('MCGE/src/main/java/io/mcge/verdict/PunishmentChain.java')
cfg    = src('MCGE/src/main/resources/config.yml')
test   = src('MCGE/src/test/java/io/mcge/McgeCheckSelfTest.java')
entry  = src('MCGE/src/test/java/io/mcge/McgeSelfTest.java')
boot   = src('MCGE_BOOT.md')
dec    = src('MCGE_DECISIONS.md')
prog   = src('MCGE_PROGRESS.md')
batch  = src('MCGE_BATCHES.md')

print("== 检测覆盖 ==")
DISPLAY = ["Fly", "Speed", "NoFall", "Reach", "KillAura", "AC",
           "Timer", "Blink", "Scaffold", "FastBreak", "NoSlow", "Jesus"]
for d in DISPLAY:
    chk("CheckSuite 实装 " + d, ('"' + d + '"') in suite)
    chk("白名单含 " + d, ('"' + d + '"') in render)
chk("CheckSuite 按判决级别抑制", 'id + "|" + v.name()' in suite)
chk("VERIFIED 丢弃 SOFT 保留 HARD", 'verified && !escalated' in suite and 'Verdict.SOFT' in suite)
chk("ESCALATED 阈值收紧", '0.82' in suite)
chk("传送重置状态", 'TELEPORT' in suite and 'st.reset()' in suite)

print("\n== 处罚链生产接入 ==")
chk("McgeDispatch 实现 CheckSink", 'implements McgePacketListener.SessionResolver, CheckSink' in disp)
chk("applyFindings 调 chain.onVerdict", 'chain.onVerdict(' in disp)
chk("网络线程结论排主线程", 'Bukkit.getScheduler().runTask(plugin' in disp)
chk("renderer.note 被调用", 'renderer.note(s, f.checkId)' in disp)
chk("案件短码回写文案", 'chain.lastCase(' in disp)
chk("管理员广播", 'mcge.admin' in disp)
chk("处罚链 5 踢 3 轮封", 'kicksBeforeBan' in chain and 'bansPerKickWindow' in chain)
chk("三行 reason 含 20 秒截图", '离封禁不超20秒' in src('MCGE/src/main/java/io/mcge/config/McgeConfig.java'))
chk("灰度默认 D", re.search(r'stage:\s*D', cfg) is not None)
chk("可退回 A", 'gray A' in cmd or 'GrayStage.valueOf' in cmd)

print("\n== 世界层视线 / 协议防火墙 ==")
chk("穿墙攻击用 hasLineOfSight(Entity)", 'hasLineOfSight(e.getEntity())' in plugin)
chk("穿墙交互用 rayTraceBlocks", 'rayTraceBlocks(eye, dir, dist)' in plugin)
chk("D052 近身不判自遮挡", 'dist <= 3.0' in plugin)
chk("D052 相邻方块命中排除", '<= 1) return false' in plugin)
chk("D052 命中点须明显早于目标", 'dist - 1.0' in plugin)
chk("D052 顶头跑跳同步", 'headBlocked(' in plugin and 'isHeadBlocked()' in suite)
chk("D052 风弹冲量豁免", 'WIND_CHARGE' in plugin and 'impulseActive' in suite)
chk("D052 跳搭不报空中放置", '空中放置/s=' not in suite and 'PLACE_HARD = 18' in suite)
chk("Observation 带 blocked", 'public final boolean blocked' in obs)
chk("穿墙攻击 -> Reach HARD", '穿墙攻击' in suite)
chk("穿墙破坏 -> FastBreak", '穿墙破坏' in suite)
chk("穿墙放置 -> Scaffold", '穿墙放置' in suite)
chk("D053 空中再加速脉冲", 'airUpPulses' in suite and 'reaccel' in suite)
chk("D053 重力累计偏离", 'predictedFall' in suite and 'gravityGap' in suite)
chk("D053 正常跳跃仍豁免", 'jumpGraceTicks == 0' in suite)
chk("包序守卫纯数学", 'MAX_JUMP' in order and 'violations' in order)
chk("CheckState 按包型挂 digOrder/placeOrder", 'PacketOrderGuard digOrder' in state and 'PacketOrderGuard placeOrder' in state)
chk("适配层挖掘/放置处调用各自守卫", 'digOrder.accept(w.getSequence())' in adapt and 'placeOrder.accept(w.getSequence())' in adapt)
chk("包序异常进 status", 'orderCancelled' in adapt and 'orderCancelled' in cmd)
chk("熔断 5 秒窗口压制", 'BREAKER_HOLD_MS' in adapt and 'isActive(' in adapt)

print("\n== 自测与文档 ==")
chk("B7 自测纳入入口", 'McgeCheckSelfTest.runAll()' in entry)
chk("自测覆盖穿墙攻击", '穿墙攻击 -> Reach HARD' in test)
chk("自测覆盖包序守卫", 'PacketOrderGuard' in test)
chk("/mcge status 含结论计数", 'dispatch.findingsTotal()' in cmd)
chk("进度卡存在且写 B8", 'B8' in prog)
chk("BOOT 收录进度卡", 'MCGE_PROGRESS.md' in boot)
chk("批次表收录 B7", 'B7' in batch)
chk("决策记录 D038", 'D038' in dec)

print("\n== 产物 jar ==")
jar = 'dist/MCGE-2.0.0.jar'
if os.path.exists(jar):
    z = zipfile.ZipFile(jar); n = z.namelist()
    for k in ['io/mcge/check/CheckSuite.class', 'io/mcge/check/PacketOrderGuard.class',
              'io/mcge/adapter/packetevents/McgePacketListener.class',
              'io/mcge/bukkit/McgePlugin.class', 'plugin.yml', 'config.yml']:
        chk("jar 含 " + k, k in n)
    py = z.read('plugin.yml').decode()
    chk("jar depend 小写", 'depend: [packetevents]' in py)
    chk("jar 灰度默认 D", re.search(r'stage:\s*D', z.read('config.yml').decode()) is not None)
else:
    chk("产物 jar 存在", False)

print("\n== B8 静态自检: %d passed, %d failed ==" % (passed, failed))
sys.exit(1 if failed else 0)
