package com.showticket.audit;

/** 业务返回已处理的成功结果时，审计将其标为重试。 */
public interface ReplayResult {
    boolean replayed();
}
