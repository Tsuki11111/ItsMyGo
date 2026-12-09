package com.tsuk1.itsmygo.common.security;

/**
 * 令牌签发端口（shared kernel）。
 *
 * <p>service 层只依赖本接口，不直接使用同包的实现类。</p>
 */
public interface TokenIssuer {

    String issue(Long userId, String username, String role);
}
