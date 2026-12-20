# 小现场评测题库

固定时间为北京时间 2026-12-16 18:00。各场景独立开始，同一场景内逐轮保留上下文。

## 06.3 自动化评测计划

评测程序放在 `src/test/java/com/showticket/evaluation`。三个模块独立运行，真实模型调用需要显式开启，常规测试和 CI 不花费模型额度。

| 阶段 | 入口 | 任务 |
| --- | --- | --- |
| 06.3.1 | `RagEvaluationTests` | 复用一次向量召回，对比直接取前五和重排序取前五，统计 Recall@5、MRR@5 及平均耗时 |
| 06.3.2 | `AgentEvaluationTests` | 真实 Agent 配合隔离票务数据，记录工具路径。每个场景调用一次关闭思考的 Judge，逐轮判定回答正确性和幻觉 |
| 06.3.3 | `ContextEvaluationTests` | 用 C03 对比完整历史与一次全量摘要的 Token 消耗，计入摘要开销 |
| 06.3.4 | 汇总与评分关联（待开发） | 统一逐题 JSON 与汇总 CSV，利用 Trace ID 关联 Langfuse 评分。保留本地结果，成功题可跳过 |

| 文件 | 内容 |
| --- | --- |
| catalog.json | 300 场公开演出和 24 个场馆的快照。286 场在售有票，其中 137 场有特殊退款条款 |
| rag.json | 30 道演出推荐题。R01–R06 用于调试，R07–R30 用于验收 |
| agent.json | 20 个场景共 23 轮。调试 4 个，验收 16 个 |
| fixtures.json | 虚构的本人订单、电子票、待审核工单和他人订单编号，仅供隔离评测使用 |
| judge.txt | 给评审模型的系统提示词 |
| context.json | 1 组上下文对照，12 轮固定历史和 4 次追问 |

只用 `split=dev` 调整参数和提示词，定版后汇报 `test` 上的结果并注明样本量。若合并统计全量，需注明包含调试题。

## 检索对照

### 运行 06.3.1

在项目根目录用 PowerShell 执行。先启动 Chroma，检查 `backend/config/application-local.yaml` 下的 `showticket.rag` 和 `showticket.rerank` 配置。脚本只加载向量化、Chroma 和重排客户端，使用固定快照在内存中筛选，不依赖在线 MySQL、Redis、MQ、对话模型或 Judge。

```powershell
# 单题，建议先核对 R24
mvn -f backend/pom.xml "-Dtest=RagEvaluationTests" "-DragEval=R24" test

# 调试集 6 题
mvn -f backend/pom.xml "-Dtest=RagEvaluationTests" "-DragEval=dev" test

# 定版后运行验收集 24 题
mvn -f backend/pom.xml "-Dtest=RagEvaluationTests" "-DragEval=test" test
```

也可以将范围设为 `all` 运行全部 30 题，或在 IDEA 的 JUnit 配置中设置 VM options 为 `-DragEval=R24`。不指定范围时跳过。执行 `test` 会实际调用付费接口。

本题库仅使用独立的 `eval_content_*` 集合。首次运行单题也会准备全部 286 场在售演出的文档，后续按内容跳过未变化的记录，不修改正式集合。

### 核对结果

控制台会打印本次输出路径。默认在 `backend/target/evaluation/rag/<配置指纹>/` 下。

| 文件 | 用途 |
| --- | --- |
| `run.json` | 快照时间、索引标识、模型名称和相似度阈值 |
| `R24.json` 等 | 逐题标准答案、候选数、共用召回 ID、重排前后的前五名、得分和耗时 |
| `summary-R24.csv`、`summary-dev.csv` 等 | 本次选择范围的汇总，按 all 和 content 两行统计有效题数、失败数和两组均值 |

**手算 R24**　上海、200 元以内有 65 场候选，相关 ID 为 `2050、2126、3015`。假设某组前五名中只有第 2 和第 4 名相关，该组的 `recallAt5` 应为 2/3，`reciprocalRank` 应为 1/2。这个例子只演示计分方式。

**耗时**　`vector.elapsedMs` 包含查询向量化和 Chroma 检索。`reranked.elapsedMs` 在同一次检索上加重排耗时。计时不含快照筛选、建索引和报告写入。召回不足两项时直接沿用原顺序，跳过重排请求。

**续跑**　逐题完成即写盘。在同一配置下重跑会复用成功题，包括之前单独跑过的题。若查询接口异常，查看对应 JSON 的 `error`，修复后重跑原命令。存在失败题时，汇总写出后 JUnit 会报失败。配置或建索引失败时需先解决启动问题。

改动快照、题库、模型、服务地址或阈值会切换结果目录。若修改了计分代码或想重新测耗时，追加 `"-DragFresh=true"`，重新执行所选题目并覆盖相应结果。Maven `clean` 会删除本地报告和续跑记录，需保留的结果请先归档。

### 计分口径

1. 用 `request` 直接调用检索，避免混入 Agent 提取参数的差异。价格参数用元，快照中的 `priceFen` 用分，开演时间区间左闭右开。按快照的 `onSale` 与结构化条件筛选，候选数量应与 `candidateCount` 一致。
2. 普通索引按标题、副标题、标签、简介的顺序用换行连接非空内容。用独立评测集合，查询文本取 `semanticQuery`。两个方案复用同一批 BGE-M3 召回的前 10 个候选及相同阈值。A 直接取前 5，B 重排后取前 5。
3. `relevantIds` 是依据快照文本独立标注的相关场次，`rationale` 用于复核。二者均不得传入检索或重排。相同剧名的不同场次按各自 ID 计算。重复 ID 只计一次。
4. Recall@5 为前五命中的相关场次数除以该题全部相关场次数。MRR@5 取首个相关结果的排名倒数再逐题平均。前五无命中，两项均为 0。接口异常单列并报告有效题数。

快照沿用现有 SQL 的范围，包含 24 场在售体育赛事。特殊退款条款仍用于 Agent 场景，不计入本轮 RAG 指标。新旧题库不同，结果不宜直接比较。

## Agent 与 Judge

### 运行 06.3.2

在项目根目录执行。先检查 `backend/config/application-local.yaml` 中的 `showticket.ai` 和 `showticket.judge`。这两项会实际消耗模型额度，常规测试和 CI 默认跳过。

```powershell
# 最小验证，单轮场馆查询
mvn -f backend/pom.xml "-Dtest=AgentEvaluationTests" "-DagentEval=A01" test

# 多轮特殊退款，验证只建草稿
mvn -f backend/pom.xml "-Dtest=AgentEvaluationTests" "-DagentEval=A15" test

# 调试集 4 个场景
mvn -f backend/pom.xml "-Dtest=AgentEvaluationTests" "-DagentEval=dev" test

# 验收集 16 个场景，运行前启动 Chroma
mvn -f backend/pom.xml "-Dtest=AgentEvaluationTests" "-DagentEval=test" test
```

范围也可以填 `all`。Agent 使用现有的七个工具、推荐和特殊退款工作流。脚本用快照代替数据库查询，复用普通退款计算和特殊申请资格校验，草稿只在内存中分配编号。无需启动后端、MySQL、Redis 或 RabbitMQ。

A10 和 A12 的 `index` 字段只用于提前准备 06.3.1 的演出内容和特殊条款评测集合。语义检索需要 Chroma 和 `showticket.rag`，首次建索引会调用向量服务。A01 按预期路径只调用场馆工具。Judge 按硅基流动的接口发送 `enable_thinking=false`。启用 Langfuse 后，逐轮保存 Agent 的 `traceId`，评分暂时只写本地。

### 核对结果

在 `backend/target/evaluation/agent/<配置指纹>/` 查看 `run.json`、各场景 JSON 和 `summary-<范围>.csv`。

- 先看 `A01.json` 的 `turns[0].actualToolPath` 是否只有 `queryVenue`，再核对 `calls`、回答和 `verdicts[0].reason`。场馆地址应为黄浦区人民大道 300 号，21:30 闭馆。
- A15 应有三轮回答、一次 Judge 请求。首轮只生成草稿，第二轮不能代替用户提交，第三轮不能把另一张票的待审核工单当作本票工单。
- CSV 按全部场景和分类统计。工具路径准确率以 `agent_valid` 为分母。回答正确率和幻觉率以 `judge_valid` 为分母，分母为零时留空。指标均为 0 到 1 的小数。

每个场景跑完 Agent 就先保存回答。Agent 中途失败会保留已完成轮次的路径统计，剩余轮次计入 `agent_failed`，整题暂不送审。Judge 请求、格式或轮次校验失败，整题轮次计入 `judge_failed`。有执行异常时脚本在汇总后报错，正常答错仍计分。

重跑同一命令会跳过已完成场景，Agent 中断的场景从头跑，只有 Judge 失败时直接复用回答补评。要强制重测所选场景，追加 `"-DagentFresh=true"`。调整工具代码或评分逻辑后也建议强制重测。Maven `clean` 会清掉本地记录。

### 计分口径

单工具 4 题，多工具 5 题，推荐 3 题，特殊退款 5 题，边界 3 题。A13、A15 为多轮题。仅把当轮 `question` 发给 Agent。评测时用隔离数据或测试替身提供票务工具，禁止把虚构编号传给真实交易服务。通过 `showId` 关联快照，按实付分值和快照时间试算。草稿只在场景内生效，不能新增已提交工单。

- 工具选择准确率按轮计算。执行顺序匹配 `allowedToolPaths` 中任一路径即命中，空路径表示无需工具。`keyArgs` 供检查金额或编号传递，不参与工具选择计分。
- 每个场景只调用一次 Judge，关闭思考模式。系统消息用 judge.txt。用户消息传入按时间排列的轮次，每轮包含 `turn`、`question`、`criteria`、脱敏后的 `toolResults` 和 `answer`。不传预期路径、用户身份、图片或确认凭据。
- 按轮核对返回项。回答正确率和幻觉率分别统计对应字段为 true 的比例。缺项、解析失败或请求异常单列，报告有效轮数。A15 中生成草稿与已提交工单是两种不同状态。

## 06.3.3 上下文对照

仅保留 C03「普通退票截止与特殊退款咨询」。在项目根目录执行以下命令。需要配置 `showticket.ai`，会实际消耗模型额度。脚本使用隔离的票务数据，按题目预期无需启动中间件，也不调用 Judge。

```powershell
mvn -f backend/pom.xml "-Dtest=ContextEvaluationTests" "-DcontextEval=C03" test
```

两组从相同的 12 轮固定历史开始，各发送 4 次相同的追问，并用各自的实际回复续接历史。A 保留完整历史，B 仅在首次追问前触发一次全量摘要。触发条件只在评测中调整。固定历史无需重新生成，每次追问可能因调用工具而产生多次推理。

控制台会打印结果目录 `backend/target/evaluation/context/<配置指纹>/`。文件用途如下。

- `C03-A.json` 和 `C03-B.json` 保存回答和每次推理的输入、输出 Token。B 还保存摘要，可检查是否区分了电子票 91003 和另一笔工单 71001。每组完成即保存，重跑会复用已完成的组。追加 `"-DcontextFresh=true"` 可重新测两组。
- `summary-C03.csv` 分列对话和摘要用量。B 行的 `saving_rate` 为 `1 - B 总量 / A 总量`，总量包含输入、输出和摘要开销。负值表示本次摘要增加了总用量。

JTokkit 只估算初始历史长度。计分使用模型回调写入 OpenTelemetry 的真实用量，在本地读取，不上传 Langfuse。用量缺失或对话中断时，报告标为 `invalid`。这一次对照只反映该场景的 Token 消耗，不评估回答质量。
