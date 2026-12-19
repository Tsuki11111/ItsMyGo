/**
 * 通用缓存基础设施包。
 *
 * <p>只放与业务无关的通用能力（Cache-Aside 读写、序列化、TTL 抖动、互斥回源），
 * 不依赖业务 constants / properties / entity / mapper，也不包含业务缓存 key 或专用数据结构。
 * Redis key 前缀统一由 {@code common.constants.CommonConstants#redisKey} 提供；
 * 通用分布式锁在 {@code common.lock}；业务缓存在 app 模块的 {@code com.tsuk1.itsmygo.cache}。</p>
 */
package com.tsuk1.itsmygo.common.cache;
