package com.showticket.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.showticket.dto.RefundRules;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.experimental.Accessors;

import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * <p>
 * 
 * </p>
 *
 * @author show-ticket
 * @since 2026-01-01
 */
@Data
@EqualsAndHashCode(callSuper = false)
@Accessors(chain = true)
@TableName("tb_show")
public class Show implements Serializable {

    private static final long serialVersionUID = 1L;

    /**
     * 主键
     */
    @TableId(value = "id", type = IdType.AUTO)
    private Long id;

    /**
     * 场馆id
     */
    private Long venueId;

    /**
     * 演出票标题
     */
    private String title;

    /**
     * 副标题
     */
    private String subTitle;
    private String description;
    private String tags;

    /**
     * 购票和入场须知
     */
    private String rules;

    /**
     * 支付金额
     */
    private Long payValue;

    /**
     * 原价
     */
    private Long actualValue;

    /**
     * 演出类型
     */
    private Integer type;

    /**
     * 上架状态
     */
    private Integer status;
    private LocalDateTime startTime;
    private LocalDateTime finishTime;
    /**
     * 库存
     */
    @TableField(exist = false)
    private Integer stock;

    @TableField(exist = false)
    private RefundRules refundPolicy;

    /**
     * 生效时间
     */
    @TableField(exist = false)
    private LocalDateTime beginTime;

    /**
     * 失效时间
     */
    @TableField(exist = false)
    private LocalDateTime endTime;

    /**
     * 创建时间
     */
    private LocalDateTime createTime;


    /**
     * 更新时间
     */
    private LocalDateTime updateTime;


}
