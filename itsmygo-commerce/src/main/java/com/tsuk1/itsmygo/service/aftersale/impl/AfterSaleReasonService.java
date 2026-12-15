package com.tsuk1.itsmygo.service.aftersale.impl;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.tsuk1.itsmygo.common.ResultCode;
import com.tsuk1.itsmygo.common.exception.BizException;
import com.tsuk1.itsmygo.mapper.aftersale.AfterSaleReasonMapper;
import com.tsuk1.itsmygo.pojo.dto.aftersale.AfterSaleReasonRequest;
import com.tsuk1.itsmygo.pojo.entity.aftersale.AfterSaleReason;
import com.tsuk1.itsmygo.pojo.vo.aftersale.AfterSaleReasonView;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;

/**
 * 售后原因字典：顾客取启用项，管理端增删改查，其他服务按编码翻译中文。
 */
@Service
public class AfterSaleReasonService {

    private final AfterSaleReasonMapper reasonMapper;

    public AfterSaleReasonService(AfterSaleReasonMapper reasonMapper) {
        this.reasonMapper = reasonMapper;
    }

    /** 顾客端：只列启用中的原因 */
    public List<AfterSaleReasonView> listActive() {
        List<AfterSaleReason> reasons = reasonMapper.selectList(Wrappers.<AfterSaleReason>lambdaQuery()
                .eq(AfterSaleReason::getStatus, 1)
                .orderByAsc(AfterSaleReason::getSort)
                .orderByAsc(AfterSaleReason::getId));
        return toViews(reasons);
    }

    /** 管理端：全部原因（含停用） */
    public List<AfterSaleReasonView> listAll() {
        List<AfterSaleReason> reasons = reasonMapper.selectList(Wrappers.<AfterSaleReason>lambdaQuery()
                .orderByAsc(AfterSaleReason::getSort)
                .orderByAsc(AfterSaleReason::getId));
        return toViews(reasons);
    }

    @Transactional
    public AfterSaleReasonView create(AfterSaleReasonRequest request) {
        Long exists = reasonMapper.selectCount(Wrappers.<AfterSaleReason>lambdaQuery()
                .eq(AfterSaleReason::getCode, request.code()));
        if (exists != null && exists > 0) {
            throw new BizException(ResultCode.BAD_REQUEST, "原因编码已存在");
        }
        AfterSaleReason reason = new AfterSaleReason();
        reason.setCode(request.code());
        reason.setLabel(request.label());
        reason.setSort(request.sort() == null ? 0 : request.sort());
        reason.setStatus(request.status() == null ? 1 : request.status());
        reasonMapper.insert(reason);
        return reasonView(reason);
    }

    @Transactional
    public AfterSaleReasonView update(Long id, AfterSaleReasonRequest request) {
        AfterSaleReason reason = reasonMapper.selectById(id);
        if (reason == null) {
            throw new BizException(ResultCode.NOT_FOUND, "售后原因不存在");
        }
        reason.setCode(request.code());
        reason.setLabel(request.label());
        if (request.sort() != null) {
            reason.setSort(request.sort());
        }
        if (request.status() != null) {
            reason.setStatus(request.status());
        }
        reasonMapper.updateById(reason);
        return reasonView(reason);
    }

    /** 申请售后时取启用中的原因；不存在或已停用直接拒绝 */
    public AfterSaleReason requireEnabled(String code) {
        AfterSaleReason reason = reasonMapper.selectOne(Wrappers.<AfterSaleReason>lambdaQuery()
                .eq(AfterSaleReason::getCode, code)
                .eq(AfterSaleReason::getStatus, 1));
        if (reason == null) {
            throw new BizException(ResultCode.BAD_REQUEST, "售后原因不存在或已停用");
        }
        return reason;
    }

    /** 把原因编码翻译成中文文案；查不到就原样返回编码 */
    public String labelOf(String code) {
        if (code == null || code.isBlank()) {
            return "";
        }
        AfterSaleReason reason = reasonMapper.selectOne(Wrappers.<AfterSaleReason>lambdaQuery()
                .eq(AfterSaleReason::getCode, code));
        return reason == null ? code : reason.getLabel();
    }

    private List<AfterSaleReasonView> toViews(List<AfterSaleReason> reasons) {
        List<AfterSaleReasonView> views = new ArrayList<>(reasons.size());
        for (AfterSaleReason reason : reasons) {
            views.add(reasonView(reason));
        }
        return views;
    }

    private AfterSaleReasonView reasonView(AfterSaleReason reason) {
        return new AfterSaleReasonView(reason.getId(), reason.getCode(), reason.getLabel(),
                reason.getSort(), reason.getStatus());
    }
}
