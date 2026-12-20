package com.showticket.dto;

import com.showticket.entity.AgentTurn;
import lombok.Data;

import java.util.ArrayList;
import java.util.List;

@Data
public class AgentContext {

    private String summary = "";
    private long summaryTurnId;
    private int tokenCount;

    // 追问“那里几点开门”时用编号重新查询，避免沿用上次的营业时间。
    private Long venueId;
    private String venueName;

    // 只加载上次摘要之后的问答。
    private List<AgentTurn> messages = new ArrayList<>();
}
