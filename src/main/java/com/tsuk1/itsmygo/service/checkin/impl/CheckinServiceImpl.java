package com.tsuk1.itsmygo.service.checkin.impl;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.tsuk1.itsmygo.common.ResultCode;
import com.tsuk1.itsmygo.common.checkin.CheckinRedisStore;
import com.tsuk1.itsmygo.common.exception.BizException;
import com.tsuk1.itsmygo.pojo.vo.checkin.CheckinChestRewardView;
import com.tsuk1.itsmygo.pojo.vo.checkin.CheckinChestView;
import com.tsuk1.itsmygo.pojo.vo.checkin.CheckinOverviewView;
import com.tsuk1.itsmygo.pojo.entity.checkin.CheckinChest;
import com.tsuk1.itsmygo.pojo.entity.checkin.CheckinChestClaim;
import com.tsuk1.itsmygo.pojo.entity.checkin.CheckinChestReward;
import com.tsuk1.itsmygo.pojo.entity.checkin.CheckinRecord;
import com.tsuk1.itsmygo.pojo.entity.coupon.Coupon;
import com.tsuk1.itsmygo.mapper.checkin.CheckinChestClaimMapper;
import com.tsuk1.itsmygo.mapper.checkin.CheckinChestMapper;
import com.tsuk1.itsmygo.mapper.checkin.CheckinChestRewardMapper;
import com.tsuk1.itsmygo.mapper.checkin.CheckinRecordMapper;
import com.tsuk1.itsmygo.mapper.coupon.CouponMapper;
import com.tsuk1.itsmygo.service.checkin.CheckinService;
import com.tsuk1.itsmygo.service.coupon.CouponService;
import com.tsuk1.itsmygo.service.lottery.LotteryChanceService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 签到与招财树宝箱。
 *
 * <p>能量规则：工作日签到 +10，周末签到 +20，按自然月累计、跨月自动清零。
 * 本月签到的日期存在 Redis Bitmap（{@link CheckinRedisStore}），
 * MySQL 的 {@code checkin_records} 是事实源，位图丢失时从 MySQL 重建。</p>
 *
 * <p>宝箱是全局 5 档配置，每月每个宝箱每人只能领一次
 * （{@code checkin_chest_claims} 唯一键兜底）。奖励在领取事务里发放：
 * 优惠券走 {@link CouponService#issueForCheckin}，抽奖次数走 {@link LotteryChanceService}。</p>
 */
@Slf4j
@Service
public class CheckinServiceImpl implements CheckinService {

    private static final int ENABLED = 1;
    private static final int WEEKDAY_ENERGY = 10;
    private static final int WEEKEND_ENERGY = 20;

    private final CheckinRecordMapper checkinRecordMapper;
    private final CheckinChestMapper chestMapper;
    private final CheckinChestRewardMapper chestRewardMapper;
    private final CheckinChestClaimMapper chestClaimMapper;
    private final CouponMapper couponMapper;
    private final CouponService couponService;
    private final LotteryChanceService chanceService;
    private final CheckinRedisStore redisStore;

    public CheckinServiceImpl(CheckinRecordMapper checkinRecordMapper,
                              CheckinChestMapper chestMapper,
                              CheckinChestRewardMapper chestRewardMapper,
                              CheckinChestClaimMapper chestClaimMapper,
                              CouponMapper couponMapper,
                              CouponService couponService,
                              LotteryChanceService chanceService,
                              CheckinRedisStore redisStore) {
        this.checkinRecordMapper = checkinRecordMapper;
        this.chestMapper = chestMapper;
        this.chestRewardMapper = chestRewardMapper;
        this.chestClaimMapper = chestClaimMapper;
        this.couponMapper = couponMapper;
        this.couponService = couponService;
        this.chanceService = chanceService;
        this.redisStore = redisStore;
    }

    @Override
    public CheckinOverviewView overview(Long userId) {
        LocalDate today = LocalDate.now();
        YearMonth month = YearMonth.from(today);
        List<Integer> signedDays = signedDays(userId, month);
        boolean signedToday = signedDays.contains(today.getDayOfMonth());
        int energy = energyOf(month, signedDays);
        return new CheckinOverviewView(
                month.toString(), signedDays, signedToday,
                // 未签到时前端展示「今天可领」，已签到展示「今天已得」，两种说法对应同一个数值
                energyFor(today), energy,
                chestViews(userId, month, energy));
    }

    @Override
    public CheckinOverviewView sign(Long userId) {
        LocalDate today = LocalDate.now();
        CheckinRecord record = new CheckinRecord();
        record.setUserId(userId);
        record.setSignDate(today);
        record.setEnergy(energyFor(today));
        try {
            checkinRecordMapper.insert(record);
        } catch (DuplicateKeyException e) {
            throw new BizException(ResultCode.BAD_REQUEST, "今天已经签到过了");
        }
        try {
            redisStore.mark(userId, today);
        } catch (RuntimeException e) {
            // 位图只是缓存，写失败不影响签到结果；下次读取会按 MySQL 补位
            log.warn("签到位图写入失败: userId={} err={}", userId, e.getMessage());
        }
        return overview(userId);
    }

    @Override
    @Transactional
    public CheckinOverviewView openChest(Long userId, Long chestId) {
        CheckinChest chest = chestMapper.selectById(chestId);
        if (chest == null || !Integer.valueOf(ENABLED).equals(chest.getEnabled())) {
            throw new BizException(ResultCode.NOT_FOUND, "宝箱不存在");
        }
        YearMonth month = YearMonth.now();
        int energy = energyOf(month, signedDays(userId, month));
        if (energy < chest.getEnergyThreshold()) {
            throw new BizException(ResultCode.BAD_REQUEST, "能量还不够，继续签到攒能量吧");
        }

        CheckinChestClaim claim = new CheckinChestClaim();
        claim.setUserId(userId);
        claim.setClaimMonth(month.toString());
        claim.setChestId(chestId);
        try {
            // 唯一键 (user_id, claim_month, chest_id) 兜底，并发点两次也只会领一次
            chestClaimMapper.insert(claim);
        } catch (DuplicateKeyException e) {
            throw new BizException(ResultCode.BAD_REQUEST, "本月已经领取过这个宝箱");
        }
        grantRewards(userId, claim.getId(), chestId);
        return overview(userId);
    }

    /** 发放宝箱奖励；在领取事务内执行，失败则连同领取记录一起回滚 */
    private void grantRewards(Long userId, Long claimId, Long chestId) {
        List<CheckinChestReward> rewards = chestRewardMapper.selectList(
                Wrappers.<CheckinChestReward>lambdaQuery()
                        .eq(CheckinChestReward::getChestId, chestId)
                        .orderByAsc(CheckinChestReward::getId));
        for (CheckinChestReward reward : rewards) {
            if (CheckinChestReward.TYPE_COUPON.equals(reward.getRewardType())) {
                couponService.issueForCheckin(userId, reward.getCouponId(), claimId);
            } else if (CheckinChestReward.TYPE_LOTTERY_CHANCE.equals(reward.getRewardType())) {
                chanceService.add(userId, reward.getAmount());
            }
        }
    }

    /**
     * 本月已签到的日期。优先读 Redis 位图；位图不存在时从 MySQL 重建，
     * 位图存在但缺今天而 MySQL 已有记录（写入失败）时补一位；Redis 不可用则直接回退 MySQL。
     */
    private List<Integer> signedDays(Long userId, YearMonth month) {
        try {
            if (!redisStore.exists(userId, month)) {
                redisStore.markMany(userId, month, recordDays(userId, month));
            }
            List<Integer> days = redisStore.signedDays(userId, month);
            LocalDate today = LocalDate.now();
            if (YearMonth.from(today).equals(month)
                    && !days.contains(today.getDayOfMonth())
                    && hasRecord(userId, today)) {
                redisStore.mark(userId, today);
                days.add(today.getDayOfMonth());
                Collections.sort(days);
            }
            return days;
        } catch (RuntimeException e) {
            log.warn("签到位图读写失败，回退 MySQL: userId={} month={} err={}",
                    userId, month, e.getMessage());
            return recordDays(userId, month);
        }
    }

    /** 从 MySQL 读某月已签到的日期（事实源） */
    private List<Integer> recordDays(Long userId, YearMonth month) {
        List<CheckinRecord> records = checkinRecordMapper.selectList(
                Wrappers.<CheckinRecord>lambdaQuery()
                        .eq(CheckinRecord::getUserId, userId)
                        .between(CheckinRecord::getSignDate, month.atDay(1), month.atEndOfMonth())
                        .orderByAsc(CheckinRecord::getSignDate));
        List<Integer> days = new ArrayList<>(records.size());
        for (CheckinRecord record : records) {
            days.add(record.getSignDate().getDayOfMonth());
        }
        return days;
    }

    private boolean hasRecord(Long userId, LocalDate date) {
        Long count = checkinRecordMapper.selectCount(Wrappers.<CheckinRecord>lambdaQuery()
                .eq(CheckinRecord::getUserId, userId)
                .eq(CheckinRecord::getSignDate, date));
        return count != null && count > 0;
    }

    private int energyOf(YearMonth month, List<Integer> signedDays) {
        int energy = 0;
        for (int day : signedDays) {
            energy += energyFor(month.atDay(day));
        }
        return energy;
    }

    /** 工作日 10、周末 20 */
    private int energyFor(LocalDate date) {
        DayOfWeek day = date.getDayOfWeek();
        return day == DayOfWeek.SATURDAY || day == DayOfWeek.SUNDAY
                ? WEEKEND_ENERGY : WEEKDAY_ENERGY;
    }

    private List<CheckinChestView> chestViews(Long userId, YearMonth month, int energy) {
        List<CheckinChest> chests = chestMapper.selectList(Wrappers.<CheckinChest>lambdaQuery()
                .eq(CheckinChest::getEnabled, ENABLED)
                .orderByAsc(CheckinChest::getEnergyThreshold)
                .orderByAsc(CheckinChest::getLevel));
        if (chests.isEmpty()) {
            return List.of();
        }
        Set<Long> claimedIds = claimedChestIds(userId, month);
        Set<Long> chestIds = new HashSet<>();
        for (CheckinChest chest : chests) {
            chestIds.add(chest.getId());
        }
        Map<Long, List<CheckinChestReward>> rewards = rewardsByChest(chestIds);
        Map<Long, Coupon> coupons = loadCoupons(rewards);

        List<CheckinChestView> views = new ArrayList<>(chests.size());
        for (CheckinChest chest : chests) {
            String state;
            String stateLabel;
            if (claimedIds.contains(chest.getId())) {
                state = CheckinChestView.CLAIMED;
                stateLabel = "已领取";
            } else if (energy >= chest.getEnergyThreshold()) {
                state = CheckinChestView.CLAIMABLE;
                stateLabel = "可开启";
            } else {
                state = CheckinChestView.LOCKED;
                stateLabel = "未解锁";
            }
            List<CheckinChestRewardView> rewardViews = new ArrayList<>();
            for (CheckinChestReward reward
                    : rewards.getOrDefault(chest.getId(), List.of())) {
                rewardViews.add(toRewardView(reward, coupons));
            }
            views.add(new CheckinChestView(chest.getId(), chest.getLevel(),
                    chest.getEnergyThreshold(), state, stateLabel, rewardViews));
        }
        return views;
    }

    private CheckinChestRewardView toRewardView(CheckinChestReward reward,
                                                Map<Long, Coupon> coupons) {
        if (CheckinChestReward.TYPE_COUPON.equals(reward.getRewardType())) {
            Coupon coupon = reward.getCouponId() == null ? null : coupons.get(reward.getCouponId());
            return new CheckinChestRewardView(CheckinChestReward.TYPE_COUPON,
                    coupon == null ? "优惠券" : coupon.getName(), reward.getAmount());
        }
        return new CheckinChestRewardView(CheckinChestReward.TYPE_LOTTERY_CHANCE,
                "抽奖机会", reward.getAmount());
    }

    private Set<Long> claimedChestIds(Long userId, YearMonth month) {
        List<CheckinChestClaim> claims = chestClaimMapper.selectList(
                Wrappers.<CheckinChestClaim>lambdaQuery()
                        .eq(CheckinChestClaim::getUserId, userId)
                        .eq(CheckinChestClaim::getClaimMonth, month.toString()));
        Set<Long> ids = new HashSet<>();
        for (CheckinChestClaim claim : claims) {
            ids.add(claim.getChestId());
        }
        return ids;
    }

    private Map<Long, List<CheckinChestReward>> rewardsByChest(Set<Long> chestIds) {
        Map<Long, List<CheckinChestReward>> map = new HashMap<>();
        List<CheckinChestReward> rewards = chestRewardMapper.selectList(
                Wrappers.<CheckinChestReward>lambdaQuery()
                        .in(CheckinChestReward::getChestId, chestIds)
                        .orderByAsc(CheckinChestReward::getId));
        for (CheckinChestReward reward : rewards) {
            map.computeIfAbsent(reward.getChestId(), key -> new ArrayList<>()).add(reward);
        }
        return map;
    }

    private Map<Long, Coupon> loadCoupons(Map<Long, List<CheckinChestReward>> rewards) {
        Set<Long> couponIds = new HashSet<>();
        for (List<CheckinChestReward> list : rewards.values()) {
            for (CheckinChestReward reward : list) {
                if (reward.getCouponId() != null) {
                    couponIds.add(reward.getCouponId());
                }
            }
        }
        Map<Long, Coupon> map = new HashMap<>();
        if (couponIds.isEmpty()) {
            return map;
        }
        for (Coupon coupon : couponMapper.selectByIds(couponIds)) {
            map.put(coupon.getId(), coupon);
        }
        return map;
    }
}
