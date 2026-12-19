package com.tsuk1.itsmygo.service;

import com.tsuk1.itsmygo.pojo.dto.CartAddRequest;
import com.tsuk1.itsmygo.pojo.vo.CartCountView;
import com.tsuk1.itsmygo.pojo.dto.CartUpdateRequest;
import com.tsuk1.itsmygo.pojo.vo.CartView;

public interface CartService {

    CartView list(Long userId);

    CartCountView count(Long userId);

    CartView add(Long userId, CartAddRequest request);

    CartView update(Long userId, Long itemId, CartUpdateRequest request);

    CartView remove(Long userId, Long itemId);
}
