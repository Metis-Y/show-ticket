package com.showticket.audit;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
public @interface OperationLog {
    String module();

    String action();

    // 只传内部主键参数的位置。
    int targetArg() default -1;

    // 只有匹配这些固定描述的 Result.errorMsg 才会被写入日志。
    String[] allowedFailureReasons() default {};
}
