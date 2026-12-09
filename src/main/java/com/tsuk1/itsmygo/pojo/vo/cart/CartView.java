package com.tsuk1.itsmygo.pojo.vo.cart;

import java.math.BigDecimal;
import java.util.List;

public record CartView(List<CartItemView> items, BigDecimal selectedTotal) {
}
