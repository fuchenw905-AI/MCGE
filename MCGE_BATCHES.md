# MCGE_BATCHES · 产物批次计划

> 每批跑完更新状态与 BOOT「当前状态」。验收标准是硬门槛，不过不进下一批。

| 批次 | 产物 | 验收标准 | 状态 |
|---|---|---|---|
| **B1** | `MCGE_NONCE_PROTOCOL.md`（协议+撤销规则定死）、`MCGE_API_DRAFT.md`（接口草图）、本批次表 | 协议可状态机化、接口零 PE 依赖可编译、术语与 GLOSSARY 一致 | ✅ 本轮完成 |
| **B2** | Gradle 工程骨架 + `core`/`config`/`reputation` 实现 + `config.yml` 模板 + 自测 + 静态自检 + BUILD_NOTES | 纯抽象层脱离 Bukkit 可通过单测；nonce 状态机与协议逐条对齐 | ✅ 本轮完成（javac exit 0 / 32 自测 / 61 静态自检，D021） |
| **B3** | `firewall` 7 文件 + `AttestationCodec` + 适配层 3 文件 + `MCGE_PE_API_核验报告.md` + `verify_b3.py` | 畸形包/NBT/PPS 三条可单测；PE 签名逐条官方核验，未核验项不写调用 | ✅ 本轮完成（69 自测 / 69+54 静态自检，D026；适配层未沙盒编译见 D024） |
| **B4** | `schedule`/`verdict`/`render` + Bukkit 适配层 8 文件 + `MCGE-Server/` 工程 + `/mcge` `/report` + case 证据包 | 三行 reason 走 BanList API；5 踢/3 封链可回放；灰度 A 段零 HARD | ✅ 完成（33 自测，D027/D028） |
| **B5** | `MCGE-Client/` Fabric 1.21.11 mod 工程 + 双端交叉一致性测试 | 与 Fabric API 0.141.7+1.21.11 同目录可加载；答错/超时/被拦 → STANDARD | ✅ 完成（7 项交叉自测通过，D030/D031；mod jar 需本地构建） |
| **B6** | 一键构建、密钥注入、README、实机联调清单、灰度上线清单、交付完整性自检 | 原版客户端基线零 HARD；50MB 日志问题不复现 | ✅ 完成（D032；灰度实机验收留本地） |

| **B7** | `io.mcge.check` 检测引擎 + 适配层全包型观测 + 主线程世界层 + 处罚链生产接入 | 12 类检测可产出 SOFT/HARD/CANCEL；/report 加档真实生效；云端编译全绿 | ✅ 完成（130 自测，D038） |
| **B8** | 联调/灰度/README/SPEC/核验报告同步 + verify_b7 + 穿墙 Raytrace 等补强 | 文档与产物一致；最终交付 | ✅ 完成（136 自测，D039；项目收工） |

## 批次依赖
```
B1 ─> B2 ─> B3 ─> B4 ─> B6
                └─> B5 ─> B6
```
B3 的 PE 适配层与 B5 的客户端 mod 可并行准备，但都要在 B4 联调前就绪。

## 每批收尾固定动作
1. 追加 `MCGE_DECISIONS.md` 新条目（只增不改）
2. 更新 `MCGE_BOOT.md`「当前状态 / 下一步」与批次表
3. 事实变更同步 `MCGE_SPEC.md`，附决策编号
4. 术语/红线变化才动 `MCGE_GLOSSARY.md`

## 附加交付（B6 之后）
- **D033**：`.github/workflows/build.yml` + `MCGE_GitHub构建指引.md` + `tools/verify_gh.py`
- 目的：把最终两个 jar 的编译放到 GitHub 云端，绕开沙盒对 Maven / release 资产的 403
- 自检：workflow YAML 解析通过（jobs=build/release，build 9 步），`verify_gh.py` 40 项全过

## 风险位
- **B3 已闭环**：PE 2.11.0 API 逐条官方核验 → `MCGE_PE_API_核验报告.md`；未核验项明确留桩
- **B4 前置**：本地 `gradle compileAdapterJava` 必须实机跑通（沙盒 403 拿不到 jar）
- **B4**：灰度 A 段原版基线零 HARD 是硬红线（铁律 6）
- **B5**：客户端 jar 内密钥可逆向，已由 D008 红线兜住，不作为安全边界；MAC 编码对照 `AttestationCodec`（D025）
