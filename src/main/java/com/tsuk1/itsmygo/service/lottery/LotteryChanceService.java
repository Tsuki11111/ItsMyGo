package com.tsuk1.itsmygo.service.lottery;

/** 额外抽奖次数：签到宝箱发放，所有抽奖活动通用 */
public interface LotteryChanceService {

    int balance(Long userId);

    /** 增加次数（签到宝箱） */
    void add(Long userId, int amount);

    /** 条件扣减 1 次；余额不足返回 false。扣减是原子 UPDATE，避免并发超发 */
    boolean tryConsume(Long userId);
}
