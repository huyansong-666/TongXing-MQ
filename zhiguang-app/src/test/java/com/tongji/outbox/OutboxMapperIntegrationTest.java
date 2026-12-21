package com.tongji.outbox;

import com.tongji.outbox.mapper.OutboxMapper;
import com.tongji.outbox.model.OutboxMessage;
import com.tongji.outbox.model.OutboxStats;
import com.zaxxer.hikari.HikariDataSource;
import org.apache.ibatis.builder.xml.XMLMapperBuilder;
import org.apache.ibatis.io.Resources;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.Configuration;
import org.apache.ibatis.session.SqlSession;
import org.apache.ibatis.session.SqlSessionFactory;
import org.apache.ibatis.session.SqlSessionFactoryBuilder;
import org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.io.InputStream;
import java.sql.Connection;
import java.sql.Statement;
import java.time.LocalDateTime;
import java.util.List;
import java.util.function.Function;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Outbox Mapper 的真实 MySQL 集成测试。
 *
 * <p>验证的是 SQL 语义，而不是 Java 分支：</p>
 * <ul>
 *   <li>同 key 前一条 PENDING 存在时，后面的消息不会被取出（顺序保证）；</li>
 *   <li>claim 的条件更新只能成功一次（多实例互斥的基础）；</li>
 *   <li>重试次数达到上限后转 FAILED；</li>
 *   <li>崩溃遗留的 SENDING 能被恢复；</li>
 *   <li>stats 的聚合口径正确。</li>
 * </ul>
 *
 * <p>本机没有 Docker 时整个类会被跳过（{@code disabledWithoutDocker = true}），
 * 不影响常规 {@code mvn test}；在 CI 或装了 Docker 的机器上会自动执行。</p>
 */
@Testcontainers(disabledWithoutDocker = true)
class OutboxMapperIntegrationTest extends OutboxCases {

    @Container
    static final MySQLContainer<?> MYSQL = new MySQLContainer<>("mysql:8.4")
            .withDatabaseName("zhiguang_it")
            .withUsername("test")
            .withPassword("test");

    @BeforeAll
    static void containerFixture() throws Exception {
        setupDatabase(MYSQL.getJdbcUrl(), MYSQL.getUsername(), MYSQL.getPassword());
    }
}

@org.junit.jupiter.api.condition.EnabledIfSystemProperty(named="outing.temporaryMysql",matches="true")
class LocalOutboxIT extends OutboxCases {
    @BeforeAll
    static void isolatedFixture() throws Exception {
        String schema="tx_outbox_"+java.util.UUID.randomUUID().toString().replace("-","");
        setupDatabase("jdbc:mysql://127.0.0.1:23487/"+schema+
            "?createDatabaseIfNotExist=true&useSSL=false&allowPublicKeyRetrieval=true","root","");
    }
}

abstract class OutboxCases {
    private static SqlSessionFactory sqlSessionFactory;
    private static HikariDataSource dataSource;

    @org.junit.jupiter.api.AfterAll
    static void closeFixture(){
        if(dataSource!=null) dataSource.close();
    }
    static void setupDatabase(String url,String username,String password) throws Exception {
        dataSource = new HikariDataSource();
        dataSource.setJdbcUrl(url);
        dataSource.setUsername(username);
        dataSource.setPassword(password);
        dataSource.setMaximumPoolSize(2);

        try (Connection connection = dataSource.getConnection();
             Statement statement = connection.createStatement()) {
            statement.execute("""
                    CREATE TABLE outbox_message (
                      id bigint unsigned NOT NULL AUTO_INCREMENT,
                      topic varchar(128) NOT NULL,
                      msg_key varchar(128) DEFAULT NULL,
                      payload text NOT NULL,
                      status varchar(16) NOT NULL DEFAULT 'PENDING',
                      retry_count int unsigned NOT NULL DEFAULT 0,
                      next_retry_at datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
                      last_error varchar(512) DEFAULT NULL,
                      created_at datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
                      claim_token char(36),
                      updated_at datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
                      sent_at datetime(3) DEFAULT NULL,
                      PRIMARY KEY (id),
                      KEY idx_outbox_pending (status, next_retry_at, id),
                      KEY idx_outbox_key (msg_key, id)
                    ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4
                    """);
        }

        Configuration configuration = new Configuration(
                new Environment("it", new JdbcTransactionFactory(), dataSource));
        configuration.setMapUnderscoreToCamelCase(true);
        try (InputStream xml = Resources.getResourceAsStream("mapper/OutboxMapper.xml")) {
            new XMLMapperBuilder(xml, configuration, "mapper/OutboxMapper.xml",
                    configuration.getSqlFragments()).parse();
        }
        sqlSessionFactory = new SqlSessionFactoryBuilder().build(configuration);
    }

    @BeforeEach
    void clean() {
        execute("DELETE FROM outbox_message");
    }

    @Test
    void sameKeyShouldNotOvertakeWhenEarlierMessageIsStillPending() {
        long first = insert("search-index-events", "post:1", "v1");
        long second = insert("search-index-events", "post:1", "v2");
        long otherKey = insert("search-index-events", "post:2", "v1");
        execute("UPDATE outbox_message SET next_retry_at = DATE_ADD(NOW(3), INTERVAL 60 SECOND) WHERE id = " + first);

        List<OutboxMessage> pending = withMapper(mapper -> mapper.selectPending(10));

        assertThat(pending).extracting(OutboxMessage::getId).containsExactly(otherKey);
        assertThat(pending).extracting(OutboxMessage::getId).doesNotContain(second);

        withMapper(mapper -> mapper.claim(first, "worker"));
        withMapper(mapper -> mapper.markSent(first, "worker"));

        List<OutboxMessage> afterMarkSent = withMapper(mapper -> mapper.selectPending(10));
        assertThat(afterMarkSent)
                .extracting(OutboxMessage::getId)
                .contains(second, otherKey);
    }

    @Test
    void claimShouldBeExclusive() {
        long id = insert("counter-events", null, "{}");

        int firstClaim = withMapper(mapper -> mapper.claim(id, "worker"));
        int secondClaim = withMapper(mapper -> mapper.claim(id, "worker"));
        assertThat(firstClaim).isEqualTo(1);
        assertThat(secondClaim).isZero();
    }

    @Test
    void retryShouldBecomeFailedAfterMaxAttempts() {
        long id = insert("notification-events", "notify:1", "{}");

        // 第 1 次失败：1/3，回到 PENDING
        int firstClaim = withMapper(mapper -> mapper.claim(id, "worker"));
        assertThat(firstClaim).isEqualTo(1);
        withMapper(mapper -> mapper.markRetry(id, "worker", LocalDateTime.now(), "boom", 3));
        assertThat(statusOf(id)).isEqualTo("PENDING");
        assertThat(retryCountOf(id)).isEqualTo(1);

        // 第 2 次失败：2/3，仍是 PENDING
        withMapper(mapper -> mapper.claim(id, "worker"));
        withMapper(mapper -> mapper.markRetry(id, "worker", LocalDateTime.now(), "boom", 3));
        assertThat(statusOf(id)).isEqualTo("PENDING");

        // 第 3 次失败：达到上限，转 FAILED
        withMapper(mapper -> mapper.claim(id, "worker"));
        withMapper(mapper -> mapper.markRetry(id, "worker", LocalDateTime.now(), "boom", 3));
        assertThat(statusOf(id)).isEqualTo("FAILED");
        int reset = withMapper(mapper -> mapper.resetFailed(id));
        assertThat(reset).isEqualTo(1);
        assertThat(statusOf(id)).isEqualTo("PENDING");
    }

    @Test
    void staleSendingShouldBeRecovered() {
        long id = insert("relation-events", "1:2", "{}");
        withMapper(mapper -> mapper.claim(id, "worker"));
        execute("UPDATE outbox_message SET updated_at = DATE_SUB(NOW(3), INTERVAL 5 MINUTE) WHERE id = " + id);

        int recovered = withMapper(mapper -> mapper.recoverStale(60));

        assertThat(recovered).isEqualTo(1);
        assertThat(statusOf(id)).isEqualTo("PENDING");
    }

    @Test
    void reclaimedRecordRejectsOldWorkerCompletion() {
        long id = insert("counter", "a", "{}");
        withMapper(mapper -> mapper.claim(id, "first"));
        execute("UPDATE outbox_message SET updated_at = DATE_SUB(NOW(3), INTERVAL 5 MINUTE) WHERE id = " + id);
        withMapper(mapper -> mapper.recoverStale(60));
        withMapper(mapper -> mapper.claim(id, "second"));
        int stale = withMapper(mapper -> mapper.markSent(id, "first"));
        int current = withMapper(mapper -> mapper.markSent(id, "second"));
        assertThat(stale).isZero();
        assertThat(current).isOne();
    }

    @Test
    void statsShouldCountByStatus() {
        long a = insert("t", "a", "{}");
        long b = insert("t", "b", "{}");
        insert("t", "c", "{}");
        withMapper(mapper -> mapper.claim(a, "worker"));
        withMapper(mapper -> mapper.markSent(a, "worker"));
        withMapper(mapper -> mapper.claim(b, "worker"));

        OutboxStats stats = withMapper(OutboxMapper::stats);

        assertThat(stats.getPending()).isEqualTo(1);
        assertThat(stats.getSending()).isEqualTo(1);
        assertThat(stats.getSent()).isEqualTo(1);
        assertThat(stats.getFailed()).isZero();
        assertThat(stats.getOldestPendingAt()).isNotNull();
    }

    private long insert(String topic, String key, String payload) {
        return withMapper(mapper -> {
            OutboxMessage message = new OutboxMessage();
            message.setTopic(topic);
            message.setMsgKey(key);
            message.setPayload(payload);
            message.setStatus("PENDING");
            message.setRetryCount(0);
            mapper.insert(message);
            return message.getId();
        });
    }

    private String statusOf(long id) {
        return queryString("SELECT status FROM outbox_message WHERE id = " + id);
    }

    private int retryCountOf(long id) {
        return Integer.parseInt(queryString("SELECT retry_count FROM outbox_message WHERE id = " + id));
    }

    private String queryString(String sql) {
        try (SqlSession session = sqlSessionFactory.openSession(true);
             Connection connection = session.getConnection();
             Statement statement = connection.createStatement();
             var resultSet = statement.executeQuery(sql)) {
            resultSet.next();
            return resultSet.getString(1);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private void execute(String sql) {
        try (SqlSession session = sqlSessionFactory.openSession(true);
             Connection connection = session.getConnection();
             Statement statement = connection.createStatement()) {
            statement.execute(sql);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private <T> T withMapper(Function<OutboxMapper, T> action) {
        try (SqlSession session = sqlSessionFactory.openSession(true)) {
            return action.apply(session.getMapper(OutboxMapper.class));
        }
    }
}
