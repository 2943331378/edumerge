package com.edumerge.agent;

import com.edumerge.entity.AgentRunState;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.function.Function;

/**
 * Agent 编排器 — enum 状态机 + 转换表
 * 每次 run() 新建实例
 */
@Slf4j
@Component
public class AgentOrchestrator {

    @Autowired
    private DiagnosticianAgent diagnostician;

    @Autowired
    private AgentStateStore stateStore;

    enum Step { INIT, DIAGNOSE, PLAN, EXECUTE, DONE, ERROR }

    private final Map<Step, Function<AgentState, Step>> transitions = Map.of(
            Step.INIT,      s -> Step.DIAGNOSE,
            Step.DIAGNOSE,  s -> s.hasWeakConcepts() ? Step.DONE : Step.DONE, // Phase 1: DIAGNOSE后直接DONE
            Step.PLAN,      s -> s.getLearningPlan() != null ? Step.EXECUTE : Step.ERROR,
            Step.EXECUTE,   s -> Step.DONE
    );

    /** Phase 1 入口: 仅 DIAGNOSE */
    public AgentState run(AgentState state) {
        AgentRunState rs = stateStore.create(state.getUserId());
        state.setRunId(rs.getRunId());

        Step current = Step.INIT;
        while (current != Step.DONE && current != Step.ERROR
                && state.getIteration() < AgentState.MAX_ITERATIONS) {
            state.incrementIteration();
            try {
                switch (current) {
                    case INIT: break;
                    case DIAGNOSE:
                        diagnostician.diagnose(state);
                        break;
                    case PLAN: break; // Phase 2
                    case EXECUTE: break; // Phase 2
                }
                stateStore.save(state);
            } catch (Exception e) {
                log.error("Agent step {} 异常: userId={}, error={}",
                        current, state.getUserId(), e.getMessage(), e);
                state.setError(e.getMessage());
                state.setCurrentStep("ERROR");
                stateStore.complete(state);
                return state;
            }
            Function<AgentState, Step> transition = transitions.getOrDefault(current, s -> Step.DONE);
            current = transition.apply(state);
        }

        stateStore.complete(state);
        return state;
    }
}
