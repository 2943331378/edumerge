# Test

```mermaid
flowchart TD
    START(["用户输入"])
    ROUTE{"需要工具?"}
    FAST["快速通道"]
    LOOP["Agent循环"]
    PERC["感知层"]
    DECI["决策层"]
    EXEC["执行层"]
    END1(["返回答案"])
    END2(["任务闭环"])

    START --> ROUTE
    ROUTE -->|否| FAST --> END1
    ROUTE -->|是| LOOP --> PERC --> DECI --> EXEC --> END2
```
