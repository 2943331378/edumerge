package com.edumerge.quota;

import com.edumerge.entity.UsageEvent;
import com.edumerge.mapper.UsageEventMapper;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 成本计量器（「电表」）。
 *
 * <p>全站所有模型调用都会经过 {@code AiGeneratorBase.chatContent/chatJson}，
 * 在那里拿到 {@code ChatResponse.metadata().tokenUsage()} 后投递到本类的有界队列，
 * 由单线程异步落库。这是成本看板的唯一数据源。
 *
 * <p><b>为什么异步 + 有界</b>：生成请求本身耗时数秒，但埋点绝不能因为数据库抖动
 * 反过来拖慢或阻塞生成；队列满了丢弃并计数告警，宁可少记一条也不能拖垮主链路。
 * 成本是"事后核算"数据，允许极小概率丢失（丢弃量会打日志，可观测）。
 */
@Slf4j
@Component
public class UsageMeter {

    private static final int QUEUE_CAPACITY = 5000;
    private static final int BATCH_SIZE = 64;
    private static final long POLL_TIMEOUT_MS = 200L;
    private static final String COST_KEY = "quota:cost:";

    private final UsageEventMapper usageEventMapper;
    private final StringRedisTemplate redisTemplate;

    private final BlockingQueue<UsageEvent> queue = new ArrayBlockingQueue<>(QUEUE_CAPACITY);
    private final AtomicLong dropped = new AtomicLong();
    private final AtomicLong written = new AtomicLong();

    private volatile boolean running = true;
    private Thread worker;

    /**
     * 单价（微元 / token）。默认值等价于「输入 ¥2/百万 token、输出 ¥8/百万 token」。
     * 换算：¥2/M = 2_000_000 微元 / 1_000_000 token = 2 微元/token。
     */
    @Value("${app.ai.pricing.input-micros-per-token:2}")
    private int inputMicrosPerToken;

    @Value("${app.ai.pricing.output-micros-per-token:8}")
    private int outputMicrosPerToken;

    public UsageMeter(UsageEventMapper usageEventMapper, StringRedisTemplate redisTemplate) {
        this.usageEventMapper = usageEventMapper;
        this.redisTemplate = redisTemplate;
    }

    @PostConstruct
    void start() {
        worker = new Thread(this::drainLoop, "usage-meter");
        worker.setDaemon(true);
        worker.start();
        log.info("[成本计量] 已启动，队列容量={}, 单价={}微元/输入token + {}微元/输出token",
                QUEUE_CAPACITY, inputMicrosPerToken, outputMicrosPerToken);
    }

    @PreDestroy
    void stop() {
        running = false;
        if (worker != null) {
            try {
                worker.join(3000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        // 停机兜底：把剩余事件刷完（容器滚动发布时不丢最后一批成本）
        List<UsageEvent> rest = new ArrayList<>();
        queue.drainTo(rest);
        if (!rest.isEmpty()) {
            flush(rest);
        }
        log.info("[成本计量] 已停止，累计落库={}, 丢弃={}", written.get(), dropped.get());
    }

    /**
     * 记录一次模型调用的成本。
     *
     * @param userId     用户 ID；null 表示匿名/内部调用，跳过不记
     * @param kind       动作类型（决定 action 维度）
     * @param model      模型名（可空）
     * @param promptTokens     输入 token
     * @param completionTokens 输出 token
     * @param status     OK / FAILED
     */
    public void record(Long userId, QuotaKind kind, String model,
                       Integer promptTokens, Integer completionTokens, String status) {
        if (userId == null) {
            return;
        }
        int in = promptTokens == null ? 0 : Math.max(0, promptTokens);
        int out = completionTokens == null ? 0 : Math.max(0, completionTokens);
        long costMicros = (long) in * inputMicrosPerToken + (long) out * outputMicrosPerToken;

        // 供应商不返回 usage 时 token 会是 0，落库结果看起来"有记录、零成本"——
        // 这比完全没有埋点更危险：看板一切正常，实际在漏账。
        String finalStatus = resolveStatus(in, out, status);

        UsageEvent event = UsageEvent.builder()
                .userId(userId)
                .action(kind == null ? QuotaKind.UNKNOWN.name() : kind.name())
                .model(model)
                .promptTokens(in)
                .completionTokens(out)
                .costMicros(costMicros)
                .credits(0)   // Phase B 由预扣路径回填，用于「权重 vs 实算成本」对账
                .status(finalStatus)
                // 显式给事件时间：异步落库可能跨零点，若用落库时刻的日期归集，
                // 23:59 发生的成本会被算进第二天，日成本统计出现错位。
                .createdAt(java.time.LocalDateTime.now())
                .build();

        if (!queue.offer(event)) {
            long count = dropped.incrementAndGet();
            if (count % 100 == 1) {
                log.warn("[成本计量] 队列已满，丢弃事件（累计丢弃 {} 条）", count);
            }
        }
    }

    /**
     * 判定一次调用的落库状态。
     *
     * <p>正常调用不可能输入输出都是 0 token——一旦出现，说明供应商没返回 usage
     * （多为流式未开启 {@code stream_options.include_usage}，或第三方兼容层不实现该字段）。
     * 这种情况如果照常记 OK，看板上就是"有记录、零成本"，账会静默漏掉。
     * 标成 {@code NO_USAGE} 后，`GROUP BY status` 一眼就能定位漏账链路。
     */
    static String resolveStatus(int in, int out, String status) {
        String s = status == null ? "OK" : status;
        return (in == 0 && out == 0 && "OK".equals(s)) ? "NO_USAGE" : s;
    }

    /** 观测用：已落库条数 / 丢弃条数 */
    public Map<String, Long> stats() {
        Map<String, Long> m = new HashMap<>();
        m.put("written", written.get());
        m.put("dropped", dropped.get());
        m.put("queued", (long) queue.size());
        return m;
    }

    // ===== 内部 =====

    private void drainLoop() {
        List<UsageEvent> batch = new ArrayList<>(BATCH_SIZE);
        while (running || !queue.isEmpty()) {
            try {
                UsageEvent first = queue.poll(POLL_TIMEOUT_MS, TimeUnit.MILLISECONDS);
                if (first == null) {
                    continue;
                }
                batch.add(first);
                queue.drainTo(batch, BATCH_SIZE - 1);
                flush(batch);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            } catch (Exception e) {
                log.warn("[成本计量] 落库循环异常: {}", e.getMessage());
            } finally {
                batch.clear();
            }
        }
    }

    private void flush(List<UsageEvent> batch) {
        for (UsageEvent event : batch) {
            try {
                usageEventMapper.insert(event);
                written.incrementAndGet();
                accumulateCost(event);
            } catch (Exception e) {
                long count = dropped.incrementAndGet();
                if (count % 100 == 1) {
                    log.warn("[成本计量] 事件落库失败（累计 {} 条）: {}", count, e.getMessage());
                }
            }
        }
    }

    /** 累加 Redis 日成本计数器，供配额层的成本硬顶即时判断 */
    private void accumulateCost(UsageEvent event) {
        if (event.getCostMicros() == null || event.getCostMicros() <= 0) {
            return;
        }
        try {
            java.time.LocalDate day = event.getCreatedAt() == null
                    ? LocalDate.now() : event.getCreatedAt().toLocalDate();
            String key = COST_KEY + event.getUserId() + ":" + day;
            Long total = redisTemplate.opsForValue().increment(key, event.getCostMicros());
            if (total != null && total.equals(event.getCostMicros())) {
                redisTemplate.expire(key, java.time.Duration.ofHours(26));
            }
        } catch (Exception e) {
            log.debug("[成本计量] Redis 成本累加失败（不影响落库）: {}", e.getMessage());
        }
    }
}
