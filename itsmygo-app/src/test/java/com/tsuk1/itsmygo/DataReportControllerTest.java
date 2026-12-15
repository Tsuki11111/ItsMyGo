package com.tsuk1.itsmygo;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.tsuk1.itsmygo.pojo.entity.aftersale.AfterSale;
import com.tsuk1.itsmygo.pojo.entity.aftersale.AfterSaleItem;
import com.tsuk1.itsmygo.pojo.entity.order.Order;
import com.tsuk1.itsmygo.pojo.entity.order.OrderItem;
import com.tsuk1.itsmygo.pojo.entity.user.User;
import com.tsuk1.itsmygo.mapper.aftersale.AfterSaleItemMapper;
import com.tsuk1.itsmygo.mapper.aftersale.AfterSaleMapper;
import com.tsuk1.itsmygo.mapper.order.OrderItemMapper;
import com.tsuk1.itsmygo.mapper.order.OrderMapper;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.usermodel.WorkbookFactory;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.JsonNode;

import java.io.ByteArrayInputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 数据报表：口径、范围隔离、参数校验与 CSV / Excel 导出。
 *
 * <p>用 2020-01-01 ~ 2020-01-03 这种固定历史区间，避免被其它测试用 NOW() 造的数据干扰。</p>
 */
class DataReportControllerTest extends ApiTestBase {

    private static final LocalDate FROM = LocalDate.of(2020, 1, 1);
    private static final LocalDate TO = LocalDate.of(2020, 1, 3);

    @Autowired
    private OrderMapper orderMapper;

    @Autowired
    private OrderItemMapper orderItemMapper;

    @Autowired
    private AfterSaleMapper afterSaleMapper;

    @Autowired
    private AfterSaleItemMapper afterSaleItemMapper;

    private long userId(String username) {
        User user = userMapper.selectOne(Wrappers.<User>lambdaQuery()
                .eq(User::getUsername, username));
        return user.getId();
    }

    private Order insertOrder(long userId, long merchantId, String status, String amount,
                              LocalDateTime createdAt, LocalDateTime paidAt,
                              LocalDateTime refundHandledAt, String refundedAmount) {
        Order order = new Order();
        order.setOrderNo("DR" + System.nanoTime());
        order.setUserId(userId);
        order.setMerchantId(merchantId);
        order.setTotalAmount(new BigDecimal(amount));
        order.setOriginalAmount(new BigDecimal(amount));
        order.setDiscountAmount(BigDecimal.ZERO);
        order.setRefundedAmount(new BigDecimal(refundedAmount));
        order.setCouponName("");
        order.setStatus(status);
        order.setCreateAttempts(0);
        order.setReceiver("报表收货人");
        order.setPhone("13800000000");
        order.setAddress("浙江省杭州市西湖区报表路 1 号");
        order.setTrackingNo("");
        order.setRefundReason("");
        order.setPaidAt(paidAt);
        order.setRefundHandledAt(refundHandledAt);
        order.setCreatedAt(createdAt);
        order.setUpdatedAt(createdAt);
        orderMapper.insert(order);
        return order;
    }

    private OrderItem insertOrderItem(Order order, long productId, long skuId, String name,
                                      String spec, String unitPrice, int quantity,
                                      LocalDateTime createdAt) {
        OrderItem item = new OrderItem();
        item.setOrderId(order.getId());
        item.setProductId(productId);
        item.setSkuId(skuId);
        item.setProductName(name);
        item.setProductImage("");
        item.setSpecText(spec);
        item.setUnitPrice(new BigDecimal(unitPrice));
        item.setQuantity(quantity);
        item.setSubtotal(new BigDecimal(unitPrice).multiply(BigDecimal.valueOf(quantity)));
        item.setCreatedAt(createdAt);
        orderItemMapper.insert(item);
        return item;
    }

    private AfterSale insertAfterSale(Order order, String type, String status,
                                      String applyAmount, String refundAmount,
                                      LocalDateTime refundedAt, LocalDateTime createdAt) {
        AfterSale afterSale = new AfterSale();
        afterSale.setAfterSaleNo("AS" + System.nanoTime());
        afterSale.setOrderId(order.getId());
        afterSale.setOrderNo(order.getOrderNo());
        afterSale.setUserId(order.getUserId());
        afterSale.setMerchantId(order.getMerchantId());
        afterSale.setType(type);
        afterSale.setStatus(status);
        afterSale.setReasonCode("");
        afterSale.setReasonText("");
        afterSale.setEvidenceImages("");
        afterSale.setApplyAmount(new BigDecimal(applyAmount));
        afterSale.setRefundAmount(new BigDecimal(refundAmount));
        afterSale.setRejectReason("");
        afterSale.setReturnTrackingNo("");
        afterSale.setReturnCarrier("");
        afterSale.setRefundedAt(refundedAt);
        afterSale.setCreatedAt(createdAt);
        afterSale.setUpdatedAt(createdAt);
        afterSaleMapper.insert(afterSale);
        return afterSale;
    }

    private void insertAfterSaleItem(AfterSale afterSale, OrderItem item, int quantity,
                                     String refundAmount) {
        AfterSaleItem row = new AfterSaleItem();
        row.setAfterSaleId(afterSale.getId());
        row.setOrderItemId(item.getId());
        row.setProductId(item.getProductId());
        row.setSkuId(item.getSkuId());
        row.setProductName(item.getProductName());
        row.setProductImage("");
        row.setSpecText(item.getSpecText());
        row.setUnitPrice(item.getUnitPrice());
        row.setQuantity(quantity);
        row.setRefundAmount(new BigDecimal(refundAmount));
        row.setCreatedAt(item.getCreatedAt());
        afterSaleItemMapper.insert(row);
    }

    private String getBody(String token, String url) throws Exception {
        return mockMvc.perform(get(url)
                        .header("Authorization", bearer(token)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
    }

    @Test
    void salesSummaryAggregatesOrdersAndRefunds() throws Exception {
        String admin = adminToken("rptadm" + System.nanoTime());
        String username = "rptc" + System.nanoTime();
        customerToken(username);
        long uid = userId(username);

        LocalDateTime day1 = LocalDateTime.of(2020, 1, 1, 10, 0);
        LocalDateTime day2 = LocalDateTime.of(2020, 1, 2, 10, 0);

        insertOrder(uid, 1L, "PAID", "100.00", day1, day1.plusHours(1), null, "0");
        insertOrder(uid, 1L, "SHIPPED", "50.00", day1.plusHours(2), day1.plusHours(3), null, "0");
        insertOrder(uid, 1L, "REFUNDED", "30.00", day2, day2.plusHours(1), day2.plusHours(2), "30.00");
        insertOrder(uid, 1L, "PENDING_PAYMENT", "20.00", day2.plusHours(3), null, null, "0");
        insertOrder(uid, 1L, "CREATING", "10.00", day2.plusHours(4), null, null, "0");

        Order partiallyRefunded = insertOrder(uid, 1L, "PAID", "40.00", day1, day1,
                null, "15.00");
        insertAfterSale(partiallyRefunded, "REFUND_ONLY", "REFUNDED", "15.00", "15.00",
                LocalDateTime.of(2020, 1, 3, 10, 0), LocalDateTime.of(2020, 1, 2, 10, 0));

        String body = getBody(admin, "/api/admin/reports/sales-summary?dateFrom=" + FROM
                + "&dateTo=" + TO);
        JsonNode data = objectMapper.readTree(body).path("data");

        assertEquals(3, data.path("totalRows").asInt());
        JsonNode day1Row = data.path("rows").get(0);
        assertEquals("2020-01-01", day1Row.get(0).asText());
        assertEquals(3, day1Row.get(1).asInt());
        assertEquals(3, day1Row.get(2).asInt());
        assertMoney("190.00", day1Row.get(3));
        assertMoney("0.00", day1Row.get(4));
        assertMoney("190.00", day1Row.get(5));
        assertMoney("63.33", day1Row.get(6));

        JsonNode day2Row = data.path("rows").get(1);
        assertEquals(2, day2Row.get(1).asInt());
        assertEquals(1, day2Row.get(2).asInt());
        assertMoney("30.00", day2Row.get(3));
        assertMoney("30.00", day2Row.get(4));
        assertMoney("0.00", day2Row.get(5));

        JsonNode day3Row = data.path("rows").get(2);
        assertEquals(0, day3Row.get(1).asInt());
        assertEquals(0, day3Row.get(2).asInt());
        assertMoney("0.00", day3Row.get(3));
        assertMoney("15.00", day3Row.get(4));
        assertMoney("-15.00", day3Row.get(5));
    }

    @Test
    void productSalesAggregatesSkuAndRefunds() throws Exception {
        String admin = adminToken("rptadm" + System.nanoTime());
        String username = "rptc" + System.nanoTime();
        customerToken(username);
        long uid = userId(username);

        String name = "报表商品" + System.nanoTime();
        long productId = createProductForTest(admin, name, "25.00", 7);
        long skuId = defaultSkuId(productId);

        LocalDateTime paidAt = LocalDateTime.of(2020, 1, 2, 11, 0);
        Order order = insertOrder(uid, 1L, "PAID", "100.00", paidAt, paidAt, null, "50.00");
        OrderItem item = insertOrderItem(order, productId, skuId, name, "默认规格",
                "25.00", 4, paidAt);
        AfterSale afterSale = insertAfterSale(order, "RETURN_REFUND", "REFUNDED",
                "50.00", "50.00", LocalDateTime.of(2020, 1, 3, 9, 0), paidAt);
        insertAfterSaleItem(afterSale, item, 2, "50.00");

        String body = getBody(admin, "/api/admin/reports/product-sales?dateFrom=" + FROM
                + "&dateTo=" + TO);
        JsonNode data = objectMapper.readTree(body).path("data");
        assertEquals(1, data.path("totalRows").asInt());

        JsonNode row = data.path("rows").get(0);
        assertEquals("平台自营", row.get(0).asText());
        assertEquals(productId, row.get(1).asLong());
        assertEquals(name, row.get(2).asText());
        assertEquals(skuId, row.get(3).asLong());
        assertEquals("默认规格", row.get(4).asText());
        assertEquals(4, row.get(5).asInt());
        assertMoney("100.00", row.get(6));
        assertEquals(2, row.get(7).asInt());
        assertMoney("50.00", row.get(8));
        assertEquals(7, row.get(9).asInt());
    }

    @Test
    void merchantSummaryAndScopeIsolation() throws Exception {
        String admin = adminToken("rptadm" + System.nanoTime());
        MerchantSession a = merchantSession("rptma" + System.nanoTime(), "报表店铺A" + System.nanoTime());
        MerchantSession b = merchantSession("rptmb" + System.nanoTime(), "报表店铺B" + System.nanoTime());
        String username = "rptc" + System.nanoTime();
        customerToken(username);
        long uid = userId(username);

        LocalDateTime paidAt = LocalDateTime.of(2020, 1, 2, 10, 0);
        Order orderA = insertOrder(uid, a.merchantId(), "PAID", "100.00", paidAt, paidAt, null, "0");
        insertOrder(uid, b.merchantId(), "PAID", "200.00", paidAt, paidAt, null, "0");
        insertAfterSale(orderA, "REFUND_ONLY", "PENDING_REVIEW", "10.00", "0",
                null, paidAt);

        // 管理端商户汇总：能查到店铺 A，且金额只算 A
        String adminBody = getBody(admin, "/api/admin/reports/merchant-summary?dateFrom="
                + FROM + "&dateTo=" + TO);
        JsonNode adminRows = objectMapper.readTree(adminBody).path("data").path("rows");
        JsonNode rowA = findByMerchantId(adminRows, a.merchantId());
        assertNotNull(rowA);
        assertEquals("营业中", rowA.get(2).asText());
        assertEquals(1, rowA.get(3).asInt());
        assertEquals(1, rowA.get(4).asInt());
        assertMoney("100.00", rowA.get(5));

        // 商家端看销售汇总：只能看到自己的 100，传 B 的 merchantId 也被忽略
        String merchantBody = getBody(a.token(), "/api/merchant/reports/sales-summary?dateFrom="
                + FROM + "&dateTo=" + TO + "&merchantId=" + b.merchantId());
        JsonNode merchantRows = objectMapper.readTree(merchantBody).path("data").path("rows");
        assertMoney("100.00", merchantRows.get(1).get(3));
        assertEquals(1, merchantRows.get(1).get(2).asInt());

        // 商家端不能看商户汇总
        String forbidden = getBody(a.token(), "/api/merchant/reports/merchant-summary?dateFrom="
                + FROM + "&dateTo=" + TO);
        assertEquals(403, objectMapper.readTree(forbidden).path("code").asInt());

        // 商家端售后汇总只能按日
        String badGroup = getBody(a.token(), "/api/merchant/reports/after-sales-summary?dateFrom="
                + FROM + "&dateTo=" + TO + "&groupBy=merchant");
        assertEquals(400, objectMapper.readTree(badGroup).path("code").asInt());

        // 商家端商品销售表头没有「店铺」列
        String merchantProducts = getBody(a.token(), "/api/merchant/reports/product-sales?dateFrom="
                + FROM + "&dateTo=" + TO);
        assertEquals("商品ID",
                objectMapper.readTree(merchantProducts).path("data").path("headers").get(0).asText());
    }

    @Test
    void afterSalesSummaryGroupsByDayAndMerchant() throws Exception {
        String admin = adminToken("rptadm" + System.nanoTime());
        MerchantSession a = merchantSession("rptma" + System.nanoTime(), "售后店铺A" + System.nanoTime());
        MerchantSession b = merchantSession("rptmb" + System.nanoTime(), "售后店铺B" + System.nanoTime());
        String username = "rptc" + System.nanoTime();
        customerToken(username);
        long uid = userId(username);

        LocalDateTime day2 = LocalDateTime.of(2020, 1, 2, 10, 0);
        LocalDateTime day3 = LocalDateTime.of(2020, 1, 3, 10, 0);

        Order a1 = insertOrder(uid, a.merchantId(), "PAID", "100.00", day2, day2, null, "20.00");
        insertAfterSale(a1, "REFUND_ONLY", "REFUNDED", "20.00", "20.00", day3, day2);
        Order a2 = insertOrder(uid, a.merchantId(), "PAID", "100.00", day2, day2, null, "0");
        insertAfterSale(a2, "RETURN_REFUND", "PENDING_REVIEW", "30.00", "0", null, day2);
        Order a3 = insertOrder(uid, a.merchantId(), "PAID", "100.00", day3, day3, null, "0");
        insertAfterSale(a3, "REFUND_ONLY", "CANCELLED", "10.00", "0", null, day3);

        Order b1 = insertOrder(uid, b.merchantId(), "PAID", "100.00", day2, day2, null, "99.00");
        insertAfterSale(b1, "REFUND_ONLY", "REFUNDED", "99.00", "99.00", day3, day2);

        String body = getBody(admin, "/api/admin/reports/after-sales-summary?dateFrom=" + FROM
                + "&dateTo=" + TO + "&groupBy=day");
        JsonNode rows = objectMapper.readTree(body).path("data").path("rows");
        JsonNode d2 = rows.get(1);
        assertEquals(3, d2.get(1).asInt());
        assertMoney("149.00", d2.get(2));
        assertMoney("119.00", d2.get(3));
        assertEquals(2, d2.get(4).asInt());
        assertEquals(1, d2.get(5).asInt());
        assertEquals(1, d2.get(6).asInt());
        assertEquals(0, d2.get(7).asInt());
        assertEquals(0, d2.get(8).asInt());

        JsonNode d3 = rows.get(2);
        assertEquals(1, d3.get(1).asInt());
        assertMoney("10.00", d3.get(2));
        assertMoney("0.00", d3.get(3));
        assertEquals(1, d3.get(4).asInt());
        assertEquals(0, d3.get(5).asInt());
        assertEquals(0, d3.get(6).asInt());
        assertEquals(1, d3.get(8).asInt());

        String byMerchant = getBody(admin, "/api/admin/reports/after-sales-summary?dateFrom="
                + FROM + "&dateTo=" + TO + "&groupBy=merchant");
        JsonNode merchantRows = objectMapper.readTree(byMerchant).path("data").path("rows");
        JsonNode rowA = findByMerchantId(merchantRows, a.merchantId());
        assertNotNull(rowA);
        assertEquals(3, rowA.get(2).asInt());
        assertMoney("60.00", rowA.get(3));
        assertMoney("20.00", rowA.get(4));
        assertEquals(2, rowA.get(5).asInt());
        assertEquals(1, rowA.get(6).asInt());
        assertEquals(1, rowA.get(7).asInt());
        assertEquals(1, rowA.get(9).asInt());
        JsonNode rowB = findByMerchantId(merchantRows, b.merchantId());
        assertNotNull(rowB);
        assertEquals(1, rowB.get(2).asInt());
        assertMoney("99.00", rowB.get(3));

        // 商家 A 按日汇总：只含自己的售后单
        String merchantBody = getBody(a.token(), "/api/merchant/reports/after-sales-summary?dateFrom="
                + FROM + "&dateTo=" + TO);
        JsonNode merchantDayRows = objectMapper.readTree(merchantBody).path("data").path("rows");
        assertEquals(2, merchantDayRows.get(1).get(1).asInt());
        assertMoney("50.00", merchantDayRows.get(1).get(2));
        assertMoney("20.00", merchantDayRows.get(1).get(3));
        assertEquals(1, merchantDayRows.get(2).get(1).asInt());
    }

    @Test
    void validatesDateRangeAndPreviewCap() throws Exception {
        String admin = adminToken("rptadm" + System.nanoTime());

        String missing = getBody(admin, "/api/admin/reports/sales-summary?dateFrom=" + FROM);
        assertEquals(400, objectMapper.readTree(missing).path("code").asInt());

        String reversed = getBody(admin, "/api/admin/reports/sales-summary?dateFrom=" + TO
                + "&dateTo=" + FROM);
        assertEquals(400, objectMapper.readTree(reversed).path("code").asInt());

        String tooLong = getBody(admin, "/api/admin/reports/sales-summary?dateFrom=2019-01-01"
                + "&dateTo=2020-01-03");
        assertEquals(400, objectMapper.readTree(tooLong).path("code").asInt());

        String badGroup = getBody(admin, "/api/admin/reports/after-sales-summary?dateFrom=" + FROM
                + "&dateTo=" + TO + "&groupBy=week");
        assertEquals(400, objectMapper.readTree(badGroup).path("code").asInt());

        // 270 天：预览截 200 行，totalRows 仍是 270
        String preview = getBody(admin, "/api/admin/reports/sales-summary?dateFrom=2020-01-01"
                + "&dateTo=2020-09-26");
        JsonNode data = objectMapper.readTree(preview).path("data");
        assertEquals(200, data.path("rows").size());
        assertEquals(270, data.path("totalRows").asInt());
        assertFalse(data.path("truncated").asBoolean());
    }

    @Test
    void exportsCsvAndExcel() throws Exception {
        String admin = adminToken("rptadm" + System.nanoTime());
        String username = "rptc" + System.nanoTime();
        customerToken(username);
        long uid = userId(username);
        LocalDateTime paidAt = LocalDateTime.of(2020, 1, 2, 10, 0);
        insertOrder(uid, 1L, "PAID", "88.00", paidAt, paidAt, null, "0");

        byte[] csv = mockMvc.perform(get("/api/admin/reports/sales-summary/export")
                        .header("Authorization", bearer(admin))
                        .param("dateFrom", FROM.toString())
                        .param("dateTo", TO.toString())
                        .param("format", "csv"))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Disposition",
                        "attachment; filename=\"sales-summary_2020-01-01_2020-01-03.csv\""))
                .andReturn().getResponse().getContentAsByteArray();

        assertTrue(csv.length > 3);
        assertEquals((byte) 0xEF, csv[0]);
        assertEquals((byte) 0xBB, csv[1]);
        assertEquals((byte) 0xBF, csv[2]);
        String text = new String(csv, 3, csv.length - 3, StandardCharsets.UTF_8);
        assertTrue(text.startsWith("日期,下单数,支付订单数,成交额,退款额,净成交额,客单价"));
        assertTrue(text.contains("2020-01-02,1,1,88.00,0.00,88.00,88.00"));

        byte[] xlsx = mockMvc.perform(get("/api/admin/reports/sales-summary/export")
                        .header("Authorization", bearer(admin))
                        .param("dateFrom", FROM.toString())
                        .param("dateTo", TO.toString())
                        .param("format", "xlsx"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsByteArray();

        assertEquals('P', xlsx[0]);
        assertEquals('K', xlsx[1]);
        try (Workbook workbook = WorkbookFactory.create(new ByteArrayInputStream(xlsx))) {
            Sheet sheet = workbook.getSheetAt(0);
            assertEquals("销售汇总", sheet.getSheetName());
            Row header = sheet.getRow(0);
            assertEquals("日期", header.getCell(0).getStringCellValue());
            assertEquals(7, header.getLastCellNum());
            // 表头 + 3 天
            assertEquals(3, sheet.getLastRowNum());
            Row day2 = sheet.getRow(2);
            assertEquals("2020-01-02", day2.getCell(0).getStringCellValue());
            Cell gmv = day2.getCell(3);
            assertEquals(88.00, gmv.getNumericCellValue(), 0.001);
        }
    }

    @Test
    void nonAdminCannotAccessAdminReports() throws Exception {
        String customer = customerToken("rptc" + System.nanoTime());
        mockMvc.perform(get("/api/admin/reports/sales-summary")
                        .header("Authorization", bearer(customer))
                        .param("dateFrom", FROM.toString())
                        .param("dateTo", TO.toString()))
                .andExpect(status().isForbidden());
    }

    /** JSON 里的金额可能丢尾零（190.00 → 190.0），按数值比较而不是 BigDecimal.equals */
    private void assertMoney(String expected, JsonNode value) {
        assertEquals(0, new BigDecimal(expected).compareTo(value.decimalValue()),
                () -> "金额不一致：期望 " + expected + "，实际 " + value);
    }

    private JsonNode findByMerchantId(JsonNode rows, long merchantId) {
        for (JsonNode row : rows) {
            if (row.get(0).asLong() == merchantId) {
                return row;
            }
        }
        return null;
    }
}
