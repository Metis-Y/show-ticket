package com.showticket.service.impl;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.showticket.dto.RefundRules;
import com.showticket.dto.Result;
import com.showticket.dto.ShowQuery;
import com.showticket.dto.ShowSummary;
import com.showticket.entity.Show;
import com.showticket.entity.ShowStock;
import com.showticket.mapper.ShowMapper;
import com.showticket.rag.ShowIndexChanged;
import com.showticket.service.IShowService;
import com.showticket.service.IShowStockService;
import com.showticket.ticket.RefundEvaluator;
import com.showticket.utils.SystemConstants;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.List;

@Service
@RequiredArgsConstructor
public class ShowServiceImpl implements IShowService {
    private final ShowMapper shows;
    private final IShowStockService stocks;
    private final RefundPolicyService policies;
    private final RefundEvaluator evaluator;
    private final ApplicationEventPublisher events;
    private final Clock clock;

    public record SaleChanged(Long showId) {}
    public record PolicyView(Long showId, boolean refundEnabled, Integer deadlineHours,
                             LocalDateTime refundDeadline, List<RefundRules.Tier> tiers,
                             String specialRules, String description) {}
    public record Estimate(Long showId, LocalDateTime at, String basis, RefundEvaluator.Decision estimate) {}

    @Override
    public Result queryShowOfVenue(Long venueId) {
        ShowQuery query = new ShowQuery();
        query.setVenueId(venueId);
        return Result.ok(find(null, query));
    }

    @Override
    public Result search(ShowQuery query) {
        String error = query.validate();
        if (error != null) return Result.fail(error);
        var page = new Page<ShowSummary>(query.getCurrent(), SystemConstants.MAX_PAGE_SIZE);
        page.setOptimizeCountSql(false);
        page.setRecords(find(page, query));
        return Result.ok(page);
    }

    @Override
    public List<ShowSummary> findForAssistant(Long showId, String keyword) {
        ShowQuery query = new ShowQuery();
        query.setShowId(showId);
        query.setKeyword(keyword);
        // 多查一条，用于提示用户缩小范围。
        Page<ShowSummary> page = new Page<>(1, 6, false);
        return find(page, query);
    }

    private List<ShowSummary> find(Page<ShowSummary> page, ShowQuery query) {
        // 售票窗口与 Redis 使用相同的秒精度。退款执行仍按锁内实际时刻计算。
        var now = LocalDateTime.now(clock).truncatedTo(ChronoUnit.SECONDS);
        var rows = shows.findShows(page, query, now);
        var rules = policies.resolveAll(rows.stream().map(ShowSummary::getId).toList());
        for (var row : rows) {
            var policy = rules.get(row.getId());
            var show = new Show().setStartTime(row.getStartTime()).setFinishTime(row.getFinishTime())
                    .setPayValue(row.getPayValue());
            boolean enabled = policy != null && policy.refundEnabled() == 1;
            row.setRefundEnabled(enabled);
            if (!enabled) row.setRefundDeadline(null);
            row.setWithinRefundWindow(enabled && row.getRefundDeadline() != null
                    && row.getFinishTime() != null && row.getFinishTime().isAfter(row.getStartTime())
                    && now.isBefore(row.getRefundDeadline()));
            row.setRefundDescription(evaluator.describe(show, policy));
        }
        return rows;
    }

    @Override
    public Result refundPolicy(Long showId) {
        Show show = shows.selectById(showId);
        if (!visible(show)) return Result.fail("演出不存在或已下架");
        var rule = policies.resolve(showId);
        if (rule == null) return Result.fail("退票规则缺失或无效");
        LocalDateTime deadline = rule.deadlineHours() == null || show.getStartTime() == null
                ? null : show.getStartTime().minusHours(rule.deadlineHours());
        return Result.ok(new PolicyView(showId, rule.refundEnabled() == 1, rule.deadlineHours(), deadline,
                rule.tiers(), rule.specialRules(), evaluator.describe(show, rule)));
    }

    @Override
    public Result estimate(Long showId, LocalDateTime at) {
        if (at == null || at.isBefore(LocalDateTime.now(clock))) return Result.fail("请选择将来的试算时间");
        Show show = shows.selectById(showId);
        if (!visible(show)) return Result.fail("演出不存在或已下架");
        var decision = evaluator.decide(show, policies.resolve(showId), show.getPayValue(), at);
        return Result.ok(new Estimate(showId, at, "按当前售价估算，假设已购票且未核销，实际退款按订单实付重新计算", decision));
    }

    private boolean visible(Show show) {
        return show != null && Integer.valueOf(1).equals(show.getStatus());
    }

    @Override
    @Transactional
    public void create(Show show, boolean withStock) {
        boolean sellable = withStock || show.getStock() != null || show.getBeginTime() != null || show.getEndTime() != null;
        validate(show, sellable);
        if (shows.insert(show) != 1) throw new IllegalStateException("保存演出失败");
        policies.save(show.getId(), show.getRefundPolicy());
        events.publishEvent(new ShowIndexChanged(show.getId()));
        if (sellable) {
            if (!stocks.save(stockOf(show))) throw new IllegalStateException("保存票档失败");
            events.publishEvent(new SaleChanged(show.getId()));
        }
    }

    @Override
    @Transactional
    public void reviseBeforeSale(Show show) {
        // 依据数据库中的原开售时间锁定，不能通过提交一个更晚的时间来绕开限制。
        var old = shows.lockStock(show.getId());
        var now = LocalDateTime.now(clock);
        if (old == null || old.getBeginTime() == null || !now.isBefore(old.getBeginTime())) {
            throw new IllegalStateException("票档缺失或已经开售，不允许修改场次配置");
        }
        validate(show, true);
        if (show.getBeginTime().isBefore(now)) throw new IllegalArgumentException("开售时间不能回溯");
        if (shows.updateById(show) != 1 || !stocks.updateById(stockOf(show))) {
            throw new IllegalStateException("修改场次失败");
        }
        policies.replace(show.getId(), show.getRefundPolicy());
        events.publishEvent(new ShowIndexChanged(show.getId()));
        events.publishEvent(new SaleChanged(show.getId()));
    }

    private void validate(Show show, boolean withStock) {
        if (show.getRefundPolicy() == null) throw new IllegalArgumentException("请配置该场退票规则");
        show.getRefundPolicy().validated();
        if (show.getPayValue() == null || show.getPayValue() < 0) throw new IllegalArgumentException("请填写非负票价");
        if (show.getStartTime() == null || show.getFinishTime() == null
                || !show.getFinishTime().isAfter(show.getStartTime())) {
            throw new IllegalArgumentException("演出起止时间无效");
        }
        if (withStock && (show.getStock() == null || show.getStock() < 0 || show.getBeginTime() == null
                || show.getEndTime() == null || !show.getBeginTime().isBefore(show.getEndTime())
                || show.getEndTime().isAfter(show.getStartTime()))) {
            throw new IllegalArgumentException("请检查库存和售票时间，最晚开演时停售");
        }
    }

    private ShowStock stockOf(Show show) {
        return new ShowStock().setShowId(show.getId()).setStock(show.getStock())
                .setBeginTime(show.getBeginTime()).setEndTime(show.getEndTime());
    }
}
