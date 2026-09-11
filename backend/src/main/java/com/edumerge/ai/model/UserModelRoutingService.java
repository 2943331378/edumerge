package com.edumerge.ai.model;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.edumerge.entity.UserModelRouting;
import com.edumerge.mapper.UserModelRoutingMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 用户模型选择的读写服务。
 *
 * <p>只存用户「显式选择」——保存时先清空该用户全部记录再重写，
 * 因此「跟随默认」的任务不会留下任何行，语义比存空值更清晰。
 * <p>读取带进程内缓存：并行分批生成会连续多次解析模型，缓存可避免重复查库；
 * 用户保存时主动失效。
 */
@Slf4j
@Service
public class UserModelRoutingService {

    private final UserModelRoutingMapper routingMapper;

    /** userId -> (taskType -> modelKey)，值不可变 */
    private final Map<Long, Map<AiTaskType, String>> cache = new ConcurrentHashMap<>();

    public UserModelRoutingService(UserModelRoutingMapper routingMapper) {
        this.routingMapper = routingMapper;
    }

    /** 用户为指定任务选择的模型标识 */
    public Optional<String> findModelKey(Long userId, AiTaskType taskType) {
        if (userId == null) {
            return Optional.empty();
        }
        return Optional.ofNullable(getRouting(userId).get(taskType));
    }

    /** 用户全部选择（不可变） */
    public Map<AiTaskType, String> getRouting(Long userId) {
        if (userId == null) {
            return Map.of();
        }
        return cache.computeIfAbsent(userId, this::loadFromDb);
    }

    /**
     * 覆盖保存用户选择。传入的 map 中值为空 / null 的条目会被忽略（等价于「跟随默认」）。
     */
    @Transactional
    public void save(Long userId, Map<AiTaskType, String> routing) {
        if (userId == null) {
            return;
        }
        routingMapper.delete(new LambdaQueryWrapper<UserModelRouting>()
                .eq(UserModelRouting::getUserId, userId));

        int saved = 0;
        for (Map.Entry<AiTaskType, String> entry : routing.entrySet()) {
            String modelKey = entry.getValue();
            if (modelKey == null || modelKey.isBlank()) {
                continue;
            }
            routingMapper.insert(UserModelRouting.builder()
                    .userId(userId)
                    .taskType(entry.getKey().name())
                    .modelKey(modelKey.trim())
                    .build());
            saved++;
        }
        cache.remove(userId);
        log.info("用户 {} 的模型选择已更新，共 {} 条", userId, saved);
    }

    /** 失效缓存（管理端下架模型等场景调用） */
    public void invalidate(Long userId) {
        if (userId == null) {
            cache.clear();
        } else {
            cache.remove(userId);
        }
    }

    private Map<AiTaskType, String> loadFromDb(Long userId) {
        List<UserModelRouting> rows = routingMapper.selectList(
                new LambdaQueryWrapper<UserModelRouting>()
                        .eq(UserModelRouting::getUserId, userId));
        Map<AiTaskType, String> result = new EnumMap<>(AiTaskType.class);
        for (UserModelRouting row : rows) {
            AiTaskType taskType = AiTaskType.fromCode(row.getTaskType());
            result.put(taskType, row.getModelKey());
        }
        return Collections.unmodifiableMap(result);
    }
}
