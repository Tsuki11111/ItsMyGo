package com.tsuk1.itsmygo.service.cart;

import com.tsuk1.itsmygo.pojo.dto.cart.CartAddRequest;
import com.tsuk1.itsmygo.pojo.vo.cart.CartCountView;
import com.tsuk1.itsmygo.pojo.dto.cart.CartUpdateRequest;
import com.tsuk1.itsmygo.pojo.vo.cart.CartView;

public interface CartService {

    CartView list(Long userId);

    CartCountView count(Long userId);

    CartView add(Long userId, CartAddRequest request);

    CartView update(Long userId, Long itemId, CartUpdateRequest request);

    CartView remove(Long userId, Long itemId);
}
