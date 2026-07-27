# Test

```mermaid
flowchart TD
    START(["User Input"])
    ROUTE{"Need tools?"}
    FAST[Fast RAG channel]
    LOOP[Agent loop]
    PERC[Perception]
    DECI[Decision]
    EXEC[Execution]
    END1(["Answer"])
    END2(["Done"])

    START --> ROUTE
    ROUTE -->|No| FAST --> END1
    ROUTE -->|Yes| LOOP --> PERC --> DECI --> EXEC --> END2
```
