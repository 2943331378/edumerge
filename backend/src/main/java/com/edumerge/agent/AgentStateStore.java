package com.edumerge.agent;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.edumerge.entity.AgentRunState;
import com.edumerge.mapper.AgentRunStateMapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.UUID;

/**
 * AgentState 持久化层 — 崩溃恢复 + 幂等保护
 */
@Slf4j
@Component
public class AgentStateStore {

    @Autowired
    private AgentRunStateMapper mapper;

    private final ObjectMapper objectMapper = new ObjectMapper();
    private static final int STALE_TIMEOUT_MINUTES = 5;

    /** 创建新 run */
    public AgentRunState create(Long userId) {
        AgentRunState rs = AgentRunState.builder()
                .userId(userId)
                .runId(UUID.randomUUID().toString())
                .currentStep("INIT")
                .status("PROCESSING")
                .build();
        mapper.insert(rs);
        return rs;
    }

    /** 检查是否已有活跃 run (幂等保护) */
    public AgentRunState findActive(Long userId) {
        AgentRunState rs = mapper.selectOne(
                new LambdaQueryWrapper<AgentRunState>()
                        .eq(AgentRunState::getUserId, userId)
                        .eq(AgentRunState::getStatus, "PROCESSING")
                        .orderByDesc(AgentRunState::getUpdatedAt)
                        .last("LIMIT 1"));
        if (rs != null && isStale(rs)) {
            log.info("检测到过期 run, 重置: userId={}, runId={}", userId, rs.getRunId());
            rs.setStatus("ERROR");
            rs.setStateJson("{\"error\":\"stale_timeout\"}");
            mapper.updateById(rs);
            return null;
        }
        return rs;
    }

    /** 持久化 AgentState 快照 */
    public void save(AgentState state) {
        AgentRunState rs = mapper.selectOne(
                new LambdaQueryWrapper<AgentRunState>()
                        .eq(AgentRunState::getUserId, state.getUserId())
                        .eq(AgentRunState::getRunId, state.getRunId()));
        if (rs == null) return;
        try {
            rs.setCurrentStep(state.getCurrentStep());
            rs.setStateJson(objectMapper.writeValueAsString(state));
            rs.setStatus(state.getError() != null ? "ERROR" : "PROCESSING");
            rs.setUpdatedAt(LocalDateTime.now());
            mapper.updateById(rs);
        } catch (Exception e) {
            log.warn("保存 AgentState 失败: runId={}", state.getRunId());
        }
    }

    /** 标记完成 */
    public void complete(AgentState state) {
        AgentRunState rs = mapper.selectOne(
                new LambdaQueryWrapper<AgentRunState>()
                        .eq(AgentRunState::getUserId, state.getUserId())
                        .eq(AgentRunState::getRunId, state.getRunId()));
        if (rs == null) return;
        rs.setCurrentStep("DONE");
        rs.setStatus(state.getError() != null ? "ERROR" : "COMPLETED");
        if (state.getError() != null) {
            rs.setStateJson("{\"error\":\"" + state.getError() + "\"}");
        }
        rs.setUpdatedAt(LocalDateTime.now());
        mapper.updateById(rs);
    }

    /** 加载最后状态 (崩溃恢复) */
    public AgentRunState loadLast(Long userId) {
        return mapper.selectOne(
                new LambdaQueryWrapper<AgentRunState>()
                        .eq(AgentRunState::getUserId, userId)
                        .orderByDesc(AgentRunState::getUpdatedAt)
                        .last("LIMIT 1"));
    }

    /** 按 runId 查询 (用于轮询) */
    public AgentRunState findByRunId(Long userId, String runId) {
        return mapper.selectOne(
                new LambdaQueryWrapper<AgentRunState>()
                        .eq(AgentRunState::getUserId, userId)
                        .eq(AgentRunState::getRunId, runId));
    }

    private boolean isStale(AgentRunState rs) {
        return rs.getUpdatedAt() != null
                && rs.getUpdatedAt().plusMinutes(STALE_TIMEOUT_MINUTES).isBefore(LocalDateTime.now());
    }
}
