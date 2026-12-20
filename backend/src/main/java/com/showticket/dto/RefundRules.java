package com.showticket.dto;

import java.math.BigDecimal;
import java.util.Comparator;
import java.util.List;

/** 每场只配置一次。所有计算均使用校验过的、按提前小时降序的副本。 */
public record RefundRules(Integer refundEnabled, Integer deadlineHours, String specialRules, List<Tier> tiers) {
    public record Tier(Integer beforeHours, BigDecimal refundPercent) {}

    public RefundRules validated() {
        if (refundEnabled == null || (refundEnabled != 0 && refundEnabled != 1)) {
            throw new IllegalArgumentException("请明确选择是否支持普通退票");
        }
        if (specialRules != null && specialRules.length() > 1024) {
            throw new IllegalArgumentException("特殊条款最多 1024 字");
        }
        if (refundEnabled == 0) {
            if (deadlineHours != null || (tiers != null && !tiers.isEmpty())) {
                throw new IllegalArgumentException("禁退场次不能设置退票截止时间或退款档位");
            }
            return new RefundRules(0, null, specialRules, List.of());
        }
        if (deadlineHours == null || deadlineHours < 0 || tiers == null || tiers.isEmpty()) {
            throw new IllegalArgumentException("请配置非负截止小时及至少一档退款比例");
        }
        for (Tier tier : tiers) {
            if (tier == null || tier.beforeHours == null || tier.beforeHours < 0) {
                throw new IllegalArgumentException("退款档位小时必须为非负整数");
            }
            BigDecimal percent = tier.refundPercent;
            if (percent == null || percent.signum() <= 0 || percent.compareTo(BigDecimal.valueOf(100)) > 0
                    || percent.stripTrailingZeros().scale() > 2) {
                throw new IllegalArgumentException("退款比例须大于 0 且不超过 100，最多两位小数");
            }
        }
        List<Tier> sorted = tiers.stream().sorted(Comparator.comparing(Tier::beforeHours).reversed()).toList();
        if (!sorted.getLast().beforeHours.equals(deadlineHours)) {
            throw new IllegalArgumentException("最低档小时应等于退票截止小时");
        }
        for (int i = 1; i < sorted.size(); i++) {
            Tier previous = sorted.get(i - 1);
            Tier current = sorted.get(i);
            if (current.beforeHours.equals(previous.beforeHours)) {
                throw new IllegalArgumentException("退款档位小时不能重复");
            }
            if (current.refundPercent.compareTo(previous.refundPercent) > 0) {
                throw new IllegalArgumentException("越临近开演退款比例不能越高");
            }
        }
        return new RefundRules(1, deadlineHours, specialRules, sorted);
    }
}
