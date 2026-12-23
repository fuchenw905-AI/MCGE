# MCGE_BOOT · 唯一入口（每次新会话先读我）

> 续接口令：新会话第一句发 **「读 MCGE_BOOT.md 续上」**，或直接把本文件内容贴过来。
> 本文件是**一屏锚点**，只放索引与当前状态；细节去下面文件查。
> 铁律：**任何口径以文件为准，不以聊天记忆为准。**
> **总交付说明见 `README.md`。**

## 项目一句话
MCGE 反作弊，Paper/Purpur 1.21.11 单版本，走「信誉分级 + Netty 防火墙 + 两帧状态机 + 分层检测」；处罚链 5 次踢 / 3 次封；第一版做信誉层 + L0。

## 当前状态（检查点）
- 阶段：**B1–B6 产物全部完成，代码与文档已交付**
- 验收实绩：javac 编译通过 / **109 自测全过**（B2 32 + B3 37 + B4 33 + B5 双端交叉 7）；`verify_b2` 69 项、`verify_b3` 54 项、`verify_b6` 全过
- `dist/mcge-core-2.0.0.jar` **实机产出并用该 jar 本身跑通 109 自测**
- 两个最终 jar：工程与一键脚本齐备，**本地 `./build-all.sh` 产出**（沙盒网络 403 无法编译外部依赖）
  - `dist/MCGE-2.0.0.jar`（服务端插件）→ 由 `MCGE-Server/` 构建
  - `dist/mcge-attest-1.0.0.jar`（客户端 1.21.11 Fabric mod）→ 由 `MCGE-Client/` 构建
- **最终交付（D035）**：`dist/MCGE-2.0.0.jar`（82KB）与 `dist/mcge-attest-1.0.0.jar`（16KB）已由 GitHub Actions 云端构建、经文本通道取回并本地校验；服务端 82 项 / 客户端 16 项 zip 内容抽查通过
- **追加交付（D033）**：`.github/workflows/build.yml` + `MCGE_GitHub构建指引.md` + `tools/verify_gh.py`（40 项自检过）
- 首选拿 jar 方式（已完成）：**把工程推到你的 GitHub 仓库 → Actions 自动构建 → 下载 artifact `mcge-jars`**（或打 `v*` tag 自动发 Release）
- 沙盒实测限制：无 GitHub 凭据（`/user` 403、匿名 core remaining 0）、Maven/release 资产域名 403 → **我无法自行到 GitHub 构建并取回 jar**
- **D034（回答「给邮箱能否代跑」）**：邮箱不够（收不到验证码、不是凭据、匿名配额 0）；需 GitHub 账号授权/PAT。且 release 资产 `302→403`、artifact API 匿名 403 → 文件下载域名被出站策略拦，与账号无关。已加**文本通道**：Actions 把两 jar 以 base64 写进 `.build-out/*.b64`，全程只走 `api.github.com`，授权后可取回并在本地还原（详见 `MCGE_GitHub构建指引.md` 同名章节；`verify_gh` 48 项过）
- 下一步：按 `MCGE_GitHub构建指引.md` 推云端构建 → 本地跑 `MCGE_实机联调清单.md` A→F → 按 `MCGE_灰度上线清单.md` 灰度 A 起步

## 铁律 6 条（违反即翻车）
1. **客户端不可信**：校验 mod 只用于信誉分级（省开销），**不免检、不免回拉、不免封、不作证据**
2. **不拒绝登录**：没装 mod / 超时 / Geyser 一律 STANDARD，超时 3~5s 自动转
3. **L2 世界层必须主线程**：Bukkit 世界 API 不能在网络线程读，否则并发撕裂→旧方块→误判→误封链
4. **PASS 才推进基线**：HARD 立即 setback，坏包绝不写进 next 起点
5. **除熔断外禁止单点直封**：VL 时间衰减 → setback → 5 次踢 → 3 次封
6. **灰度 A 阶段原版基线零 HARD 是硬红线**，不是建议

## 当前状态（B8 完成 · 项目收工）
- 详见 `MCGE_PROGRESS.md`；B1–B8 全部完成
- `dist/MCGE-2.0.0.jar` 108711 字节：12 类检测 + 穿墙 Raytrace + 包序防火墙 + 完整处罚链，默认灰度 D
- `dist/mcge-attest-1.0.0.jar` 15870 字节：1.21.11 Fabric 客户端校验 mod

## 文件索引
- `MCGE_PROGRESS.md`（断点续跑卡）（单一事实来源）
| 文件 | 放什么 | 改动规则 |
|---|---|---|
| `README.md` | **总交付说明**：构建、部署、密钥、验收边界 | 部署方式变更时更新 |
| `MCGE_BOOT.md` | 入口、当前状态、铁律、索引 | 每轮收尾**压缩回一屏** |
| `MCGE_DECISIONS.md` | 决策日志（编号/理由/被否替代） | **只增不改**，改则新条目标「取代 Dxxx」 |
| `MCGE_GLOSSARY.md` | 术语、红线、明确不成立清单 | 同一概念**不换名** |
| `MCGE_SPEC.md` | 完整规格 + 版本范围 + 辅助插件地址 | 事实变更时更新，附决策编号 |
| `MCGE_NONCE_PROTOCOL.md` | nonce 报文/状态机/撤销规则定稿 | 协议事实以此为准 |
| `MCGE_API_DRAFT.md` | 第一版接口草图（零 PE 依赖） | 接口名即代码文件名 |
| `MCGE_BATCHES.md` | 产物批次 B1–B6 与验收标准 | 每批跑完更新状态 |
| `MCGE_PE_API_核验报告.md` | PE 2.11.0 已核验签名 / 未核验项 / 本地实机清单 | 本地实机后按报错更新 |
| `MCGE_实机联调清单.md` | **本地构建与联调核验点 A–F** | 实机结果回填 |
| `MCGE_灰度上线清单.md` | A→D 灰度、申诉口径、回滚 | 上线前逐项勾 |
| `MCGE_GitHub构建指引.md` | **云端构建三步、沙盒限制原因、首次失败排查** | 推仓库前先看 |
| `.github/workflows/build.yml` | Actions：注入密钥→109 自测→两 jar→artifact/Release | 依赖版本变更时更新 |
| `tools/verify_gh.py` | workflow 结构与坐标自检 | 改 workflow 前先跑 |
| `MCGE/BUILD_NOTES.md` | 抽象层构建、沙盒验收、本地 gradle 命令 | 命令变更时更新 |
| `MCGE/tools/verify_b2.py` / `verify_b3.py` | 静态一致性自检（防四方漂移） | **改数值前先跑** |
| `tools/verify_b6.py` / `inject_secret.py` | 交付完整性自检 / 双端密钥注入 | 改工程或密钥前先跑 |
| `build-all.sh` / `build-all.bat` | 一键构建两个 jar | — |
| `MCGE/` `MCGE-Server/` `MCGE-Client/` `dist/` | 抽象层 / 服务端工程 / 客户端工程 / 产物 | — |

## 抗失忆 / 抗卡住的工作协议
- **外部记忆**：状态全落上面这些文件，聊天记录只是过程，删了不影响续接
- **只增不改**：决策日志 append-only，避免「后来改口」和「早期决定被冲掉」
- **单屏工作集**：每完成一段讨论，把结论压回 BOOT 一屏 + 追加 DECISIONS；长讨论不留作依据
- **术语锁定**：概念一律用 GLOSSARY 里的名字，防止同一东西换个说法导致自相矛盾
- **检查点**：每完成一个阶段，更新 BOOT 的「当前状态」与「下一步」
- **冲突裁决**：BOOT < DECISIONS < SPEC 的细度递增；若两份文件打架，以 DECISIONS 最新编号为准，并当场修正旧文件
- **分批收尾固定动作**：追加 DECISIONS → 更新 BOOT 状态/批次表 → 同步 SPEC → 术语变化才动 GLOSSARY

## 版本范围
| 版 | 范围 |
|---|---|
| 第一版 | 信誉层 + L0 Netty 防火墙（顺带解决日志膨胀与压制力） |
| 第二版 | L2 运动预测 / Raytrace（工程量最大但最值） |
| 第三版 | L3 统计层（AC、KillAura 转头分布、行为启发式） |
