# tongxing · 户外组队与游记社区

tongxing为户外爱好者提供活动招募、限额报名、游记发布与检索。项目自研 MiniMQ，承担报名状态流转、互动计数、通知和搜索索引更新。

## 快速启动

需要 Docker 与 Docker Compose。首次构建需要下载 Maven、npm 依赖及 Docker 镜像。

```sh
docker compose up -d --build
docker compose ps
```

打开 [tongxing](http://127.0.0.1:18080/)。Windows 也可以运行 `scripts/start-all.bat`。停止服务使用 `docker compose stop`，开发卷会保留。

开发配置仅监听本机。注册验证码会通过开发接口回显，数据库和 MQ 使用本地演示默认值。Compose 初始化独立的数据库、Broker 数据卷与本地签名密钥。此配置用于开发和演示。

### 装入演示内容

启动后，在仓库根目录运行 `python scripts/seed-demo.py`（Windows 也可用 `py -3 scripts/seed-demo.py`）。脚本通过本机 API 创建演示账号、8 场活动和 11 篇游记与攻略。文章正文随项目一起分发。重复执行会跳过仍可见的同名演示内容。

### 自测

```sh
node scripts/e2e-smoke.mjs
```

脚本会在本地开发环境创建测试账号和数据，覆盖报名、游记、互动、搜索与消息链路。

## 结构

| 模块 | 内容 |
| --- | --- |
| `tongxing-web` | React、TypeScript、Vite 前端 |
| `tongxing-app` | Spring Boot 业务服务、MySQL、Redis、Caffeine、Elasticsearch |
| `minimq` | Java 21 消息队列、Broker、存储内核与客户端 |
| `docker`、`db` | 本地构建、网关和数据库初始化 |

Nginx 将 API 请求分发到两个业务实例。两个实例共享 MySQL、Redis 和 Elasticsearch，普通消息按键路由到三个 Broker。

- 报名先通过 Redis Lua 限流与预扣，再通过 MySQL 条件扣减。名额、报名凭证和 Outbox 同事务写入，消费报名消息后进入待确认状态。
- 延迟消息和定时扫描都能触发超时回收。按报名凭证、当前状态与截止时间更新，只有成功更新状态才返还名额。
- MiniMQ 普通分区为单副本，支持心跳、消费者重平衡、重试与死信。报名预留消息走独立复制通道，由 MySQL 管理租约与提交位置，主节点和至少一个从节点写入后才提交。
- 这套部署的 MySQL 为单实例，报名复制范围见上。默认头像存入两个实例共享的 MySQL，配置 OSS 后新头像可存入 OSS。

### 可选 OSS

在本机环境变量中设置 `OSS_ACCESS_KEY_ID`、`OSS_ACCESS_KEY_SECRET` 和 `OSS_BUCKET`，重建应用容器加载新值。默认地域为北京，其他地域请调整 `oss.endpoint`。头像的 OSS 读取 URL 需要可访问的读取配置。用户自行发布游记正文和封面时使用 OSS 预签名上传；仓库里的演示文稿可直接浏览。

请勿提交密钥或本地环境文件。
