package com.showticket;

import com.showticket.entity.ShowStock;
import com.showticket.entity.Venue;
import com.showticket.service.IShowStockService;
import com.showticket.service.impl.VenueServiceImpl;
import com.showticket.support.ContainerIntegrationSupport;
import com.showticket.utils.CacheClient;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.geo.Point;
import org.springframework.data.redis.connection.RedisGeoCommands;
import org.springframework.data.redis.core.StringRedisTemplate;

import jakarta.annotation.Resource;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

import static com.showticket.utils.RedisConstants.CACHE_VENUE_KEY;
import static com.showticket.utils.RedisConstants.GRAB_STOCK_KEY;
import static com.showticket.utils.RedisConstants.SHOW_WINDOW_KEY;
import static com.showticket.utils.RedisConstants.VENUE_GEO_KEY;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 验证读取初始化数据并预热到隔离的 Redis。
 */
@SpringBootTest
class ShowTicketApplicationTests extends ContainerIntegrationSupport {

    @Resource
    private CacheClient cacheClient;
    @Resource
    private VenueServiceImpl venueService;
    @Resource
    private IShowStockService showStockService;
    @Resource
    private StringRedisTemplate stringRedisTemplate;

    @Test
    void warmUpVenueCache() {
        for (Venue venue : venueService.list()) {
            String key = CACHE_VENUE_KEY + venue.getId();
            try {
                cacheClient.setWithLogicalExpire(key, venue, 10L, TimeUnit.MINUTES);
                assertNotNull(stringRedisTemplate.opsForValue().get(key));
            } finally {
                stringRedisTemplate.delete(key);
            }
        }
    }

    @Test
    void warmUpTicketStock() {
        List<ShowStock> stocks = showStockService.list();
        for (ShowStock stock : stocks) {
            Long id = stock.getShowId();
            try {
                showStockService.warmUp(id);
                assertEquals(stock.getStock().toString(), stringRedisTemplate.opsForValue().get(GRAB_STOCK_KEY + id));
            } finally {
                stringRedisTemplate.delete(List.of(GRAB_STOCK_KEY + id, SHOW_WINDOW_KEY + id));
            }
        }
    }

    @Test
    void loadVenueGeo() {
        // 多城市演示场馆可能没有经纬度；GEO 预热本身也会跳过这些场馆。
        List<Venue> venues = venueService.list().stream()
                .filter(venue -> venue.getX() != null && venue.getY() != null)
                .toList();
        Map<Long, List<Venue>> grouped = venues.stream()
                .collect(Collectors.groupingBy(Venue::getTypeId));

        for (Map.Entry<Long, List<Venue>> entry : grouped.entrySet()) {
            String key = VENUE_GEO_KEY + entry.getKey();
            List<RedisGeoCommands.GeoLocation<String>> locations = new ArrayList<>(entry.getValue().size());
            for (Venue venue : entry.getValue()) {
                locations.add(new RedisGeoCommands.GeoLocation<>(
                        venue.getId().toString(),
                        new Point(venue.getX(), venue.getY())
                ));
            }
            try {
                stringRedisTemplate.opsForGeo().add(key, locations);
                assertTrue(stringRedisTemplate.hasKey(key));
            } finally {
                stringRedisTemplate.delete(key);
            }
        }
    }
}
