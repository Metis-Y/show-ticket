package com.showticket.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.experimental.Accessors;

import java.time.LocalDateTime;

@Data
@Accessors(chain = true)
@TableName("ticket_verify")
public class TicketVerify {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long ticketId;
    private String requestId;
    private Long staffId;
    private LocalDateTime createdAt;
}
