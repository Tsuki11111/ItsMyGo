package com.tsuk1.itsmygo.service.coupon;

import com.tsuk1.itsmygo.pojo.dto.coupon.CouponRequest;
import com.tsuk1.itsmygo.pojo.vo.coupon.CouponView;
import com.tsuk1.itsmygo.pojo.dto.common.PageResponse;
import com.tsuk1.itsmygo.pojo.vo.coupon.UserCouponView;
import com.tsuk1.itsmygo.pojo.entity.coupon.Coupon;

import java.math.BigDecimal;
import java.util.List;

/** 优惠券：领券中心、我的券、管理端模板 */
public interface CouponService {

    /** 可领的模板；userId 为 null 表示匿名浏览 */
    List<CouponView> claimable(Long userId);

    void claim(Long userId, Long couponId);

    /**
     * 抽奖中奖发券：直接生成一张 {@code source=LOTTERY} 的用户券快照，
     * 不占模板的领取库存，也不受领券中心「每人一张」限制。
     */
    void issueForLottery(Long userId, Long couponId, Long drawRecordId);

    /** 签到宝箱发券：来源记为 CHECKIN，sourceId 用宝箱领取记录 id */
    void issueForCheckin(Long userId, Long couponId, Long claimId);

    PageResponse<UserCouponView> mine(Long userId, int page, int size, String status);

    /** 结算页预校验：未使用、未过期、门槛满足 */
    List<UserCouponView> available(Long userId, BigDecimal amount);

    /** 按店铺筛可用券：平台券 + 该店铺券 */
    List<UserCouponView> available(Long userId, BigDecimal amount, Long merchantId);

    PageResponse<Coupon> pageForAdmin(int page, int size, Boolean enabled, String keyword);

    PageResponse<Coupon> pageForAdmin(int page, int size, Boolean enabled, String keyword,
                                      Long merchantId);

    Coupon create(CouponRequest request);

    Coupon update(Long id, CouponRequest request);

    // ── 商家端：只能管理本店店铺券 ──

    PageResponse<Coupon> pageForMerchant(Long merchantId, int page, int size, String status,
                                         String keyword);

    Coupon createForMerchant(Long merchantId, CouponRequest request);

    Coupon updateForMerchant(Long merchantId, Long id, CouponRequest request);
}
