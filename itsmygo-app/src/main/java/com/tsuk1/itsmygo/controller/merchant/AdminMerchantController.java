package com.tsuk1.itsmygo.controller.merchant;

import org.springframework.security.access.prepost.PreAuthorize;
import com.tsuk1.itsmygo.common.Result;
import com.tsuk1.itsmygo.common.audit.AdminAudit;
import com.tsuk1.itsmygo.pojo.vo.admin.AdminMerchantOperationsView;
import com.tsuk1.itsmygo.pojo.vo.admin.AdminMerchantView;
import com.tsuk1.itsmygo.pojo.dto.merchant.MerchantRejectRequest;
import com.tsuk1.itsmygo.pojo.vo.merchant.MerchantView;
import com.tsuk1.itsmygo.pojo.dto.common.PageResponse;
import com.tsuk1.itsmygo.pojo.dto.merchant.ShipAddressRequest;
import com.tsuk1.itsmygo.service.merchant.MerchantService;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 平台端：商户审核与启停 */
@PreAuthorize("hasAuthority('admin:merchant:view')")
@RestController
@RequestMapping("/api/admin/merchants")
public class AdminMerchantController {

    private final MerchantService merchantService;

    public AdminMerchantController(MerchantService merchantService) {
        this.merchantService = merchantService;
    }

    @GetMapping
    public Result<PageResponse<AdminMerchantView>> page(
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "10") int size,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String keyword) {
        return Result.ok(merchantService.pageForAdmin(page, size, status, keyword));
    }

    @GetMapping("/{id}/operations")
    public Result<AdminMerchantOperationsView> operations(@PathVariable Long id) {
        return Result.ok(merchantService.operationsForAdmin(id));
    }

    @PreAuthorize("hasAuthority('admin:merchant:review')")
    @PostMapping("/{id}/approve")
    @AdminAudit(action = "MERCHANT_APPROVE", label = "商户审核通过", targetType = "MERCHANT")
    public Result<Void> approve(@PathVariable Long id) {
        merchantService.approve(id);
        return Result.ok();
    }

    @PreAuthorize("hasAuthority('admin:merchant:review')")
    @PostMapping("/{id}/reject")
    @AdminAudit(action = "MERCHANT_REJECT", label = "商户审核拒绝", targetType = "MERCHANT")
    public Result<Void> reject(@PathVariable Long id,
                               @Valid @RequestBody MerchantRejectRequest request) {
        merchantService.reject(id, request.reason());
        return Result.ok();
    }

    @PreAuthorize("hasAuthority('admin:merchant:review')")
    @PostMapping("/{id}/disable")
    @AdminAudit(action = "MERCHANT_DISABLE", label = "禁用商户", targetType = "MERCHANT")
    public Result<Void> disable(@PathVariable Long id) {
        merchantService.disable(id);
        return Result.ok();
    }

    @PreAuthorize("hasAuthority('admin:merchant:review')")
    @PostMapping("/{id}/enable")
    @AdminAudit(action = "MERCHANT_ENABLE", label = "启用商户", targetType = "MERCHANT")
    public Result<Void> enable(@PathVariable Long id) {
        merchantService.enable(id);
        return Result.ok();
    }

    /** 平台自营（id=1）与普通商户共用；平台后台可代设 */
    @PreAuthorize("hasAuthority('admin:merchant:ship-address')")
    @PutMapping("/{id}/ship-address")
    @AdminAudit(action = "MERCHANT_SHIP_ADDRESS", label = "修改商户发货地址", targetType = "MERCHANT")
    public Result<MerchantView> updateShipAddress(@PathVariable Long id,
                                                  @Valid @RequestBody ShipAddressRequest request) {
        return Result.ok(merchantService.updateShipAddress(id, request));
    }
}
