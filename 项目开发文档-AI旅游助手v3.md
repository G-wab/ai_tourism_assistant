# AI 旅游助手 v3 开发文档

> v2 → Spring AI 迁移：框架化改造 + 混合 RAG + 缓存 + 异步化
>
> **文档定位（面试准备用）**：本文档记录迁移方案设计与实测落地之间的差异，面试讲解时按“设计取舍 → 实测纠偏”叙述；正文中的旧配置/旧方案描述与实测不一致处，以文末“实施纠偏与实测说明”为准。

---

## 一、版本定位与范围

### 1.1 一句话目标

v3 是把 v2 中手写的 LLM 调用层（`LLMutils` 的 OkHttp 拼接）替换为 Spring AI 2.0 框架，同时修复 v2 的四个已知实现缺陷，并新增缓存、异步、混合 RAG 三项能力。v3 不是重写：Controller、DTO、VO、Entity、Mapper、前端全部不动，改动集中在调用层与 Service 编排层。

### 1.2 变更总表

| 模块 | v2 实现 | v3 实现 | 类型 |
|------|---------|---------|------|
| LLM 同步调用 | `LLMutils.chat()`（OkHttp 手拼请求体） | `ChatClient.call()` | 替换 |
| LLM 流式调用 | `LLMutils.chatStream()`（手写 BufferedReader 解析 SSE） | `ChatClient.stream()` | 替换 |
| JSON 结构化输出 | `extractJson()` 三级正则容错 | `.entity(TravelRecommendVO.class)` Structured Output | 替换 |
| Function Calling | 自研 `Tool` 接口 + `ToolRegistry` + 手写主循环 | Spring AI `@Tool` 注解 + 框架托管工具循环 | 替换 |
| tool_calls 流式合并 | `tryParseToolCalls()` 简化拼接（已知缺陷） | 框架内部按 index 合并 | 修复 |
| SSE 线程模型 | `new Thread()` 裸线程 | `@Async` + `ThreadPoolTaskExecutor` 线程池 | 修复 |
| 历史消息加载 | 忽略 tool 消息（"以简化"注释） | 保留 Spring AI `ToolResponseMessage` 语义 | 修复 |
| RAG | 关键词模糊匹配 | 关键词 + Embedding 混合检索（RRF 融合） | 升级 |
| 行程缓存 | 无 | Caffeine `@Cacheable` | 新增 |
| 死代码 | `LLMutils.escapeJson()` | 删除 | 清理 |

### 1.3 明确不做（Out of Scope）


- CORS 收敛（`addAllowedOriginPattern("*")` + 凭证冲突问题）
- LangChain4j、多 Agent、MCP 协议
- 向量数据库（v3 的 Embedding 存 H2 TEXT 列 + 内存余弦，27 条数据量足够）
- 前端改动（Vue 端零修改，接口契约不变）

---

## 二、v2 基线盘点

### 2.1 受影响文件清单

开发前先确认这些文件在当前分支的最新状态：

```
travel-java-server/src/main/java/org/example/traveljavaserver/
├── service/
│   ├── TravelService.java        # 核心改动面：recommend() + doChat()
│   └── RagService.java           # 改造为混合检索
├── tool/
│   ├── Tool.java                 # 已删除（可从 Git 历史中的 v2 基线提交查看）
│   ├── ToolRegistry.java         # 已删除（可从 Git 历史中的 v2 基线提交查看）
│   ├── AttractionSearchTool.java # 改为 @Tool 注解
│   ├── WeatherTool.java          # 改为 @Tool 注解
│   └── SaveTripPlanTool.java     # 改为 @Tool 注解
├── utils/
│   └── LLMutils.java             # 已删除（可从 Git 历史中的 v2 基线提交查看）
└── resources/
    ├── application.yml           # 新增 spring.ai.* 配置
    └── db/schema.sql              # attraction_kb 加 embedding 列
```

### 2.2 v2 已知缺陷（本次修复的依据）

以下四处问题直接来自 v2 源码，是 v3 迁移的直接动因，也是面试时可讲的"为什么迁移"：

| 位置 | 问题 | 后果 |
|------|------|------|
| `TravelService.tryParseToolCalls()` | 流式 tool_calls 分片只做字符串累加，未按 OpenAI 协议的 `index` 字段合并分片 | 工具参数跨帧截断时解析失败，工具调用随机失效 |
| `TravelService.chat()` | `new Thread(...)` 裸线程，无池化、无拒绝策略 | 高并发下线程失控 |
| `TravelService.loadHistoryMessages()` | 过滤条件只保留 user/assistant，tool 消息被丢弃 | 上一轮工具结果在下一轮对话中丢失，LLM 可能重复调工具 |
| `LLMutils.escapeJson()` | 无任何调用方的死代码 | 代码噪音 |

---

## 三、版本与依赖基线

### 3.1 依赖矩阵

| 依赖 | 版本 | 动作 | 说明 |
|------|------|------|------|
| `spring-boot-starter-parent` | 4.0.6 | 保留 | 项目现有基线 |
| `spring-ai-bom` | 2.0.1 | 新增 | Spring AI 2.0.x 要求 Spring Boot 4.0.x/4.1.x 基线，与本项目匹配 |
| `spring-ai-starter-model-openai` | BOM 管理 | 新增 | OpenAI 兼容协议实现（硅基流动兼容） |
| `spring-boot-starter-cache` | 父 POM 管理 | 新增 | 缓存抽象 |
| `caffeine` | 父 POM 管理 | 新增 | 内存缓存实现 |
| `okhttp` | 4.12.0 | 保留 | 仅 legacy 包引用，主链路不再使用 |
| `mybatis-plus-spring-boot4-starter` | 4.0.0 | 保留 | 不变 |
| `h2` | runtime | 保留 | 不变 |

Spring AI 2.0.0 于 2026 年 6 月 GA，明确以 Spring Boot 4.0/4.1 为基线设计；2.0.1 是 2026 年 8 月发布的当前维护版，制品在 Maven Central。参考：[Spring AI 2.0.0 GA 公告](https://spring.io/blog/2026/06/12/spring-ai-2-0-0-GA-available-now/)、[Spring AI 2.0.1 发布公告](https://spring.io/blog/2026/08/21/spring-ai-2-0-1-available-now/)、[官方入门指南](https://docs.spring.io/spring-ai/reference/getting-started.html)。

### 3.2 pom.xml 变更

在 `<properties>` 之后新增 dependencyManagement，在 `<dependencies>` 中追加三个依赖：

```xml
<dependencyManagement>
    <dependencies>
        <dependency>
            <groupId>org.springframework.ai</groupId>
            <artifactId>spring-ai-bom</artifactId>
            <version>2.0.1</version>
            <type>pom</type>
            <scope>import</scope>
        </dependency>
    </dependencies>
</dependencyManagement>

<!-- <dependencies> 内追加 -->
<dependency>
    <groupId>org.springframework.ai</groupId>
    <artifactId>spring-ai-starter-model-openai</artifactId>
</dependency>
<dependency>
    <groupId>org.springframework.boot</groupId>
    <artifactId>spring-boot-starter-cache</artifactId>
</dependency>
<dependency>
    <groupId>com.github.ben-manes.caffeine</groupId>
    <artifactId>caffeine</artifactId>
</dependency>
```

版本由 BOM 统一管理，不要在子依赖上写死版本号。

---

## 四、配置变更

### 4.1 application.yml 变更

```yaml
spring:
  ai:
    openai:
      api-key: ${LLM_API_KEY}                                  # 必填，无默认值
      base-url: ${LLM_BASE_URL:https://api.siliconflow.cn}      # 注意：不带 /v1
      chat:
        options:
          model: ${LLM_MODEL:Pro/zai-org/GLM-5.1}
          temperature: 0.7
      embedding:
        options:
          model: ${EMBEDDING_MODEL:BAAI/bge-large-zh-v1.5}
  cache:
    type: caffeine
    caffeine:
      spec: maximumSize=500,expireAfterWrite=2h

# v2 的 llm.* 三项（api-key/base-url/model）删除；rag.* 与 chat.* 保留
rag:
  top-k: 3
  enabled: true
chat:
  max-history: 8
  max-tool-rounds: 3      # 仅 legacy 路径使用，Spring AI 路径由框架托管
```

### 4.2 两个必踩的坑

**坑 1：base-url 不能带 `/v1`。** v2 的 `llm.base-url` 是 `https://api.siliconflow.cn/v1`，因为手写代码里拼的是 `baseUrl + "/chat/completions"`。Spring AI 的 OpenAI 客户端会自动在 base-url 后拼接 `/v1/chat/completions` 和 `/v1/embeddings`，所以 v3 的 base-url 必须写成 `https://api.siliconflow.cn`。如果照抄 v2 的值会得到 404。若供应商路径确实不同，可覆写 `completions-path` / `embeddings-path` 属性定制。

**坑 2：API Key 校验行为不同。** v2 的 `${LLM_API_KEY:sk-xxx}` 带了默认值兜底；v3 建议去掉默认值，让缺失 Key 时启动即失败（fail-fast），而不是运行时才报 401。启动命令需要先 `export LLM_API_KEY=sk-xxx`。

---

## 五、T1：同步行程生成迁移

### 5.1 新增 ChatClient 配置

新建 `config/SpringAiConfig.java`：

```java
package org.example.traveljavaserver.config;

import org.springframework.ai.chat.client.ChatClient;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class SpringAiConfig {

    @Bean
    public ChatClient chatClient(ChatClient.Builder builder) {
        // Builder 由 starter 自动装配（含 api-key/base-url/model 配置）
        return builder
                .defaultSystem("你是一个专业的旅游规划师，擅长根据用户需求生成详细旅行行程。")
                .build();
    }
}
```

### 5.2 recommend() 改造

v2 的调用链是 `buildTravelPrompt() → llmUtils.chat() → parseTravelResponse()（extractJson 三级容错 + Jackson 反序列化）`。v3 一次调用完成生成 + 解析：

```java
// TravelService.java（改造后）

private final ChatClient chatClient;   // 构造器注入，替换 llmUtils 字段与 @PostConstruct init()

@Cacheable(value = "trips", key = "#city + ':' + #days + ':' + #budget")
public TravelRecommendVO recommend(String city, Integer days, Double budget) {
    TravelRecommendVO result;
    try {
        result = chatClient.prompt()
                .system(SYSTEM_PLANNER)               // 规划师角色 + 输出要求（见 5.3）
                .user(buildTravelPrompt(city, budget, days))
                .call()
                .entity(TravelRecommendVO.class);      // Structured Output：框架生成
                                                       // JSON Schema 指令并自动反序列化
        persistPlan(city, days, budget, result);       // 持久化逻辑不变，抽成私有方法
        return result;
    } catch (Exception e) {
        log.error("[recommend] failed", e);
        TravelRecommendVO err = new TravelRecommendVO();
        err.setSuccess(false);
        err.setError("旅游推荐失败: " + e.getMessage());
        return err;
    }
}
```

### 5.3 Prompt 精简

v2 的 `buildTravelPrompt()` 里手写了完整 JSON 结构描述（约 15 行）并要求"请确保JSON格式正确"。v3 删除这两段，因为 `.entity()` 内部使用 `BeanOutputConverter`，会根据 `TravelRecommendVO` 的字段自动生成格式指令追加到 prompt 末尾。手写的 JSON 描述与框架生成的指令并存反而可能冲突。

保留的 prompt 只需要业务要求（行程安排、交通、预算分配、注意事项），不需要格式约束：

```java
private static final String SYSTEM_PLANNER =
        "你是一个专业的旅游规划师。根据用户提供的城市、预算、天数生成详细行程，" +
        "包含每天上午/下午/晚上的安排、景点介绍、交通建议和预算分配。";
```

### 5.4 退役代码处置

- `TravelService.parseTravelResponse()`、`extractJson()`：从主链路删除
- `LLMutils.chat()`、`buildRequestBody()`：随类整体删除（实际落地按负责人决定不保留源码）
- `LLMutils.escapeJson()`：直接删除（死代码）

协议层对比改为查看 Git 历史中的 v2 基线提交：面试时仍可对照该提交讲清 OpenAI 协议裸调用（请求体结构、SSE 分帧、tool_calls 分片）与框架封装的差异。

---

## 六、T2：工具体系迁移

### 6.1 迁移前后的对比

v2 每个工具实现三个方法：`name()`、`definition()`（手写 OpenAI 协议 JSON Schema）、`execute(String arguments)`（手动解析 JSON 参数字符串）。v3 只需要普通 Bean 方法 + 两个注解，Schema 由框架根据方法签名反射生成：

```java
// tool/AttractionSearchTool.java（改造后）

@Component
@RequiredArgsConstructor
public class AttractionSearchTool {

    private final AttractionKbMapper attractionKbMapper;
    private final ObjectMapper objectMapper = new ObjectMapper();

    @Tool(description = "根据城市名与关键词检索景点知识库，返回匹配的景点和美食信息")
    public String searchAttractions(
            @ToolParam(description = "目标城市，如：北京") String city,
            @ToolParam(description = "搜索关键词，如：历史、美食、公园") String keyword) {
        // 方法体与 v2 execute() 的检索逻辑相同
        LambdaQueryWrapper<AttractionKb> q = new LambdaQueryWrapper<>();
        q.eq(AttractionKb::getCity, city);
        if (keyword != null && !keyword.isEmpty()) {
            q.and(w -> w.like(AttractionKb::getName, keyword)
                     .or().like(AttractionKb::getTags, keyword)
                     .or().like(AttractionKb::getDescription, keyword));
        }
        q.last("LIMIT 5");
        List<AttractionKb> list = attractionKbMapper.selectList(q);
        try {
            return objectMapper.writeValueAsString(list);
        } catch (Exception e) {
            return "{\"error\":\"" + e.getMessage() + "\"}";
        }
    }
}
```

三个工具全部同模式改造。`WeatherTool` 与 `SaveTripPlanTool` 的业务逻辑不动，只换注解外壳。

### 6.2 ToolRegistry 退役

`ToolRegistry` 的"Spring 自动发现所有 Tool Bean"设计在 Spring AI 里是原生能力：`.tools(attractionSearchTool, weatherTool, saveTripPlanTool)` 直接传 Bean 实例，框架完成注册、Schema 生成、参数反序列化（直接映射到方法参数，不再手写 `arguments` 字符串解析）。

`Tool.java` 接口与 `ToolRegistry.java` 已随旧实现一并删除，理由同 5.4；历史实现可在 Git 历史中的 v2 基线提交查看。

### 6.3 面试话术点

这次替换最能体现"理解框架封装了什么"：自研 ToolRegistry 解决的问题（自动发现、Schema 生成、参数绑定）恰好是 Spring AI `@Tool` 的内置能力，迁移过程就是逐项对照的过程。

---

## 七、T3：流式对话迁移

这是 v3 最大的一块改动，直接消灭 v2 的两个缺陷（tool_calls 简化合并、裸线程）。

### 7.1 线程模型：裸线程 → 线程池

新建 `config/AsyncConfig.java`：

```java
package org.example.traveljavaserver.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

import java.util.concurrent.Executor;

@Configuration
public class AsyncConfig {

    @Bean("chatExecutor")
    public Executor chatExecutor() {
        ThreadPoolTaskExecutor ex = new ThreadPoolTaskExecutor();
        ex.setCorePoolSize(4);
        ex.setMaxPoolSize(8);
        ex.setQueueCapacity(50);
        ex.setThreadNamePrefix("chat-");
        ex.setRejectedExecutionHandler(new ThreadPoolExecutor.AbortPolicy());
        ex.initialize();
        return ex;
    }
}
```

### 7.2 chat() 改造

```java
// TravelService.java（改造后核心）

public SseEmitter chat(String sessionId, String userMessage) {
    SseEmitter emitter = new SseEmitter(180_000L);
    selfProxy.doChatAsync(sessionId, userMessage, emitter);   // 见 7.3 自注入说明
    return emitter;
}

@Async("chatExecutor")
public void doChatAsync(String sessionId, String userMessage, SseEmitter emitter) {
    try {
        ensureSession(sessionId);
        saveMessage(sessionId, "user", userMessage, null, null, null);

        // 1) 历史上下文：转为 Spring AI Message 类型
        List<Message> history = loadHistoryMessages(sessionId);   // 返回 List<Message>

        // 2) 混合 RAG 上下文注入 system
        String ragContext = ragService.buildContext(userMessage);
        SystemMessage system = new SystemMessage(buildSystemPrompt(ragContext));

        // 3) 组装 prompt 并交给框架：流式 + 工具循环全部托管
        Prompt prompt = new Prompt(
                new ArrayList<>(List.of(system)) {{ addAll(history); }},
                OpenAiChatOptions.builder()
                        .toolCallbacks(...)   // 或通过 .tools() 传 Bean，见 7.4
                        .build());

        StringBuilder answer = new StringBuilder();
        chatClient.prompt(prompt)
                .tools(attractionSearchTool, weatherTool, saveTripPlanTool)
                .stream()
                .chatResponse()
                .subscribe(
                        chunk -> {
                            String delta = chunk.getResult().getOutput().getText();
                            if (delta != null && !delta.isEmpty()) {
                                answer.append(delta);
                                sendChunk(emitter, delta);
                            }
                            // 工具调用阶段 getText() 为 null，框架执行工具后会继续推送
                        },
                        err -> {
                            log.error("[chat] sessionId={}", sessionId, err);
                            sendError(emitter, err.getMessage());
                        },
                        () -> {
                            saveMessage(sessionId, "assistant", answer.toString(),
                                    null, null, null);
                            sendDone(emitter);
                        });

    } catch (Exception e) {
        sendError(emitter, e.getMessage());
    }
}
```

### 7.3 自注入陷阱

`@Async` 基于 Spring AOP 代理生效，**同类内部直接调用 `doChatAsync()` 不会走代理，注解不生效，仍是同步执行**。两种解法：

1. 自注入：`@Autowired private TravelService selfProxy;`（构造器注入会循环依赖，用字段注入或 `@Lazy`）
2. 把 `doChatAsync` 拆到独立的 `ChatStreamService`，`TravelService` 注入它

推荐解法 2，职责更清晰：`TravelService` 管会话与持久化，`ChatStreamService` 管流式编排。

### 7.4 工具循环托管说明

v2 的 `while (round < maxToolRounds)` 手工循环、`tryParseToolCalls()` 分片拼接、assistant/tool 消息手工回填 messages，在 v3 中全部删除，由 Spring AI 的 ToolCallingManager 接管：

- 流式响应中的 tool_calls 分片由框架按 OpenAI 协议的 `index` 字段合并（修复 v2 最大隐患）
- 工具执行、`tool` 角色消息回填、二次调用 LLM，全部框架内完成
- `chat.max-tool-rounds` 配置仅剩 legacy 路径引用；框架路径如需限制轮数，通过 options 的 tool 执行配置控制

### 7.5 历史消息类型修复

v2 的 `loadHistoryMessages()` 返回 `List<Map<String,Object>>` 且丢弃 tool 消息。v3 返回 Spring AI 的 `Message` 类型体系，并补上 tool 消息：

```java
private List<Message> loadHistoryMessages(String sessionId) {
    // 查询逻辑不变（LambdaQueryWrapper + LIMIT），构造消息时按 role 分发：
    //   "user"      -> new UserMessage(content)
    //   "assistant" -> new AssistantMessage(content)
    //   "tool"      -> ToolResponseMessage(toolCallId, toolName, content)
    // 不再过滤 tool 消息，maxHistory 语义从"8 条消息"调整为"8 条 user/assistant + 其间 tool"
}
```

这样上一轮的工具结果能进入下一轮上下文，LLM 不会重复调用同一工具要相同信息。

---

## 八、T4：混合 RAG

### 8.1 Schema 变更

`db/schema.sql` 中 `attraction_kb` 表追加一列：

```sql
ALTER TABLE attraction_kb ADD COLUMN IF NOT EXISTS embedding TEXT;
-- H2 语法；TEXT 存 JSON 数组形式的 1024 维浮点向量
```

H2 是 `jdbc:h2:mem` 内存库且 `spring.sql.init.mode: always`，每次启动重建，直接把列加进建表语句即可（若用文件模式才需要 ALTER）。`data.sql` 的 27 条种子数据不动，`embedding` 留空，由启动预热填充。

### 8.2 启动预热

新建 `service/EmbeddingWarmUp.java`：

```java
@Component
@RequiredArgsConstructor
@Slf4j
public class EmbeddingWarmUp implements ApplicationRunner {

    private final AttractionKbMapper attractionKbMapper;
    private final EmbeddingModel embeddingModel;   // starter 自动装配
    private final ObjectMapper objectMapper = new ObjectMapper();

    @Override
    public void run(ApplicationArguments args) {
        LambdaQueryWrapper<AttractionKb> q = new LambdaQueryWrapper<>();
        q.isNull(AttractionKb::getEmbedding);
        List<AttractionKb> pending = attractionKbMapper.selectList(q);
        for (AttractionKb a : pending) {
            String text = a.getName() + " " + a.getTags() + " " + a.getDescription();
            float[] vec = embeddingModel.embed(text);
            a.setEmbedding(toJson(vec));
            attractionKbMapper.updateById(a);
        }
        log.info("[embedding] warmed up {} attractions", pending.size());
    }

    private String toJson(float[] vec) {
        try { return objectMapper.writeValueAsString(vec); }
        catch (Exception e) { throw new RuntimeException(e); }
    }
}
```

27 条数据 × Embedding 调用，启动成本约几秒、费用可忽略。

### 8.3 混合检索 + RRF 融合

改造 `RagService.buildContext()`：

```java
public String buildContext(String userMessage) {
    if (!enabled) return "";
    // 1) 关键词路：v2 的 LIKE 检索原样保留，取 Top-10
    List<AttractionKb> kwHits = keywordSearch(userMessage, 10);
    // 2) 向量路：用户消息 embed 后与全表做余弦，取 Top-10
    List<AttractionKb> vecHits = vectorSearch(userMessage, 10);
    // 3) RRF（Reciprocal Rank Fusion）融合两路排名
    List<AttractionKb> fused = rrfMerge(kwHits, vecHits);
    // 4) 取 top-k（默认 3）拼接知识文本，格式与 v2 一致
    return formatContext(fused.subList(0, Math.min(topK, fused.size())));
}

private List<AttractionKb> rrfMerge(List<AttractionKb> kw, List<AttractionKb> vec) {
    final int K = 60;
    Map<Long, Double> score = new HashMap<>();
    Map<Long, AttractionKb> byId = new HashMap<>();
    for (int i = 0; i < kw.size(); i++) {
        score.merge(kw.get(i).getId(), 1.0 / (K + i + 1), Double::sum);
        byId.putIfAbsent(kw.get(i).getId(), kw.get(i));
    }
    for (int i = 0; i < vec.size(); i++) {
        score.merge(vec.get(i).getId(), 1.0 / (K + i + 1), Double::sum);
        byId.putIfAbsent(vec.get(i).getId(), vec.get(i));
    }
    return score.entrySet().stream()
            .sorted(Map.Entry.<Long, Double>comparingByValue().reversed())
            .map(e -> byId.get(e.getKey()))
            .toList();
}
```

`vectorSearch()` 全表加载后内存余弦（27 条 × 1024 维，无性能问题）。选择 RRF 而非分数加权的原因：BM25 分数和余弦相似度量纲不同，直接加权需要调参；RRF 只用排名不用分数，无需归一化。

### 8.4 效果验证

准备 10 组同义改写查询（关键词检索的盲区），对比迁移前后 `buildContext()` 的命中：

| 查询示例 | v2 关键词路 | v3 混合路 |
|---------|------------|----------|
| "帝都的皇家建筑" | 大概率空（无"故宫/皇宫"字面） | 向量路命中故宫 |
| "有哪些好吃的" | LIKE 匹配不到"美食"条目 | 向量路命中美食类条目 |
| "适合拍照的地方" | 空 | 向量路命中高评分景点 |

---

## 九、T5：行程缓存

### 9.1 生效方式

`recommend()` 上的 `@Cacheable(value = "trips", key = "#city + ':' + #days + ':' + #budget")`（见 5.2），配合 `application.yml` 的 Caffeine spec（`maximumSize=500, expireAfterWrite=2h`）。

### 9.2 缓存与持久化的顺序

v2 的 `recommend()` 每次都插入 `trip_plan` 表。加 `@Cacheable` 后命中缓存的方法调用直接返回，不会执行方法体，因此不会重复插入——这是期望行为（相同参数的行程只落库一次，历史列表不出现重复行）。注意副作用：`listRecentTrips()` 展示的"最近生成"语义变为"最近首次生成"。

### 9.3 验证方法

连续两次相同参数调用 `POST /api/travel/recommend`，第二次满足：响应时间显著下降（从 5-15s 降到 <50ms）、H2 控制台无新 INSERT、日志无 LLM 调用记录。

---

## 十、测试计划

### 10.1 单元测试（新增）

| 测试类 | 用例 | 验证点 |
|--------|------|--------|
| `RagServiceTest` | `rrfMerge` 两路有交集/无交集 | 融合排名正确，无重复、无丢失 |
| `RagServiceTest` | 同义词查询（8.4 的 10 组） | 混合路命中数 > 纯关键词路 |
| `EmbeddingWarmUpTest` | 预热后全表 embedding 非空 | 27/27 填充 |
| `TravelServiceTest` | 缓存命中（Mock ChatClient） | 第二次调用不触发 LLM |
| `ChatStreamServiceTest` | loadHistoryMessages 含 tool 消息 | 返回 `ToolResponseMessage` 类型 |

### 10.2 集成测试（新增）

| 用例 | 步骤 | 通过标准 |
|------|------|---------|
| Structured Output | `POST /recommend`（北京/3天/3000） | `success=true`，`dailyItinerary` 长度 3，无 JSON 解析错误 |
| SSE 流式 + 工具 | `POST /chat`："北京有哪些历史景点" | 响应流中出现工具调用提示，最终回答包含知识库景点名 |
| 同轮多工具 | "查下北京天气并搜美食" | 两个工具都执行，无解析失败 |
| 缓存 | 同参数连调两次 recommend | 第二次 <100ms 且无新落库 |
| 混合 RAG | "帝都的皇家建筑" | 回答引用故宫相关条目 |

### 10.3 回归测试（v2 功能不回退）

v2 的 5 个接口全部回归：`/hello`、`/recommend`、`/chat`、`/plans`、`/sessions`，前端四个页面（Home/Detail/Chat/Profile）手工过一遍。`ToolIntegrationTest.java` 中 4 个用例保留——工具的业务逻辑没变，只换了外壳。

---

## 十一、验收标准（DoD）

| # | 标准 | 验证方式 |
|---|------|---------|
| 1 | `mvn clean package` 通过，无 OkHttp 主链路引用（legacy 包除外） | 代码检索 `import okhttp3` 只出现在 `LLMutils` |
| 2 | Structured Output 生效，主链路无 `extractJson` | 代码检索 + 集成测试 |
| 3 | 工具调用流式合并正确（v2 缺陷修复） | 同轮多工具集成测试连续跑 20 次无解析失败 |
| 4 | tool 消息进入多轮上下文 | 单测 5 |
| 5 | 缓存生效 | 集成测试 10.2 第 4 条 |
| 6 | 混合 RAG 同义词命中 | 10 组查询 ≥8 组改善 |
| 7 | 裸线程消除 | 线程名统一 `chat-` 前缀，来自线程池 |
| 8 | 全部回归用例通过 | 10.3 |
| 9 | v2 代码保留在 Git 历史中（不保留标签） | v2 基线提交 |

---

## 十二、开发排期

对应总学习计划阶段 0 的 W3、W5、W6 三周（W4 是 FastAPI 支线，不在本文档范围）：

| 任务 | 计划周 | 预估 | 依赖 |
|------|--------|------|------|
| pom + application.yml + ChatClient Bean | W3 前半 | 0.5 天 | 无 |
| T1 recommend 迁移 + Structured Output + 缓存 | W3 后半 | 1 天 | 上一步 |
| T2 三个工具 @Tool 改造 + ToolRegistry 退役 | W3 | 1 天 | 无 |
| T3 流式迁移 + 线程池 + 自注入拆分 | W5 前半 | 1.5 天 | T2 |
| T3 历史消息 Message 类型修复 | W5 后半 | 0.5 天 | 上一步 |
| T4 schema 变更 + 预热 + 混合 RAG | W6 前半 | 1 天 | 无 |
| 测试补齐 + DoD 核对 + README 更新 | W6 后半 | 1 天 | 全部 |

git 工作流：`main` 保留 v2 基线提交后切 `feature/v3-spring-ai` 分支开发，完成后合回。

---

## 十三、风险与回滚

| 风险 | 概率 | 影响 | 缓解 |
|------|------|------|------|
| Spring AI 2.0 API 与 1.x 教程不一致（2.0 重构了底层） | 中 | 迁移代码编译失败 | 只依据官方 reference docspring.io/spring-ai，不照搬 1.x 博客示例 |
| 硅基流动兼容层路径差异（/v1 拼接） | 中 | 404 | 4.2 坑 1 已说明；必要时覆写 completions-path |
| GLM-5.1 对 Structured Output 偶发不稳 | 低 | recommend 偶发解析失败 | `.entity()` 本身含格式指令重试语义；极端情况查 legacy 日志对照 |
| 流式 + 工具的框架行为与预期不符 | 中 | chat 链路异常 | T3 拆分到独立 ChatStreamService，可单独回退到 legacy 路径 |
| 整体阻塞 | — | — | 回滚方案：`git checkout <v2 基线提交>`，v3 全程在分支上进行，main 不受影响 |

---

## 附：v3 完成后的目录变化

```
org/example/traveljavaserver/
├── config/
│   ├── SpringAiConfig.java      # 新增
│   ├── AsyncConfig.java         # 新增
│   ├── CorsConfig.java          # 不变
│   └── GlobalExceptionHandler.java  # 不变
├── controller/                  # 不变（接口契约不变）
├── dto/ vo/ entity/ mapper/     # 不变（AttractionKb 加 embedding 字段）
├── service/
│   ├── TravelService.java       # 改造
│   ├── ChatStreamService.java   # 新增（从 TravelService 拆出）
│   ├── RagService.java          # 改造（混合检索）
│   └── EmbeddingWarmUp.java     # 新增
└── tool/                        # @Tool 改造，Tool/ToolRegistry 与旧方法已删除
```

---

## 实施纠偏与实测说明（2026-12-29 补充）

本节记录实施时与上文设计不一致的实测结论，冲突处以本节为准：

1. **种子数据条数**：`attraction_kb` 实际为 27 条（覆盖北京、上海、成都、杭州、西安），上文出现的 28 条/28/28 均指此前的误记；另一条是 `chat_session` 的默认欢迎会话。
2. **Spring AI 2.0.1 的 base-url**：实际必须包含 `/v1`（例如 `http://localhost:11434/v1`）。2.0.1 改用 openai-java SDK，不再自动补 `/v1`，照原文写法会 404。
3. **请求级超时**：自动配置的 `OpenAiChatOptions` 默认请求超时为 60s，且仅配置 `spring.ai.openai.timeout` 或 `chat.options.timeout` 不足以覆盖 OkHttp 读写超时。最终在 `SpringAiConfig` 中通过 `ChatClient.defaultOptions(OpenAiChatOptions.builder().timeout(...).maxRetries(...))` 与 `OpenAiHttpClientBuilderCustomizer` 同时设置。
4. **Embedding 接口形态**：阿里云百炼工作空间地址只支持 DashScope 原生路径 `/services/embeddings/text-embedding/text-embedding`，OpenAI 兼容的 `/embeddings` 返回 404；实现使用 `DashScopeEmbeddingClient`，模型为 `qwen3.7-text-embedding`，返回 1024 维向量。
5. **历史消息修复范围**：上文 7.5 只描述转换为 Spring AI 消息类型；实际还需要在每轮工具执行后把 assistant `tool_calls` 与 tool 响应按配对顺序落库，否则下一轮无法重建合法历史。
6. **范围变更**：Entity 与 Mapper 为支持向量字段做了修改，前端 `request.js` 修复了流式首帧丢失与跨分块解析问题，接口地址支持 `VITE_API_BASE_URL`；并非“全部不动”。
7. **流式迁移落地**：实际拆出 `ChatStreamService`，使用 `chatExecutor` 线程池并把下游回调与工具执行调度到 `chat-` 线程；旧 `LLMutils`、`ToolRegistry`、`Tool` 与三个工具的旧 `execute` 方法已按负责人决定彻底删除（协议对比改看 Git 历史中的 v2 基线提交），上文“保留源码”的设计说明不再适用。
8. **验证证据**：实现与验证记录见 `README.md`、`docs/evidence/day1/`、`docs/evidence/day2/` 与 `docs/G2评审结论.md`。
9. **行程生成校验**：模型偶发只返回 `{"success": true}` 或空行程；`TravelPlanner` 现校验 `dailyItinerary` 与每日时段完整性，不合格结果抛出异常、不进入缓存也不落库，避免详情页出现空白行程。
10. **对话展示与标签**：对话页仅展示模型最终回答，后端不再通过 SSE 推送工具调用过程，前端移除了工具卡片；城市选择器因桌面端 Vant Picker 不支持滚轮，改为可滚动网格列表。原 `v2-final` 标签已按要求删除，旧实现改从 Git 历史中的 v2 基线提交查看。
