package com.tsuk1.itsmygo.pojo.dto.report;

import com.tsuk1.itsmygo.common.ResultCode;
import com.tsuk1.itsmygo.common.exception.BizException;

/**
 * 报表类型。
 *
 * <p>接口路径里的 {@code type} 用短横线小写，枚举名只在本仓库内部使用；
 * 新增报表时在这里加一个值，再补一个 {@code ReportProvider} 实现即可。</p>
 */
public enum ReportType {

    SALES_SUMMARY("sales-summary", "销售汇总"),
    PRODUCT_SALES("product-sales", "商品销售"),
    MERCHANT_SUMMARY("merchant-summary", "商户经营汇总"),
    AFTER_SALES_SUMMARY("after-sales-summary", "售后汇总");

    private final String code;
    private final String title;

    ReportType(String code, String title) {
        this.code = code;
        this.title = title;
    }

    public String code() {
        return code;
    }

    public String title() {
        return title;
    }

    /** 只有平台管理端能看 / 导的报表 */
    public boolean adminOnly() {
        return this == MERCHANT_SUMMARY;
    }

    public static ReportType fromCode(String code) {
        for (ReportType type : values()) {
            if (type.code.equalsIgnoreCase(code)) {
                return type;
            }
        }
        throw new BizException(ResultCode.BAD_REQUEST, "未知的报表类型：" + code);
    }
}
