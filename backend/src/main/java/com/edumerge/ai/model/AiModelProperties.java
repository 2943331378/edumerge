package com.edumerge.ai.model;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 平台 AI 模型清单配置（{@code app.ai.*}）。
 *
 * <p>该清单是「默认清单」：数据库 {@code ai_models} 表为空时用它初始化，
 * 之后以数据库为准（运维可在管理端调整，不必重新部署）。
 */
@Data
@Component
@ConfigurationProperties(prefix = "app.ai")
public class AiModelProperties {

    /** 用户自选模型开关 */
    private UserSelection userSelection = new UserSelection();

    /** 平台模型清单 */
    private List<SeedModel> models = new ArrayList<>();

    @Data
    public static class UserSelection {
        /** 关闭时所有解析走平台默认，行为与改造前完全一致 */
        private boolean enabled = false;
    }

    @Data
    public static class SeedModel {
        /** 模型唯一标识（业务键） */
        private String key;
        private String displayName;
        private String subtitle;
        private String provider = "DeepSeek";
        private String baseUrl;
        /** API Key 所在环境变量名，不填则沿用 langchain4j.openai.api-key 对应的变量 */
        private String apiKeyEnv;
        /** 真实模型 ID */
        private String modelName;
        private Integer maxOutputTokens = 8192;
        private List<String> capabilities = new ArrayList<>();
        private Map<String, Object> extraParams;
        private List<String> defaultFor = new ArrayList<>();
        private String tier = "BASIC";
        private Boolean internalOnly = false;
        private Integer sortOrder = 0;
    }
}
