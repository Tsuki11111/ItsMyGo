package com.tsuk1.itsmygo;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.tsuk1.itsmygo.pojo.dto.lottery.LotteryDrawResponse;
import com.tsuk1.itsmygo.pojo.entity.activity.Activity;
import com.tsuk1.itsmygo.pojo.entity.activity.ActivityStatus;
import com.tsuk1.itsmygo.pojo.entity.activity.ActivityType;
import com.tsuk1.itsmygo.pojo.entity.lottery.LotteryDrawRecord;
import com.tsuk1.itsmygo.pojo.entity.lottery.LotteryDrawResult;
import com.tsuk1.itsmygo.pojo.entity.lottery.LotteryPrize;
import com.tsuk1.itsmygo.pojo.entity.user.User;
import com.tsuk1.itsmygo.mapper.activity.ActivityMapper;
import com.tsuk1.itsmygo.mapper.lottery.LotteryDrawRecordMapper;
import com.tsuk1.itsmygo.mapper.lottery.LotteryPrizeMapper;
import com.tsuk1.itsmygo.mapper.user.UserMapper;
import com.tsuk1.itsmygo.service.lottery.LotteryService;
import com.tsuk1.itsmygo.common.constants.RoleConstants;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 抽奖并发：20 个用户抢 5 份奖品，必须恰好 5 个 WIN、15 个 THANKS。
 *
 * <p>本类**不加 @Transactional**：并发线程要看到彼此提交的数据，
 * 测试库里的数据在 @AfterEach 里手动清理。加事务的话，各线程各自的事务互相看不见，
 * 就测不出真实的并发库存了。</p>
 */
@SpringBootTest
class LotteryDrawConcurrencyTest {

    private static final int USERS = 20;
    private static final int STOCK = 5;

    @Autowired
    private LotteryService lotteryService;
    @Autowired
    private ActivityMapper activityMapper;
    @Autowired
    private LotteryPrizeMapper prizeMapper;
    @Autowired
    private LotteryDrawRecordMapper drawRecordMapper;
    @Autowired
    private UserMapper userMapper;
    @Autowired
    private PasswordEncoder passwordEncoder;
    @Autowired
    private StringRedisTemplate redisTemplate;

    private Long activityId;
    private Long prizeId;
    private final List<Long> userIds = new ArrayList<>();

    @Test
    void twentyUsersCompeteForFivePrizes() throws Exception {
        Long stamp = System.nanoTime();
        activityId = createActivity(stamp);
        prizeId = createPrize();
        createUsers(stamp);

        // 所有线程卡在起跑线，一声令下同时抽奖
        ExecutorService pool = Executors.newFixedThreadPool(USERS);
        CountDownLatch start = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(USERS);
        AtomicInteger win = new AtomicInteger();
        AtomicInteger thanks = new AtomicInteger();
        AtomicInteger errors = new AtomicInteger();

        for (Long userId : userIds) {
            pool.submit(() -> {
                try {
                    start.await();
                    LotteryDrawResponse response = lotteryService.draw(userId, activityId);
                    if (LotteryDrawResult.WIN.name().equals(response.result())) {
                        win.incrementAndGet();
                    } else {
                        thanks.incrementAndGet();
                    }
                } catch (Exception e) {
                    errors.incrementAndGet();
                } finally {
                    done.countDown();
                }
            });
        }

        start.countDown();
        assertThat(done.await(60, TimeUnit.SECONDS)).isTrue();
        pool.shutdown();

        assertThat(errors.get()).isZero();
        assertThat(win.get()).isEqualTo(STOCK);
        assertThat(thanks.get()).isEqualTo(USERS - STOCK);

        long records = drawRecordMapper.selectCount(Wrappers.<LotteryDrawRecord>lambdaQuery()
                .eq(LotteryDrawRecord::getActivityId, activityId));
        assertThat(records).isEqualTo(USERS);

        List<LotteryDrawRecord> wins = drawRecordMapper.selectList(
                Wrappers.<LotteryDrawRecord>lambdaQuery()
                        .eq(LotteryDrawRecord::getActivityId, activityId)
                        .eq(LotteryDrawRecord::getResult, LotteryDrawResult.WIN.name()));
        assertThat(wins).hasSize(STOCK);

        Set<String> codes = new HashSet<>();
        for (LotteryDrawRecord record : wins) {
            codes.add(record.getPrizeCode());
        }
        assertThat(codes).hasSize(STOCK);
    }

    private Long createActivity(Long stamp) {
        Activity activity = new Activity();
        activity.setType(ActivityType.LOTTERY.name());
        activity.setName("并发抽奖" + stamp);
        activity.setDescription("并发测试");
        activity.setPrimaryColor("#e8638f");
        activity.setCoverImage("");
        activity.setStatus(ActivityStatus.ACTIVE.code());
        activity.setStartAt(LocalDateTime.now().minusHours(1));
        activity.setEndAt(LocalDateTime.now().plusHours(1));
        activityMapper.insert(activity);
        return activity.getId();
    }

    private Long createPrize() {
        LotteryPrize prize = new LotteryPrize();
        prize.setActivityId(activityId);
        prize.setName("并发奖品");
        prize.setImage("");
        prize.setLevel(1);
        prize.setWeight(1);
        prize.setStock(STOCK);
        prizeMapper.insert(prize);
        return prize.getId();
    }

    private void createUsers(Long stamp) {
        for (int i = 0; i < USERS; i++) {
            User user = new User();
            user.setUsername("lottery" + stamp + "_" + i);
            user.setPassword(passwordEncoder.encode("secret123"));
            user.setNickname("lottery");
            user.setPhone("");
            user.setStatus(1);
            user.setRole(RoleConstants.CUSTOMER);
            userMapper.insert(user);
            userIds.add(user.getId());
        }
    }

    @AfterEach
    void cleanup() {
        if (activityId != null) {
            drawRecordMapper.delete(Wrappers.<LotteryDrawRecord>lambdaQuery()
                    .eq(LotteryDrawRecord::getActivityId, activityId));
        }
        if (prizeId != null) {
            prizeMapper.deleteById(prizeId);
        }
        if (activityId != null) {
            activityMapper.deleteById(activityId);
            Set<String> keys = redisTemplate.keys("its-my-go:lottery:*" + activityId + "*");
            if (keys != null && !keys.isEmpty()) {
                redisTemplate.delete(keys);
            }
        }
        for (Long userId : userIds) {
            userMapper.deleteById(userId);
        }
        userIds.clear();
        activityId = null;
        prizeId = null;
    }
}
