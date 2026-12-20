package com.showticket.agent;

import com.baomidou.mybatisplus.autoconfigure.MybatisPlusAutoConfiguration;
import com.showticket.service.IAgentTicketService;
import com.showticket.service.IRecommendationService;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.autoconfigure.jackson.JacksonAutoConfiguration;
import org.springframework.boot.autoconfigure.jdbc.DataSourceAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.time.Duration;
import java.util.Map;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

// 显式指定 -DvenueCheck=local 或 model 才运行。只查询公开场馆，常规 CI 不访问本机数据库或模型。
@EnabledIfSystemProperty(named = "venueCheck", matches = "local|model")
@SpringBootTest(classes = VenueLiveTests.ReadOnlyConfig.class, webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = {"logging.level.root=OFF", "logging.level.com.showticket=OFF",
                "spring.datasource.hikari.read-only=true", "spring.main.banner-mode=off"})
class VenueLiveTests {
    @MockitoBean IAgentTicketService ticketService;
    @MockitoBean IRecommendationService recommendations;

    @Import({VenueAgent.class, VenueLookup.class, TicketQueryTools.class})
    @ImportAutoConfiguration({DataSourceAutoConfiguration.class, JacksonAutoConfiguration.class, MybatisPlusAutoConfiguration.class})
    @MapperScan("com.showticket.mapper")
    static class ReadOnlyConfig {}

    @DynamicPropertySource
    static void selectMode(DynamicPropertyRegistry properties) {
        if ("local".equals(System.getProperty("venueCheck"))) {
            properties.add("showticket.ai.base-url", () -> "");
            properties.add("showticket.ai.model", () -> "");
            properties.add("showticket.ai.api-key", () -> "");
        }
    }

    @Test
    void queryShanghaiGrandTheatre(@Autowired VenueAgent agent) {
        var events = agent.reply("请问上海大剧院的地址和营业时间？请按原样给出地址和时间。")
                .collectList().block(Duration.ofSeconds(35));
        assertThat(events.getFirst().data()).isEqualTo(Map.of("mode", System.getProperty("venueCheck")));
        assertThat(events).extracting(VenueAgent.Event::name).containsSubsequence("venue_cards", "message_delta", "done");
        var result = (VenueLookup.Result) events.stream().filter(e -> e.name().equals("venue_cards"))
                .findFirst().orElseThrow().data();
        assertThat(result.status()).isEqualTo("FOUND");
        var venue = result.venues().getFirst();
        assertThat(venue.name()).isEqualTo("上海大剧院");
        String answer = events.stream().filter(e -> e.name().equals("message_delta"))
                .map(e -> ((Map<?, ?>) e.data()).get("text").toString()).collect(Collectors.joining());
        assertThat(answer).contains(venue.address());
        for (String time : venue.openHours().split("-")) assertThat(answer).contains(time.strip());
        System.out.printf("Venue check passed (%s), %d text events%n", System.getProperty("venueCheck"),
                events.stream().filter(e -> e.name().equals("message_delta")).count());
    }
}
