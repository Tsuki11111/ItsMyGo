package com.tsuk1.itsmygo.service.rbac.impl;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.tsuk1.itsmygo.common.rbac.RbacProperties;
import com.tsuk1.itsmygo.pojo.entity.admin.AdminUserRole;
import com.tsuk1.itsmygo.pojo.entity.rbac.Permission;
import com.tsuk1.itsmygo.pojo.entity.rbac.Role;
import com.tsuk1.itsmygo.pojo.entity.rbac.RolePermission;
import com.tsuk1.itsmygo.mapper.rbac.AdminUserRoleMapper;
import com.tsuk1.itsmygo.mapper.rbac.PermissionMapper;
import com.tsuk1.itsmygo.mapper.rbac.RoleMapper;
import com.tsuk1.itsmygo.mapper.rbac.RolePermissionMapper;
import com.tsuk1.itsmygo.service.rbac.RbacService;
import com.tsuk1.itsmygo.common.constants.SecurityConstants;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/** RBAC 实现：权限码来自 DB，Redis 缓存 60s；关闭开关时管理员拥有全部权限码。 */
@Service
public class RbacServiceImpl implements RbacService {

    private final AdminUserRoleMapper adminUserRoleMapper;
    private final RoleMapper roleMapper;
    private final RolePermissionMapper rolePermissionMapper;
    private final PermissionMapper permissionMapper;
    private final StringRedisTemplate redisTemplate;
    private final RbacProperties properties;

    public RbacServiceImpl(AdminUserRoleMapper adminUserRoleMapper,
                           RoleMapper roleMapper,
                           RolePermissionMapper rolePermissionMapper,
                           PermissionMapper permissionMapper,
                           StringRedisTemplate redisTemplate,
                           RbacProperties properties) {
        this.adminUserRoleMapper = adminUserRoleMapper;
        this.roleMapper = roleMapper;
        this.rolePermissionMapper = rolePermissionMapper;
        this.permissionMapper = permissionMapper;
        this.redisTemplate = redisTemplate;
        this.properties = properties;
    }

    @Override
    public boolean enabled() {
        return properties.isEnabled();
    }

    @Override
    public Set<String> permissionCodes(Long adminUserId) {
        if (adminUserId == null) {
            return Set.of();
        }
        if (!properties.isEnabled()) {
            return allCodes();
        }
        String cached = redisTemplate.opsForValue().get(SecurityConstants.RBAC_PERM_PREFIX + adminUserId);
        if (cached != null) {
            return split(cached);
        }
        Set<String> codes = computePermissionCodes(adminUserId);
        redisTemplate.opsForValue().set(SecurityConstants.RBAC_PERM_PREFIX + adminUserId, String.join(",", codes), SecurityConstants.RBAC_TTL);
        return codes;
    }

    @Override
    public List<String> roleCodes(Long adminUserId) {
        if (adminUserId == null) {
            return List.of();
        }
        String cached = redisTemplate.opsForValue().get(SecurityConstants.RBAC_ROLE_PREFIX + adminUserId);
        if (cached != null) {
            return cached.isEmpty() ? List.of() : Arrays.asList(cached.split(","));
        }
        List<Long> roleIds = roleIds(adminUserId);
        List<String> codes = roleIds.isEmpty() ? List.of()
                : roleMapper.selectBatchIds(roleIds).stream().map(Role::getCode).toList();
        redisTemplate.opsForValue().set(SecurityConstants.RBAC_ROLE_PREFIX + adminUserId, String.join(",", codes), SecurityConstants.RBAC_TTL);
        return codes;
    }

    @Override
    public void evict(Long adminUserId) {
        if (adminUserId == null) {
            return;
        }
        redisTemplate.delete(SecurityConstants.RBAC_PERM_PREFIX + adminUserId);
        redisTemplate.delete(SecurityConstants.RBAC_ROLE_PREFIX + adminUserId);
    }

    private Set<String> computePermissionCodes(Long adminUserId) {
        List<Long> roleIds = roleIds(adminUserId);
        // 历史管理员（V36 之前创建、没有角色行）按 SUPER_ADMIN 处理，避免升级后失联
        if (roleIds.isEmpty()) {
            return allCodes();
        }
        List<Role> roles = roleMapper.selectBatchIds(roleIds);
        if (roles.stream().anyMatch(r -> "SUPER_ADMIN".equals(r.getCode()))) {
            return allCodes();
        }
        List<RolePermission> links = rolePermissionMapper.selectList(
                Wrappers.<RolePermission>lambdaQuery().in(RolePermission::getRoleId, roleIds));
        Set<Long> permissionIds = links.stream().map(RolePermission::getPermissionId)
                .filter(Objects::nonNull).collect(Collectors.toCollection(LinkedHashSet::new));
        if (permissionIds.isEmpty()) {
            return Set.of();
        }
        return permissionMapper.selectBatchIds(permissionIds).stream()
                .map(Permission::getCode).collect(Collectors.toCollection(LinkedHashSet::new));
    }

    private List<Long> roleIds(Long adminUserId) {
        return adminUserRoleMapper.selectList(Wrappers.<AdminUserRole>lambdaQuery()
                        .eq(AdminUserRole::getUserId, adminUserId))
                .stream().map(AdminUserRole::getRoleId).toList();
    }

    private Set<String> allCodes() {
        String cached = redisTemplate.opsForValue().get(SecurityConstants.RBAC_ALL_KEY);
        if (cached != null) {
            return split(cached);
        }
        Set<String> codes = permissionMapper.selectList(null).stream()
                .map(Permission::getCode).collect(Collectors.toCollection(LinkedHashSet::new));
        redisTemplate.opsForValue().set(SecurityConstants.RBAC_ALL_KEY, String.join(",", codes), Duration.ofMinutes(5));
        return codes;
    }

    private Set<String> split(String value) {
        if (value == null || value.isBlank()) {
            return Set.of();
        }
        return Arrays.stream(value.split(",")).filter(s -> !s.isBlank())
                .collect(Collectors.toCollection(LinkedHashSet::new));
    }
}
