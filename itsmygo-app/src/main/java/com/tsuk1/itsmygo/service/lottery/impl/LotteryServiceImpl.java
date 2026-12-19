package com.tsuk1.itsmygo.service.lottery.impl;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.tsuk1.itsmygo.common.ResultCode;
import com.tsuk1.itsmygo.common.exception.BizException;
import com.tsuk1.itsmygo.common.lottery.LotteryPrizePoolService;
import com.tsuk1.itsmygo.common.lottery.LotteryRedisStore;
import com.tsuk1.itsmygo.pojo.dto.lottery.LotteryClaimAddressRequest;
import com.tsuk1.itsmygo.pojo.vo.lottery.LotteryClaimView;
import com.tsuk1.itsmygo.pojo.dto.lottery.LotteryDrawResponse;
import com.tsuk1.itsmygo.pojo.vo.lottery.LotteryMyRecordView;
import com.tsuk1.itsmygo.pojo.vo.lottery.LotteryPrizePublicView;
import com.tsuk1.itsmygo.pojo.vo.lottery.LotteryPrizeRecordView;
import com.tsuk1.itsmygo.pojo.dto.common.PageResponse;
import com.tsuk1.itsmygo.pojo.entity.activity.Activity;
import com.tsuk1.itsmygo.pojo.entity.activity.ActivityStatus;
import com.tsuk1.itsmygo.pojo.entity.activity.ActivityType;
import com.tsuk1.itsmygo.pojo.entity.lottery.LotteryClaimStatus;
import com.tsuk1.itsmygo.pojo.entity.lottery.LotteryDrawRecord;
import com.tsuk1.itsmygo.pojo.entity.lottery.LotteryDrawResult;
import com.tsuk1.itsmygo.pojo.entity.lottery.LotteryPrize;
import com.tsuk1.itsmygo.pojo.entity.lottery.LotteryPrizeClaim;
import com.tsuk1.itsmygo.pojo.entity.coupon.UserCoupon;
import com.tsuk1.itsmygo.mapper.activity.ActivityMapper;
import com.tsuk1.itsmygo.mapper.lottery.LotteryDrawRecordMapper;
import com.tsuk1.itsmygo.mapper.lottery.LotteryPrizeClaimMapper;
import com.tsuk1.itsmygo.mapper.lottery.LotteryPrizeMapper;
import com.tsuk1.itsmygo.mapper.coupon.UserCouponMapper;
import com.tsuk1.itsmygo.service.lottery.LotteryChanceService;
import com.tsuk1.itsmygo.service.lottery.LotteryService;
import com.tsuk1.itsmygo.common.constants.CommonConstants;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;

/**
 * 顾客抽奖（每人每活动每天 1 次基础机会，多奖项按 weight 加权）。
 *
 * <p>基础机会用完后，可以消耗签到宝箱发放的额外次数继续抽；
 * 当天第几次抽奖记在 {@code draw_no} 上（1 = 基础机会，2 起为额外次数）。</p>
 *
 * <p>一致性策略：Redis Set 只做参与名单缓存和实时库存，MySQL 的
 * {@code uk_activity_user_day_no (activity_id, user_id, draw_date, draw_no)}
 * 才是「同一天同一顺位只能有一条记录」的最终兜底。Redis 与 MySQL 不一致时，
 * 以 MySQL 为准，并把抽走的奖券放回奖池。</p>
 *
 * <p>中奖落库与发奖（发券 / 实物领取单 / 通知）在 {@link LotteryFulfillmentService}
 * 的同一个事务里完成；发奖失败整笔回滚，奖券回到奖池。</p>
 */
@Slf4j
@Service
public class LotteryServiceImpl implements LotteryService {

    private final ActivityMapper activityMapper;
    private final LotteryPrizeMapper prizeMapper;
    private final LotteryDrawRecordMapper drawRecordMapper;
    private final LotteryPrizeClaimMapper claimMapper;
    private final UserCouponMapper userCouponMapper;
    private final LotteryPrizePoolService prizePoolService;
    private final LotteryRedisStore redisStore;
    private final LotteryFulfillmentService fulfillmentService;
    private final LotteryChanceService chanceService;

    public LotteryServiceImpl(ActivityMapper activityMapper,
                              LotteryPrizeMapper prizeMapper,
                              LotteryDrawRecordMapper drawRecordMapper,
                              LotteryPrizeClaimMapper claimMapper,
                              UserCouponMapper userCouponMapper,
                              LotteryPrizePoolService prizePoolService,
                              LotteryRedisStore redisStore,
                              LotteryFulfillmentService fulfillmentService,
                              LotteryChanceService chanceService) {
        this.activityMapper = activityMapper;
        this.prizeMapper = prizeMapper;
        this.drawRecordMapper = drawRecordMapper;
        this.claimMapper = claimMapper;
        this.userCouponMapper = userCouponMapper;
        this.prizePoolService = prizePoolService;
        this.redisStore = redisStore;
        this.fulfillmentService = fulfillmentService;
        this.chanceService = chanceService;
    }

    @Override
    public List<LotteryPrizePublicView> prizes(Long activityId) {
        Activity activity = requireLotteryActivity(activityId);
        prizePoolService.ensureInitialized(activity);

        List<LotteryPrize> prizes = prizeMapper.selectList(Wrappers.<LotteryPrize>lambdaQuery()
                .eq(LotteryPrize::getActivityId, activityId)
                .orderByAsc(LotteryPrize::getLevel)
                .orderByAsc(LotteryPrize::getId));

        List<LotteryPrizePublicView> views = new ArrayList<>(prizes.size());
        for (LotteryPrize prize : prizes) {
            long remaining = prizePoolService.remainingStock(activity, prize);
            views.add(new LotteryPrizePublicView(
                    prize.getId(), prize.getName(), prize.getImage(),
                    prize.getLevel(), remaining));
        }
        return views;
    }

    @Override
    public LotteryDrawResponse draw(Long userId, Long activityId) {
        Activity activity = requireLotteryActivity(activityId);
        validateActive(activity);
        LocalDate today = LocalDate.now();

        // 资格以 MySQL 为准：draw_no = 1 是每天的基础机会；用完后再抽就消耗额外次数
        LotteryDrawRecord latest = latestRecord(activityId, userId, today);
        int drawNo;
        boolean extraConsumed = false;
        if (latest == null) {
            drawNo = 1;
        } else if (!chanceService.tryConsume(userId)) {
            // 基础机会已用且没有额外次数：返回今天已有的结果
            return toResponse(latest);
        } else {
            extraConsumed = true;
            drawNo = (latest.getDrawNo() == null ? 1 : latest.getDrawNo()) + 1;
        }

        prizePoolService.ensureInitialized(activity);

        // 在还有库存的奖项里按权重随机；选中的奖池刚好被抢空就换下一个
        List<LotteryPrize> candidates = new ArrayList<>();
        List<LotteryPrize> prizes = prizeMapper.selectList(Wrappers.<LotteryPrize>lambdaQuery()
                .eq(LotteryPrize::getActivityId, activityId));
        for (LotteryPrize prize : prizes) {
            if (prizePoolService.remainingStock(activity, prize) > 0) {
                candidates.add(prize);
            }
        }

        LotteryPrize wonPrize = null;
        String prizeCode = null;
        while (!candidates.isEmpty()) {
            LotteryPrize candidate = pickWeighted(candidates);
            candidates.remove(candidate);
            String code = redisStore.takePrize(activityId, candidate.getId());
            if (code != null) {
                wonPrize = candidate;
                prizeCode = code;
                break;
            }
        }

        LotteryDrawRecord record = new LotteryDrawRecord();
        record.setActivityId(activityId);
        record.setUserId(userId);
        record.setDrawDate(today);
        record.setDrawNo(drawNo);
        record.setPrizeId(wonPrize == null ? null : wonPrize.getId());
        record.setPrizeCode(prizeCode);
        record.setResult(wonPrize == null
                ? LotteryDrawResult.THANKS.name() : LotteryDrawResult.WIN.name());

        try {
            // 记录 + 发奖同一事务：发奖失败整笔回滚，下面 catch 把次数和奖券退回
            fulfillmentService.persistAndFulfill(record, wonPrize, activity);
        } catch (DuplicateKeyException e) {
            // 并发下同一个用户抢到了同一个 draw_no：退回本次消耗的次数，返回已落库的那条
            refundChanceQuietly(userId, extraConsumed);
            LotteryDrawRecord existing = findRecord(activityId, userId, today, drawNo);
            if (existing != null) {
                returnPrizeQuietly(activity, wonPrize, prizeCode);
                return toResponse(existing);
            }
            // 不是同一用户的重复：说明奖券码已被别人用过，不能再放回池子
            throw new BizException(ResultCode.CONFLICT, "抽奖冲突，请重试");
        } catch (RuntimeException e) {
            // 落库/发奖失败：次数与奖券都退回，让用户可以重新抽
            refundChanceQuietly(userId, extraConsumed);
            returnPrizeQuietly(activity, wonPrize, prizeCode);
            throw e;
        }

        // MySQL 已经落库；Redis 只是缓存，写失败只记日志，不影响结果
        cacheSuccessQuietly(activity, userId, wonPrize);

        return toResponse(record);
    }

    @Override
    public LotteryMyRecordView myRecord(Long userId, Long activityId) {
        requireLotteryActivity(activityId);
        // 额外次数与活动无关，所有抽奖活动通用；没抽过也返回，前端据此显示「再抽一次」
        int extraChances = chanceService.balance(userId);
        LotteryDrawRecord record = latestRecord(activityId, userId, LocalDate.now());
        if (record == null) {
            return new LotteryMyRecordView(false, null, null, null, null, null, null, extraChances);
        }
        LotteryPrize prize = record.getPrizeId() == null
                ? null : prizeMapper.selectById(record.getPrizeId());
        return new LotteryMyRecordView(
                true,
                record.getResult(),
                record.getPrizeId(),
                prize == null ? null : prize.getName(),
                prize == null ? null : prize.getPrizeType(),
                record.getPrizeCode(),
                record.getCreatedAt(),
                extraChances);
    }

    @Override
    public PageResponse<LotteryPrizeRecordView> myPrizes(Long userId, int page, int size) {
        int safePage = Math.max(1, page);
        int safeSize = Math.min(Math.max(1, size), CommonConstants.MAX_PAGE_SIZE);
        Page<LotteryDrawRecord> result = drawRecordMapper.selectPage(
                new Page<>(safePage, safeSize),
                Wrappers.<LotteryDrawRecord>lambdaQuery()
                        .eq(LotteryDrawRecord::getUserId, userId)
                        .eq(LotteryDrawRecord::getResult, LotteryDrawResult.WIN.name())
                        .orderByDesc(LotteryDrawRecord::getId));

        List<LotteryDrawRecord> records = result.getRecords();
        if (records.isEmpty()) {
            return new PageResponse<>(List.of(), result.getTotal(), result.getCurrent(), result.getSize());
        }

        Set<Long> prizeIds = new HashSet<>();
        Set<Long> activityIds = new HashSet<>();
        Set<Long> recordIds = new HashSet<>();
        for (LotteryDrawRecord record : records) {
            if (record.getPrizeId() != null) {
                prizeIds.add(record.getPrizeId());
            }
            activityIds.add(record.getActivityId());
            recordIds.add(record.getId());
        }
        Map<Long, LotteryPrize> prizes = loadPrizes(prizeIds);
        Map<Long, Activity> activities = loadActivities(activityIds);
        Map<Long, LotteryPrizeClaim> claims = loadClaims(recordIds);
        Map<Long, UserCoupon> coupons = loadCoupons(recordIds);

        List<LotteryPrizeRecordView> views = new ArrayList<>(records.size());
        for (LotteryDrawRecord record : records) {
            LotteryPrize prize = record.getPrizeId() == null ? null : prizes.get(record.getPrizeId());
            Activity activity = activities.get(record.getActivityId());
            LotteryPrizeClaim claim = claims.get(record.getId());
            UserCoupon coupon = coupons.get(record.getId());
            views.add(new LotteryPrizeRecordView(
                    record.getId(),
                    record.getActivityId(),
                    activity == null ? "" : activity.getName(),
                    record.getPrizeId(),
                    prize == null ? "" : prize.getName(),
                    prize == null ? "" : prize.getImage(),
                    prize == null ? null : prize.getPrizeType(),
                    record.getPrizeCode(),
                    record.getCreatedAt(),
                    claim == null ? null : toClaimView(claim),
                    coupon == null ? null : coupon.getId(),
                    coupon == null ? null : displayStatus(coupon),
                    coupon == null ? null : coupon.getValidTo()));
        }
        return new PageResponse<>(views, result.getTotal(), result.getCurrent(), result.getSize());
    }

    @Override
    public LotteryClaimView saveClaimAddress(Long userId, Long claimId,
                                             LotteryClaimAddressRequest request) {
        LotteryPrizeClaim claim = claimMapper.selectById(claimId);
        if (claim == null || !claim.getUserId().equals(userId)) {
            throw new BizException(ResultCode.NOT_FOUND, "领取单不存在");
        }
        if (LotteryClaimStatus.SHIPPED.name().equals(claim.getStatus())) {
            throw new BizException(ResultCode.BAD_REQUEST, "奖品已发货，不能再修改地址");
        }
        claim.setReceiverName(request.receiverName().trim());
        claim.setReceiverPhone(request.receiverPhone().trim());
        claim.setReceiverAddress(request.receiverAddress().trim());
        claim.setStatus(LotteryClaimStatus.PENDING_SHIPMENT.name());
        claimMapper.updateById(claim);
        return toClaimView(claim);
    }

    private Activity requireLotteryActivity(Long activityId) {
        Activity activity = activityMapper.selectById(activityId);
        if (activity == null || !ActivityType.LOTTERY.name().equals(activity.getType())) {
            throw new BizException(ResultCode.NOT_FOUND, "抽奖活动不存在");
        }
        return activity;
    }

    private LotteryPrize pickWeighted(List<LotteryPrize> candidates) {
        int total = 0;
        for (LotteryPrize prize : candidates) {
            total += weightOf(prize);
        }
        // ThreadLocalRandom 线程安全，避免多个抽奖请求共用同一个 Random
        int roll = ThreadLocalRandom.current().nextInt(total) + 1;
        return pickWeighted(candidates, roll);
    }

    /** 按权重累计区间选奖项；抽离成静态方法方便单测 roll 的边界 */
    static LotteryPrize pickWeighted(List<LotteryPrize> candidates, int roll) {
        int cumulative = 0;
        for (LotteryPrize prize : candidates) {
            cumulative += weightOf(prize);
            if (roll <= cumulative) {
                return prize;
            }
        }
        return candidates.get(candidates.size() - 1);
    }

    private static int weightOf(LotteryPrize prize) {
        return prize.getWeight() == null ? 1 : Math.max(1, prize.getWeight());
    }

    private void validateActive(Activity activity) {
        if (activity.getStatus() != ActivityStatus.ACTIVE.code()) {
            throw new BizException(ResultCode.BAD_REQUEST, "活动已结束");
        }
        LocalDateTime now = LocalDateTime.now();
        if (now.isBefore(activity.getStartAt())) {
            throw new BizException(ResultCode.BAD_REQUEST, "活动尚未开始");
        }
        // 结束时间为空表示无限期，不设结束上限
        if (activity.getEndAt() != null && now.isAfter(activity.getEndAt())) {
            throw new BizException(ResultCode.BAD_REQUEST, "活动已结束");
        }
    }

    /** 当天最后一次抽奖记录；没有抽过返回 null */
    private LotteryDrawRecord latestRecord(Long activityId, Long userId, LocalDate drawDate) {
        List<LotteryDrawRecord> records = drawRecordMapper.selectList(
                Wrappers.<LotteryDrawRecord>lambdaQuery()
                        .eq(LotteryDrawRecord::getActivityId, activityId)
                        .eq(LotteryDrawRecord::getUserId, userId)
                        .eq(LotteryDrawRecord::getDrawDate, drawDate)
                        .orderByDesc(LotteryDrawRecord::getDrawNo));
        return records.isEmpty() ? null : records.get(0);
    }

    private LotteryDrawRecord findRecord(Long activityId, Long userId, LocalDate drawDate,
                                         int drawNo) {
        return drawRecordMapper.selectOne(Wrappers.<LotteryDrawRecord>lambdaQuery()
                .eq(LotteryDrawRecord::getActivityId, activityId)
                .eq(LotteryDrawRecord::getUserId, userId)
                .eq(LotteryDrawRecord::getDrawDate, drawDate)
                .eq(LotteryDrawRecord::getDrawNo, drawNo));
    }

    private Map<Long, LotteryPrize> loadPrizes(Set<Long> prizeIds) {
        Map<Long, LotteryPrize> map = new HashMap<>();
        if (prizeIds.isEmpty()) {
            return map;
        }
        for (LotteryPrize prize : prizeMapper.selectBatchIds(prizeIds)) {
            map.put(prize.getId(), prize);
        }
        return map;
    }

    private Map<Long, Activity> loadActivities(Set<Long> activityIds) {
        Map<Long, Activity> map = new HashMap<>();
        if (activityIds.isEmpty()) {
            return map;
        }
        for (Activity activity : activityMapper.selectBatchIds(activityIds)) {
            map.put(activity.getId(), activity);
        }
        return map;
    }

    private Map<Long, LotteryPrizeClaim> loadClaims(Set<Long> recordIds) {
        Map<Long, LotteryPrizeClaim> map = new HashMap<>();
        List<LotteryPrizeClaim> claims = claimMapper.selectList(
                Wrappers.<LotteryPrizeClaim>lambdaQuery()
                        .in(LotteryPrizeClaim::getDrawRecordId, recordIds));
        for (LotteryPrizeClaim claim : claims) {
            map.put(claim.getDrawRecordId(), claim);
        }
        return map;
    }

    private Map<Long, UserCoupon> loadCoupons(Set<Long> recordIds) {
        Map<Long, UserCoupon> map = new HashMap<>();
        List<UserCoupon> coupons = userCouponMapper.selectLotteryCoupons(recordIds);
        for (UserCoupon coupon : coupons) {
            map.put(coupon.getSourceId(), coupon);
        }
        return map;
    }

    private String displayStatus(UserCoupon coupon) {
        return coupon.getDisplayStatus() == null ? coupon.getStatus() : coupon.getDisplayStatus();
    }

    private LotteryClaimView toClaimView(LotteryPrizeClaim claim) {
        LotteryClaimStatus status = LotteryClaimStatus.valueOf(claim.getStatus());
        return new LotteryClaimView(
                claim.getId(),
                claim.getStatus(),
                status.label(),
                claim.getReceiverName(),
                claim.getReceiverPhone(),
                claim.getReceiverAddress(),
                claim.getTrackingNo(),
                claim.getShippedAt());
    }

    /** 退回额外抽奖次数：补回失败只记日志，不覆盖原始异常 */
    private void refundChanceQuietly(Long userId, boolean extraConsumed) {
        if (!extraConsumed) {
            return;
        }
        try {
            chanceService.add(userId, 1);
        } catch (RuntimeException e) {
            log.error("退回额外抽奖次数失败: userId={} err={}", userId, e.getMessage());
        }
    }

    private void returnPrizeQuietly(Activity activity, LotteryPrize prize, String prizeCode) {
        if (prize == null || prizeCode == null) {
            return;
        }
        try {
            redisStore.returnPrize(activity.getId(), prize.getId(), prizeCode,
                    redisStore.ttlSeconds(activity.getEndAt()));
        } catch (RuntimeException e) {
            log.error("退回奖券失败，可能少一张库存: activityId={} prizeId={} code={} err={}",
                    activity.getId(), prize.getId(), prizeCode, e.getMessage());
        }
    }

    private void markParticipantQuietly(Activity activity, Long userId) {
        try {
            redisStore.markParticipant(activity.getId(), userId, LocalDate.now());
        } catch (RuntimeException e) {
            log.warn("写抽奖资格缓存失败: activityId={} userId={} err={}",
                    activity.getId(), userId, e.getMessage());
        }
    }

    private void cacheSuccessQuietly(Activity activity, Long userId, LotteryPrize wonPrize) {
        markParticipantQuietly(activity, userId);
        if (wonPrize == null) {
            return;
        }
        try {
            redisStore.markWinner(activity.getId(), userId,
                    redisStore.ttlSeconds(activity.getEndAt()));
        } catch (RuntimeException e) {
            log.warn("写中奖名单缓存失败: activityId={} userId={} err={}",
                    activity.getId(), userId, e.getMessage());
        }
    }

    private LotteryDrawResponse toResponse(LotteryDrawRecord record) {
        if (LotteryDrawResult.THANKS.name().equals(record.getResult())) {
            return new LotteryDrawResponse("THANKS", null, null, null, null, "谢谢参与");
        }
        LotteryPrize prize = prizeMapper.selectById(record.getPrizeId());
        return new LotteryDrawResponse("WIN", record.getPrizeId(),
                prize == null ? "" : prize.getName(),
                prize == null ? null : prize.getPrizeType(),
                record.getPrizeCode(), "恭喜中奖");
    }
}
