package com.tsuk1.itsmygo.service.checkin.impl;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.tsuk1.itsmygo.common.ResultCode;
import com.tsuk1.itsmygo.common.exception.BizException;
import com.tsuk1.itsmygo.pojo.vo.checkin.CheckinChestAdminView;
import com.tsuk1.itsmygo.pojo.vo.checkin.CheckinChestRewardAdminView;
import com.tsuk1.itsmygo.pojo.dto.checkin.CheckinChestRewardRequest;
import com.tsuk1.itsmygo.pojo.dto.checkin.CheckinChestUpdateRequest;
import com.tsuk1.itsmygo.pojo.entity.checkin.CheckinChest;
import com.tsuk1.itsmygo.pojo.entity.checkin.CheckinChestReward;
import com.tsuk1.itsmygo.pojo.entity.coupon.Coupon;
import com.tsuk1.itsmygo.mapper.checkin.CheckinChestMapper;
import com.tsuk1.itsmygo.mapper.checkin.CheckinChestRewardMapper;
import com.tsuk1.itsmygo.mapper.coupon.CouponMapper;
import com.tsuk1.itsmygo.service.checkin.CheckinAdminService;
import com.tsuk1.itsmygo.common.constants.CheckinConstants;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** 签到宝箱配置：全局 5 档，修改时奖励组合整体替换 */
@Service
public class CheckinAdminServiceImpl implements CheckinAdminService {

    private final CheckinChestMapper chestMapper;
    private final CheckinChestRewardMapper rewardMapper;
    private final CouponMapper couponMapper;

    public CheckinAdminServiceImpl(CheckinChestMapper chestMapper,
                                   CheckinChestRewardMapper rewardMapper,
                                   CouponMapper couponMapper) {
        this.chestMapper = chestMapper;
        this.rewardMapper = rewardMapper;
        this.couponMapper = couponMapper;
    }

    @Override
    public List<CheckinChestAdminView> list() {
        List<CheckinChest> chests = chestMapper.selectList(Wrappers.<CheckinChest>lambdaQuery()
                .orderByAsc(CheckinChest::getLevel));
        Map<Long, List<CheckinChestReward>> rewards = rewardsByChest();
        Map<Long, Coupon> coupons = loadCoupons(rewards);

        List<CheckinChestAdminView> views = new ArrayList<>(chests.size());
        for (CheckinChest chest : chests) {
            List<CheckinChestRewardAdminView> rewardViews = new ArrayList<>();
            for (CheckinChestReward reward
                    : rewards.getOrDefault(chest.getId(), List.of())) {
                Coupon coupon = reward.getCouponId() == null ? null : coupons.get(reward.getCouponId());
                rewardViews.add(new CheckinChestRewardAdminView(reward.getId(),
                        reward.getRewardType(), reward.getCouponId(),
                        coupon == null ? null : coupon.getName(), reward.getAmount()));
            }
            views.add(new CheckinChestAdminView(chest.getId(), chest.getLevel(),
                    chest.getEnergyThreshold(), Integer.valueOf(CheckinConstants.ENABLED).equals(chest.getEnabled()),
                    rewardViews));
        }
        return views;
    }

    @Override
    @Transactional
    public CheckinChestAdminView update(Long chestId, CheckinChestUpdateRequest request) {
        CheckinChest chest = chestMapper.selectById(chestId);
        if (chest == null) {
            throw new BizException(ResultCode.NOT_FOUND, "宝箱不存在");
        }
        validateRewards(request);

        chest.setEnergyThreshold(request.energyThreshold());
        chest.setEnabled(Boolean.TRUE.equals(request.enabled()) ? CheckinConstants.ENABLED : CheckinConstants.DISABLED);
        chestMapper.updateById(chest);

        // 奖励组合整体替换：先删后插，避免逐条比对
        rewardMapper.delete(Wrappers.<CheckinChestReward>lambdaQuery()
                .eq(CheckinChestReward::getChestId, chestId));
        for (CheckinChestRewardRequest item : request.rewards()) {
            CheckinChestReward reward = new CheckinChestReward();
            reward.setChestId(chestId);
            reward.setRewardType(item.rewardType());
            reward.setCouponId(CheckinConstants.TYPE_COUPON.equals(item.rewardType())
                    ? item.couponId() : null);
            reward.setAmount(item.amount());
            rewardMapper.insert(reward);
        }
        return findView(chestId);
    }

    /** 校验奖励：券类必须是平台券且每次 1 张，同一宝箱不能重复配置同一张券 */
    private void validateRewards(CheckinChestUpdateRequest request) {
        Set<Long> couponIds = new HashSet<>();
        for (CheckinChestRewardRequest item : request.rewards()) {
            if (!CheckinConstants.TYPE_COUPON.equals(item.rewardType())) {
                continue;
            }
            if (item.couponId() == null) {
                throw new BizException(ResultCode.BAD_REQUEST, "券类奖励必须选择优惠券");
            }
            if (!Integer.valueOf(1).equals(item.amount())) {
                throw new BizException(ResultCode.BAD_REQUEST, "券类奖励数量固定为 1 张");
            }
            Coupon coupon = couponMapper.selectById(item.couponId());
            if (coupon == null) {
                throw new BizException(ResultCode.BAD_REQUEST, "优惠券不存在");
            }
            if (coupon.getMerchantId() != null) {
                throw new BizException(ResultCode.BAD_REQUEST, "签到宝箱只能配置平台券");
            }
            if (!couponIds.add(item.couponId())) {
                throw new BizException(ResultCode.BAD_REQUEST, "同一个宝箱不能重复配置同一张券");
            }
        }
    }

    private CheckinChestAdminView findView(Long chestId) {
        for (CheckinChestAdminView view : list()) {
            if (view.id().equals(chestId)) {
                return view;
            }
        }
        throw new BizException(ResultCode.NOT_FOUND, "宝箱不存在");
    }

    private Map<Long, List<CheckinChestReward>> rewardsByChest() {
        Map<Long, List<CheckinChestReward>> map = new HashMap<>();
        List<CheckinChestReward> rewards = rewardMapper.selectList(
                Wrappers.<CheckinChestReward>lambdaQuery()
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
