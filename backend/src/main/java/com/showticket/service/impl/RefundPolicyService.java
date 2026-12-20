package com.showticket.service.impl;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.showticket.dto.RefundRules;
import com.showticket.entity.RefundPolicy;
import com.showticket.entity.RefundTier;
import com.showticket.mapper.RefundPolicyMapper;
import com.showticket.mapper.RefundTierMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

@Slf4j
@Service
@RequiredArgsConstructor
public class RefundPolicyService {
    private final RefundPolicyMapper policies;
    private final RefundTierMapper tiers;

    public RefundRules resolve(Long showId) {
        return resolveAll(List.of(showId)).get(showId);
    }

    /** 列表批量查规则和明细，缺失或损坏的配置不参与自动退票。 */
    public Map<Long, RefundRules> resolveAll(Collection<Long> showIds) {
        if (showIds.isEmpty()) return Map.of();
        var rows = policies.selectList(Wrappers.<RefundPolicy>lambdaQuery().in(RefundPolicy::getShowId, showIds));
        if (rows.isEmpty()) return Map.of();
        var ids = rows.stream().map(RefundPolicy::getId).toList();
        var grouped = tiers.selectList(Wrappers.<RefundTier>lambdaQuery().in(RefundTier::getPolicyId, ids))
                .stream().collect(Collectors.groupingBy(RefundTier::getPolicyId));
        var result = new HashMap<Long, RefundRules>();
        for (var row : rows) {
            var ranges = grouped.getOrDefault(row.getId(), List.of()).stream()
                    .map(t -> new RefundRules.Tier(t.getBeforeHours(), t.getRefundPercent())).toList();
            try {
                result.put(row.getShowId(), new RefundRules(row.getRefundEnabled(), row.getDeadlineHours(),
                        row.getSpecialRules(), ranges).validated());
            } catch (IllegalArgumentException e) {
                log.warn("退票配置无效 showId={} 原因={}", row.getShowId(), e.getMessage());
            }
        }
        return result;
    }

    // 只能在演出创建或锁定尚未开售的场次后调用，禁止单独改动档位。
    @Transactional(propagation = Propagation.MANDATORY)
    void save(Long showId, RefundRules input) {
        if (input == null) throw new IllegalArgumentException("请配置该场退票规则");
        var rules = input.validated();
        var policy = new RefundPolicy().setShowId(showId).setRefundEnabled(rules.refundEnabled())
                .setDeadlineHours(rules.deadlineHours()).setSpecialRules(rules.specialRules());
        if (policies.insert(policy) != 1) throw new IllegalStateException("保存退票规则失败");
        for (var tier : rules.tiers()) {
            if (tiers.insert(new RefundTier().setPolicyId(policy.getId()).setBeforeHours(tier.beforeHours())
                    .setRefundPercent(tier.refundPercent())) != 1) {
                throw new IllegalStateException("保存退款档位失败");
            }
        }
    }

    @Transactional(propagation = Propagation.MANDATORY)
    void replace(Long showId, RefundRules input) {
        policies.delete(Wrappers.<RefundPolicy>lambdaQuery().eq(RefundPolicy::getShowId, showId));
        save(showId, input);
    }
}
