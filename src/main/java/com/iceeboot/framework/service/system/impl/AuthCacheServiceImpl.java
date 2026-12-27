/**
 * 认证缓存服务实现类
 *
 * @author CodeIcee
 * @date 2025-08-13
 */
package com.iceeboot.framework.service.system.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.iceeboot.common.constant.CacheConstants;
import com.iceeboot.common.constant.SystemConstants;
import com.iceeboot.common.exception.AuthServiceUnavailableException;
import com.iceeboot.framework.entity.system.*;
import com.iceeboot.framework.mapper.system.*;
import com.iceeboot.framework.service.system.IAuthCacheService;
import lombok.RequiredArgsConstructor;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.ScanOptions;
import org.springframework.stereotype.Service;
import org.springframework.util.AntPathMatcher;
import org.springframework.util.StringUtils;

import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

/**
 * 认证缓存服务实现类
 *
 * @author CodeIcee
 * @date 2025-08-13
 */
@Service
@RequiredArgsConstructor
public class AuthCacheServiceImpl implements IAuthCacheService {

    private static final String SUPER_ADMIN_ROLE_CODE = "superAdmin";

    private final RedisTemplate<String, Object> redisTemplate;

    private final SysMenuMapper menuMapper;

    private final SysPermissionMapper permissionMapper;

    private final SysRoleMapper roleMapper;

    private final SysUserRoleMapper userRoleMapper;

    private final SysRoleMenuMapper roleMenuMapper;

    private final SysRolePermissionMapper rolePermissionMapper;


    @Override
    public List<Map<String, Object>> getUserMenus(Long userId) {
        if (userId == null) return List.of();
        try {
            return buildMenuTree(menuMapper.selectAuthorizedByUserId(userId, SUPER_ADMIN_ROLE_CODE));
        } catch (Exception exception) {
            throw new AuthServiceUnavailableException(exception);
        }
    }

    @Override
    public List<Map<String, Object>> getUserPermissions(Long userId) {
        if (userId == null) return List.of();
        try {
            // 角色、资源状态和关联在同一条 SQL 中读取，不从旧角色缓存恢复已撤销的权限。
            return permissionMapper.selectAuthorizedByUserId(userId, SUPER_ADMIN_ROLE_CODE)
                    .stream().map(this::convertPermissionToMap).toList();
        } catch (Exception exception) {
            throw new AuthServiceUnavailableException(exception);
        }
    }

    @Override
    public boolean hasUserPermissions(Long userId, List<String> codes, boolean requireAll) {
        if (userId == null || codes == null) return false;
        List<String> required = codes.stream().filter(StringUtils::hasText).distinct().toList();
        if (required.isEmpty()) return false;
        try {
            // MySQL 常用排序规则忽略大小写和末尾空格；Java 精确比较保持权限码语义一致。
            Set<String> granted = new HashSet<>(
                    permissionMapper.selectAuthorizedCodes(userId, required, SUPER_ADMIN_ROLE_CODE));
            return requireAll ? granted.containsAll(required) : required.stream().anyMatch(granted::contains);
        } catch (Exception exception) {
            throw new AuthServiceUnavailableException(exception);
        }
    }

    @Override
    @SuppressWarnings("unchecked")
    public List<Map<String, Object>> getUserRoles(Long userId) {
        String key = CacheConstants.Auth.USER_ROLES_KEY + userId;
        List<Map<String, Object>> roles = (List<Map<String, Object>>) redisTemplate.opsForValue().get(key);

        if (roles == null) {
            roles = loadUserRolesFromDB(userId);
            redisTemplate.opsForValue().set(key, roles, CacheConstants.Auth.CACHE_EXPIRE_TIME, TimeUnit.MINUTES);
        }

        return roles;
    }

    @Override
    @SuppressWarnings("unchecked")
    public List<Map<String, Object>> getAllMenus() {
        List<Map<String, Object>> menus = (List<Map<String, Object>>) redisTemplate.opsForValue().get(CacheConstants.Auth.ALL_MENUS_KEY);

        if (menus == null) {
            menus = loadAllMenusFromDB();
            redisTemplate.opsForValue().set(CacheConstants.Auth.ALL_MENUS_KEY, menus, CacheConstants.Auth.CACHE_EXPIRE_TIME, TimeUnit.MINUTES);
        }

        return menus;
    }

    @Override
    @SuppressWarnings("unchecked")
    public List<Map<String, Object>> getAllPermissions() {
        List<Map<String, Object>> permissions = (List<Map<String, Object>>) redisTemplate.opsForValue().get(CacheConstants.Auth.ALL_PERMISSIONS_KEY);

        if (permissions == null) {
            permissions = loadAllPermissionsFromDB();
            redisTemplate.opsForValue().set(CacheConstants.Auth.ALL_PERMISSIONS_KEY, permissions, CacheConstants.Auth.CACHE_EXPIRE_TIME, TimeUnit.MINUTES);
        }

        return permissions;
    }

    /**
     * 获取所有角色列表（从缓存或数据库）
     *
     * @return 所有角色列表
     */
    @SuppressWarnings("unchecked")
    public List<RoleDO> getAllRoles() {
        List<RoleDO> roles = (List<RoleDO>) redisTemplate.opsForValue().get(CacheConstants.Auth.ALL_ROLES_KEY);

        if (roles == null) {
            roles = loadAllRolesFromDB();
            redisTemplate.opsForValue().set(CacheConstants.Auth.ALL_ROLES_KEY, roles, CacheConstants.Auth.CACHE_EXPIRE_TIME, TimeUnit.MINUTES);
        }

        return roles != null ? roles : new ArrayList<>();
    }

    /**
     * 获取所有用户角色关系（从缓存或数据库）
     *
     * @return 所有用户角色关系
     */
    @SuppressWarnings("unchecked")
    public List<UserRoleDO> getAllUserRoles() {
        List<UserRoleDO> userRoles = (List<UserRoleDO>) redisTemplate.opsForValue().get(CacheConstants.Auth.ALL_USER_ROLES_KEY);

        if (userRoles == null) {
            userRoles = loadAllUserRolesFromDB();
            redisTemplate.opsForValue().set(CacheConstants.Auth.ALL_USER_ROLES_KEY, userRoles);
        }

        return userRoles != null ? userRoles : new ArrayList<>();
    }

    /**
     * 获取所有角色菜单关系（从缓存或数据库）
     *
     * @return 所有角色菜单关系
     */
    @SuppressWarnings("unchecked")
    public List<RoleMenuDO> getAllRoleMenus() {
        List<RoleMenuDO> roleMenus = (List<RoleMenuDO>) redisTemplate.opsForValue().get(CacheConstants.Auth.ALL_ROLE_MENUS_KEY);

        if (roleMenus == null) {
            roleMenus = loadAllRoleMenusFromDB();
            redisTemplate.opsForValue().set(CacheConstants.Auth.ALL_ROLE_MENUS_KEY, roleMenus);
        }

        return roleMenus != null ? roleMenus : new ArrayList<>();
    }

    /**
     * 获取所有角色权限关系（从缓存或数据库）
     *
     * @return 所有角色权限关系
     */
    @SuppressWarnings("unchecked")
    public List<RolePermissionDO> getAllRolePermissions() {
        List<RolePermissionDO> rolePermissions = (List<RolePermissionDO>) redisTemplate.opsForValue().get(CacheConstants.Auth.ALL_ROLE_PERMISSIONS_KEY);

        if (rolePermissions == null) {
            rolePermissions = loadAllRolePermissionsFromDB();
            redisTemplate.opsForValue().set(CacheConstants.Auth.ALL_ROLE_PERMISSIONS_KEY, rolePermissions);
        }

        return rolePermissions != null ? rolePermissions : new ArrayList<>();
    }

    @Override
    public void clearUserCache(Long userId) {
        redisTemplate.delete(CacheConstants.Auth.USER_MENUS_KEY + userId);
        redisTemplate.delete(CacheConstants.Auth.USER_PERMISSIONS_KEY + userId);
        redisTemplate.delete(CacheConstants.Auth.USER_ROLES_KEY + userId);
    }

    @Override
    public void clearAllCache() {
        redisTemplate.delete(List.of(CacheConstants.Auth.ALL_MENUS_KEY, CacheConstants.Auth.ALL_PERMISSIONS_KEY,
                CacheConstants.Auth.ALL_ROLES_KEY, CacheConstants.Auth.ALL_USER_ROLES_KEY,
                CacheConstants.Auth.ALL_ROLE_MENUS_KEY, CacheConstants.Auth.ALL_ROLE_PERMISSIONS_KEY));

        var prefixes = List.of(CacheConstants.Auth.USER_MENUS_KEY, CacheConstants.Auth.USER_PERMISSIONS_KEY,
                CacheConstants.Auth.USER_ROLES_KEY);
        var batch = new ArrayList<String>(256);
        try (var keys = redisTemplate.scan(ScanOptions.scanOptions().match("auth:user:*").count(256).build())) {
            while (keys.hasNext()) {
                String key = keys.next();
                if (prefixes.stream().noneMatch(key::startsWith)) continue;
                batch.add(key);
                if (batch.size() == 256) {
                    redisTemplate.delete(batch);
                    batch.clear();
                }
            }
        }
        if (!batch.isEmpty()) redisTemplate.delete(batch);
    }

    @Override
    public void refreshUserCache(Long userId) {
        clearUserCache(userId);
        getUserMenus(userId);
        getUserPermissions(userId);
        getUserRoles(userId);
    }

    /**
     * 从数据库加载用户角色（优化版本，使用缓存数据）
     */
    private List<Map<String, Object>> loadUserRolesFromDB(Long userId) {
        if (userId == null) {
            return new ArrayList<>();
        }

        List<Long> roleIds = getUserRoleIds(userId);
        if (roleIds == null || roleIds.isEmpty()) {
            return new ArrayList<>();
        }

        // 从缓存的全量角色中过滤出用户角色
        List<RoleDO> allRoles = getAllRoles();
        if (allRoles == null || allRoles.isEmpty()) {
            return new ArrayList<>();
        }

        return allRoles.stream()
                .filter(role -> role != null && role.getId() != null && roleIds.contains(role.getId()))
                .map(this::convertRoleToMap)
                .collect(Collectors.toList());
    }

    /**
     * 从数据库加载所有菜单
     */
    private List<Map<String, Object>> loadAllMenusFromDB() {
        List<MenuDO> menus = menuMapper.selectList(new LambdaQueryWrapper<MenuDO>()
                .eq(MenuDO::getDelFlag, SystemConstants.DeleteFlag.NOT_DELETED)
                .orderByAsc(MenuDO::getSort));
        return buildMenuTree(menus);
    }

    /**
     * 从数据库加载所有权限
     */
    private List<Map<String, Object>> loadAllPermissionsFromDB() {
        List<PermissionDO> permissions = permissionMapper.selectList(new LambdaQueryWrapper<PermissionDO>()
                .eq(PermissionDO::getDelFlag, SystemConstants.DeleteFlag.NOT_DELETED));
        return permissions.stream().map(this::convertPermissionToMap).collect(Collectors.toList());
    }

    /**
     * 从数据库加载所有角色
     */
    private List<RoleDO> loadAllRolesFromDB() {
        return roleMapper.selectList(new LambdaQueryWrapper<RoleDO>()
                .eq(RoleDO::getDelFlag, SystemConstants.DeleteFlag.NOT_DELETED));
    }

    /**
     * 从数据库加载所有用户角色关系
     */
    private List<UserRoleDO> loadAllUserRolesFromDB() {
        return userRoleMapper.selectList(new LambdaQueryWrapper<UserRoleDO>()
                .eq(UserRoleDO::getDelFlag, SystemConstants.DeleteFlag.NOT_DELETED));
    }

    /**
     * 从数据库加载所有角色菜单关系
     */
    private List<RoleMenuDO> loadAllRoleMenusFromDB() {
        return roleMenuMapper.selectList(new LambdaQueryWrapper<RoleMenuDO>()
                .eq(RoleMenuDO::getDelFlag, SystemConstants.DeleteFlag.NOT_DELETED));
    }

    /**
     * 从数据库加载所有角色权限关系
     */
    private List<RolePermissionDO> loadAllRolePermissionsFromDB() {
        return rolePermissionMapper.selectList(new LambdaQueryWrapper<RolePermissionDO>()
                .eq(RolePermissionDO::getDelFlag, SystemConstants.DeleteFlag.NOT_DELETED));
    }

    /**
     * 获取用户角色ID列表（从缓存中过滤）
     */
    private List<Long> getUserRoleIds(Long userId) {
        if (userId == null) {
            return new ArrayList<>();
        }

        List<UserRoleDO> allUserRoles = getAllUserRoles();
        if (allUserRoles == null || allUserRoles.isEmpty()) {
            return new ArrayList<>();
        }

        return allUserRoles.stream()
                .filter(userRole -> userRole != null && userId.equals(userRole.getUserId()))
                .map(UserRoleDO::getRoleId)
                .filter(roleId -> roleId != null)
                .collect(Collectors.toList());
    }

    /**
     * 构建菜单树
     */
    private List<Map<String, Object>> buildMenuTree(List<MenuDO> menus) {
        List<Map<String, Object>> menuMaps = menus.stream()
                .map(this::convertMenuToMap)
                .collect(Collectors.toList());

        // 构建树形结构
        Map<Long, Map<String, Object>> menuMap = new HashMap<>();
        List<Map<String, Object>> rootMenus = new ArrayList<>();

        for (Map<String, Object> menu : menuMaps) {
            Long id = (Long) menu.get("id");
            menuMap.put(id, menu);

            Long parentId = (Long) menu.get("parentId");
            if (parentId == null || parentId == 0) {
                rootMenus.add(menu);
            }
        }

        for (Map<String, Object> menu : menuMaps) {
            Long parentId = (Long) menu.get("parentId");
            if (parentId != null && parentId != 0) {
                Map<String, Object> parent = menuMap.get(parentId);
                if (parent != null) {
                    @SuppressWarnings("unchecked")
                    List<Map<String, Object>> children = (List<Map<String, Object>>) parent.get("children");
                    if (children == null) {
                        children = new ArrayList<>();
                        parent.put("children", children);
                    }
                    children.add(menu);
                }
            }
        }

        return rootMenus;
    }

    /**
     * 转换菜单为Map
     */
    private Map<String, Object> convertMenuToMap(MenuDO menu) {
        Map<String, Object> map = new HashMap<>();
        map.put("id", menu.getId());
        map.put("title", menu.getTitle());
        map.put("name", menu.getName());
        map.put("path", menu.getPath());
        map.put("component", menu.getComponent());
        map.put("icon", menu.getIcon());
        map.put("parentId", menu.getParentId());
        map.put("type", menu.getType());
        map.put("sort", menu.getSort());
        map.put("link", menu.getLink());
        map.put("requiresAuth", menu.getRequiresAuth());

        // 处理permissions字段，将逗号分隔的字符串转换为字符串数组
        String permissionsStr = menu.getPermissions();
        if (permissionsStr != null && !permissionsStr.trim().isEmpty()) {
            String[] permissionsArray = permissionsStr.split(",");
            List<String> permissionsList = Arrays.stream(permissionsArray)
                    .map(String::trim)
                    .filter(s -> !s.isEmpty())
                    .collect(Collectors.toList());
            map.put("permissions", permissionsList);
        } else {
            map.put("permissions", new ArrayList<>());
        }

        return map;
    }

    /**
     * 转换权限为Map
     */
    private Map<String, Object> convertPermissionToMap(PermissionDO permission) {
        Map<String, Object> map = new HashMap<>();
        map.put("id", permission.getId().toString());
        map.put("name", permission.getName());
        map.put("code", permission.getCode());
        map.put("type", permission.getType());
        map.put("parentId", permission.getParentId());
        map.put("path", permission.getPath());
        map.put("description", permission.getDescription());
        map.put("status", permission.getStatus());
        map.put("createTime", permission.getCreateTime() != null ? permission.getCreateTime().toString() : null);
        map.put("updateTime", permission.getUpdateTime() != null ? permission.getUpdateTime().toString() : null);
        return map;
    }

    /**
     * 转换角色为Map
     */
    private Map<String, Object> convertRoleToMap(RoleDO role) {
        Map<String, Object> map = new HashMap<>();
        map.put("id", role.getId());
        map.put("name", role.getName());
        map.put("code", role.getCode());
        map.put("description", role.getDescription());
        map.put("status", role.getStatus());
        map.put("sort", role.getSort());
        return map;
    }

    private static final AntPathMatcher URL_MATCHER = new AntPathMatcher();
    private static final Set<String> HTTP_METHODS =
            Set.of("GET", "POST", "PUT", "PATCH", "DELETE", "HEAD", "OPTIONS", "TRACE", "*");

    @Override
    public List<String> getUrlPermissions(String url) {
        return matchUrlPermissions(url, null);
    }

    @Override
    public List<String> getUrlPermissions(String url, String method) {
        if (!StringUtils.hasText(method)) return List.of();
        return matchUrlPermissions(url, method.toUpperCase(Locale.ROOT));
    }

    private List<String> matchUrlPermissions(String url, String method) {
        if (!StringUtils.hasText(url)) return List.of();
        Map<String, List<String>> mappings = getAllUrlPermissions();
        Comparator<String> paths = URL_MATCHER.getPatternComparator(url);
        List<Map.Entry<String, List<String>>> matches = mappings.entrySet().stream()
                .filter(entry -> method == null || routeMethod(entry.getKey()).equals(method)
                        || routeMethod(entry.getKey()).equals("*"))
                .filter(entry -> URL_MATCHER.match(routePath(entry.getKey()), url))
                .sorted((left, right) -> {
                    int comparison = paths.compare(routePath(left.getKey()), routePath(right.getKey()));
                    if (comparison != 0) return comparison;
                    if (method != null) {
                        comparison = Boolean.compare(routeMethod(left.getKey()).equals("*"), routeMethod(right.getKey()).equals("*"));
                        if (comparison != 0) return comparison;
                    }
                    return left.getKey().compareTo(right.getKey());
                }).toList();
        if (matches.isEmpty()) return List.of();
        if (method != null) {
            List<String> permissions = matches.getFirst().getValue();
            return permissions == null ? List.of() : List.copyOf(permissions);
        }
        // 无方法参数的旧调用仅用于查询，不参与拦截器授权。
        String selectedPath = routePath(matches.getFirst().getKey());
        return matches.stream().filter(entry -> routePath(entry.getKey()).equals(selectedPath))
                .map(Map.Entry::getValue).filter(Objects::nonNull).flatMap(List::stream)
                .filter(StringUtils::hasText).distinct().toList();
    }

    private static String routeMethod(String key) {
        return key.substring(0, key.indexOf(' '));
    }

    private static String routePath(String key) {
        return key.substring(key.indexOf(' ') + 1);
    }

    private static boolean isMethodAwareKey(String key) {
        if (key == null) return false;
        int separator = key.indexOf(' ');
        return separator > 0 && HTTP_METHODS.contains(key.substring(0, separator))
                && key.substring(separator + 1).startsWith("/");
    }

    @Override
    public void setUrlPermissions(String url, List<String> permissions) {
        if (!StringUtils.hasText(url)) return;
        Map<String, List<String>> mappings = new HashMap<>(getAllUrlPermissions());
        // 保留旧设置接口的“所有 HTTP 方法”语义，方法专属配置由权限表维护。
        String key = "* " + url;
        mappings.keySet().removeIf(route -> routePath(route).equals(url));
        if (permissions == null || permissions.isEmpty()) mappings.remove(key);
        else mappings.put(key, List.copyOf(permissions));
        redisTemplate.opsForValue().set(CacheConstants.Auth.URL_PERMISSION_MAPPING_KEY, mappings);
    }

    @Override
    @SuppressWarnings("unchecked")
    public Map<String, List<String>> getAllUrlPermissions() {
        Map<String, List<String>> mappings = (Map<String, List<String>>) redisTemplate.opsForValue()
                .get(CacheConstants.Auth.URL_PERMISSION_MAPPING_KEY);
        // 旧缓存只按 URL 存储，不能直接参与新的方法级授权。
        if (mappings == null || mappings.keySet().stream().anyMatch(key -> !isMethodAwareKey(key))) {
            mappings = loadUrlPermissionsFromDB();
            redisTemplate.opsForValue().set(CacheConstants.Auth.URL_PERMISSION_MAPPING_KEY, mappings);
        }
        return mappings;
    }

    @Override
    public void clearUrlPermissionCache() {
        redisTemplate.delete(CacheConstants.Auth.URL_PERMISSION_MAPPING_KEY);
    }

    private Map<String, List<String>> loadUrlPermissionsFromDB() {
        Map<String, List<String>> mappings = new HashMap<>();
        try {
            List<PermissionDO> permissions = permissionMapper.selectList(new LambdaQueryWrapper<PermissionDO>()
                    .eq(PermissionDO::getDelFlag, SystemConstants.DeleteFlag.NOT_DELETED)
                    .eq(PermissionDO::getStatus, SystemConstants.Status.ACTIVE)
                    .eq(PermissionDO::getType, "api")
                    .isNotNull(PermissionDO::getPath).ne(PermissionDO::getPath, ""));
            for (PermissionDO permission : permissions) {
                String path = permission.getPath();
                String code = permission.getCode();
                if (!StringUtils.hasText(path) || !StringUtils.hasText(code)) continue;
                String methods = StringUtils.hasText(permission.getMethod()) ? permission.getMethod().trim().toUpperCase(Locale.ROOT) : "*";
                for (String method : methods.split("[,\\s]+")) {
                    if (!HTTP_METHODS.contains(method)) continue;
                    List<String> codes = mappings.computeIfAbsent(method + " " + path, key -> new ArrayList<>());
                    if (!codes.contains(code)) codes.add(code);
                }
            }
        } catch (Exception e) {
            throw new AuthServiceUnavailableException(e);
        }
        return mappings;
    }
}
