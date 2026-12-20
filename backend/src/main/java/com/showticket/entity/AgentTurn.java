package com.showticket.entity;

import lombok.Data;

/** 一次已完成的问答，不保存工具返回的原始数据。 */
@Data
public class AgentTurn {

    private Long id;
    private String question;
    private String answer;
    private String mode;
}
