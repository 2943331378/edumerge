/**
 * SSE (Server-Sent Events) 流解析器。
 *
 * 复用本模块替代 ChatRoom、handleConfirmAction 等处的内联解析逻辑。
 * 支持：buffer 分片拼接、多行 data 累积、[DONE] 哨兵、空行事件边界。
 */

export interface SSEEvent {
  data: Record<string, unknown>;
}

/**
 * 从 ReadableStream reader 中按 SSE 事件边界解析 JSON payload。
 * 遇到 [DONE] 哨兵自动终止。支持 AbortSignal 提前取消。
 *
 * 用法：
 *   for await (const { data } of parseSSEStream(reader)) {
 *     if (data.token) { ... }
 *   }
 */
export async function* parseSSEStream(
  reader: ReadableStreamDefaultReader<Uint8Array>,
  signal?: AbortSignal,
): AsyncGenerator<SSEEvent> {
  const decoder = new TextDecoder();
  let buffer = "";
  let streamDone = false;

  while (!streamDone) {
    // Check abort before each read
    if (signal?.aborted) break;

    let result: ReadableStreamReadResult<Uint8Array>;
    try {
      result = await reader.read();
    } catch {
      break;
    }
    const { done, value } = result;
    if (done) break;

    buffer += decoder.decode(value, { stream: true });
    const lines = buffer.split("\n");
    buffer = lines.pop() ?? "";

    // Accumulate data: fields until blank line (event boundary)
    let dataBuf = "";
    for (const line of lines) {
      const trimmed = line.trim();
      if (!trimmed) {
        if (dataBuf) {
          if (dataBuf === "[DONE]") { streamDone = true; break; }
          try {
            const data = JSON.parse(dataBuf);
            yield { data };
          } catch { /* skip unparseable */ }
          dataBuf = "";
        }
        continue;
      }
      if (!trimmed.startsWith("data:")) continue;
      const field = trimmed.slice(5).trimStart();
      dataBuf = dataBuf ? dataBuf + "\n" + field : field;
    }

    // Flush remaining data if stream ended without trailing blank line
    if (dataBuf && !streamDone) {
      if (dataBuf === "[DONE]") { streamDone = true; break; }
      try {
        const data = JSON.parse(dataBuf);
        yield { data };
      } catch { /* skip */ }
    }
  }
}
