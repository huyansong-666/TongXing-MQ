-- =============================================================================
--  知光知识社区（zhiguang-minimq）MySQL 建表脚本
--
--  来源：从原 zhiguang 库（MySQL 9.5.0）导出后整理，改造时改用独立库 zhiguang_minimq，
--        字段、索引、外键均与 src/main/resources/mapper/*.xml 中的 SQL 严格对应。
--
--  用法：
--      mysql -uroot -p < db/schema.sql
--
--  说明：
--    1. 全部使用 CREATE TABLE IF NOT EXISTS，可重复执行，不会覆盖已有数据。
--    2. **建表顺序已刻意调整**：users 必须排在 know_posts 之前，因为
--       know_posts 有外键 fk_know_posts_creator 指向 users(id)。
--       mysqldump 默认按字母序输出，users 排在最后，直接执行会报
--       "Failed to open the referenced table 'users'"。
--    3. 已剔除导出环境相关的 GTID 语句与 AUTO_INCREMENT 计数器。
--    4. 搜索索引不在 MySQL 中，而是存放在 Elasticsearch 的全文索引里
--       （zhiguang_content_index，由应用启动时自动创建 Mapping）。
-- =============================================================================

CREATE DATABASE IF NOT EXISTS `zhiguang_minimq`
    DEFAULT CHARACTER SET utf8mb4
    COLLATE utf8mb4_unicode_ci;

USE `zhiguang_minimq`;

-- 客户端连接字符集：Windows 控制台默认 GBK，不显式设置会让中文种子数据报
-- "Incorrect string value"（ERROR 1366）。
SET NAMES utf8mb4;

-- -----------------------------------------------------------------------------
-- 用户表（必须最先创建，know_posts 的外键依赖它）
-- -----------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS `users` (
  `id`            bigint unsigned NOT NULL AUTO_INCREMENT,
  `phone`         varchar(32)  COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '手机号，与 email 至少填一个',
  `email`         varchar(128) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '邮箱',
  `password_hash` varchar(128) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT 'BCrypt 哈希（cost=12，长度 60）',
  `nickname`      varchar(64)  COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '昵称',
  `avatar`        text         COLLATE utf8mb4_unicode_ci COMMENT '头像 URL（OSS）',
  `bio`           varchar(512) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '个人简介',
  `zg_id`         varchar(64)  COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '知光号',
  `gender`        varchar(16)  COLLATE utf8mb4_unicode_ci DEFAULT NULL,
  `birthday`      date         DEFAULT NULL,
  `school`        varchar(128) COLLATE utf8mb4_unicode_ci DEFAULT NULL,
  `tags_json`     json         DEFAULT NULL COMMENT '标签数组，如 ["java","编程"]',
  `created_at`    timestamp    NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `updated_at`    timestamp    NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_users_phone` (`phone`),
  UNIQUE KEY `uk_users_email` (`email`),
  UNIQUE KEY `uk_users_zg_id` (`zg_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='用户表';

-- -----------------------------------------------------------------------------
-- 知文表
--   id 由雪花算法生成，应用侧赋值，因此不是 AUTO_INCREMENT
--   content_sha256 / content_etag 用于正文变更判定（上传直传后校验/去重）
--   外键 fk_know_posts_creator 依赖 users，故本表必须在其后创建
-- -----------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS `know_posts` (
  `id`                 bigint unsigned NOT NULL COMMENT '主键，雪花算法生成',
  `tag_id`             bigint unsigned DEFAULT NULL COMMENT '主分类/内容分类ID',
  `tags`               json DEFAULT NULL COMMENT '标签名数组，例如 ["java","编程"]',
  `title`              varchar(256) COLLATE utf8mb4_unicode_ci DEFAULT NULL,
  `description`        varchar(50)  COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '摘要/描述，最多50字（用户填写，缺省由标题+标签截取）',
  `content_url`        text         COLLATE utf8mb4_unicode_ci COMMENT '正文存储于OSS的访问URL或签名URL',
  `content_object_key` varchar(512) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT 'OSS对象Key',
  `content_etag`       varchar(128) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT 'OSS ETag（用于校验）',
  `content_size`       bigint unsigned DEFAULT NULL COMMENT '正文字节大小',
  `content_sha256`     char(64)     COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '正文SHA-256哈希（hex）',
  `creator_id`         bigint unsigned NOT NULL,
  `is_top`             tinyint(1)   NOT NULL DEFAULT '0',
  `type`               varchar(32)  COLLATE utf8mb4_unicode_ci NOT NULL DEFAULT 'image_text',
  `visible`            varchar(32)  COLLATE utf8mb4_unicode_ci NOT NULL DEFAULT 'public',
  `img_urls`           json DEFAULT NULL COMMENT '图片URL数组或对象数组',
  `video_url`          text         COLLATE utf8mb4_unicode_ci COMMENT '视频URL（一期不使用）',
  `status`             varchar(16)  COLLATE utf8mb4_unicode_ci NOT NULL DEFAULT 'draft' COMMENT 'draft / published / deleted',
  `comment_count`      int unsigned NOT NULL DEFAULT '0' COMMENT '评论数，发表/删除评论时在同一事务内增减',
  `create_time`        timestamp    NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `update_time`        timestamp    NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  `publish_time`       timestamp    NULL DEFAULT NULL,
  PRIMARY KEY (`id`),
  KEY `ix_know_posts_creator_ct` (`creator_id`,`create_time`),
  KEY `ix_know_posts_status_ct` (`status`,`create_time`),
  KEY `ix_know_posts_tag_ct` (`tag_id`,`create_time`),
  KEY `ix_know_posts_top_ct` (`is_top`,`create_time`),
  KEY `ix_know_posts_creator_status_pub` (`creator_id`,`status`,`publish_time`),
  CONSTRAINT `fk_know_posts_creator` FOREIGN KEY (`creator_id`) REFERENCES `users` (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='知文（帖子）表';

-- -----------------------------------------------------------------------------
-- 关注表（我关注了谁）
--   uk_from_to 是必须的唯一键：RelationMapper.insertFollowing 使用
--   ON DUPLICATE KEY UPDATE，靠它实现「重复关注不报错、只更新状态」
-- -----------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS `following` (
  `id`           bigint unsigned NOT NULL,
  `from_user_id` bigint unsigned NOT NULL,
  `to_user_id`   bigint unsigned NOT NULL,
  `rel_status`   tinyint NOT NULL DEFAULT '1' COMMENT '1 有效 / 0 已取关',
  `created_at`   datetime(3) NOT NULL,
  `updated_at`   datetime(3) NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_from_to` (`from_user_id`,`to_user_id`),
  KEY `idx_from_created` (`from_user_id`,`created_at`,`to_user_id`,`rel_status`),
  KEY `idx_to` (`to_user_id`,`from_user_id`,`rel_status`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='关注关系表';

-- -----------------------------------------------------------------------------
-- 粉丝表（谁关注了我）
--   与 following 互为反向冗余，由 Kafka 关系事件异步写入（RelationEventProcessor）
-- -----------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS `follower` (
  `id`           bigint unsigned NOT NULL,
  `to_user_id`   bigint unsigned NOT NULL,
  `from_user_id` bigint unsigned NOT NULL,
  `rel_status`   tinyint NOT NULL DEFAULT '1' COMMENT '1 有效 / 0 已取关',
  `created_at`   datetime(3) NOT NULL,
  `updated_at`   datetime(3) NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_to_from` (`to_user_id`,`from_user_id`),
  KEY `idx_to_created` (`to_user_id`,`created_at`,`from_user_id`,`rel_status`),
  KEY `idx_from` (`from_user_id`,`to_user_id`,`rel_status`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='粉丝关系表';

-- -----------------------------------------------------------------------------
-- 登录审计日志表
-- -----------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS `login_logs` (
  `id`         bigint unsigned NOT NULL AUTO_INCREMENT,
  `user_id`    bigint unsigned DEFAULT NULL,
  `identifier` varchar(128) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '手机号或邮箱',
  `channel`    varchar(32)  COLLATE utf8mb4_unicode_ci NOT NULL COMMENT 'REGISTER / PASSWORD / CODE 等',
  `ip`         varchar(45)  COLLATE utf8mb4_unicode_ci DEFAULT NULL,
  `user_agent` varchar(512) COLLATE utf8mb4_unicode_ci DEFAULT NULL,
  `status`     varchar(16)  COLLATE utf8mb4_unicode_ci NOT NULL COMMENT 'SUCCESS / FAIL',
  `created_at` timestamp    NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  KEY `ix_login_logs_user_created_at` (`user_id`,`created_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='登录审计日志表';

-- -----------------------------------------------------------------------------
-- 用户学习列表
--   「学习」是独立于点赞 / 收藏的一层：点赞表达认可，收藏表达留存，
--   加入学习表示「我打算认真学这篇」，对应「我的学习」页面。
--   uk_learning_user_post 保证重复加入不会产生脏数据（INSERT IGNORE 依赖它）。
--   外键指向 users 与 know_posts，因此必须建在这两张表之后。
-- -----------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS `user_learning` (
  `id`         bigint unsigned NOT NULL AUTO_INCREMENT COMMENT '主键，自增',
  `user_id`    bigint unsigned NOT NULL COMMENT '用户 ID',
  `post_id`    bigint unsigned NOT NULL COMMENT '知文 ID',
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '加入学习的时间',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_learning_user_post` (`user_id`,`post_id`),
  KEY `idx_learning_user_created` (`user_id`,`created_at`),
  CONSTRAINT `fk_learning_user` FOREIGN KEY (`user_id`) REFERENCES `users` (`id`),
  CONSTRAINT `fk_learning_post` FOREIGN KEY (`post_id`) REFERENCES `know_posts` (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='用户学习列表';

-- -----------------------------------------------------------------------------
-- 帖子评论表（两级：顶级评论 + 回复）
--   parent_id = 0 表示顶级评论；回复的 parent_id / root_id 都指向顶级评论 ID。
--   reply_count 只维护在顶级评论上，回复不再嵌套，避免无限层级。
--   status: visible / deleted（删除保留行，便于审计与计数对账）
-- -----------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS `post_comments` (
  `id`               bigint unsigned NOT NULL COMMENT '主键，雪花算法生成',
  `post_id`          bigint unsigned NOT NULL COMMENT '知文 ID',
  `user_id`          bigint unsigned NOT NULL COMMENT '评论者 ID',
  `parent_id`        bigint unsigned NOT NULL DEFAULT '0' COMMENT '父评论 ID，0 表示顶级评论',
  `root_id`          bigint unsigned NOT NULL DEFAULT '0' COMMENT '所属顶级评论 ID，0 表示自身是顶级评论',
  `reply_to_user_id` bigint unsigned DEFAULT NULL COMMENT '被回复用户 ID（回复时展示“回复 @xxx”）',
  `content`          varchar(1000) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '评论内容',
  `status`           varchar(16) COLLATE utf8mb4_unicode_ci NOT NULL DEFAULT 'visible' COMMENT 'visible / deleted',
  `reply_count`      int unsigned NOT NULL DEFAULT '0' COMMENT '顶级评论下的回复数',
  `created_at`       datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  `updated_at`       datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (`id`),
  KEY `idx_comments_post_root` (`post_id`,`root_id`,`status`,`created_at`),
  KEY `idx_comments_parent` (`parent_id`,`status`,`created_at`),
  KEY `idx_comments_user` (`user_id`,`created_at`),
  CONSTRAINT `fk_comments_post` FOREIGN KEY (`post_id`) REFERENCES `know_posts` (`id`),
  CONSTRAINT `fk_comments_user` FOREIGN KEY (`user_id`) REFERENCES `users` (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='知文评论表';

-- -----------------------------------------------------------------------------
-- 通知表
--   dedup_key 是消费幂等的核心：唯一键 + INSERT IGNORE，
--   同一条消息重复投递（NACK 重试、ACK 超时、死信重投）不会产生第二条通知。
--   type: FOLLOW / LIKE / COMMENT / SYSTEM
-- -----------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS `notifications` (
  `id`           bigint unsigned NOT NULL AUTO_INCREMENT,
  `recipient_id` bigint unsigned NOT NULL COMMENT '接收者',
  `actor_id`     bigint unsigned DEFAULT NULL COMMENT '触发者，系统通知为空',
  `type`         varchar(16) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT 'FOLLOW / LIKE / COMMENT / SYSTEM',
  `target_type`  varchar(16) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT 'POST / COMMENT / USER',
  `target_id`    bigint unsigned DEFAULT NULL COMMENT '目标对象 ID',
  `content`      varchar(512) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '通知文案',
  `dedup_key`    varchar(128) COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '幂等键',
  `is_read`      tinyint(1) NOT NULL DEFAULT '0',
  `created_at`   datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_notifications_dedup` (`dedup_key`),
  KEY `idx_notifications_recipient` (`recipient_id`,`is_read`,`created_at`),
  KEY `idx_notifications_recipient_created` (`recipient_id`,`created_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='用户通知表';

-- -----------------------------------------------------------------------------
-- Outbox 本地消息表
--   业务数据与消息记录在同一个 MySQL 事务里写入，后台 Relay 线程再搬运到 MiniMQ。
--   状态机：PENDING -> SENDING -> SENT
--                    └-> PENDING（失败退避重试）/ FAILED（超过最大次数）
--   msg_key 与业务消息的分区键一致，Relay 按 id 升序单线程投递，保证同 key 有序。
-- -----------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS `outbox_message` (
  `id`            bigint unsigned NOT NULL AUTO_INCREMENT,
  `topic`         varchar(128) COLLATE utf8mb4_unicode_ci NOT NULL,
  `msg_key`       varchar(128) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '分区键，可为空',
  `payload`       text COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '消息体 JSON',
  `status`        varchar(16) COLLATE utf8mb4_unicode_ci NOT NULL DEFAULT 'PENDING' COMMENT 'PENDING / SENDING / SENT / FAILED',
  `retry_count`   int unsigned NOT NULL DEFAULT '0',
  `next_retry_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  `claim_token` char(36) DEFAULT NULL,
  `last_error`    varchar(512) COLLATE utf8mb4_unicode_ci DEFAULT NULL,
  `created_at`    datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  `updated_at`    datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  `sent_at`       datetime(3) DEFAULT NULL,
  PRIMARY KEY (`id`),
  KEY `idx_outbox_pending` (`status`,`next_retry_at`,`id`),
  KEY `idx_outbox_key` (`msg_key`,`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='Outbox 本地消息表';

-- -----------------------------------------------------------------------------
-- 内容分类表
--   知文通过 know_posts.tag_id 关联；分类由初始化脚本内置，
--   避免在没有角色模型的前提下开放“任何人都能建分类”的写接口。
-- -----------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS `categories` (
  `id`         bigint unsigned NOT NULL AUTO_INCREMENT,
  `name`       varchar(64) COLLATE utf8mb4_unicode_ci NOT NULL,
  `sort_order` int NOT NULL DEFAULT '0',
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_categories_name` (`name`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='内容分类表';

INSERT INTO `categories` (`id`, `name`, `sort_order`) VALUES
  (1, '徒步登山', 10),
  (2, '骑行路线', 20),
  (3, '露营野餐', 30),
  (4, '城市漫步', 40),
  (5, '户外装备', 50),
  (6, '旅行摄影', 60)
ON DUPLICATE KEY UPDATE `name` = VALUES(`name`), `sort_order` = VALUES(`sort_order`);

-- =============================================================================
--  历史遗留说明
--  早期版本采用 Outbox 模式（同事务写 outbox 表 → Canal 订阅 binlog → Kafka），
--  该方案已被移除，改为「事务提交后由 @TransactionalEventListener 直接投递 Kafka」。
--  如果你的库里还留着 outbox 表（本机就有），它已不再被任何代码使用，可以删掉：
--      DROP TABLE IF EXISTS `outbox`;
-- =============================================================================
