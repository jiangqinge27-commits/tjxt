# tjxt / aigc-service 本地运行配置（DeepSeek + OpenAI）

本目录是本地开发用的配置模板，不含真实密钥。当前 `tj-aigc` 主链为：

- **DeepSeek API**：路由智能体、业务智能体、通用文本、Tool Calling 和 JSON 输出。
- **OpenAI API**：Embedding、TTS 语音合成、STT 语音识别。
- **MySQL / Redis / Elasticsearch / Nacos**：仍为 `tj-aigc` 的会话、缓存、向量库和配置发现依赖。
- **Ollama**：不再是必选依赖。仅在 OpenAI Key 无法调用 Embedding 时作为本地备用。
- **暂缓能力**：百炼平台智能体、百炼知识库、千问多模态、百炼插件。旧代码保留作参考，不参与当前主链路。

## 1. 配置边界

- `application-local.yml` 负责连接到 Nacos。地址和命名空间保留配套虚拟机默认值，Nacos 用户名/密码改为 `SPRING_CLOUD_NACOS_*` 环境变量。
- `nacos/aigc-service.yaml` 负责 DeepSeek、OpenAI、Elasticsearch 向量库和 AI 会话展示信息，发布到 Nacos 的 `DEFAULT_GROUP`。
- `nacos/prompts/*.txt` 是 `SystemPromptConfig` 启动时直接读取的 7 个提示词，Data ID 就是文件名，Group 为 `DEFAULT_GROUP`。
- `nacos/shared-*.yaml` 是 `aigc-service` 导入的 5 份共享配置模板。配套虚拟机的 Nacos 里通常已有这些配置，**不要直接用本目录覆盖**；只有全新空 Nacos 才导入。
- `shared-mq.yaml`、`shared-seata.yaml`、`shared-xxljob.yaml` 属于其它旧业务服务，由原虚拟机配置提供，本目录未伪造。

## 2. 需要填写的环境变量

1. 复制 `env.example` 为 `local-config/.env.local`，只在后者填写真实值；该文件已被 `.gitignore` 忽略。
2. 必须填写：`TJ_DEEPSEEK_API_KEY`、`TJ_OPENAI_API_KEY`、`TJ_MYSQL_USERNAME`、`TJ_MYSQL_PASSWORD`、`SPRING_CLOUD_NACOS_PASSWORD`；Redis 有认证时还要填写 `TJ_REDIS_PASSWORD`。
3. DeepSeek 默认模型为官方当前模型名 `deepseek-flash`；如果你现有 Key 使用其它模型，通过 `TJ_DEEPSEEK_CHAT_MODEL` 覆盖。
4. OpenAI 的地址、Embedding/TTS/STT 模型名均可通过 `TJ_OPENAI_*` 覆盖。若 OpenAI Key 来自代理，请填写代理提供的 `TJ_OPENAI_BASE_URL` 和可用模型名。
5. 启动 `AIGCApplication` 的进程必须读取这些环境变量；IntelliJ 可在 Run Configuration 的 Environment variables 中设置，终端可执行 `set -a && source local-config/.env.local && set +a`。

Nacos 中保留的 `${TJ_xxx}` 会由启动的 Spring Boot 进程解析，真实 Key、数据库密码不要写入 Nacos 或 Git。

> 公开仓库已移除硬编码的支付私钥、短信 AccessKey、JWT/keystore 密码、Nacos 密码以及测试 JWT。`*.jks` 被 `.gitignore` 排除；运行原认证、支付、短信等服务时，请通过本地环境变量提供自己的凭据。

## 3. 模型分工与兼容性

```text
DeepSeek Key  -> OpenAiChatModel(manual) -> deepSeekChatClient -> Agents / chatText / Tools
OpenAI Key    -> OpenAiEmbeddingModel    -> Elasticsearch VectorStore
OpenAI Key    -> OpenAiAudioSpeech/TranscriptionModel -> AudioController
```

- DeepSeek 与 OpenAI 使用两套独立连接。`tj.ai.deepseek.*` 由 `SpringAIConfig` 手动创建 DeepSeek ChatModel，`spring.ai.openai.*` 交给 Spring AI 自动配置，避免把 DeepSeek 的 Key/地址误用于 OpenAI Embedding 或音频。
- OpenAI Embedding 默认 `text-embedding-3-small`，请求维度显式设为 `1024`，与 Elasticsearch 索引保持一致。
- 如果 OpenAI Key 不能调用 Embedding，可改用本地 Ollama：安装后用 `ollama pull bge-m3` 拉取模型，再将 `aigc-service.yaml` 中 OpenAI embedding 设为 `false`、Ollama embedding 设为 `true`。换 Embedding 模型后需要重建 ES 索引并重新导入课程向量。
- 语音接口使用 OpenAI Audio；如果代理不提供 TTS/STT，将 `TJ_AI_AUDIO_ENABLED=false`，核心文本、工具和 RAG 不受影响。

## 4. 配套虚拟机场景的最小导入顺序

1. 启动配套虚拟机并确认可访问 `192.168.150.101:8848`、`3306`、`6379`、`19200`，本机可访问 OpenAI 和 DeepSeek API。
2. 在虚拟机 Nacos 的目标命名空间、`DEFAULT_GROUP` 新建或更新 `aigc-service.yaml`。若已有旧版百炼配置，先备份再替换。
3. 将 `nacos/prompts/` 中 7 个 `.txt` 分别按同名 Data ID 发布到同一 Group。
4. 确认 `chat_session` 表存在；没有时执行 `sql/tj_aigc.sql`。
5. 先启动 `tj-gateway`，再启动 `tj-aigc`。课程查询、预下单等工具还需要 `tj-course`、`tj-trade`、`tj-auth` 等配套服务。

## 5. 验证

- `aigc-service` 端口为 `8094`，网关路由前缀 `/ais/**`。
- 在 `tjxt` 目录运行 `python3 local-config/check_config.py` 检查配置与必填变量；加 `--allow-missing-secrets` 只做静态检查。脚本不会调用任何云模型接口。
- 仓库里的 `logs/aigc-service/spring.log` 是历史上在配套虚拟机上成功运行的记录，提示词文件从最近一次完整启动记录整理，不含 API Key 或登录令牌。
- DeepSeek 负责文本与工具；OpenAI 负责 Embedding 和音频；不需要百炼 Key，也不强制安装 Ollama。
