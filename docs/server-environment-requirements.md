# tjxt 自用服务器环境配置需求书

> 文档版本：v1.0（2026-12-16）  
> 执行对象：服务器端智能助手  
> 项目仓库：https://github.com/jiangqinge27-commits/tjxt  
> 目标：在一台自用服务器上提供可复现、可隔离、可备份的运行环境。先完整交付 tj-aigc（AI 助手微服务）及其依赖，再为迁移 tjxt 全部业务微服务补齐条件。

## 0. 执行原则与交付边界

1. 本文件是服务器配置与验收需求。优先使用 Docker Engine + Docker Compose v2；只有服务器无法使用容器时，才使用 systemd 直接运行同版本组件，并说明差异。
2. 分阶段交付：
   - **P0（必须完成）**：MySQL、Redis、Nacos、Elasticsearch 8、Ollama（本地 Embedding）、tj-aigc 服务、安全隔离、健康检查、备份和验收报告。
   - **P1（业务工具链）**：tj-gateway、tj-auth、tj-course、tj-trade 等，使课程查询、咨询和预下单工具可联调的环境。
   - **P2（完整套件）**：其余业务微服务及 RabbitMQ、XXL-Job、Seata、旧版搜索 Elasticsearch 等。必须以用户补充的完整数据库脚本、Nacos 配置和第三方凭据为前提。
3. 不要伪造缺失的数据库数据、Nacos 业务配置、第三方密钥或支付凭据。缺少项明确列为 BLOCKED，并说明需要用户提供什么。
4. 所有真实密钥、密码、Token 只在服务器本机安全文件或密钥管理器中生成/保存，权限至少 600。禁止把真实值写入 Git、Nacos 明文、日志、验收报告或聊天回复。
5. 安装前先只读检查服务器系统、CPU 架构、内存、磁盘、端口占用、Docker 状态和已有服务，避免覆盖已有业务。所有破坏性操作（删除卷、重建数据库、清空数据目录）必须先征得用户同意。
6. 不修改与本项目无关的已有服务；不要更换系统默认 Python/Java，除非先说明影响。

## 1. 已验证基线与已知限制

本机已验证以下版本和链路，服务器应保持兼容：

| 组件 | 已验证版本 | 说明 |
|---|---:|---|
| JDK | OpenJDK 17 | tjxt 全部服务使用 Java 17 |
| Maven | 3.9+ | 构建 tj-aigc；服务器可用 Maven 3.9/3.10 或 CI 预构建 |
| MySQL | 8.0.46 | 连接器 mysql-connector-java 8.0.23 |
| Redis | 8.2.13 | Spring Data Redis + Redisson 3.13.6 |
| Nacos | 2.3.2 | 单机模式，开启鉴权；客户端使用 8848 + gRPC 9848/9849 |
| Elasticsearch（向量） | 8.15.5 | tj-aigc 使用 elasticsearch-java 8.15.5；索引维度 1024 |
| Ollama | 0.40.22（本机验证版） | 用于生成 bge-m3 的 1024 维 Embedding |
| Spring Boot | 3.3.5 | 项目父工程 |
| Spring Cloud | 2023.0.3 | 项目父工程 |
| Spring Cloud Alibaba | 2023.0.3.2 | Nacos/Sentinel 等 |
| Spring AI | 1.0.0-M6 | spring-ai-alibaba-starter 1.0.0-M6.1 |

已知事实与限制：

- DeepSeek 负责 Chat、路由智能体、业务智能体和 Tool Calling。DeepSeek base URL 为 https://api.deepseek.com；Spring AI 会拼接 /v1/chat/completions，base URL 不要以 /v1 结尾。
- OpenAI 兼容 Key 已验证可访问，但用户当前 Codex-Pro 分组只提供 Chat/Image 模型，不支持 text-embedding-3-small，也没有 TTS/STT。完整 RAG 方案使用本机 Ollama + bge-m3 提供 Embedding；语音接口关闭。
- OpenAI base URL 必须写到域名根（例如 https://api.sudocode.chat），Spring AI 会追加 /v1/embeddings、/v1/audio/...，不能写成 .../v1。
- 关闭百炼自动配置必须使用 spring.ai.dashscope.* 前缀，不是 spring.ai.alibaba.dashscope.*。chat、embedding、image、rerank、audio.transcription、audio.synthesis 全部 enabled: false。
- tj-aigc 必须使用本地提交 2e7b23e 或包含同等修复的版本：移除 deepSeekChatModel 对不存在的 ObservationRegistry Bean 的强注入；修复 DashScope 前缀；清理 7 份提示词中混入的重复日志文本。若远端 main 尚未包含该提交，请向用户确认最新源码包或先同步。
- Nacos 共需 6 份 YAML + 7 份 Prompt，共 13 个 Data ID，全部位于目标 namespace 的 DEFAULT_GROUP。
- 直接调用 tj-aigc 非公开接口做验收时需要请求头 user-info: 1（生产由 tj-gateway 鉴权后注入，外部客户端不可伪造）。/chat/text 在 tj-aigc 中排除了登录拦截。

## 2. P0：服务器端完整 AI 环境要求

### 2.1 资源与目录

推荐服务器至少 4 核 CPU、8GB 内存、40GB 可用磁盘。最低 4GB 内存时 Ollama bge-m3 与 ES 同时驻留可能吃紧，请先报告资源评估，不得直接 OOM。

建议目录（不属于 Git 仓库）：

~~~text
/opt/tjxt/
├── compose.yaml                 # 基础设施及 tj-aigc 容器编排
├── .env                         # 服务器密钥，chmod 600，禁止提交
├── nacos-configs/               # 从仓库模板准备并发布的配置副本
├── app/                         # tj-aigc.jar（或由镜像构建）
├── data/                        # 各组件持久化数据目录/卷
├── backups/                     # 备份文件
├── scripts/                     # 初始化、健康检查、备份恢复脚本
└── logs/                        # 组件运行日志（含轮转）
~~~

使用 Docker 命名卷或上述持久化目录均可；重启、更新镜像、重建容器不得丢失 MySQL、Redis、Nacos、Elasticsearch、Ollama 数据。所有容器设置 restart: unless-stopped，并配置日志轮转。

### 2.2 服务、版本、端口与网络

| 服务 | 版本要求 | 容器内端口 | 宿主机暴露要求 | 持久化 |
|---|---|---:|---|---|
| MySQL | 8.0.x，优先 8.0.46 | 3306 | 仅 127.0.0.1:3306 或私网/VPN | /var/lib/mysql 数据卷 |
| Redis | 8.2.x，优先 8.2.13 | 6379 | 仅 127.0.0.1:6379 或私网/VPN | AOF/RDB 数据卷 |
| Nacos | 2.3.2 | 8848、9848、9849 | 仅 127.0.0.1 或私网/VPN | Nacos home/data 数据卷 |
| Elasticsearch 向量 | 8.15.5 | 9200（可映射宿主机 19200） | 仅 127.0.0.1/VPN；勿公网裸奔 | indices 数据卷 |
| Ollama | 0.40.22 或更新稳定版 | 11434 | 仅 127.0.0.1 或私网/VPN | 模型目录数据卷 |
| tj-aigc | 当前仓库 tjxt/tj-aigc | 8094 | 默认仅私网/VPN；需网关时再对反代开放 | 无状态；日志卷 |

安全要求：

- 服务器防火墙/安全组默认拒绝 3306、6379、8848、9848、9849、9200/19200、11434 的公网入站。只允许 SSH 端口（建议密钥登录、禁 root 密码）、80/443（若确有 HTTPS 入口）及用户明确需要的端口。
- 云安全组与本机 ufw/firewalld 必须同时配置，不能只依赖 Docker 的端口映射。
- 所有宿主机端口绑定 127.0.0.1、Docker 内部网络或 Tailscale/WireGuard 私网地址，禁止使用 0.0.0.0 暴露中间件到公网。
- 组件间使用独立 Docker 网络（如 tjxt-net）和稳定服务名：tjxt-mysql、tjxt-redis、tjxt-nacos、tjxt-es-vector、tjxt-ollama、tjxt-aigc。容器内用服务名访问，宿主机调试用 127.0.0.1 或 VPN 地址。
- 公网访问网关/前端时通过带 TLS 的反向代理；中间件不经公网反代。

### 2.3 开发/生产隔离（硬性要求）

P0 至少创建开发环境；迁移正式业务前创建生产环境：

| 资源 | 开发环境（供 Mac/IDE 联调） | 生产环境 |
|---|---|---|
| Nacos 命名空间 | tjxt-dev（独立 namespace ID） | tjxt-prod（独立 namespace ID） |
| MySQL 数据库 | tj_aigc_dev 或 tj_aigc（独立实例/库） | tj_aigc_prod 或正式库名 |
| MySQL 账号 | tjxt_dev 最小权限用户 | tjxt_prod 独立账号 |
| Redis | 独立 DB 或独立实例/ACL 用户 | 独立实例/DB/ACL 用户 |
| ES 向量索引 | spring-ai-document-index-dev | spring-ai-document-index-prod |
| Ollama | 可共用服务 | 可共用服务，模型固定 |
| Nacos 账号 | 专用 dev 账号 | 专用 prod 账号 |
| 应用环境文件 | /opt/tjxt/dev.env | /opt/tjxt/prod.env |

Nacos namespace ID 可以使用控制台生成的 UUID。应用必须同时设置 discovery.namespace 与 config.namespace 指向同一个目标 namespace，不能把开发实例注册进生产命名空间。若 application-local.yml 中固定的旧 namespace 未被环境变量覆盖，请检查并确保部署环境变量生效；必要时由用户批准后修改配置模板。

### 2.4 MySQL 要求

1. 使用 MySQL 8.0.x，字符集 utf8mb4、排序规则 utf8mb4_unicode_ci，时区 Asia/Shanghai。
2. 初始化脚本来源：仓库 local-config/sql/tj_aigc.sql（在 P0 目标库执行；若开发库名为 tj_aigc_dev，先替换 USE/库名）。至少创建库 tj_aigc（或对应环境库）和表 chat_session，字段与索引必须与脚本一致。
3. 不允许应用使用无密码 root 或 root 远程登录。设置强随机 root 密码仅用于服务器本地管理；为应用创建最小权限账号，仅授予目标库必要 DML/DDL 权限，禁止访问其它库。
4. 连接串模板由 Nacos shared-mybatis.yaml 占位符解析：
   jdbc:mysql://HOST:3306/DB?useUnicode=true&characterEncoding=utf8&serverTimezone=Asia/Shanghai&useSSL=false&allowPublicKeyRetrieval=true
   生产环境如启用 TLS，应调整 useSSL 与证书参数并重新验收。
5. 容器健康检查使用 mysqladmin ping 或 SELECT 1；P0 至少每天一次 mysqldump 到 backups/，保留不少于 7 天。

### 2.5 Redis 要求

1. Redis 8.2.x；设置强随机 requirepass（应用通过 TJ_REDIS_PASSWORD 获取）。
2. 持久化：appendonly yes、appendfsync everysec，同时保留 RDB 快照；数据卷持久化。
3. 绑定 127.0.0.1/Docker 私网/VPN；禁止公网访问。未认证访问必须被拒绝（NOAUTH），认证后 PING 返回 PONG。
4. 开发和生产使用不同实例、不同 DB 或 ACL 用户；模板支持 spring.data.redis.database，可用 TJ_REDIS_DATABASE 区分。
5. 不要把密码写入仓库或 Nacos 明文。

### 2.6 Nacos 要求

1. 版本固定 2.3.2，单机模式。当前规模可持久化内嵌存储；若改用 MySQL 存储，另建 nacos_config 库并按 2.3.2 官方脚本初始化，不得与业务库混用。
2. 开启鉴权：
   - 启用 Nacos auth；为项目创建独立 dev/prod 应用账号，不要长期使用默认 nacos/nacos；
   - 配置强随机 JWT token secret key（Base64，至少 32 字节随机源）及 server identity key/value；
   - 关闭匿名访问；管理控制台只允许 SSH 隧道/VPN/受保护反代访问。
3. 目标命名空间必须存在。配置按 Data ID + Group + Namespace 精确定位，全部发布到 DEFAULT_GROUP。
4. 必须发布到目标命名空间的 13 个 Data ID：

YAML（6 个）：

~~~text
aigc-service.yaml
shared-spring.yaml
shared-redis.yaml
shared-logs.yaml
shared-feign.yaml
shared-mybatis.yaml
~~~

Prompt（7 个，纯文本）：

~~~text
system-chat-message.txt
route-agent-system-message.txt
recommend-agent-system-message.txt
buy-agent-system-message.txt
consult-agent-system-message.txt
knowledge-agent-system-message.txt
text-system-chat-message.txt
~~~

5. 模板来源：仓库 local-config/nacos/ 和 local-config/nacos/prompts/。必须使用已清理重复日志文本的提示词（文件中不得出现“成功，内容为：”重复段）。模板中的 ${TJ_...} 占位符保留在 Nacos 中，由应用进程环境变量解析；不要把真实 Key/密码写进 Nacos。
6. **aigc-service.yaml 的服务器目标状态（覆盖仓库里旧的 OpenAI Embedding 默认值）**：

~~~yaml
spring:
  elasticsearch:
    uris: ${TJ_ELASTICSEARCH_URIS:http://127.0.0.1:19200}
  ai:
    dashscope:
      chat: { enabled: false }
      embedding: { enabled: false }
      image: { enabled: false }
      rerank: { enabled: false }
      audio:
        transcription: { enabled: false }
        synthesis: { enabled: false }
    openai:
      base-url: ${TJ_OPENAI_BASE_URL:https://api.openai.com}
      api-key: ${TJ_OPENAI_API_KEY}
      chat: { enabled: false }
      embedding: { enabled: false }
      audio:
        speech: { enabled: false }
        transcription: { enabled: false }
    ollama:
      base-url: ${TJ_OLLAMA_BASE_URL:http://127.0.0.1:11434}
      chat: { enabled: false }
      embedding:
        enabled: true
        options:
          model: ${TJ_OLLAMA_EMBEDDING_MODEL:bge-m3}
    vectorstore:
      elasticsearch:
        initialize-schema: true
        index-name: ${TJ_ES_VECTOR_INDEX:spring-ai-document-index}
        dimensions: 1024
tj:
  ai:
    audio:
      enabled: ${TJ_AI_AUDIO_ENABLED:false}
    deepseek:
      base-url: ${TJ_DEEPSEEK_BASE_URL:https://api.deepseek.com}
      api-key: ${TJ_DEEPSEEK_API_KEY}
      chat:
        options:
          model: ${TJ_DEEPSEEK_CHAT_MODEL:deepseek-flash}
          temperature: 0.3
~~~

上面是覆盖片段；完整 aigc-service.yaml 还要保留 tj.ai.session 标题/描述/6 个 examples 等字段，可从仓库模板合并后发布。若用户后续提供支持 Embedding/TTS/STT 的 OpenAI 分组或其它 Embedding 服务，可以偏离 Ollama 配置，但必须同步调整维度、重建索引并重新验收，严禁混用不同向量模型的数据。

7. 其余 5 份 shared YAML 使用仓库 local-config/nacos 模板原样发布。shared-mybatis.yaml 和 shared-redis.yaml 引用 TJ_MYSQL_*、TJ_REDIS_* 环境变量，不要写死真实密码。
8. Nacos readiness 接口返回 200 OK；目标 namespace 中可读取 13 份配置且内容与发布副本一致；控制台可见 tj-aigc 注册在目标 namespace。

### 2.7 Elasticsearch 8（向量库）要求

1. 版本必须为 8.15.5（与 tj-aigc 客户端匹配），单节点 discovery.type: single-node；集群名可为 tjxt-local/tjxt-dev/tjxt-prod。
2. 持久化 path.data；建议堆内存 -Xms512m -Xmx512m（内存充足可 1g），禁止默认过大堆。
3. 只绑定容器网络、127.0.0.1 或 VPN；生产环境如非纯回环运行，开启 xpack.security（TLS + 认证）并同步配置客户端凭据。不要将未认证 ES 暴露公网。
4. 索引由 tj-aigc VectorStore 初始化时自动创建：名称由 TJ_ES_VECTOR_INDEX 指定，dense_vector 维度必须为 1024、相似度 cosine（与 Spring AI 默认一致）。禁止手工创建维度不一致的同名索引。
5. 验收：GET / 返回 8.15.5；_cluster/health 为 green；应用启动后目标索引存在且 mapping 中 dense_vector dims=1024；/embedding 写入测试文档后 _count > 0。

### 2.8 Ollama（本地 Embedding）要求

1. 当前 OpenAI 兼容 Key 分组不支持 Embedding，P0 完整 AI 环境必须配置 Ollama。若用户明确提供并授权其它 Embedding 服务，可替换，但必须保证向量空间、维度 1024 与重建索引要求。
2. Ollama 仅监听 127.0.0.1:11434 或容器内部网络；绑定持久化模型目录（如 /opt/tjxt/data/ollama/models），可设置 OLLAMA_HOST=127.0.0.1:11434。
3. 拉取 bge-m3：ollama pull bge-m3。模型约 1.2GB，必须确认磁盘；模型名固定为 bge-m3，或通过 TJ_OLLAMA_EMBEDDING_MODEL 指定同名已安装模型。
4. 验收：ollama list 包含 bge-m3；调用 /api/embed（或 /api/embeddings）得到长度为 1024 的向量；Spring Boot 使用的 EmbeddingModel 为 ollamaEmbeddingModel，不能再出现 dashscopeEmbeddingModel 或 OpenAI EmbeddingModel 冲突。
5. 若服务器内存/磁盘不足以运行 bge-m3，停止并报告用户，不要静默关闭 RAG 或换用其它维度模型。

### 2.9 tj-aigc 应用部署要求

1. 构建：在仓库根目录用 JDK 17 执行 Maven 打包（-pl tj-aigc -am -DskipTests package），产物 tj-aigc/target/tj-aigc.jar；或在服务器从源码构建/容器化，但源码必须包含提交 2e7b23e。
2. 启动方式：容器优先，镜像基础 JDK 17；也可 systemd 运行 java -Xms256m -Xmx512m -jar /opt/tjxt/app/tj-aigc.jar。进程异常退出自动重启，日志固定目录并轮转。
3. 运行 Profile：SPRING_PROFILES_ACTIVE=local（当前仓库 local profile 支持环境变量覆盖旧虚拟机地址；服务器必须注入下列环境变量）。建议后续将硬编码 192.168.150.101 改为占位符，但不阻塞部署，只要变量生效并实测。
4. 应用端口 8094；仅向私网/反代/容器网络开放，不直接公网开放。
5. 环境变量（真实值由用户私下提供或服务器本机生成；主机名按容器/宿主机场景填写）：

| 环境变量 | 必填 | 示例/说明 |
|---|---|---|
| SPRING_PROFILES_ACTIVE | 是 | local |
| SPRING_CLOUD_NACOS_SERVER_ADDR | 是 | 容器内 tjxt-nacos:8848；宿主机 127.0.0.1:8848 |
| SPRING_CLOUD_NACOS_DISCOVERY_NAMESPACE | 是 | 目标 dev/prod namespace ID |
| SPRING_CLOUD_NACOS_CONFIG_NAMESPACE | 是 | 与 DISCOVERY_NAMESPACE 相同，保证配置隔离 |
| SPRING_CLOUD_NACOS_USERNAME / PASSWORD | 是 | 专用 Nacos 应用账号与强密码 |
| SPRING_CLOUD_NACOS_DISCOVERY_IP | 是 | Nacos 中注册给其它服务访问的本服务 IP，必须从网关/其它容器可达，不能盲填 127.0.0.1 |
| TJ_MYSQL_HOST / PORT / USERNAME / PASSWORD | 是 | 容器内 host=tjxt-mysql，端口 3306；密码为专用应用账号密码 |
| TJ_REDIS_HOST / PORT / PASSWORD / DATABASE | 是 | 容器内 host=tjxt-redis，6379；开发/生产不同 DB/实例 |
| TJ_ELASTICSEARCH_URIS | 是 | 容器内 http://tjxt-es-vector:9200；宿主机/隧道 http://127.0.0.1:19200 |
| TJ_ES_VECTOR_INDEX | 是 | spring-ai-document-index-dev / spring-ai-document-index-prod |
| TJ_DEEPSEEK_API_KEY | 是 | 用户提供的 DeepSeek Key，只存服务器 secret |
| TJ_DEEPSEEK_BASE_URL | 是 | https://api.deepseek.com（无 /v1） |
| TJ_DEEPSEEK_CHAT_MODEL | 是 | deepseek-flash（用户确认的可用模型名） |
| TJ_OPENAI_API_KEY | 是（占位符解析需要） | 用户提供的 OpenAI 兼容 Key；当前关闭 OpenAI Embedding/音频自动配置，不要用于嵌入 |
| TJ_OPENAI_BASE_URL | 是（占位符解析需要） | https://api.sudocode.chat（不要带 /v1） |
| TJ_OLLAMA_BASE_URL | 是 | 容器内 http://tjxt-ollama:11434；宿主机 http://127.0.0.1:11434 |
| TJ_OLLAMA_EMBEDDING_MODEL | 是 | bge-m3 |
| TJ_AI_AUDIO_ENABLED | 是 | false（当前 Key 无 TTS/STT；有可用音频模型后再开启并验收） |

不要配置 TJ_DASHSCOPE_API_KEY，当前主链路不需要百炼。真实 DeepSeek/OpenAI Key 若在服务器复用，必须确认用户授权，禁止从本机明文复制到报告或日志。

6. 应用启动后日志必须包含：
   - Load config[dataId=aigc-service.yaml, group=DEFAULT_GROUP] success 及 5 个 shared 配置加载成功；
   - 7 份 Prompt 读取成功且内容无重复段；
   - Tomcat started on port 8094；
   - nacos registry, DEFAULT_GROUP aigc-service <正确 IP>:8094 register finished；
   - Started AIGCApplication。
7. 不能只验证进程存在：必须执行第 3 节接口验收。

### 2.10 安全、日志与备份

1. SSH 优先密钥认证，禁用 root 密码登录（若用户当前依赖密码，先报告并征得同意）；可加 Fail2ban/类似防护。
2. 所有 .env、密钥文件 chmod 600，属主为部署用户；Compose 配置不硬编码密钥；Git 仅含示例占位符。
3. 备份：
   - MySQL：每日 mysqldump，保留 7 天，至少验证一次恢复；
   - Nacos：导出目标 namespace 配置到 backups/nacos/（只导模板/非敏感配置，确认不含密钥值）；
   - Redis：AOF/RDB 持久化并备份；
   - Elasticsearch：生产做 snapshot，开发可重放 /embedding 数据；
   - Ollama：记录模型名与版本，模型可重拉。
4. 日志轮转，禁止打印 API Key/Authorization；验收报告不可含密钥值。
5. 对外提供 HTTPS 时由 Nginx/Caddy 配置 TLS 与访问控制；前端未部署时只向受信任来源开放 API。

## 3. P0 验收标准（逐项实测并交付结果）

### 3.1 基础设施验收

~~~bash
# 版本与健康（宿主机端口映射按实际环境调整）
mysql --version                        # 8.0.x
redis-server --version                 # 8.2.x
curl -fsS http://127.0.0.1:8848/nacos/v1/console/health/readiness   # 200 OK
curl -fsS http://127.0.0.1:19200/     # version.number = 8.15.5
curl -fsS http://127.0.0.1:19200/_cluster/health                    # status green
curl -fsS http://127.0.0.1:11434/api/version                         # Ollama 响应
# MySQL 表
mysql -h 127.0.0.1 -u "$TJ_MYSQL_USERNAME" -p -e "USE tj_aigc; SHOW TABLES; DESCRIBE chat_session;"
# Redis 鉴权
redis-cli -h 127.0.0.1 -p 6379 PING                                  # 未认证应 NOAUTH
REDISCLI_AUTH=... redis-cli -h 127.0.0.1 -p 6379 PING                # PONG
# 端口暴露面
ss -lntp                                                             # 中间件端口不得监听 0.0.0.0 公网
docker compose ps                                                    # 所有容器 healthy/running
~~~

### 3.2 Nacos 数据验收

- 目标 dev namespace 存在且与生产 namespace 隔离。
- DEFAULT_GROUP 中存在第 2.6 节列出的 6 个 YAML 和 7 个 Prompt，内容校验一致。
- aigc-service.yaml 中 OpenAI embedding/audio 已关闭、Ollama embedding 已开启、DashScope 全部关闭、ES 索引名与维度正确。
- 真实 API Key 在 Nacos 中只以 ${...} 占位形式出现，未出现真实明文。

### 3.3 应用与业务链路验收

启动 tj-aigc 后依次验证（服务器本地 curl；非 /chat/text 接口加 -H 'user-info: 1'）：

1. GET /session/hot?n=3 → HTTP 200，返回 3 个示例问题（来自 Nacos 配置）。
2. POST /session?n=2 → HTTP 200，返回 sessionId；MySQL 新行写入成功。
3. POST /chat/text，Content-Type: text/plain，body 为最小问题（如“请只回复：通过”）→ HTTP 200，返回 DeepSeek 响应。该步骤产生极少量模型费用，必须控制长度。
4. POST /chat，JSON {"question":"你好","sessionId":"<步骤2得到的sessionId>"}，Accept: text/event-stream → HTTP 200 text/event-stream，包含 eventType 1001 数据事件及 1002 停止事件；Redis 出现 CHAT:用户_会话 列表；MySQL 会话 title 更新。
5. POST /embedding?messages=测试文本（带 user-info: 1）→ HTTP 2xx；ES 目标索引新增向量文档，_count 增加；使用 Ollama 而非 OpenAI Embedding。
6. TJ_AI_AUDIO_ENABLED=false 时 /audio/* 未暴露且不是故障；若提供可用 TTS/STT Key 并开启，则另做 TTS/STT 验收。
7. 应用日志无 Connection refused、NoSuchBeanDefinition、NonTransientAiException、duplicate EmbeddingModel、Nacos 401/403 等阻断错误。
8. 验收完成后保留最小测试数据或清理测试会话；不得删除用户已有数据。

### 3.4 交付报告格式

服务器端智能助手完成后向用户提供：

- 服务器环境摘要：OS、架构、CPU、内存、磁盘、Docker/Compose 版本。
- 各服务版本、容器名/服务名、端口绑定地址（不写密钥）。
- 配置路径：/opt/tjxt/compose.yaml、.env、dev/prod namespace、数据库、索引、模型目录。
- 验收结果表：按第 3 节逐项 PASS/FAIL；FAIL 给出脱敏后的原始错误摘录。
- 备份命令与恢复演练结果。
- 未完成/待用户提供项列表：完整业务库 SQL、shared-mq/shared-xxljob/shared-seata 内容、第三方支付/短信/OSS/VOD 凭据等。
- 本机 Mac 连接 dev 环境的 SSH 隧道命令或 Tailscale 地址（不含密码）。

## 4. P1/P2：完整 tjxt 业务套件迁移要求

P0 只交付 tj-aigc 与它的依赖。完整 tjxt 还包括多个业务微服务，必须按下列资源准备；缺少用户数据/配置时只做准备和报告，不虚构内容。

### 4.1 服务、端口、数据库（来自仓库 application.yml）

| 模块/服务 | 端口 | 数据库（若需要） | 备注 |
|---|---:|---|---|
| tj-auth / auth-service | 8081 | tj_auth | 需要 keystore/JWT 密钥 |
| tj-user / user-service | 8082 | tj_user | |
| tj-search / search-service | 8083 | tj_search | 使用旧版 ES 7.12.1，端口 9200 |
| tj-media / media-service | 8084 | tj_media | 阿里云 OSS/VOD 凭据按需 |
| tj-message / message-service | 8085 | tj_message | 阿里云短信凭据按需；依赖 MQ |
| tj-course / course-service | 8086 | tj_course | 依赖 MQ、XXL-Job、Seata |
| tj-pay / pay-service | 8087 | tj_pay | 支付宝/微信支付凭据按需 |
| tj-trade / trade-service | 8088 | tj_trade | 依赖 MQ、XXL-Job；RabbitMQ 延迟交换机 |
| tj-exam / exam-service | 8089 | tj_exam | 依赖 MQ、XXL-Job、Seata |
| tj-learning / learning-service | 8090 | tj_learning | 依赖 MQ、XXL-Job |
| tj-remark / remark-service | 8091 | tj_remark | 依赖 MQ |
| tj-promotion / promotion-service | 8092 | tj_promotion | 依赖 MQ、XXL-Job |
| tj-data / data-service | 8093 | tj_data | 依赖 MQ、XXL-Job |
| tj-aigc / aigc-service | 8094 | tj_aigc | P0 范围 |
| tj-gateway / gateway-service | 10010 | 无 | 路由 /ais/** 等；需在私网/反代后 |

### 4.2 P1/P2 额外基础设施（P0 不强制）

- **RabbitMQ 3.x**：Spring AMQP；必须启用 rabbitmq_delayed_message_exchange 插件，支持 x-delayed-message 与 x-delay（tj-trade 等使用）。管理端口 15672 不得公网开放。需要用户/原虚拟机提供 shared-mq.yaml，并配置账号、vhost、队列/交换机定义。
- **XXL-Job Admin 2.3.1**：对应 xxl-job-core 2.3.1；需要 shared-xxljob.yaml（tj.xxl-job.admin.address/accessToken/executor 配置）及对应数据库初始化。管理后台不得公网裸奔。
- **Seata TC 1.5.1**：对应 spring-cloud-starter-alibaba-seata；需要 shared-seata.yaml 及 Nacos 注册/配置，安装并初始化 Seata 存储。版本与 tx-service-group 必须与用户提供的配置一致。
- **旧版 Elasticsearch 7.12.1**：tj-search 使用 elasticsearch-rest-high-level-client 7.12.1，配置中默认地址为宿主机 9200；与 tj-aigc 的 ES 8.15.5（宿主机 19200）必须分开部署，不能共用一个进程或混用数据目录。
- **数据与配置缺口**：仓库目前只有 tj_aigc.sql，没有其它业务库 schema/数据 dump；仅有 shared-spring/redis/logs/feign/mybatis 模板，没有 shared-mq/shared-xxljob/shared-seata 的真实内容；也没有各业务服务在 Nacos 中的完整 service.yaml。迁移 P1/P2 前，必须向用户索取课程虚拟机/原环境导出的 SQL、Nacos 配置与第三方凭据。
- **第三方能力**：阿里云 OSS/VOD、短信、支付宝、微信支付、JWT keystore 等只有在用户提供真实配置并明确启用时才能配置验收；不要把 .env.example 占位符当可用凭据。
- **Sentinel**：部分服务有依赖；若用户要求流控/熔断控制台再补充安装并配置，不作为 P0 阻塞项。

### 4.3 P1/P2 验收原则

- 先验证网关路由：/ais/** 能到达 aigc-service；再做登录/鉴权、课程查询、课程咨询、预下单等工具链。
- 每个业务库必须具备有效 schema 与必要基础数据，否则课程工具无法返回正确结果。
- 使用独立开发库/命名空间迁移测试；确认完成前不要切换正式入口。
- 所有服务版本/端口/配置列表留档；涉及支付、短信、外部媒体上传等产生费用或副作用的测试须经用户明确授权。

## 5. 本机 Mac 快速开发对接要求

服务器 P0 完成后，为 Mac 本地开发准备：

1. 只向用户提供开发环境（dev namespace/dev 库/dev Redis/dev ES 索引）的凭据；生产凭据不下发到开发机。
2. 建议通过 Tailscale/WireGuard 私网或 SSH 隧道访问。SSH 隧道至少覆盖：3306→MySQL、6379→Redis、8848/9848/9849→Nacos HTTP 与 gRPC、19200→ES8 向量服务（以实际宿主机映射为准）、11434→Ollama（若本机不单独安装）。
3. Mac 运行 tj-aigc 时使用 dev namespace；IDE 用 DevTools 或重启，直接测 8094。不要把本机实例注册到 prod namespace；不要让 .env.local 指向生产库。
4. 若要让服务器网关访问本机正在调试的 tj-aigc，应配置反向 SSH 隧道或 Tailscale 可达地址，并在 Nacos 注册可达的 IP:8094；127.0.0.1 只在调用方与服务同网络时有效。
5. GitHub 仓库更新后，本机用同一 commit 构建验证，再部署同一 jar/镜像到服务器，避免本机改动未提交导致服务器配置错版。

## 6. 服务器端智能助手执行顺序

1. 只读检查服务器环境并汇报：OS/arch/内存/磁盘/Docker/已占用端口/已有业务。
2. 若缺少 Docker Compose、公开端口冲突或内存不足，先报告并等待用户决策，不覆盖现有服务。
3. 按 P0 安装并启动 MySQL、Redis、Nacos、Elasticsearch 8、Ollama；执行健康检查。
4. 初始化 MySQL 库表与账号；配置 Redis 鉴权与持久化；拉取并验证 bge-m3；初始化 Nacos 鉴权、dev/prod namespace。
5. 将 6 个 YAML 与 7 个 Prompt 发布到目标 namespace，并按第 2.6 节目标状态覆盖 aigc-service.yaml。
6. 以正确环境变量/profile 部署 tj-aigc（接 Docker 网络或宿主机），确保注册 IP 可达。
7. 执行第 3 节全部验收；失败必须定位并修复，不能跳过。
8. 记录备份、监控、日志路径，提交脱敏验收报告。
9. 只有用户提供完整业务数据库、shared-mq/shared-xxljob/shared-seata 配置和第三方凭据后，才进入 P1/P2；之前把未完成项明确标记为待提供。

## 7. 禁止事项清单

- 禁止把真实 API Key、数据库密码、Redis 密码、Nacos 密码、JWT/支付密钥写进 Git、Nacos 明文、镜像层、日志、验收报告或聊天。
- 禁止将 MySQL 3306、Redis 6379、Nacos 8848/9848/9849、Elasticsearch 9200/19200、Ollama 11434 直接暴露到公网。
- 禁止本机开发实例注册到生产 namespace 或连接生产数据库/Redis/ES。
- 禁止用不同 Embedding 模型写同一个 Elasticsearch 索引，禁止未重建索引时切换模型或维度。
- 禁止用占位符、伪造 SQL 或模拟数据冒充完整业务套件迁移完成。
- 禁止覆盖服务器上与项目无关的现有数据、容器、数据库、配置文件或系统软件。
