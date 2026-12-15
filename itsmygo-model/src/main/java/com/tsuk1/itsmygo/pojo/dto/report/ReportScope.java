package com.tsuk1.itsmygo.pojo.dto.report;

/**
 * 报表访问范围。
 *
 * <p>平台管理端可以看全平台，也可以用 query 里的 merchantId 过滤某个店铺；
 * 商家端只能看自己店铺，merchantId 必须来自登录态，不能由请求参数决定。</p>
 */
public record ReportScope(boolean admin, Long merchantId) {

    /** 平台管理端：全平台，可再按 query 里的 merchantId 过滤 */
    public static ReportScope platform() {
        return new ReportScope(true, null);
    }

    public static ReportScope merchant(Long merchantId) {
        return new ReportScope(false, merchantId);
    }
}
