package com.showticket;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.showticket.config.SecurityConfig;
import com.showticket.config.WebExceptionAdvice;
import com.showticket.controller.OperationLogController;
import com.showticket.controller.ShowController;
import com.showticket.controller.TicketOrderController;
import com.showticket.controller.UserController;
import com.showticket.dto.Result;
import com.showticket.entity.OperationLogEntry;
import com.showticket.mapper.OperationLogMapper;
import com.showticket.service.IShowService;
import com.showticket.service.ITicketOrderService;
import com.showticket.service.IUserInfoService;
import com.showticket.service.IUserService;
import com.showticket.service.impl.PermissionService;
import com.showticket.utils.JwtUtil;
import com.showticket.utils.UserHolder;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.http.HttpHeaders;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest(controllers = {UserController.class, TicketOrderController.class, ShowController.class,
        OperationLogController.class}, properties = "jwt.secret=tests-only-signing-key-0123456789012345")
@ContextConfiguration(classes = {SecurityConfig.class, WebExceptionAdvice.class, JwtUtil.class,
        UserController.class, TicketOrderController.class, ShowController.class, OperationLogController.class})
class RbacWebTests {
    private static final long USER = 101L;
    private static final long STAFF = 102L;
    private static final long ADMIN = 103L;
    private static final long MULTIPLE = 104L;
    private static final String SECRET = "tests-only-signing-key-0123456789012345";

    @Autowired private MockMvc mvc;
    @Autowired private JwtUtil jwt;
    @MockitoBean private PermissionService permissions;
    @MockitoBean private ITicketOrderService orders;
    @MockitoBean private IUserService users;
    @MockitoBean private IUserInfoService userInfo;
    @MockitoBean private IShowService shows;
    @MockitoBean private OperationLogMapper logs;

    @BeforeEach
    void setUp() {
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), "test"),
                OperationLogEntry.class);
        when(permissions.findCodes(USER)).thenReturn(Set.of("order:read", "order:buy"));
        when(permissions.findCodes(STAFF)).thenReturn(Set.of("ticket:verify", "ticket:verification:read"));
        when(permissions.findCodes(ADMIN)).thenReturn(Set.of("audit:read"));
        when(permissions.findCodes(MULTIPLE)).thenReturn(Set.of("order:read", "audit:read"));
        when(shows.queryShowOfVenue(2L)).thenReturn(Result.ok(List.of()));
    }

    @Test
    void missingInvalidAndExpiredJwtAre401() throws Exception {
        String expired = new JwtUtil(SECRET, -1).issueAccess(USER, "sample", null);
        mvc.perform(get("/ticket-order/of/me")).andExpect(status().isUnauthorized())
                .andExpect(header().string(HttpHeaders.WWW_AUTHENTICATE, "Bearer"))
                .andExpect(jsonPath("$.success").value(false));
        for (String token : List.of("invalid", expired, new JwtUtil("", 15).issueAccess(USER, "other", null))) {
            mvc.perform(get("/ticket-order/of/me").header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                    .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.errorMsg").isString());
        }
        verifyNoInteractions(permissions, orders);
    }

    @Test
    void userCanBuyAndReadOrdersButCannotReadAuditLogs() throws Exception {
        when(orders.queryMyOrders()).thenAnswer(call -> Result.ok(UserHolder.getUser().getId()));
        when(orders.grabTicket(2L)).thenReturn(Result.ok("9000000000000000123"));
        when(orders.payOrder(3L)).thenReturn(Result.ok());
        mvc.perform(get("/ticket-order/of/me").header(HttpHeaders.AUTHORIZATION, access(USER)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data").value((int) USER));
        assertNull(UserHolder.getUser());
        mvc.perform(post("/ticket-order/grab/2").header(HttpHeaders.AUTHORIZATION, "Bearer " + access(USER)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data").value("9000000000000000123"));
        mvc.perform(post("/ticket-order/pay/3").header(HttpHeaders.AUTHORIZATION, access(USER)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.success").value(true));
        mvc.perform(get("/admin/operation-logs").header(HttpHeaders.AUTHORIZATION, access(USER)))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.success").value(false));
        mvc.perform(get("/admin/operation-logs/9").header(HttpHeaders.AUTHORIZATION, access(USER)))
                .andExpect(status().isForbidden());
        verifyNoInteractions(logs);
    }

    @Test
    void staffAndAdminCanReadOwnPermissionSetAndCannotBuy() throws Exception {
        mvc.perform(get("/user/permissions").header(HttpHeaders.AUTHORIZATION, access(STAFF)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data[0]").value("ticket:verification:read"))
                .andExpect(jsonPath("$.data[1]").value("ticket:verify"));
        mvc.perform(get("/admin/operation-logs/9").header(HttpHeaders.AUTHORIZATION, access(STAFF)))
                .andExpect(status().isForbidden());
        for (long userId : new long[] {STAFF, ADMIN}) {
            mvc.perform(post("/ticket-order/grab/2").header(HttpHeaders.AUTHORIZATION, access(userId)))
                    .andExpect(status().isForbidden());
        }
        mvc.perform(get("/user/permissions").header(HttpHeaders.AUTHORIZATION, access(MULTIPLE)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data[0]").value("audit:read"))
                .andExpect(jsonPath("$.data[1]").value("order:read"));
        verifyNoInteractions(orders, logs);
    }

    @Test
    void permissionFailureDeniesProtectedRequestsAndBrowsingStillWorks() throws Exception {
        when(permissions.findCodes(USER)).thenThrow(new DataAccessResourceFailureException("Database unavailable"));
        mvc.perform(get("/ticket-order/of/me").header(HttpHeaders.AUTHORIZATION, access(USER)))
                .andExpect(status().isServiceUnavailable()).andExpect(jsonPath("$.success").value(false));
        mvc.perform(get("/show/list/2").header(HttpHeaders.AUTHORIZATION, access(USER)))
                .andExpect(status().isOk());
        verifyNoInteractions(orders);
    }

    @Test
    void publicReadAndAuthenticationPathsAreExplicit() throws Exception {
        mvc.perform(get("/show/list/2")).andExpect(status().isOk());
        when(users.refresh("refresh")).thenReturn(Result.ok("new-access"));
        mvc.perform(post("/user/refresh").param("refreshToken", "refresh")
                        .header(HttpHeaders.AUTHORIZATION, "invalid"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data").value("new-access"));
        mvc.perform(post("/show/grab").header(HttpHeaders.AUTHORIZATION, access(ADMIN)))
                .andExpect(status().isForbidden());
        mvc.perform(put("/venue").header(HttpHeaders.AUTHORIZATION, access(ADMIN)))
                .andExpect(status().isForbidden());
        mvc.perform(get("/upload/review/delete").header(HttpHeaders.AUTHORIZATION, access(USER)))
                .andExpect(status().isForbidden());
        verify(shows, only()).queryShowOfVenue(2L);
    }

    @Test
    void anonymousUsersMaySearchAndEstimateButCannotPreviewTickets() throws Exception {
        when(shows.search(any())).thenReturn(Result.ok(List.of()));
        when(shows.refundPolicy(3L)).thenReturn(Result.ok());
        when(shows.estimate(eq(3L), any())).thenReturn(Result.ok());
        mvc.perform(get("/show/search").param("saleState", "ON_SALE").param("withinRefundWindow", "true")
                .param("start", "2026-12-19T00:00:00").param("sort", "PRICE_ASC"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.success").value(true));
        mvc.perform(get("/show/search").param("saleState", "BAD_STATE"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.success").value(false));
        mvc.perform(get("/show/3/refund-policy")).andExpect(status().isOk());
        mvc.perform(get("/show/3/refund-estimate").param("at", "2026-12-20T19:59"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.success").value(true));
        mvc.perform(get("/tickets/3/refund-preview")).andExpect(status().isUnauthorized());
        mvc.perform(post("/tickets/3/refund")).andExpect(status().isUnauthorized());
    }

    @Test
    void adminCanListAndReadAuditLogsWithFixedPageSize() throws Exception {
        OperationLogEntry entry = new OperationLogEntry();
        entry.setId(9000000000000000123L);
        entry.setUserId(STAFF);
        entry.setReason("事务已回滚");
        when(logs.selectById(9L)).thenReturn(entry);
        when(logs.selectPage(any(Page.class), any(Wrapper.class))).thenAnswer(call -> {
            Page<OperationLogEntry> page = call.getArgument(0);
            org.junit.jupiter.api.Assertions.assertEquals(2, page.getCurrent());
            org.junit.jupiter.api.Assertions.assertEquals(15, page.getSize());
            return page.setRecords(List.of()).setTotal(16);
        });
        mvc.perform(get("/admin/operation-logs").header(HttpHeaders.AUTHORIZATION, access(ADMIN))
                        .param("page", "2").param("userId", "102").param("module", "ticket")
                        .param("success", "false").param("startTime", "2026-12-01T00:00")
                        .param("endTime", "2026-12-05T23:59:59.999"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.total").value(16));
        mvc.perform(get("/admin/operation-logs/9").header(HttpHeaders.AUTHORIZATION, access(ADMIN)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.id").value("9000000000000000123"))
                .andExpect(jsonPath("$.data.reason").value("事务已回滚"));
        mvc.perform(delete("/admin/operation-logs/9").header(HttpHeaders.AUTHORIZATION, access(ADMIN)))
                .andExpect(status().isForbidden());
    }

    private String access(long userId) {
        return jwt.issueAccess(userId, "sample", null);
    }
}
