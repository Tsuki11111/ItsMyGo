package com.tsuk1.itsmygo.service.lottery.impl;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.tsuk1.itsmygo.pojo.entity.lottery.UserLotteryChance;
import com.tsuk1.itsmygo.mapper.lottery.UserLotteryChanceMapper;
import com.tsuk1.itsmygo.service.lottery.LotteryChanceService;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;

/** 额外抽奖次数余额；以 MySQL 为准，条件更新保证并发下不超发 */
@Service
public class LotteryChanceServiceImpl implements LotteryChanceService {

    private final UserLotteryChanceMapper chanceMapper;

    public LotteryChanceServiceImpl(UserLotteryChanceMapper chanceMapper) {
        this.chanceMapper = chanceMapper;
    }

    @Override
    public int balance(Long userId) {
        UserLotteryChance chance = chanceMapper.selectById(userId);
        return chance == null || chance.getBalance() == null ? 0 : chance.getBalance();
    }

    @Override
    public void add(Long userId, int amount) {
        if (amount <= 0) {
            return;
        }
        if (increment(userId, amount) > 0) {
            return;
        }
        UserLotteryChance chance = new UserLotteryChance();
        chance.setUserId(userId);
        chance.setBalance(amount);
        try {
            chanceMapper.insert(chance);
        } catch (DuplicateKeyException e) {
            // 并发下另一条请求先插入了余额行，改为增量更新
            increment(userId, amount);
        }
    }

    @Override
    public boolean tryConsume(Long userId) {
        return chanceMapper.update(null, Wrappers.<UserLotteryChance>lambdaUpdate()
                .eq(UserLotteryChance::getUserId, userId)
                .ge(UserLotteryChance::getBalance, 1)
                .setSql("balance = balance - 1")) > 0;
    }

    private int increment(Long userId, int amount) {
        // amount 是内部整数，直接拼接没有注入风险
        return chanceMapper.update(null, Wrappers.<UserLotteryChance>lambdaUpdate()
                .eq(UserLotteryChance::getUserId, userId)
                .setSql("balance = balance + " + amount));
    }
}
