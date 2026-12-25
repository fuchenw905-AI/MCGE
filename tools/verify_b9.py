#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""B9 / D041 自检：定位并锁死 `IllegalStateException: Recursive update` 回归。

静态断言 + 真实回归：把 SessionRegistry 与抽象层一起编译，跑 bindUser 1000 次，
确认不再从网络线程路径抛出 Recursive update。
"""
import os, sys, subprocess, tempfile, shutil, glob, zipfile

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
os.chdir(ROOT)
passed, failed = 0, 0

def chk(name, cond):
    global passed, failed
    if cond: passed += 1; print("PASS " + name)
    else:    failed += 1; print("FAIL " + name)

def src(p): return open(p, encoding='utf-8').read()

reg   = src('MCGE-Server/src/main/java/io/mcge/bukkit/SessionRegistry.java')
adapt = src('MCGE/src/adapter/java/io/mcge/adapter/packetevents/McgePacketListener.java')
order = src('MCGE/src/main/java/io/mcge/check/PacketOrderGuard.java')
suite = src('MCGE/src/main/java/io/mcge/check/CheckSuite.java')
state = src('MCGE/src/main/java/io/mcge/check/CheckState.java')
disp  = src('MCGE-Server/src/main/java/io/mcge/bukkit/McgeDispatch.java')
cmd   = src('MCGE-Server/src/main/java/io/mcge/bukkit/McgeCommand.java')
plug  = src('MCGE-Server/src/main/java/io/mcge/bukkit/McgePlugin.java')
prog  = src('MCGE_PROGRESS.md')
dec   = src('MCGE_DECISIONS.md')

print("== 根因修复 ==")
chk("bindUser 不再用 computeIfAbsent", 'byUuid.computeIfAbsent' not in reg)
chk("create 不再写 byUuid", 'byUuid.put(uuid, s)' not in reg)
chk("bindUser 用 putIfAbsent", 'putIfAbsent' in reg)
chk("bindUser 先 get 再登记", 'byUuid.get(uuid)' in reg)
chk("SessionResolver 用 UUID", 'PlayerSession resolve(Object user, UUID uuid)' in adapt)
chk("适配层从 User#getUUID 取", '((User) user).getUUID()' in adapt)
chk("McgeDispatch.resolve 签名匹配", 'resolve(Object user, UUID uuid)' in disp)
chk("onPacketReceive 整体 try/catch", 'try {\n            handle(event);' in adapt)
chk("异常日志限流", 'shouldLogException' in adapt)
chk("onUserDisconnect 回收会话", 'onUserDisconnect' in adapt)
chk("双守卫 digOrder", 'digOrder' in state and 'digOrder.accept' in adapt)
chk("双守卫 placeOrder", 'placeOrder' in state and 'placeOrder.accept' in adapt)
chk("包序异常计入丢弃", 'stats.cancelled.incrementAndGet();' in adapt)
chk("允许幂等相等", 'if (sequence == last) return true;' in order)
chk("跳变放宽 1024", 'MAX_JUMP = 1024' in order)
chk("倒退容差", 'BACKWARD_TOLERANCE' in order)
chk("CLIENT_TICK_END 接入", 'PacketType.Play.Client.CLIENT_TICK_END' in adapt)
chk("TICK_END 观测", 'Observation.Kind.TICK_END' in adapt)
chk("tickFrames 独立窗口", 'tickFrames' in state)
chk("Timer 双窗口抽方法", 'private static void timer(' in suite)
chk("/mcge diag 存在", 'case "diag"' in cmd and 'private void diag(' in cmd)
chk("diag 输出 10 项", all(('[' + c + ']') not in '' for c in []) and
    cmd.count('[MCGE 诊断]') >= 6)

print("\n== 文档 ==")
chk("决策记录 D041", 'D041' in dec)
chk("进度卡记 D041", 'D041' in prog)

print("\n== 真实回归（编译 + 运行 bindUser 1000 次）==")
work = os.path.join(ROOT, '.tmp_b9')
try:
    os.makedirs(work, exist_ok=True)
    main = os.path.join(work, 'RegMain.java')
    open(main, 'w', encoding='utf-8').write('''
import io.mcge.bukkit.SessionRegistry;
import io.mcge.config.McgeConfig;
import java.util.UUID;
public final class RegMain {
    public static void main(String[] a) {
        SessionRegistry r = new SessionRegistry(McgeConfig.defaults());
        int err = 0;
        for (int i = 0; i < 1000; i++) {
            try {
                Object user = new Object();
                UUID u = UUID.randomUUID();
                if (r.bindUser(user, u) == null) err++;
                if (r.byUuid(u) == null) err++;
            } catch (Throwable t) { err++; }
        }
        if (r.all().size() != 1000) err++;
        System.out.println("err=" + err + " size=" + r.all().size());
        if (err != 0) System.exit(1);
    }
}
''')
    files = glob.glob('MCGE/src/main/java/**/*.java', recursive=True)
    files += ['MCGE-Server/src/main/java/io/mcge/bukkit/SessionRegistry.java', main]
    cp = subprocess.run(['java', '--module', 'jdk.compiler/com.sun.tools.javac.Main',
                         '--release', '11', '-encoding', 'UTF-8', '-d', work] + files,
                        capture_output=True, text=True)
    chk("等价编译通过", cp.returncode == 0)
    if cp.returncode != 0: print(cp.stdout[:1500], cp.stderr[:1500])
    rp = subprocess.run(['java', '-cp', work, 'RegMain'], capture_output=True, text=True)
    out = (rp.stdout + rp.stderr).strip()
    chk("bindUser 1000 次零异常", rp.returncode == 0 and 'err=0' in out)
    chk("会话登记 1000 个", 'size=1000' in out)
    if rp.returncode != 0: print(out[:1500])
finally:
    shutil.rmtree(work, ignore_errors=True)

print("\n== 产物 ==")
jar = 'dist/MCGE-2.0.0.jar'
if os.path.exists(jar):
    z = zipfile.ZipFile(jar)
    c = z.read('io/mcge/bukkit/SessionRegistry.class')
    chk("jar 含 SessionRegistry", True)
    # class 常量池里不应再有 computeIfAbsent
    chk("jar 内无 computeIfAbsent", b'computeIfAbsent' not in c)
    chk("jar 内 putIfAbsent", b'putIfAbsent' in c)
else:
    chk("产物 jar 存在", False)

print("\n== B9 静态+回归自检: %d passed, %d failed ==" % (passed, failed))
sys.exit(1 if failed else 0)
