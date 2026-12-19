/**
 * 业务缓存组件包。
 *
 * <p>按业务域封装具体的缓存 key、TTL、Redis 数据结构 / Lua、失效策略与降级逻辑，
 * 可依赖业务 constants / properties / entity / mapper；通用 Cache-Aside 读写复用
 * {@code common.cache.RedisCacheHelper}，通用分布式锁复用 {@code common.lock.RedisLock}。
 * 业务服务通过本包组件访问缓存，不直接拼业务缓存 key 或调用通用缓存实现。</p>
 */
package com.tsuk1.itsmygo.cache;
