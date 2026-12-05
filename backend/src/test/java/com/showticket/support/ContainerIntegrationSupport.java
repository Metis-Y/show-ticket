package com.showticket.support;

import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.lifecycle.Startables;
import org.testcontainers.utility.MountableFile;

import java.util.stream.Stream;

@ActiveProfiles("integration")
// 各测试类切换时关闭应用上下文及监听器，容器继续供下一类复用。
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
public abstract class ContainerIntegrationSupport {
    private static final int REDIS_PORT = 6379;
    private static final int RABBIT_PORT = 5672;
    private static final String REDIS_PASSWORD = "ci-redis-password";
    private static final String RABBIT_USER = "showticket";
    private static final String RABBIT_PASSWORD = "ci-rabbit-password";

    @DynamicPropertySource
    static void registerEndpoints(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", Services.MYSQL::getJdbcUrl);
        registry.add("spring.datasource.username", Services.MYSQL::getUsername);
        registry.add("spring.datasource.password", Services.MYSQL::getPassword);
        registry.add("spring.data.redis.host", Services.REDIS::getHost);
        registry.add("spring.data.redis.port", () -> Services.REDIS.getMappedPort(REDIS_PORT));
        registry.add("spring.data.redis.password", () -> REDIS_PASSWORD);
        registry.add("spring.rabbitmq.host", Services.RABBIT::getHost);
        registry.add("spring.rabbitmq.port", () -> Services.RABBIT.getMappedPort(RABBIT_PORT));
        registry.add("spring.rabbitmq.username", () -> RABBIT_USER);
        registry.add("spring.rabbitmq.password", () -> RABBIT_PASSWORD);
    }

    // 仅完整应用集成测试会加载此类，容器由 Testcontainers 在测试进程退出后回收。
    private static final class Services {
        private static final MySQLContainer<?> MYSQL = new MySQLContainer<>("mysql:8.0")
                .withDatabaseName("show_ticket")
                .withUsername("showticket")
                .withPassword("ci-mysql-password");
        private static final GenericContainer<?> REDIS = new GenericContainer<>("redis:7-alpine")
                .withExposedPorts(REDIS_PORT)
                .withCommand("redis-server", "--requirepass", REDIS_PASSWORD);
        private static final GenericContainer<?> RABBIT = new GenericContainer<>("rabbitmq:3.12-management")
                .withExposedPorts(RABBIT_PORT)
                .withEnv("RABBITMQ_DEFAULT_USER", RABBIT_USER)
                .withEnv("RABBITMQ_DEFAULT_PASS", RABBIT_PASSWORD)
                .waitingFor(Wait.forLogMessage(".*Server startup complete.*\\n", 1));

        static {
            addInitScript("show_ticket.sql");
            addInitScript("upgrade_rbac.sql");
            addInitScript("upgrade_ticket.sql");
            Startables.deepStart(Stream.of(MYSQL, REDIS, RABBIT)).join();
        }

        private static void addInitScript(String file) {
            MYSQL.withCopyFileToContainer(MountableFile.forClasspathResource("showticket-db/" + file),
                    "/docker-entrypoint-initdb.d/" + file);
        }
    }
}
