package com.showticket.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.fasterxml.jackson.annotation.JsonIgnore;
import lombok.Data;
import lombok.ToString;
import lombok.experimental.Accessors;

import java.time.LocalDateTime;

@Data
@Accessors(chain = true)
@TableName("refund_draft")
public class RefundDraft {

    @TableId(type = IdType.AUTO)
    private Long id;
    private Long userId;
    private Long ticketId;
    private String reason;
    private String specialRules;
    private String summary;
    private Status status;
    @ToString.Exclude
    @JsonIgnore
    private String confirmationHash;
    private LocalDateTime confirmExpiresAt;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;

    public enum Status { DRAFT, READY, SUBMITTED, CANCELLED }
}
