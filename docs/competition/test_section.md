# Test

## 三、设计效果图与交互流程

### 综合展示海报

![EduMerge 综合展示海报](海报-综合展示.png)

### Agent 双速路由与工具循环

```mermaid
flowchart TD
    START(["用户输入消息"])
    ROUTE{"需调用工具<br/>或生成内容?"}
    FAST["快速 RAG 通道<br/>检索文档 + LLM 回答<br/>响应小于3秒"]
    LOOP["Agent 工具循环<br/>最多6轮 · 最长120秒"]
    PERC["感知层<br/>文档检索 · 薄弱点诊断<br/>到期卡片 · 错题查询"]
    DECI["决策层<br/>分析学习画像<br/>选择教学策略"]
    EXEC["执行层<br/>生成闪卡/测验/笔记<br/>推送到学习路径"]
    END1(["返回答案<br/>含来源锚定"])
    END2(["任务闭环<br/>更新学习画像"])

    MEM1[("L1 会话记忆")]
    MEM2[("L2 学习画像")]
    MEM3[("L3 知识库")]

    START --> ROUTE
    ROUTE -->|否| FAST --> END1
    ROUTE -->|是| LOOP --> PERC --> DECI --> EXEC --> END2

    PERC -.->|读取| MEM1
    DECI -.->|查询| MEM2
    EXEC -.->|写入| MEM2
    MEM1 --- MEM2 --- MEM3
```
