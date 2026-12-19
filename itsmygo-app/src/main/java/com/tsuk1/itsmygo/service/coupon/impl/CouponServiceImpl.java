package com.tsuk1.itsmygo.service.coupon.impl;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.tsuk1.itsmygo.common.ResultCode;
import com.tsuk1.itsmygo.common.exception.BizException;
import com.tsuk1.itsmygo.pojo.dto.coupon.CouponRequest;
import com.tsuk1.itsmygo.pojo.vo.coupon.CouponView;
import com.tsuk1.itsmygo.pojo.dto.common.PageResponse;
import com.tsuk1.itsmygo.pojo.vo.coupon.UserCouponView;
import com.tsuk1.itsmygo.pojo.entity.coupon.Coupon;
import com.tsuk1.itsmygo.pojo.entity.merchant.Merchant;
import com.tsuk1.itsmygo.pojo.entity.coupon.UserCoupon;
import com.tsuk1.itsmygo.mapper.coupon.CouponMapper;
import com.tsuk1.itsmygo.mapper.merchant.MerchantMapper;
import com.tsuk1.itsmygo.mapper.coupon.UserCouponMapper;
import com.tsuk1.itsmygo.service.coupon.CouponService;
import com.tsuk1.itsmygo.common.constants.CommonConstants;
import com.tsuk1.itsmygo.common.constants.CouponConstants;
import com.tsuk1.itsmygo.common.constants.MerchantConstants;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

@Slf4j
@Service
public class CouponServiceImpl implements CouponService {

    private final CouponMapper couponMapper;
    private final UserCouponMapper userCouponMapper;
    private final MerchantMapper merchantMapper;

    public CouponServiceImpl(CouponMapper couponMapper, UserCouponMapper userCouponMapper,
                             MerchantMapper merchantMapper) {
        this.couponMapper = couponMapper;
        this.userCouponMapper = userCouponMapper;
        this.merchantMapper = merchantMapper;
    }

    @Override
    public List<CouponView> claimable(Long userId) {
        List<Coupon> coupons = couponMapper.selectList(Wrappers.<Coupon>lambdaQuery()
                .eq(Coupon::getStatus, CouponConstants.ENABLED)
                // 内部券（visible = 0）只在签到宝箱等渠道发放，领券中心不展示
                .eq(Coupon::getVisible, 1)
                .apply("valid_from <= NOW() AND valid_to >= NOW() AND claimed_count < total_count")
                .orderByDesc(Coupon::getId));
        if (coupons.isEmpty()) return List.of();

        List<Long> merchantIds = new ArrayList<>();
        List<Long> couponIds = new ArrayList<>(coupons.size());
        for (Coupon coupon : coupons) {
            if (coupon.getMerchantId() != null) {
                merchantIds.add(coupon.getMerchantId());
            }
            couponIds.add(coupon.getId());
        }
        Map<Long, Merchant> merchants = loadMerchants(merchantIds);

        // 当前用户已经领过的券 id；未登录时为空集合
        Set<Long> claimedIds = new HashSet<>();
        if (userId != null) {
            List<UserCoupon> claimed = userCouponMapper.selectList(Wrappers.<UserCoupon>lambdaQuery()
                    .eq(UserCoupon::getUserId, userId)
                    .eq(UserCoupon::getSource, CouponConstants.SOURCE_CLAIM)
                    .in(UserCoupon::getCouponId, couponIds));
            for (UserCoupon userCoupon : claimed) {
                claimedIds.add(userCoupon.getCouponId());
            }
        }

        List<CouponView> views = new ArrayList<>(coupons.size());
        for (Coupon coupon : coupons) {
            // 店铺券只在店铺营业中时可领；平台券不受影响
            if (coupon.getMerchantId() != null && !isActive(merchants.get(coupon.getMerchantId()))) {
                continue;
            }
            views.add(new CouponView(
                    coupon.getId(), coupon.getMerchantId(),
                    merchantName(merchants, coupon.getMerchantId()),
                    coupon.getName(), normalizeType(coupon.getDiscountType()),
                    coupon.getThresholdAmount(), coupon.getDiscountAmount(), coupon.getDiscountRate(),
                    coupon.getTotalCount(), coupon.getClaimedCount(),
                    coupon.getTotalCount() - coupon.getClaimedCount(),
                    coupon.getValidFrom(), coupon.getValidTo(),
                    claimedIds.contains(coupon.getId())));
        }
        return views;
    }

    @Override
    @Transactional
    public void claim(Long userId, Long couponId) {
        Coupon coupon = couponMapper.selectById(couponId);
        if (coupon == null) {
            throw new BizException(ResultCode.NOT_FOUND, "优惠券不存在");
        }
        if (!Integer.valueOf(CouponConstants.ENABLED).equals(coupon.getStatus())) {
            throw new BizException(ResultCode.BAD_REQUEST, "优惠券已停用");
        }
        // 内部券（签到宝箱等渠道专用）不允许绕过发放渠道直接领取
        if (Integer.valueOf(0).equals(coupon.getVisible())) {
            throw new BizException(ResultCode.BAD_REQUEST, "该优惠券不能直接领取");
        }
        if (coupon.getMerchantId() != null
                && !isActive(merchantMapper.selectById(coupon.getMerchantId()))) {
            throw new BizException(ResultCode.BAD_REQUEST, "店铺已停用，无法领取该券");
        }

        UserCoupon userCoupon = buildUserCoupon(coupon, userId,
                CouponConstants.SOURCE_CLAIM, 0L);

        try {
            userCouponMapper.insert(userCoupon);
        } catch (DuplicateKeyException e) {
            throw new BizException(ResultCode.BAD_REQUEST, "该优惠券已领取");
        }

        // 最终以这条条件更新为准：领完/失效都会返回 0，事务回滚上面那条插入
        if (couponMapper.claimOne(couponId) == 0) {
            throw new BizException(ResultCode.BAD_REQUEST, "优惠券已领完或已失效");
        }
    }

    @Override
    public void issueForLottery(Long userId, Long couponId, Long drawRecordId) {
        Coupon coupon = couponMapper.selectById(couponId);
        if (coupon == null) {
            throw new BizException(ResultCode.BAD_REQUEST, "奖品券模板不存在");
        }
        UserCoupon userCoupon = buildUserCoupon(coupon, userId,
                CouponConstants.SOURCE_LOTTERY, drawRecordId);
        try {
            // 奖品券不占模板的领取库存：中奖是承诺，不能因为领券中心领完了发不出
            userCouponMapper.insert(userCoupon);
        } catch (DuplicateKeyException e) {
            // 同一条抽奖记录只会发一次；重复调用是上游重试，忽略
            log.info("抽奖券已发放，跳过重复发放: userId={} couponId={} drawRecordId={}",
                    userId, couponId, drawRecordId);
        }
    }

    @Override
    public void issueForCheckin(Long userId, Long couponId, Long claimId) {
        Coupon coupon = couponMapper.selectById(couponId);
        if (coupon == null) {
            throw new BizException(ResultCode.BAD_REQUEST, "宝箱券模板不存在");
        }
        UserCoupon userCoupon = buildUserCoupon(coupon, userId,
                CouponConstants.SOURCE_CHECKIN, claimId);
        try {
            // 同一条宝箱领取记录只会发一次；重复调用忽略
            userCouponMapper.insert(userCoupon);
        } catch (DuplicateKeyException e) {
            log.info("签到宝箱券已发放，跳过重复发放: userId={} couponId={} claimId={}",
                    userId, couponId, claimId);
        }
    }

    /** 发券统一入口：把券模板的条款快照到用户券 */
    private UserCoupon buildUserCoupon(Coupon coupon, Long userId, String source, Long sourceId) {
        UserCoupon userCoupon = new UserCoupon();
        userCoupon.setUserId(userId);
        userCoupon.setCouponId(coupon.getId());
        userCoupon.setSource(source);
        userCoupon.setSourceId(sourceId);
        userCoupon.setMerchantId(coupon.getMerchantId());
        userCoupon.setCouponName(coupon.getName());
        userCoupon.setDiscountType(normalizeType(coupon.getDiscountType()));
        userCoupon.setThresholdAmount(coupon.getThresholdAmount());
        userCoupon.setDiscountAmount(coupon.getDiscountAmount());
        userCoupon.setDiscountRate(coupon.getDiscountRate());
        userCoupon.setValidFrom(coupon.getValidFrom());
        userCoupon.setValidTo(coupon.getValidTo());
        userCoupon.setStatus(CouponConstants.UNUSED);
        return userCoupon;
    }

    @Override
    public PageResponse<UserCouponView> mine(Long userId, int page, int size, String status) {
        if (StringUtils.hasText(status)
                && !CouponConstants.UNUSED.equals(status)
                && !CouponConstants.USED.equals(status)
                && !CouponConstants.EXPIRED.equals(status)) {
            throw new BizException(ResultCode.BAD_REQUEST, "未知的券状态");
        }
        Page<UserCoupon> result = userCouponMapper.selectMinePage(
                new Page<>(normalizePage(page), normalizeSize(size)), userId,
                StringUtils.hasText(status) ? status : null);
        List<Long> merchantIds = new ArrayList<>(result.getRecords().size());
        for (UserCoupon coupon : result.getRecords()) {
            if (coupon.getMerchantId() != null) {
                merchantIds.add(coupon.getMerchantId());
            }
        }
        Map<Long, Merchant> merchants = loadMerchants(merchantIds);
        List<UserCouponView> views = new ArrayList<>(result.getRecords().size());
        for (UserCoupon coupon : result.getRecords()) {
            views.add(toView(coupon, merchantName(merchants, coupon.getMerchantId())));
        }
        return new PageResponse<>(views, result.getTotal(), result.getCurrent(), result.getSize());
    }

    @Override
    public List<UserCouponView> available(Long userId, BigDecimal amount) {
        return available(userId, amount, null);
    }

    @Override
    public List<UserCouponView> available(Long userId, BigDecimal amount, Long merchantId) {
        BigDecimal threshold = amount == null ? BigDecimal.ZERO : amount;
        List<UserCoupon> coupons = userCouponMapper.selectAvailable(userId, threshold, merchantId);
        List<Long> merchantIds = new ArrayList<>(coupons.size());
        for (UserCoupon coupon : coupons) {
            if (coupon.getMerchantId() != null) {
                merchantIds.add(coupon.getMerchantId());
            }
        }
        Map<Long, Merchant> merchants = loadMerchants(merchantIds);
        List<UserCouponView> views = new ArrayList<>(coupons.size());
        for (UserCoupon coupon : coupons) {
            views.add(toView(coupon, merchantName(merchants, coupon.getMerchantId())));
        }
        return views;
    }

    @Override
    public PageResponse<Coupon> pageForAdmin(int page, int size, Boolean enabled, String keyword) {
        return pageForAdmin(page, size, enabled, keyword, null);
    }

    @Override
    public PageResponse<Coupon> pageForAdmin(int page, int size, Boolean enabled, String keyword,
                                             Long merchantId) {
        Page<Coupon> result = couponMapper.selectPage(
                new Page<>(normalizePage(page), normalizeSize(size)),
                Wrappers.<Coupon>lambdaQuery()
                        .eq(enabled != null, Coupon::getStatus,
                                Boolean.TRUE.equals(enabled) ? CouponConstants.ENABLED : CouponConstants.DISABLED)
                        .eq(merchantId != null, Coupon::getMerchantId, merchantId)
                        .like(StringUtils.hasText(keyword), Coupon::getName, keyword)
                        .orderByDesc(Coupon::getId));
        return PageResponse.of(result);
    }

    @Override
    public Coupon create(CouponRequest request) {
        validatePeriod(request);
        validateDiscountTerms(request);
        validateMerchant(request.merchantId());
        Coupon coupon = new Coupon();
        apply(coupon, request);
        coupon.setClaimedCount(0);
        coupon.setVisible(1);
        couponMapper.insert(coupon);
        return coupon;
    }

    @Override
    public Coupon update(Long id, CouponRequest request) {
        Coupon coupon = couponMapper.selectById(id);
        if (coupon == null) {
            throw new BizException(ResultCode.NOT_FOUND, "优惠券不存在");
        }
        if (request.totalCount() < coupon.getClaimedCount()) {
            throw new BizException(ResultCode.BAD_REQUEST, "发放总量不能小于已领取数");
        }
        // 已有用户领取后，券的归属与金额条款不能再改（否则用户权益会被悄悄改掉）
        if (coupon.getClaimedCount() > 0 && termsChanged(coupon, request)) {
            throw new BizException(ResultCode.BAD_REQUEST, "已有用户领取，不能修改券的归属或金额条款");
        }
        validatePeriod(request);
        validateDiscountTerms(request);
        validateMerchant(request.merchantId());
        apply(coupon, request);
        couponMapper.updateById(coupon);
        return coupon;
    }

    @Override
    public PageResponse<Coupon> pageForMerchant(Long merchantId, int page, int size,
                                                String status, String keyword) {
        Boolean enabled = StringUtils.hasText(status) ? "1".equals(status) : null;
        return pageForAdmin(page, size, enabled, keyword, merchantId);
    }

    @Override
    public Coupon createForMerchant(Long merchantId, CouponRequest request) {
        return create(withMerchant(request, merchantId));
    }

    @Override
    public Coupon updateForMerchant(Long merchantId, Long id, CouponRequest request) {
        Coupon coupon = couponMapper.selectById(id);
        if (coupon == null || !merchantId.equals(coupon.getMerchantId())) {
            throw new BizException(ResultCode.NOT_FOUND, "优惠券不存在");
        }
        return update(id, withMerchant(request, merchantId));
    }

    private CouponRequest withMerchant(CouponRequest request, Long merchantId) {
        return new CouponRequest(request.name(), request.thresholdAmount(),
                request.discountAmount(), request.totalCount(), request.validFrom(),
                request.validTo(), request.enabled(), merchantId,
                request.discountType(), request.discountRate());
    }

    private boolean termsChanged(Coupon coupon, CouponRequest request) {
        return !Objects.equals(coupon.getMerchantId(), request.merchantId())
                || !normalizeType(coupon.getDiscountType())
                        .equals(normalizeType(request.discountType()))
                || !Objects.equals(coupon.getDiscountRate(), request.discountRate())
                || coupon.getThresholdAmount().compareTo(request.thresholdAmount()) != 0
                || coupon.getDiscountAmount().compareTo(
                        request.discountAmount() == null ? BigDecimal.ZERO : request.discountAmount()) != 0
                || !coupon.getValidFrom().equals(request.validFrom())
                || !coupon.getValidTo().equals(request.validTo());
    }

    private void validateMerchant(Long merchantId) {
        if (merchantId != null && merchantMapper.selectById(merchantId) == null) {
            throw new BizException(ResultCode.BAD_REQUEST, "店铺不存在");
        }
    }

    private Map<Long, Merchant> loadMerchants(List<Long> merchantIds) {
        Set<Long> ids = new HashSet<>();
        for (Long id : merchantIds) {
            if (id != null) ids.add(id);
        }
        if (ids.isEmpty()) return Map.of();
        Map<Long, Merchant> result = new HashMap<>();
        for (Merchant merchant : merchantMapper.selectByIds(ids)) {
            result.put(merchant.getId(), merchant);
        }
        return result;
    }

    private String merchantName(Map<Long, Merchant> merchants, Long merchantId) {
        Merchant merchant = merchantId == null ? null : merchants.get(merchantId);
        return merchant == null ? "" : merchant.getName();
    }

    private boolean isActive(Merchant merchant) {
        return merchant != null && MerchantConstants.ACTIVE.equals(merchant.getStatus());
    }

    private void apply(Coupon coupon, CouponRequest request) {
        String type = normalizeType(request.discountType());
        coupon.setMerchantId(request.merchantId());
        coupon.setName(request.name().trim());
        coupon.setDiscountType(type);
        coupon.setThresholdAmount(request.thresholdAmount());
        if (CouponConstants.TYPE_RATE.equals(type)) {
            coupon.setDiscountAmount(BigDecimal.ZERO);
            coupon.setDiscountRate(request.discountRate());
        } else {
            coupon.setDiscountAmount(request.discountAmount());
            coupon.setDiscountRate(null);
        }
        coupon.setTotalCount(request.totalCount());
        coupon.setValidFrom(request.validFrom());
        coupon.setValidTo(request.validTo());
        coupon.setStatus(Boolean.TRUE.equals(request.enabled()) ? CouponConstants.ENABLED : CouponConstants.DISABLED);
    }

    /** 券类型规范化：没传按满减处理 */
    private String normalizeType(String type) {
        return CouponConstants.TYPE_RATE.equals(type) ? CouponConstants.TYPE_RATE : CouponConstants.TYPE_AMOUNT;
    }

    /** 满减券必须给正数减免；折扣券必须给 0-1 之间的折扣率（0.70 = 7 折） */
    private void validateDiscountTerms(CouponRequest request) {
        if (CouponConstants.TYPE_RATE.equals(normalizeType(request.discountType()))) {
            BigDecimal rate = request.discountRate();
            if (rate == null || rate.compareTo(BigDecimal.ZERO) <= 0
                    || rate.compareTo(BigDecimal.ONE) > 0) {
                throw new BizException(ResultCode.BAD_REQUEST,
                        "折扣率必须在 0 到 1 之间（如 0.70 表示 7 折）");
            }
        } else if (request.discountAmount() == null
                || request.discountAmount().compareTo(BigDecimal.ZERO) <= 0) {
            throw new BizException(ResultCode.BAD_REQUEST, "减免金额必须大于 0");
        }
    }

    private void validatePeriod(CouponRequest request) {
        if (!request.validFrom().isBefore(request.validTo())) {
            throw new BizException(ResultCode.BAD_REQUEST, "有效期开始时间必须早于结束时间");
        }
    }

    private UserCouponView toView(UserCoupon coupon, String merchantName) {
        String status = coupon.getDisplayStatus() == null ? coupon.getStatus() : coupon.getDisplayStatus();
        return new UserCouponView(coupon.getId(), coupon.getCouponId(), coupon.getMerchantId(),
                merchantName, coupon.getCouponName(), normalizeType(coupon.getDiscountType()),
                coupon.getThresholdAmount(), coupon.getDiscountAmount(), coupon.getDiscountRate(),
                coupon.getValidFrom(), coupon.getValidTo(), status,
                coupon.getUsedOrderId(), coupon.getCreatedAt());
    }

    private int normalizePage(int page) {
        return Math.max(page, 1);
    }

    private int normalizeSize(int size) {
        return Math.min(Math.max(size, 1), CommonConstants.MAX_PAGE_SIZE);
    }
}
