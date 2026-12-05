package com.showticket.service;

import com.showticket.dto.Result;

/**
 * 候补购票：登记排队、取消、查排位，以及关单释放后的派发。
 */
public interface IWaitlistService {

    /** 登记候补，返回排位 */
    Result join(Long showId);

    /** 取消候补 */
    Result cancel(Long showId);

    /** 查我的当前排位（0 表示不在队中） */
    Result position(Long showId);

    /** 关单释放一张票后调用：把票派发给队首候补者（队空则什么也不做） */
    void dispatch(Long showId);
}