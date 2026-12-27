package com.iceeboot.framework.service.redis.impl;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.iceeboot.common.core.domain.PageResult;
import com.iceeboot.common.exception.IceeBootException;
import com.iceeboot.framework.dto.create.redis.CreateRedisKeyDTO;
import com.iceeboot.framework.query.redis.RedisQuery;
import com.iceeboot.framework.service.redis.RedisService;
import com.iceeboot.framework.vo.redis.RedisKeyVO;
import lombok.RequiredArgsConstructor;
import org.springframework.data.redis.connection.DataType;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.ScanOptions;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/**
 * Redis管理服务实现类
 * 
 * @author CodeIcee
 * @date 2025-08-11
 */
@Service
@RequiredArgsConstructor
public class RedisServiceImpl implements RedisService {

    private static final int MAX_ITEMS = 100;
    private static final int MAX_BYTES = 16384;
    private final RedisTemplate<String, Object> redisTemplate;

    @Override
    public PageResult<RedisKeyVO> getRedisKeys(RedisQuery query) {
        int page = query.getPageNum() == null ? 1 : Math.max(1, query.getPageNum());
        int size = query.getPageSize() == null ? 10 : Math.clamp(query.getPageSize(), 1, MAX_ITEMS);
        long offset = (long) (page - 1) * size;
        var options = ScanOptions.scanOptions().count(256);
        if (StringUtils.hasText(query.getType())) {
            if (!List.of("string", "hash", "list", "set", "zset", "stream").contains(query.getType()))
                return PageResult.of(List.of(), 0L, (long) page, (long) size);
            options.type(query.getType());
        }
        // 保留页码与总数契约。SCAN 不是一致性快照，只保存当前页，关键字按字面匹配。
        var keys = new LinkedHashSet<String>();
        long total = 0;
        try (var cursor = redisTemplate.scan(options.build())) {
            while (cursor.hasNext()) {
                String key = cursor.next();
                if (StringUtils.hasText(query.getKey()) && !key.contains(query.getKey())) continue;
                if (total++ >= offset && keys.size() < size) keys.add(key);
            }
        }
        return PageResult.of(readKeys(List.copyOf(keys)), total, (long) page, (long) size);
    }

    @Override
    public void deleteRedisKey(String key) {
        redisTemplate.delete(key);
    }

    @Override
    public void deleteRedisKeys(List<String> keys) {
        if (keys != null && !keys.isEmpty()) {
            redisTemplate.delete(keys);
        }
    }

    @Override
    public void createRedisKey(CreateRedisKeyDTO createDTO) {
        String key = createDTO.getKey();
        String type = createDTO.getType().toLowerCase();
        Object value = createDTO.getValue();
        Long ttl = createDTO.getTtl();
        
        try {
            // 根据类型存储值
            switch (type) {
                case "string":
                    redisTemplate.opsForValue().set(key, value);
                    break;
                case "hash":
                    if (value instanceof Map) {
                        redisTemplate.opsForHash().putAll(key, (Map<String, Object>) value);
                    } else {
                        throw new IceeBootException("Hash类型的值必须是Map对象");
                    }
                    break;
                case "list":
                    if (value instanceof List) {
                        redisTemplate.delete(key); // 先清空
                        ((List<?>) value).forEach(item -> redisTemplate.opsForList().rightPush(key, item));
                    } else {
                        throw new IceeBootException("List类型的值必须是List对象");
                    }
                    break;
                case "set":
                    if (value instanceof List) {
                        redisTemplate.delete(key); // 先清空
                        ((List<?>) value).forEach(item -> redisTemplate.opsForSet().add(key, item));
                    } else {
                        throw new IceeBootException("Set类型的值必须是List对象");
                    }
                    break;
                case "zset":
                    if (value instanceof List) {
                        redisTemplate.delete(key); // 先清空
                        ObjectMapper mapper = new ObjectMapper();
                        List<Map<String, Object>> zsetList = mapper.convertValue(value, new TypeReference<List<Map<String, Object>>>() {});
                        for (Map<String, Object> item : zsetList) {
                            Double score = ((Number) item.get("score")).doubleValue();
                            String member = (String) item.get("member");
                            redisTemplate.opsForZSet().add(key, member, score);
                        }
                    } else {
                        throw new IceeBootException("ZSet类型的值必须是包含score和member的List对象");
                    }
                    break;
                default:
                    redisTemplate.opsForValue().set(key, value);
                    break;
            }
            
            // 设置过期时间
            if (ttl != null && ttl > 0) {
                redisTemplate.expire(key, ttl, TimeUnit.SECONDS);
            }
        } catch (Exception e) {
            throw new IceeBootException("创建Redis键失败");
        }
    }

    @Override
    public RedisKeyVO getRedisKeyDetail(String key) {
        var rows = readKeys(List.of(key));
        return rows.isEmpty() ? null : rows.getFirst();
    }

    private List<RedisKeyVO> readKeys(List<String> keys) {
        if (keys.isEmpty()) return List.of();
        var metadata = redisTemplate.executePipelined((RedisCallback<Object>) connection -> {
            for (String key : keys) {
                byte[] raw = redisTemplate.getStringSerializer().serialize(key);
                connection.keyCommands().type(raw);
                connection.keyCommands().ttl(raw);
            }
            return null;
        });
        var rows = new ArrayList<RedisKeyVO>(keys.size());
        for (int i = 0; i < keys.size(); i++) {
            var type = (DataType) metadata.get(i * 2);
            var ttl = (Long) metadata.get(i * 2 + 1);
            if (type == DataType.NONE || ttl == null || ttl == -2) continue;
            var row = new RedisKeyVO();
            row.setKey(keys.get(i));
            row.setType(type.code());
            row.setTtl(ttl);
            try {
                Object value = preview(row, type);
                row.setValue(value);
                if (row.getSize() == null) {
                    row.setSize(String.valueOf(String.valueOf(value).getBytes(StandardCharsets.UTF_8).length));
                }
            } catch (RuntimeException changed) {
                row.setValue("无法预览");
                row.setSize("0");
            }
            rows.add(row);
        }
        return rows;
    }

    private Object preview(RedisKeyVO row, DataType type) {
        String key = row.getKey();
        var scan = ScanOptions.scanOptions().count(MAX_ITEMS).build();
        return switch (type) {
            case STRING -> {
                Long bytes = redisTemplate.opsForValue().size(key);
                row.setSize(String.valueOf(bytes));
                row.setTruncated(bytes != null && bytes > MAX_BYTES);
                String raw = redisTemplate.opsForValue().get(key, 0, MAX_BYTES - 1);
                if (row.isTruncated() || raw == null) yield raw;
                // 只解析普通 JSON，管理页面无需实例化业务类型。
                try {
                    yield PREVIEW_JSON.readValue(raw, Object.class);
                } catch (com.fasterxml.jackson.core.JsonProcessingException ignored) {
                    yield raw;
                }
            }
            case HASH -> {
                var entries = new LinkedHashMap<>();
                try (var cursor = redisTemplate.opsForHash().scan(key, scan)) {
                    while (entries.size() < MAX_ITEMS && cursor.hasNext()) {
                        var entry = cursor.next();
                        entries.put(entry.getKey(), entry.getValue());
                    }
                    row.setTruncated(cursor.hasNext());
                }
                yield entries;
            }
            case SET -> {
                var entries = new LinkedHashSet<>();
                try (var cursor = redisTemplate.opsForSet().scan(key, scan)) {
                    while (entries.size() < MAX_ITEMS && cursor.hasNext()) entries.add(cursor.next());
                    row.setTruncated(cursor.hasNext());
                }
                yield entries;
            }
            case LIST -> limited(row, redisTemplate.opsForList().range(key, 0, MAX_ITEMS));
            case ZSET -> limited(row, redisTemplate.opsForZSet().rangeWithScores(key, 0, MAX_ITEMS));
            default -> "暂不支持预览";
        };
    }

    private static final ObjectMapper PREVIEW_JSON = new ObjectMapper();

    private List<?> limited(RedisKeyVO row, java.util.Collection<?> values) {
        if (values == null) return List.of();
        row.setTruncated(values.size() > MAX_ITEMS);
        return values.stream().limit(MAX_ITEMS).toList();
    }
}
