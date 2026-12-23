# MCGE_API_DRAFT · 第一版接口草图（信誉层 + L0）

> 批次 B1 产物。对应 D016。
> 原则：**抽象层不出现 PacketEvents 具体类**，PE 只活在适配层（`adapter` 包）。
> 因此本页 Java 签名是零外部依赖的纯抽象，可直接编译；PE API 签名在 B3 实机验证后再落，不编造。

## 1. 依赖方向
```
plugin 入口 → 信誉层 / L0 判据 / 调度 / 判决   （纯抽象）
                    ↑ 只依赖接口
              adapter.packetevents                （唯一碰 PE 的地方）
```
好处：网络线程判据可脱离 Bukkit 单测，PE 换版本不晃动核心逻辑。

## 2. 包结构
```
io.mcge
├─ McgePlugin            # 生命周期、装配
├─ core
│  ├─ PlayerSession      # 每玩家状态容器
│  ├─ Frame              # 一帧观测（增量写入）
│  ├─ Verdict            # PASS / SOFT / HARD / CANCEL / BREAKER
│  └─ Check              # 判据统一接口
├─ reputation
│  ├─ ReputationTier     # enum
│  ├─ AttestationService
│  ├─ AttestationChallenge / AttestationResponse
│  ├─ NonceStore
│  └─ EscalationCause
├─ firewall              # L0
│  ├─ FirewallCheck
│  ├─ MalformedPacketCheck
│  ├─ NbtSanity
│  └─ PpsBreaker
├─ schedule
│  ├─ ReportScheduler
│  └─ CombatWindow
├─ verdict
│  ├─ ViolationLedger    # VL 滑窗衰减
│  ├─ PunishmentChain    # setback → 5 踢 → 3 封
│  ├─ SetbackService
│  └─ CaseEvidence
├─ render
│  └─ BanReasonRenderer  # 三行 + 短码
└─ adapter.packetevents  # B3 落，唯一 PE 依赖
```

## 3. 接口签名

### core
```java
public enum Verdict { PASS, SOFT, HARD, CANCEL, BREAKER }

public interface Check {
    String id();                       // 受控展示名，禁止自由文本
    Verdict evaluate(PlayerSession s, Frame f);
}

public final class PlayerSession {
    UUID uuid();
    String sessionId();
    ReputationTier tier();
    void tier(ReputationTier t);
    Deque<Frame> frames();             // 容量随 tier 变：20/40/120
    ViolationView vl();
    CombatWindow combat();
    BreakerState breaker();
}

public final class Frame {
    long seq(); boolean hasPos(); boolean hasRot();
    double dx, dy, dz; float yaw, pitch; boolean onGround;
    long recvNs();                     // 到达时刻，仅作观测，不作 dt
}
```

### reputation
```java
public enum ReputationTier { VERIFIED, STANDARD, ESCALATED }
public enum EscalationCause { REPORT, SOFT, HARD, BREAKER, GRAY_HARD }

public interface AttestationService {
    AttestationChallenge issue(PlayerSession s, byte phase);
    boolean onResponse(PlayerSession s, AttestationResponse r); // 全项过才 true
    void onTimeout(PlayerSession s);
    void escalate(PlayerSession s, EscalationCause cause);
    void tickDecay(long nowMs);        // ESCALATED 冷却
    ReputationTier tierOf(PlayerSession s);
}

public interface NonceStore {
    Pending put(AttestationChallenge c);
    Pending consume(byte[] nonce, String sessionId); // 一次性，失败返回 null
    boolean isLive(byte[] nonce);
}

// B2 实装：等价 final class，非 record（Java 11 兼容语法，便于实机编译验证；运行时仍 Java 21）D018
// 字段同名；数组字段私有并以 nonce()/mac() 返回防御性拷贝；challenge 另有 asRetry() 补发
public final class AttestationChallenge { /* version, phase, nonce, issuedAtMs, protocolVersion, sessionId */ }
public final class AttestationResponse { /* version, nonce, uuid, protocolVersion, sessionId, clientTimeMs, modVersion, mac */ }
```

### firewall（L0）
```java
// B3 实装签名：check(McgeConfig, PlayerSession, FrameMeta)；cfg 显式注入便于单测（D022）
public interface FirewallCheck {
    String id();
    Verdict check(McgeConfig cfg, PlayerSession s, FrameMeta m);
    // CANCEL = 丢包不进处罚链；BREAKER = 熔断；绝不返回 SOFT/HARD
}
// B3 实装 FrameMeta 补：seq / nowMs / hasCursor+cursorXYZ / hasEntityId / nbtBytes / stateOrdinal

public final class FrameMeta {
    int rawBytes(); int nbtDepth(); int maxStringLen();
    int entityId(); double x, y, z; float yaw, pitch;
    int face(); boolean hasNbt();
}

public interface PpsBreaker {
    boolean accept(PlayerSession s, long nowMs); // 超阈值返回 false
    Verdict state(PlayerSession s);
}
```

### schedule / verdict / render
```java
public interface ReportScheduler {
    boolean accept(UUID reporter, UUID target, long nowMs); // 冷却/去重/权重
    void onAccepted(UUID target, AttestationService att);   // → escalate(REPORT)
}

public interface ViolationLedger {
    void add(PlayerSession s, String checkId, Verdict v, long nowMs);
    int hardInWindow(PlayerSession s, long nowMs);   // 10 分钟滑窗
    void decay(long nowMs);
}

public interface PunishmentChain {
    void onVerdict(PlayerSession s, Verdict v, String checkId);
    // HARD: setback + VL；5 次踢；7 天内 3 次封
}

public interface SetbackService {
    void rollback(PlayerSession s); // 主线程；发带 teleport id 位置包
}

public interface CaseEvidence {
    String open(PlayerSession s, String checkId); // 返回短码 #A1B2C3
    void append(String code, Frame f, Verdict v);
    String summary(String code);                  // /mcge case 用
}

public interface BanReasonRenderer {
    String render(PlayerSession s); // 三行，BanList API 写入，不 dispatch /ban
}
```

## 4. 关键时序

**登录**
```
NEW → issue(phase=0) → PENDING
    ├─ onResponse 全过 → VERIFIED（降采样生效）
    └─ 3s 超时 → issue(phase=1, 同 nonce) → 5s 总上限 → STANDARD
```
**/report**
```
accept 通过 → escalate(REPORT) → ESCALATED（撤销降采样、加密事务、启用贵 check）
           → 60s 最短 + 30s 静默 → STANDARD（不回 VERIFIED）
```
**L0 熔断**
```
FirewallCheck → BREAKER → 丢包/熔断 → escalate(BREAKER)（不进判决链）
```

## 5. 线程边界（D005 / 铁律 3、4）
| 位置 | 线程 |
|---|---|
| 信誉层、L0、L1 状态机、VL 记账 | 网络线程（纯计算，零 Bukkit 调用） |
| L2 世界层、Raytrace、setback、处罚、BanList | **主线程晚一拍** |
| case 证据包落盘 | 异步 |
| `/report`、`/mcge` 命令 | 主线程 → 只改调度状态 |

**PASS 才 `commit`**；HARD 立即 setback 且基线不动（坏包绝不写进 next 起点）。
除 L0 熔断外**禁止单点直封**。

## 6. 配置键草案（config.yml）
```yaml
attest:
  enabled: true
  channel: "mcge:attest"
  timeoutConfigMs: 3000
  timeoutTotalMs: 5000
  allowedModVersions: ["1.0.0"]
  secret: "<构建时注入>"        # 可逆向，仅作调度信号
tiers:
  verified:  { transactionMs: 3000, expensiveSample: 5, frames: 20 }
  standard:  { transactionMs: 1500, expensiveSample: 1, frames: 40 }
  escalated: { transactionMs: 750,  expensiveSample: 1, frames: 120,
               minHoldMs: 60000, silenceMs: 30000 }
firewall:
  maxRawBytes: 2097152
  maxNbtDepth: 64
  maxStringLen: 32767
  ppsBreaker: 1500             # 1 秒数千包量级
report:
  cooldownMs: 60000
  dedupMs: 600000
ban:
  reasonLine2: "申诉请附封禁界面截图(离封禁不超20秒)及案件号 {code}"
  reasonLine3: "优化反作弊是一个漫长的过程 请积极配合"
```

## 7. 与四文件体系的一致性
- 三行 reason 与短码 → D007 / SPEC §6
- 5 次踢 / 3 次封 → D006
- 术语全部取自 GLOSSARY，未引入新名字
- 接口名即下一批代码的文件名，不另起别名
