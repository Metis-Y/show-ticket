# 小现场｜OpenTelemetry 埋点与 Langfuse 查阅指南

> **从一个问题开始**　用户问“上海大剧院的地址和营业时间是什么？”，等了几秒才收到回复。时间花在查数据库，还是等模型回答？在 Langfuse 打开这次请求，先比较两次 `chat` 和中间的 `queryVenue`，再决定去读哪段代码。

[读懂一次请求](#读懂一次请求) · [跟着源码走](#跟着源码走) · [跨线程传递](#跨线程传递) · [用量和耗时](#用量和耗时) · [业务字段](#业务字段) · [配置与验证](#配置与验证) · [常见问题](#常见问题)

## 读懂一次请求

想象你给查场馆的方法加了计时器，开始时记下时间，返回时再看花了多久。OpenTelemetry（OTel）把这次操作的名字、起止时间和结果属性放在一条记录里，叫作 **Span**。一次提问经过的所有相关 Span 合起来，就是一条 **Trace**。Langfuse 接收这些记录，把它们展示在同一条时间线上。

下面是假设模型查了一次场馆再作答的例子。编号和耗时仅用于讲解。

| 操作 | Trace ID | Span ID | 父 Span ID | 耗时 | 当时发生了什么 |
| --- | --- | --- | --- | ---: | --- |
| `agent.chat` | T1 | A | 无 | 2,100 ms | 从订阅回复流到流结束 |
| `chat` | T1 | B | A | 800 ms | 模型决定调用场馆工具 |
| `queryVenue` | T1 | C | A | 20 ms | Java 根据场馆名称查询并返回结果 |
| `chat` | T1 | D | A | 1,200 ms | 模型根据工具结果生成回答 |

**怎么看这张表？** 相同的 Trace ID 把四条记录归到一起。B、C、D 的父节点都是 A，所以它们在界面上同级。两次 `chat` 的名字相同，Span ID 不同。这个例子中模型调用共耗时 2 秒，优先排查模型响应速度更有价值。

用户接着问“那儿周末几点关门？”会创建新 Trace。历史对话仍由项目的会话记忆管理。

## 跟着源码走

第一次阅读建议从 [VenueAgent.java](../backend/src/main/java/com/showticket/agent/VenueAgent.java) 的 `reply` 开始。下面的图展示模型模式下的一条常见路径，箭头表示执行顺序。

```mermaid
sequenceDiagram
    participant V as VenueAgent
    participant M as 模型拦截器
    participant T as 工具拦截器
    participant Q as VenueLookup
    participant E as OTel 批处理器
    V->>V: 订阅回复流，创建 agent.chat
    V->>M: 准备首次推理
    opt 触发历史压缩
        M->>E: 结束 summary，提交摘要用量
    end
    M->>E: 结束第一个 chat
    M-->>V: 模型请求查询场馆
    V->>T: 执行 queryVenue
    T->>Q: 按场馆名查询
    Q-->>T: 返回匹配结果
    T->>E: 结束工具 Span
    V->>M: 带工具结果再次调用模型
    M-->>V: 流式返回回答
    M->>E: 结束第二个 chat
    V->>E: 结束 agent.chat
```

图中省略了 ReactAgent 内部调度。主流程只把完成的记录交给批处理器，后台再批量发到 Langfuse。

### 第一步　确定一次追踪从哪里开始

[AgentChatServiceImpl.java](../backend/src/main/java/com/showticket/service/impl/AgentChatServiceImpl.java) 先获取会话锁、加载历史、创建 `ChatMemory`，然后调用 `VenueAgent.reply`。这里返回的 `Flux` 表示后续会陆续发出的事件。

```java
return Flux.defer(() -> {
    AgentTrace trace = new AgentTrace(agentTracer, modelName);
    if (memory != null) {
        memory.setTraceId(trace.traceId());
    }
    return streamReply(message, memory, userId, trace)
            .doOnNext(trace::onEvent)
            .doFinally(trace::finish);
});
```

| 写法 | 在这里的作用 |
| --- | --- |
| `Flux.defer` | 订阅时才执行括号里的代码。每次订阅都有自己的追踪对象 |
| `doOnNext` | 每来一个 SSE 事件就检查一次，遇到 `error` 给根节点标错 |
| `trace::onEvent` | 等价于 `event -> trace.onEvent(event)` |
| `doFinally` | 流正常结束、抛错或被取消时都执行收尾，类似同步代码里的 `finally` |

**为什么既要检查事件，又要检查结束信号？** `streamReply` 通过 `onErrorResume` 把部分异常转成用户能看到的 SSE 错误消息。此时 Reactor 可能报告正常完成。只看结束信号，就会漏掉这次失败。

### 第二步　看模型和工具从哪里接入

`VenueAgent.configure` 在创建 ReactAgent 时注册两个拦截器。

```java
.interceptors(new ChatMemoryInterceptor(chat, PROMPT, tools),
              new ToolTraceInterceptor(json, tools))
```

- [ChatMemoryInterceptor.java](../backend/src/main/java/com/showticket/agent/ChatMemoryInterceptor.java) 在 `chat` 中用 `trace.generation("chat", ...)` 包住实际推理。触发压缩时，`summarize` 单独记录一次 `summary`。
- [ToolTraceInterceptor.java](../backend/src/main/java/com/showticket/agent/ToolTraceInterceptor.java) 在 `handler.call(request)` 前创建工具 Span，在 `finally` 中结束。7 个工具共享这段逻辑，名称从已注册的工具列表中取。

一次模型调用可能返回几百个文本片段，整次调用只创建一个 Span。看到多个 `chat` 时，先看它们中间有没有工具调用。

## 跨线程传递

这里有三个名字容易混淆。先看它们分别回答什么问题。

| 对象 | 回答的问题 |
| --- | --- |
| `AgentContext` | 用户之前说过什么？保存历史问答、摘要和上次确认的场馆 |
| `RunnableConfig.metadata` | 本次 Agent 执行需要随请求传递哪些对象？包括用户 ID、`ChatMemory` 和 `AgentTrace` |
| OTel 的 `Context` | 新建的这条记录应该挂在哪个父节点下？ |

假设线程 A 开始处理请求，线程 B 执行工具。在线程 B 上直接读当前线程的上下文，可能找不到线程 A 创建的根节点。小现场沿用传递登录用户 ID 的方式，把追踪对象也交给框架传递。

**创建父节点。** [AgentTrace.java](../backend/src/main/java/com/showticket/agent/AgentTrace.java) 的构造方法里有三行关键代码。

```java
root = tracer.spanBuilder("agent.chat").setNoParent().startSpan();
root.setAttribute("langfuse.observation.type", "agent");
parent = Context.root().with(root);
```

`Tracer` 用来创建 Span。`setNoParent()` 让这次提问独立开始，`startSpan()` 开始计时。`setAttribute` 添加一个键值对，帮助 Langfuse 按 Agent 类型展示。最后一行创建了一个带根节点的上下文，保存在本次请求的 `AgentTrace` 中。

**跨线程传过去。** 以下三行分别来自不同方法，按数据流排列。

```java
// VenueAgent.modelReply 把对象交给框架
config.addMetadata(AgentTrace.KEY, trace);

// 模型和工具拦截器从本次请求取回同一个对象
AgentTrace trace = (AgentTrace) request.getContext().get(AgentTrace.KEY);

// AgentTrace.child 通过显式父节点建立关联，省略类型属性
tracer.spanBuilder(name).setParent(parent).startSpan();
```

**让工具内部读到自己的 Span。** 工具拦截器用 `try (Scope ignored = span.makeCurrent())` 临时把工具 Span 设为当前线程的活动节点。此时同步调用的推荐服务可用 `Span.current()` 给它补充候选数。退出 `try` 时恢复原上下文，随后 `span.end()` 结束计时。

两个动作解决的问题不同。`setParent` 确定记录的父子关系，`makeCurrent` 决定当前线程中哪条记录可以被取到。将来如果工具内部再切换线程，需要继续传递上下文。

## 用量和耗时

[AgentTrace.recordUsage](../backend/src/main/java/com/showticket/agent/AgentTrace.java) 从模型流的回调读取用量。`VenueAgent.configure` 已设置 `streamUsage(true)`。同一次推理收到多次累计用量时，同名属性会更新，避免重复相加。

例如，同一条 Trace 中有以下三次模型调用。数字仅用于说明统计方法。

| Span | 输入 Token | 输出 Token | 小计 |
| --- | ---: | ---: | ---: |
| `summary` | 1,000 | 100 | 1,100 |
| 第一次 `chat` | 500 | 30 | 530 |
| 第二次 `chat` | 600 | 70 | 670 |
| 合计 | 2,100 | 200 | 2,300 |

- **统计模型消耗**　按不同的生成 Span 汇总 `gen_ai.usage.input_tokens` 和 `gen_ai.usage.output_tokens`。漏掉摘要会把本例的消耗少算 1,100。模型没返回用量时标为缺失。
- **判断何时压缩**　[ChatMemory.calibrate](../backend/src/main/java/com/showticket/agent/ChatMemory.java) 会扣除临时提示和工具消息等开销，估算需要保留的历史长度。这个值用于下一轮预算判断，不能拿来统计累计消耗。
- **定位响应慢**　根 Span 测量 `VenueAgent` 的回复流。会话锁、历史加载发生在它之前，前端渲染和后续落库也未单独计时。多个并行工具的耗时会重叠，直接相加可能比根 Span 还长。

## 业务字段

在 Langfuse 点开工具节点查看 Metadata。下表省略属性前缀 `langfuse.observation.metadata.`。

| 字段 | 来自哪里 | 读法 |
| --- | --- | --- |
| `success` | 工具返回的 `Result.success` | 工具返回了该字段才记录。业务拒绝可能返回 false，未必发生 Java 异常 |
| `count` | `shows`、`venues`、`orders` 或 `cases` 数组 | 本次实际返回的条数。场馆查询可以有 count 而没有 success |
| `route` | 推荐工作流的筛选分支 | `empty` 无候选，`direct` 按结构化条件推荐，`semantic` 进入语义检索 |
| `candidates` | MySQL 初筛 | 满足硬条件的场次数，和最终返回条数分开看 |
| `specialRules` | 推荐请求 | true 表示查特殊退款条款，false 表示常规推荐 |
| `status` | 推荐结果 | `OK`、`NO_CANDIDATES` 或 `NO_MATCH` |
| `draftCreated` | 特殊退款工作流返回后 | true 只表示已生成草稿。仍要本人在页面确认才能建单。提前返回时可能没有该字段 |
| `cancelled` | 回复流或模型流收到取消信号 | 可能是客户端断开，也可能是上游因超时被取消 |

### 示例　推荐返回空列表，先看哪里？

先点开 `recommendShows`，再按下表排查。

| 看到的记录 | 优先检查 |
| --- | --- |
| `route=empty`，`candidates=0` | 城市、日期、预算、余票和售票窗口。此时没有执行向量检索 |
| `route=semantic`，候选大于 0，`status=NO_MATCH` | 检索结果、相似度阈值和最后的数据库复核。仅凭这个状态无法区分是哪一步淘汰了结果 |
| Span 标记为 `ERROR`，描述为 `SEARCH_ERROR` | 向量化或 Chroma 查询发生异常。先查后端推荐日志，再检查对应服务 |

相关代码在 [RecommendationServiceImpl.recommend](../backend/src/main/java/com/showticket/service/impl/RecommendationServiceImpl.java) 和 [SpecialRefundWorkflow.prepare](../backend/src/main/java/com/showticket/ticket/SpecialRefundWorkflow.java)。当前把业务结果附在工具 Span 上，SQL、向量化和 Chroma 查询没有独立的计时节点。

## 配置与验证

[LangfuseConfig.java](../backend/src/main/java/com/showticket/config/LangfuseConfig.java) 读取本机 `backend/config/application-local.yaml`。已有配置可直接复用。下面使用环境变量占位，复制时保留原有 `showticket` 下的其他配置。

```yaml
showticket:
  langfuse:
    enabled: true
    base-url: "${LANGFUSE_BASE_URL}"
    project-id: "${LANGFUSE_PROJECT_ID}"
    secret-key: "${LANGFUSE_SECRET_KEY}"
```

`base-url` 填项目所在区域的服务根地址。代码会拼接 `/api/public/otel/v1/traces`，并附带 Bearer 认证、项目 ID 和版本请求头。密钥仅留在本机或环境变量中。

| 组件 | 职责 |
| --- | --- |
| `SdkTracerProvider` | 管理追踪组件，提供名为 `show-ticket.agent` 的 Tracer，应用关闭时由 Spring 调用 `close()` |
| `BatchSpanProcessor` | 暂存已结束的 Span，在后台批量上报 |
| `OtlpHttpSpanExporter` | 通过 HTTP 把追踪数据发送到 Langfuse，配置的导出超时为 5 秒 |

**最小验证**

1. 在 IDEA 刷新 [Maven 依赖](../backend/pom.xml)，启动或重启后端。检查本机配置开关和项目所在区域。
2. 登录助手，发送“上海大剧院的地址和营业时间是什么？”在浏览器网络面板检查 SSE 的 `start` 事件，确认 `mode` 为 `model`。
3. 等一批数据上报后，在 Langfuse 的 Traces 中按时间找到最新的 `agent.chat`。确认调用的 `queryVenue` 与前后的 `chat` 共用 Trace ID。
4. 打开 `chat` 查看模型名和用量，再打开 `queryVenue` 查看耗时和 `count`。短对话通常不会出现 `summary`。

## 常见问题

| 现象 | 到哪里查 |
| --- | --- |
| 页面正常回答，却没看到 Trace | 先看开关与配置是否加载。关闭时使用空操作 Tracer，开启但字段为空时日志提示“Langfuse 配置不完整”。再检查项目、时间范围和导出日志 |
| 只有根节点 | 若 `mode=local`，助手直接走本地场馆查询。若为模型模式，检查根节点是否报错，以及两个拦截器是否注册 |
| 追踪里看不到问题或回答 | 当前只上传名称、时长、状态、用量和选定业务字段。聊天原文、工具参数、订单号、退款理由和材料都未写入 Span |
| 有 `traceId`，云端却查不到 | `ChatMemory.getTraceId()` 保存本次已采样的编号，便于后续关联评测分数。它无法证明后台导出成功。未采样时返回 null |
| 能看见工具调用，为什么没有正确率？ | 追踪说明执行过程。回答正确率、幻觉率仍需评测程序用题库和 Judge 判定，再关联到对应 Trace |

**继续查阅**　[项目实现计划](07-智能票务助手实现计划.md) · [评测题库说明](../backend/src/test/resources/evaluation/README.md) · [OpenTelemetry Java API](https://opentelemetry.io/docs/languages/java/api/) · [Reactor Flux](https://projectreactor.io/docs/core/release/api/reactor/core/publisher/Flux.html) · [Langfuse 的 OpenTelemetry 接入说明](https://langfuse.com/integrations/native/opentelemetry)
