package com.tsuk1.itsmygo;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.tsuk1.itsmygo.pojo.dto.activity.ActivityRequest;
import com.tsuk1.itsmygo.pojo.dto.activity.ActivityStatusRequest;
import com.tsuk1.itsmygo.pojo.dto.lottery.LotteryPrizeRequest;
import com.tsuk1.itsmygo.pojo.entity.lottery.LotteryDrawRecord;
import com.tsuk1.itsmygo.pojo.entity.user.User;
import com.tsuk1.itsmygo.pojo.entity.lottery.UserLotteryChance;
import com.tsuk1.itsmygo.mapper.lottery.LotteryDrawRecordMapper;
import com.tsuk1.itsmygo.mapper.lottery.UserLotteryChanceMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 顾客端抽奖：一人一次、库存不超发、谢谢参与、MySQL 兜底 */
class LotteryDrawControllerTest extends ApiTestBase {

    @Autowired
    private LotteryDrawRecordMapper drawRecordMapper;

    @Autowired
    private UserLotteryChanceMapper chanceMapper;

    @AfterEach
    void clearLotteryRedis() {
        Set<String> keys = redisTemplate.keys("its-my-go:lottery:*");
        if (keys != null && !keys.isEmpty()) {
            redisTemplate.delete(keys);
        }
    }

    @Test
    void drawOnceReturnsSameRecordOnRetry() throws Exception {
        String admin = adminToken("adm" + System.nanoTime());
        String customer = customerToken("c" + System.nanoTime());
        long activityId = createActivity(admin);
        addPrize(admin, activityId, "一等奖", 5);

        String first = draw(customer, activityId);
        mockMvc.perform(post("/api/lottery/" + activityId + "/draw")
                        .header("Authorization", bearer(customer)))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.result").value("WIN"))
                .andExpect(jsonPath("$.data.prizeCode").value(
                        objectMapper.readTree(first).path("data").path("prizeCode").asText()));

        long records = drawRecordMapper.selectCount(Wrappers.<LotteryDrawRecord>lambdaQuery()
                .eq(LotteryDrawRecord::getActivityId, activityId));
        assertThat(records).isEqualTo(1);
    }

    @Test
    void thanksWhenNoPrizeAndChanceIsConsumed() throws Exception {
        String admin = adminToken("adm" + System.nanoTime());
        String customer = customerToken("c" + System.nanoTime());
        long activityId = createActivity(admin);

        mockMvc.perform(post("/api/lottery/" + activityId + "/draw")
                        .header("Authorization", bearer(customer)))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.result").value("THANKS"))
                .andExpect(jsonPath("$.data.prizeId").value(nullValue()));
        mockMvc.perform(post("/api/lottery/" + activityId + "/draw")
                        .header("Authorization", bearer(customer)))
                .andExpect(jsonPath("$.data.result").value("THANKS"));

        mockMvc.perform(get("/api/lottery/" + activityId + "/me")
                        .header("Authorization", bearer(customer)))
                .andExpect(jsonPath("$.data.drawn").value(true))
                .andExpect(jsonPath("$.data.result").value("THANKS"))
                .andExpect(jsonPath("$.data.prizeId").value(nullValue()));

        long records = drawRecordMapper.selectCount(Wrappers.<LotteryDrawRecord>lambdaQuery()
                .eq(LotteryDrawRecord::getActivityId, activityId));
        assertThat(records).isEqualTo(1);
    }

    @Test
    void stockIsNotOverIssuedSequentially() throws Exception {
        String admin = adminToken("adm" + System.nanoTime());
        String alice = customerToken("a" + System.nanoTime());
        String bob = customerToken("b" + System.nanoTime());
        long activityId = createActivity(admin);
        addPrize(admin, activityId, "唯一奖品", 1);

        mockMvc.perform(post("/api/lottery/" + activityId + "/draw")
                        .header("Authorization", bearer(alice)))
                .andExpect(jsonPath("$.data.result").value("WIN"));
        mockMvc.perform(post("/api/lottery/" + activityId + "/draw")
                        .header("Authorization", bearer(bob)))
                .andExpect(jsonPath("$.data.result").value("THANKS"));

        mockMvc.perform(get("/api/lottery/" + activityId + "/prizes")
                        .header("Authorization", bearer(bob)))
                .andExpect(jsonPath("$.data[0].remainingStock").value(0));
    }

    @Test
    void myRecordReflectsResult() throws Exception {
        String admin = adminToken("adm" + System.nanoTime());
        String customer = customerToken("c" + System.nanoTime());
        long activityId = createActivity(admin);
        addPrize(admin, activityId, "记录奖", 1);

        mockMvc.perform(get("/api/lottery/" + activityId + "/me")
                        .header("Authorization", bearer(customer)))
                .andExpect(jsonPath("$.data.drawn").value(false));

        draw(customer, activityId);

        mockMvc.perform(get("/api/lottery/" + activityId + "/me")
                        .header("Authorization", bearer(customer)))
                .andExpect(jsonPath("$.data.drawn").value(true))
                .andExpect(jsonPath("$.data.result").value("WIN"))
                .andExpect(jsonPath("$.data.prizeName").value("记录奖"))
                .andExpect(jsonPath("$.data.prizeCode").isNotEmpty());
    }

    @Test
    void endedActivityRejectsDraw() throws Exception {
        String admin = adminToken("adm" + System.nanoTime());
        String customer = customerToken("c" + System.nanoTime());
        long activityId = createActivity(admin);

        mockMvc.perform(put("/api/admin/activities/" + activityId + "/status")
                        .header("Authorization", bearer(admin))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new ActivityStatusRequest(2))))
                .andExpect(jsonPath("$.code").value(200));

        mockMvc.perform(post("/api/lottery/" + activityId + "/draw")
                        .header("Authorization", bearer(customer)))
                .andExpect(jsonPath("$.code").value(400))
                .andExpect(jsonPath("$.message").value("活动已结束"));
    }

    @Test
    void unknownActivityReturns404() throws Exception {
        String customer = customerToken("c" + System.nanoTime());

        mockMvc.perform(post("/api/lottery/99999999/draw")
                        .header("Authorization", bearer(customer)))
                .andExpect(jsonPath("$.code").value(404))
                .andExpect(jsonPath("$.message").value("抽奖活动不存在"));
    }

    @Test
    void anonymousCanSeeActivityAndPrizesButCannotDraw() throws Exception {
        String admin = adminToken("adm" + System.nanoTime());
        long activityId = createActivity(admin);
        addPrize(admin, activityId, "公开奖池", 2);

        // 活动中心与奖池匿名可看
        mockMvc.perform(get("/api/activities"))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data[0].id").value(activityId))
                .andExpect(jsonPath("$.data[0].typeLabel").value("抽奖"));
        mockMvc.perform(get("/api/activities/" + activityId))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.name").isNotEmpty());
        mockMvc.perform(get("/api/lottery/" + activityId + "/prizes"))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data[0].name").value("公开奖池"))
                .andExpect(jsonPath("$.data[0].remainingStock").value(2));

        // 抽奖与我的记录仍要求登录
        mockMvc.perform(post("/api/lottery/" + activityId + "/draw"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/lottery/" + activityId + "/me"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void activityListShowsMultipleActivities() throws Exception {
        String admin = adminToken("adm" + System.nanoTime());
        long first = createActivity(admin);
        long second = createActivity(admin);

        mockMvc.perform(get("/api/activities"))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.length()").value(2))
                .andExpect(jsonPath("$.data[0].id").value(second))
                .andExpect(jsonPath("$.data[1].id").value(first));
    }

    @Test
    void redisParticipantLossStillPreventsDuplicateDraw() throws Exception {
        String admin = adminToken("adm" + System.nanoTime());
        String customer = customerToken("c" + System.nanoTime());
        long activityId = createActivity(admin);
        addPrize(admin, activityId, "兜底奖", 5);

        String first = draw(customer, activityId);
        String firstCode = objectMapper.readTree(first).path("data").path("prizeCode").asText();

        // 模拟 Redis 资格集合丢失：MySQL 唯一键仍必须阻止当天重复抽奖
        redisTemplate.delete("its-my-go:lottery:participants:" + activityId + ":"
                + java.time.LocalDate.now().format(java.time.format.DateTimeFormatter.BASIC_ISO_DATE));

        mockMvc.perform(post("/api/lottery/" + activityId + "/draw")
                        .header("Authorization", bearer(customer)))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.result").value("WIN"))
                .andExpect(jsonPath("$.data.prizeCode").value(firstCode));

        long records = drawRecordMapper.selectCount(Wrappers.<LotteryDrawRecord>lambdaQuery()
                .eq(LotteryDrawRecord::getActivityId, activityId));
        assertThat(records).isEqualTo(1);
    }

    @Test
    void unlimitedActivityCanDraw() throws Exception {
        String admin = adminToken("adm" + System.nanoTime());
        String customer = customerToken("c" + System.nanoTime());
        long activityId = createUnlimitedActivity(admin);
        addPrize(admin, activityId, "无限期奖品", 3);

        mockMvc.perform(post("/api/lottery/" + activityId + "/draw")
                        .header("Authorization", bearer(customer)))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.result").value("WIN"));
    }

    @Test
    void unlimitedActivityEndedManuallyCannotDraw() throws Exception {
        String admin = adminToken("adm" + System.nanoTime());
        String customer = customerToken("c" + System.nanoTime());
        long activityId = createUnlimitedActivity(admin);
        addPrize(admin, activityId, "手动结束奖品", 3);

        mockMvc.perform(put("/api/admin/activities/" + activityId + "/status")
                        .header("Authorization", bearer(admin))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new ActivityStatusRequest(2))))
                .andExpect(jsonPath("$.code").value(200));

        mockMvc.perform(post("/api/lottery/" + activityId + "/draw")
                        .header("Authorization", bearer(customer)))
                .andExpect(jsonPath("$.code").value(400))
                .andExpect(jsonPath("$.message").value("活动已结束"));
    }

    @Test
    void extraChanceAllowsSecondDrawSameDay() throws Exception {
        String admin = adminToken("adm" + System.nanoTime());
        String username = "c" + System.nanoTime();
        String customer = customerToken(username);
        long activityId = createActivity(admin);
        addPrize(admin, activityId, "额外次数奖", 5);

        User user = userMapper.selectOne(Wrappers.<User>lambdaQuery()
                .eq(User::getUsername, username));
        UserLotteryChance chance = new UserLotteryChance();
        chance.setUserId(user.getId());
        chance.setBalance(1);
        chanceMapper.insert(chance);

        // 第一次用每天的基础机会
        draw(customer, activityId);
        mockMvc.perform(get("/api/lottery/" + activityId + "/me")
                        .header("Authorization", bearer(customer)))
                .andExpect(jsonPath("$.data.drawn").value(true))
                .andExpect(jsonPath("$.data.extraChances").value(1));

        // 第二次消耗签到宝箱发的额外次数，draw_no 递增
        draw(customer, activityId);
        List<LotteryDrawRecord> records = drawRecordMapper.selectList(
                Wrappers.<LotteryDrawRecord>lambdaQuery()
                        .eq(LotteryDrawRecord::getActivityId, activityId)
                        .orderByAsc(LotteryDrawRecord::getId));
        assertThat(records).extracting(LotteryDrawRecord::getDrawNo).containsExactly(1, 2);

        mockMvc.perform(get("/api/lottery/" + activityId + "/me")
                        .header("Authorization", bearer(customer)))
                .andExpect(jsonPath("$.data.extraChances").value(0));

        // 次数用完后重复抽返回今天最新一条，不再新增记录
        draw(customer, activityId);
        long count = drawRecordMapper.selectCount(Wrappers.<LotteryDrawRecord>lambdaQuery()
                .eq(LotteryDrawRecord::getActivityId, activityId));
        assertThat(count).isEqualTo(2);
    }

    private long createActivity(String admin) throws Exception {
        LocalDateTime now = LocalDateTime.now();
        String body = mockMvc.perform(post("/api/admin/activities")
                        .header("Authorization", bearer(admin))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new ActivityRequest(
                                "LOTTERY", "抽奖" + System.nanoTime(), "测试抽奖", "#e8638f", "",
                                now.minusHours(1), now.plusHours(1)))))
                .andExpect(jsonPath("$.code").value(200))
                .andReturn().getResponse().getContentAsString();
        return objectMapper.readTree(body).path("data").path("id").asLong();
    }

    /** 结束时间为空的活动长期有效，用来验证无限期活动可以抽奖 */
    private long createUnlimitedActivity(String admin) throws Exception {
        LocalDateTime now = LocalDateTime.now();
        String body = mockMvc.perform(post("/api/admin/activities")
                        .header("Authorization", bearer(admin))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new ActivityRequest(
                                "LOTTERY", "无限期" + System.nanoTime(), "测试无限期", "#e8638f", "",
                                now.minusHours(1), null))))
                .andExpect(jsonPath("$.code").value(200))
                .andReturn().getResponse().getContentAsString();
        return objectMapper.readTree(body).path("data").path("id").asLong();
    }

    private void addPrize(String admin, long activityId, String name, int stock) throws Exception {
        mockMvc.perform(post("/api/admin/activities/" + activityId + "/prizes")
                        .header("Authorization", bearer(admin))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                new LotteryPrizeRequest(name, "", null, null, 1, 1, stock))))
                .andExpect(jsonPath("$.code").value(200));
    }

    private String draw(String customer, long activityId) throws Exception {
        return mockMvc.perform(post("/api/lottery/" + activityId + "/draw")
                        .header("Authorization", bearer(customer)))
                .andExpect(jsonPath("$.code").value(200))
                .andReturn().getResponse().getContentAsString();
    }
}
