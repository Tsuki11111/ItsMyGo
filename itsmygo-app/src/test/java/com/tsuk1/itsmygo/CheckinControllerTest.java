package com.tsuk1.itsmygo;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.tsuk1.itsmygo.pojo.entity.checkin.CheckinChest;
import com.tsuk1.itsmygo.pojo.entity.checkin.CheckinRecord;
import com.tsuk1.itsmygo.pojo.entity.coupon.Coupon;
import com.tsuk1.itsmygo.pojo.entity.user.User;
import com.tsuk1.itsmygo.pojo.entity.coupon.UserCoupon;
import com.tsuk1.itsmygo.mapper.checkin.CheckinChestMapper;
import com.tsuk1.itsmygo.mapper.checkin.CheckinRecordMapper;
import com.tsuk1.itsmygo.mapper.coupon.CouponMapper;
import com.tsuk1.itsmygo.mapper.coupon.UserCouponMapper;
import com.tsuk1.itsmygo.common.constants.CouponConstants;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Set;

/** 签到：每日一次、能量规则、Redis 位图、宝箱领取与管理端配置 */
class CheckinControllerTest extends ApiTestBase {

    private static final DateTimeFormatter MONTH_KEY = DateTimeFormatter.ofPattern("yyyyMM");

    @Autowired
    private CheckinRecordMapper checkinRecordMapper;

    @Autowired
    private CheckinChestMapper chestMapper;

    @Autowired
    private UserCouponMapper userCouponMapper;

    @Autowired
    private CouponMapper couponMapper;

    @AfterEach
    void clearCheckinRedis() {
        Set<String> keys = redisTemplate.keys("its-my-go:checkin:*");
        if (keys != null && !keys.isEmpty()) {
            redisTemplate.delete(keys);
        }
    }

    private int todayEnergy() {
        DayOfWeek day = LocalDate.now().getDayOfWeek();
        return day == DayOfWeek.SATURDAY || day == DayOfWeek.SUNDAY ? 20 : 10;
    }

    private long userId(String username) {
        User user = userMapper.selectOne(Wrappers.<User>lambdaQuery()
                .eq(User::getUsername, username));
        assertThat(user).as("测试用户应已注册").isNotNull();
        return user.getId();
    }

    /** 直接往签到表里补几天记录（测试不依赖真实日历，能量由日期推算） */
    private void insertCheckinDays(long userId, List<Integer> days) {
        YearMonth month = YearMonth.now();
        for (int day : days) {
            CheckinRecord record = new CheckinRecord();
            record.setUserId(userId);
            record.setSignDate(month.atDay(day));
            record.setEnergy(10);
            checkinRecordMapper.insert(record);
        }
    }

    private long chestId(int level) {
        CheckinChest chest = chestMapper.selectOne(Wrappers.<CheckinChest>lambdaQuery()
                .eq(CheckinChest::getLevel, level));
        assertThat(chest).as("迁移应预置第 %s 档宝箱", level).isNotNull();
        return chest.getId();
    }

    @Test
    void overviewShowsPresetChestsLocked() throws Exception {
        String customer = customerToken("c" + System.nanoTime());

        mockMvc.perform(get("/api/checkin").header("Authorization", bearer(customer)))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.energy").value(0))
                .andExpect(jsonPath("$.data.signedToday").value(false))
                .andExpect(jsonPath("$.data.todayEnergy").value(todayEnergy()))
                .andExpect(jsonPath("$.data.chests.length()").value(5))
                .andExpect(jsonPath("$.data.chests[0].energyThreshold").value(50))
                .andExpect(jsonPath("$.data.chests[0].state").value("LOCKED"))
                .andExpect(jsonPath("$.data.chests[0].rewards[0].rewardType").value("COUPON"))
                .andExpect(jsonPath("$.data.chests[1].rewards[0].rewardType").value("LOTTERY_CHANCE"))
                .andExpect(jsonPath("$.data.chests[4].rewards.length()").value(2));
    }

    @Test
    void signOnceAndDuplicateIsRejected() throws Exception {
        String username = "c" + System.nanoTime();
        String customer = customerToken(username);

        mockMvc.perform(post("/api/checkin/sign").header("Authorization", bearer(customer)))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.signedToday").value(true))
                .andExpect(jsonPath("$.data.energy").value(todayEnergy()))
                .andExpect(jsonPath("$.data.signedDays[0]").value(LocalDate.now().getDayOfMonth()));

        mockMvc.perform(post("/api/checkin/sign").header("Authorization", bearer(customer)))
                .andExpect(jsonPath("$.code").value(400))
                .andExpect(jsonPath("$.message").value("今天已经签到过了"));

        assertThat(checkinRecordMapper.selectCount(Wrappers.<CheckinRecord>lambdaQuery()
                .eq(CheckinRecord::getUserId, userId(username)))).isEqualTo(1);
    }

    @Test
    void lockedChestCannotBeOpened() throws Exception {
        String customer = customerToken("c" + System.nanoTime());

        mockMvc.perform(post("/api/checkin/chests/" + chestId(1) + "/open")
                        .header("Authorization", bearer(customer)))
                .andExpect(jsonPath("$.code").value(400))
                .andExpect(jsonPath("$.message").value("能量还不够，继续签到攒能量吧"));
    }

    @Test
    void chestGrantsCouponOnlyOncePerMonth() throws Exception {
        String username = "c" + System.nanoTime();
        String customer = customerToken(username);
        long userId = userId(username);
        // 5 天至少 50 能量（工作日 10/天），足够开第一档宝箱
        insertCheckinDays(userId, List.of(1, 2, 3, 4, 5));

        mockMvc.perform(post("/api/checkin/chests/" + chestId(1) + "/open")
                        .header("Authorization", bearer(customer)))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.chests[0].state").value("CLAIMED"));

        assertThat(userCouponMapper.selectCount(Wrappers.<UserCoupon>lambdaQuery()
                .eq(UserCoupon::getUserId, userId)
                .eq(UserCoupon::getSource, CouponConstants.SOURCE_CHECKIN))).isEqualTo(1);

        mockMvc.perform(post("/api/checkin/chests/" + chestId(1) + "/open")
                        .header("Authorization", bearer(customer)))
                .andExpect(jsonPath("$.code").value(400))
                .andExpect(jsonPath("$.message").value("本月已经领取过这个宝箱"));
    }

    @Test
    void bitmapIsReadFirstAndRebuildsFromMysql() throws Exception {
        String username = "c" + System.nanoTime();
        String customer = customerToken(username);
        long userId = userId(username);
        insertCheckinDays(userId, List.of(1));

        mockMvc.perform(get("/api/checkin").header("Authorization", bearer(customer)))
                .andExpect(jsonPath("$.data.signedDays[0]").value(1))
                .andExpect(jsonPath("$.data.signedDays.length()").value(1));

        Set<String> keys = redisTemplate.keys("its-my-go:checkin:*");
        assertThat(keys).hasSize(1);
        String key = keys.iterator().next();
        assertThat(key).isEqualTo("its-my-go:checkin:"
                + MONTH_KEY.format(YearMonth.now()) + ":" + userId);

        // 直接往位图里补一天：总览应优先读 Redis，不用查 MySQL
        int fakeDay = LocalDate.now().getDayOfMonth() == 2 ? 3 : 2;
        redisTemplate.opsForValue().setBit(key, fakeDay - 1, true);
        mockMvc.perform(get("/api/checkin").header("Authorization", bearer(customer)))
                .andExpect(jsonPath("$.data.signedDays.length()").value(2));

        // 位图丢失后按 MySQL 重建：多出来的那一天消失，只剩真实记录
        redisTemplate.delete(key);
        mockMvc.perform(get("/api/checkin").header("Authorization", bearer(customer)))
                .andExpect(jsonPath("$.data.signedDays.length()").value(1))
                .andExpect(jsonPath("$.data.signedDays[0]").value(1));
    }

    @Test
    void internalChestCouponCannotBeClaimedDirectly() throws Exception {
        String customer = customerToken("c" + System.nanoTime());
        Coupon internal = couponMapper.selectList(Wrappers.<Coupon>lambdaQuery()
                .eq(Coupon::getVisible, 0)).get(0);

        mockMvc.perform(post("/api/coupons/" + internal.getId() + "/claim")
                        .header("Authorization", bearer(customer)))
                .andExpect(jsonPath("$.code").value(400))
                .andExpect(jsonPath("$.message").value("该优惠券不能直接领取"));
    }

    @Test
    void adminCanUpdateChestConfig() throws Exception {
        String admin = adminToken("adm" + System.nanoTime());
        long id = chestId(2);

        mockMvc.perform(put("/api/admin/checkin/chests/" + id)
                        .header("Authorization", bearer(admin))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"energyThreshold": 120, "enabled": true,
                                 "rewards": [{"rewardType": "LOTTERY_CHANCE", "amount": 2}]}
                                """))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.energyThreshold").value(120))
                .andExpect(jsonPath("$.data.rewards[0].amount").value(2));

        mockMvc.perform(get("/api/admin/checkin/chests")
                        .header("Authorization", bearer(admin)))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data[1].energyThreshold").value(120));
    }

    @Test
    void couponRewardNeedsAValidPlatformCoupon() throws Exception {
        String admin = adminToken("adm" + System.nanoTime());
        long id = chestId(1);

        mockMvc.perform(put("/api/admin/checkin/chests/" + id)
                        .header("Authorization", bearer(admin))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"energyThreshold": 50, "enabled": true,
                                 "rewards": [{"rewardType": "COUPON", "amount": 1}]}
                                """))
                .andExpect(jsonPath("$.code").value(400))
                .andExpect(jsonPath("$.message").value("券类奖励必须选择优惠券"));
    }

    @Test
    void customerCannotReadAdminChests() throws Exception {
        String customer = customerToken("c" + System.nanoTime());

        mockMvc.perform(get("/api/admin/checkin/chests")
                        .header("Authorization", bearer(customer)))
                .andExpect(status().isForbidden());
    }

    @Test
    void checkinRequiresLogin() throws Exception {
        mockMvc.perform(get("/api/checkin"))
                .andExpect(status().isUnauthorized());
    }
}
