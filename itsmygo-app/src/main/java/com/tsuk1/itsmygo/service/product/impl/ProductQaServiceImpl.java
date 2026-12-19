package com.tsuk1.itsmygo.service.product.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.tsuk1.itsmygo.common.ResultCode;
import com.tsuk1.itsmygo.common.exception.BizException;
import com.tsuk1.itsmygo.pojo.dto.common.PageResponse;
import com.tsuk1.itsmygo.pojo.dto.product.ProductAnswerRequest;
import com.tsuk1.itsmygo.pojo.vo.product.ProductAnswerView;
import com.tsuk1.itsmygo.pojo.dto.product.ProductQuestionRequest;
import com.tsuk1.itsmygo.pojo.vo.product.ProductQuestionView;
import com.tsuk1.itsmygo.pojo.entity.product.Product;
import com.tsuk1.itsmygo.pojo.entity.product.ProductAnswer;
import com.tsuk1.itsmygo.pojo.entity.product.ProductQuestion;
import com.tsuk1.itsmygo.pojo.entity.user.User;
import com.tsuk1.itsmygo.mapper.order.OrderItemMapper;
import com.tsuk1.itsmygo.mapper.product.ProductAnswerMapper;
import com.tsuk1.itsmygo.mapper.product.ProductMapper;
import com.tsuk1.itsmygo.mapper.product.ProductQuestionMapper;
import com.tsuk1.itsmygo.mapper.user.UserMapper;
import com.tsuk1.itsmygo.service.product.ProductQaService;
import com.tsuk1.itsmygo.common.constants.CommonConstants;
import com.tsuk1.itsmygo.common.constants.ProductConstants;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

@Service
public class ProductQaServiceImpl implements ProductQaService {

    private final ProductMapper productMapper;
    private final ProductQuestionMapper questionMapper;
    private final ProductAnswerMapper answerMapper;
    private final OrderItemMapper orderItemMapper;
    private final UserMapper userMapper;

    public ProductQaServiceImpl(ProductMapper productMapper,
                                ProductQuestionMapper questionMapper,
                                ProductAnswerMapper answerMapper,
                                OrderItemMapper orderItemMapper,
                                UserMapper userMapper) {
        this.productMapper = productMapper;
        this.questionMapper = questionMapper;
        this.answerMapper = answerMapper;
        this.orderItemMapper = orderItemMapper;
        this.userMapper = userMapper;
    }

    @Override
    public void ask(Long userId, Long productId, ProductQuestionRequest request) {
        requireProduct(productId);
        ProductQuestion question = new ProductQuestion();
        question.setProductId(productId);
        question.setUserId(userId);
        question.setContent(request.content().trim());
        question.setAnswerCount(0);
        question.setStatus(ProductConstants.VISIBLE);
        questionMapper.insert(question);
    }

    @Override
    public PageResponse<ProductQuestionView> questions(Long productId, int page, int size,
                                                       String filter) {
        requireProduct(productId);
        LambdaQueryWrapper<ProductQuestion> query = Wrappers.<ProductQuestion>lambdaQuery()
                .eq(ProductQuestion::getProductId, productId)
                .eq(ProductQuestion::getStatus, ProductConstants.VISIBLE);
        if ("unanswered".equals(filter)) {
            query.eq(ProductQuestion::getAnswerCount, 0);
        } else if ("answered".equals(filter)) {
            query.gt(ProductQuestion::getAnswerCount, 0);
        }
        query.orderByDesc(ProductQuestion::getId);

        Page<ProductQuestion> result = questionMapper.selectPage(
                new Page<>(normalizePage(page), normalizeSize(size)), query);
        List<ProductQuestion> rows = result.getRecords();
        if (rows.isEmpty()) {
            return new PageResponse<>(List.of(), result.getTotal(), result.getCurrent(), result.getSize());
        }

        List<Long> questionIds = new ArrayList<>(rows.size());
        for (ProductQuestion row : rows) {
            questionIds.add(row.getId());
        }
        List<ProductAnswer> previews = answerMapper.selectPreviewAnswers(questionIds, ProductConstants.PREVIEW_ANSWERS);
        // 按 questionId 分组，后面每个问题只取自己的前几条回答
        Map<Long, List<ProductAnswer>> answersByQuestion = new HashMap<>();
        for (ProductAnswer answer : previews) {
            List<ProductAnswer> list = answersByQuestion.get(answer.getQuestionId());
            if (list == null) {
                list = new ArrayList<>();
                answersByQuestion.put(answer.getQuestionId(), list);
            }
            list.add(answer);
        }

        // 提问人 + 回答人一次性查回
        Set<Long> userIds = new HashSet<>();
        for (ProductQuestion row : rows) {
            userIds.add(row.getUserId());
        }
        for (ProductAnswer answer : previews) {
            userIds.add(answer.getUserId());
        }
        Map<Long, User> users = loadUsers(userIds);

        List<ProductQuestionView> views = new ArrayList<>(rows.size());
        for (ProductQuestion row : rows) {
            User asker = users.get(row.getUserId());
            List<ProductAnswerView> answers = new ArrayList<>();
            for (ProductAnswer answer : answersByQuestion.getOrDefault(row.getId(), List.of())) {
                answers.add(answerView(answer, users.get(answer.getUserId())));
            }
            views.add(new ProductQuestionView(
                    row.getId(), row.getContent(), nickname(asker), avatar(asker),
                    row.getAnswerCount() == null ? 0 : row.getAnswerCount(),
                    row.getCreatedAt(), answers));
        }
        return new PageResponse<>(views, result.getTotal(), result.getCurrent(), result.getSize());
    }

    @Override
    public PageResponse<ProductAnswerView> answers(Long productId, Long questionId,
                                                   int page, int size) {
        ProductQuestion question = requireQuestion(productId, questionId);
        if (!Integer.valueOf(ProductConstants.VISIBLE).equals(question.getStatus())) {
            throw new BizException(ResultCode.NOT_FOUND, "提问不存在");
        }
        Page<ProductAnswer> result = answerMapper.selectPage(
                new Page<>(normalizePage(page), normalizeSize(size)),
                Wrappers.<ProductAnswer>lambdaQuery()
                        .eq(ProductAnswer::getQuestionId, questionId)
                        .eq(ProductAnswer::getStatus, ProductConstants.VISIBLE)
                        .orderByDesc(ProductAnswer::getId));
        List<Long> userIds = new ArrayList<>(result.getRecords().size());
        for (ProductAnswer answer : result.getRecords()) {
            userIds.add(answer.getUserId());
        }
        Map<Long, User> users = loadUsers(userIds);
        List<ProductAnswerView> views = new ArrayList<>(result.getRecords().size());
        for (ProductAnswer answer : result.getRecords()) {
            views.add(answerView(answer, users.get(answer.getUserId())));
        }
        return new PageResponse<>(views, result.getTotal(), result.getCurrent(), result.getSize());
    }

    @Override
    @Transactional
    public void answer(Long userId, Long productId, Long questionId,
                       ProductAnswerRequest request) {
        ProductQuestion question = requireQuestion(productId, questionId);
        if (!Integer.valueOf(ProductConstants.VISIBLE).equals(question.getStatus())) {
            throw new BizException(ResultCode.NOT_FOUND, "提问不存在");
        }
        if (orderItemMapper.countPurchasedProduct(userId, productId) == 0) {
            throw new BizException(ResultCode.FORBIDDEN, "只有购买过该商品的用户可以回答");
        }
        ProductAnswer answer = new ProductAnswer();
        answer.setQuestionId(questionId);
        answer.setUserId(userId);
        answer.setContent(request.content().trim());
        answer.setStatus(ProductConstants.VISIBLE);
        answerMapper.insert(answer);
        if (questionMapper.incrementAnswerCount(questionId) == 0) {
            throw new BizException(ResultCode.NOT_FOUND, "提问不存在");
        }
    }

    private ProductAnswerView answerView(ProductAnswer answer, User user) {
        return new ProductAnswerView(answer.getId(), answer.getContent(),
                nickname(user), avatar(user), answer.getCreatedAt());
    }

    private ProductQuestion requireQuestion(Long productId, Long questionId) {
        requireProduct(productId);
        ProductQuestion question = questionMapper.selectById(questionId);
        if (question == null || !productId.equals(question.getProductId())) {
            throw new BizException(ResultCode.NOT_FOUND, "提问不存在");
        }
        return question;
    }

    private void requireProduct(Long productId) {
        Product product = productMapper.selectById(productId);
        if (product == null) {
            throw new BizException(ResultCode.NOT_FOUND, "商品不存在");
        }
    }

    private Map<Long, User> loadUsers(Iterable<Long> userIds) {
        Set<Long> ids = new HashSet<>();
        for (Long id : userIds) {
            if (id != null) ids.add(id);
        }
        if (ids.isEmpty()) return Map.of();
        Map<Long, User> result = new HashMap<>();
        for (User user : userMapper.selectByIds(ids)) {
            result.put(user.getId(), user);
        }
        return result;
    }

    private String nickname(User user) {
        return user == null || !StringUtils.hasText(user.getNickname())
                ? "匿名用户" : user.getNickname();
    }

    private String avatar(User user) {
        return user == null || user.getAvatar() == null ? "" : user.getAvatar();
    }

    private int normalizePage(int page) {
        return Math.max(1, page);
    }

    private int normalizeSize(int size) {
        return Math.max(1, Math.min(size, CommonConstants.MAX_PAGE_SIZE));
    }
}
