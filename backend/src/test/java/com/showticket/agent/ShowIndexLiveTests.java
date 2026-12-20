package com.showticket.agent;

import com.baomidou.mybatisplus.autoconfigure.MybatisPlusAutoConfiguration;
import com.showticket.dto.RecommendRequest;
import com.showticket.dto.Result;
import com.showticket.dto.ShowSummary;
import com.showticket.mapper.ShowMapper;
import com.showticket.rag.ChromaShowStore;
import com.showticket.rag.ShowEmbedding;
import com.showticket.rag.ShowIndexService;
import com.showticket.service.IRecommendationService;
import com.showticket.service.impl.RecommendationServiceImpl;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.autoconfigure.jackson.JacksonAutoConfiguration;
import org.springframework.boot.autoconfigure.jdbc.DataSourceAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.util.StringUtils;

import java.time.Clock;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

// 手动同步入口。只读 MySQL，写入当前配置的 Chroma，不依赖 Redis、MQ 或聊天模型。
@EnabledIfSystemProperty(named = "showIndex", matches = "sync")
@SpringBootTest(classes = ShowIndexLiveTests.Config.class, webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = {"spring.datasource.hikari.read-only=true", "spring.main.banner-mode=off",
                "logging.level.root=ERROR", "logging.level.com.showticket=OFF"})
class ShowIndexLiveTests {

    @Import({ShowIndexService.class, ShowEmbedding.class, ChromaShowStore.class, RecommendationServiceImpl.class})
    @ImportAutoConfiguration({DataSourceAutoConfiguration.class, JacksonAutoConfiguration.class, MybatisPlusAutoConfiguration.class})
    @MapperScan("com.showticket.mapper")
    static class Config {
        @Bean
        Clock clock() {
            return Clock.system(ZoneId.of("Asia/Shanghai"));
        }
    }

    @Test
    void syncAndCheck(@Autowired ShowIndexService index, @Autowired ShowMapper mapper,
                      @Autowired ChromaShowStore store, @Autowired IRecommendationService recommendations) {
        index.sync(null);
        List<ShowSummary> shows = mapper.findIndexDocuments(null);
        Map<String, String> content = store.documents(store.ensureCollection(ShowIndexService.CONTENT), null);
        Map<String, String> rules = store.documents(store.ensureCollection(ShowIndexService.SPECIAL_RULES), null);
        assertThat(content).hasSize(shows.size());
        assertThat(rules).hasSize((int) shows.stream().filter(s -> StringUtils.hasText(s.getSpecialRules())).count());
        for (ShowSummary show : shows) {
            String id = show.getId().toString();
            assertThat(content.get(id)).contains(show.getTitle());
            if (StringUtils.hasText(show.getSpecialRules())) {
                assertThat(rules.get(id)).isEqualTo(show.getSpecialRules().strip());
            }
        }
        System.out.printf("RAG_CHECK shows=%d rules=%d%n", content.size(), rules.size());

        RecommendRequest request = new RecommendRequest();
        check(recommendations, request, "direct");
        request.setSemanticQuery("适合放松的音乐现场");
        check(recommendations, request, "content");
        request.setSearchSpecialRules(true);
        request.setSemanticQuery("因住院无法到场");
        check(recommendations, request, "rules");
    }

    private void check(IRecommendationService service, RecommendRequest request, String mode) {
        Result result = service.recommend(request);
        assertThat(result.getSuccess()).as(result.getErrorMsg()).isTrue();
        Map<?, ?> data = (Map<?, ?>) result.getData();
        List<?> shows = (List<?>) data.get("shows");
        assertThat(shows).hasSizeLessThanOrEqualTo(5);
        System.out.printf("RAG_CHECK %s=%s count=%d%n", mode, data.get("status"), shows.size());
    }
}
