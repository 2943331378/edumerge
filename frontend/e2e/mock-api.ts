import type { Page, Route } from "@playwright/test";

/**
 * 前端 E2E 的确定性 API 替身。
 *
 * 主链路（登录 → 上传 → 笔记 → 闪卡 → 测验）不依赖真实后端/AI：
 * - 所有 /api/** 请求在浏览器层被拦截
 * - 生成的“持久化”状态存在闭包里，模拟后端写入后再次读取
 * - SSE 端点返回与后端相同的 data: {...} 行协议
 */

export interface MockApiState {
  uploaded: boolean;
  noteGenerated: boolean;
  flashcardsGenerated: boolean;
  quizGenerated: boolean;
  quizAttempts: number;
}

export const TOKEN =
  "eyJhbGciOiJub25lIn0.eyJleHAiOjQxMDI0NDQ4MDAsInVzZXJJZCI6MX0.";

export const SESSION = {
  id: 101,
  docId: 1,
  docUuid: "doc-uuid-1",
  title: "线性代数",
  status: "COMPLETED",
  fileName: "线性代数.md",
  fileType: "md",
  docStatus: "COMPLETED",
  chunkCount: 12,
  vectorCount: 12,
  pageCount: null,
  folderId: null,
  archived: 0,
  createdAt: "2026-01-01T08:00:00Z",
};

const OUTLINE = {
  id: 1,
  docId: 1,
  docType: "TEXTBOOK",
  docTypeLabel: "教材",
  version: 1,
  createdAt: "2026-01-01T08:00:00Z",
  outline: {
    docType: "TEXTBOOK",
    docTypeLabel: "教材",
    totalChunks: 12,
    title: "线性代数",
    summary: "从矩阵运算到特征值，建立线性代数的核心直觉。",
    sections: [
      {
        id: "s1",
        title: "矩阵与行列式",
        level: 1,
        startChunk: 0,
        endChunk: 5,
        children: [
          {
            id: "s1-1",
            title: "矩阵乘法",
            level: 2,
            startChunk: 0,
            endChunk: 2,
            children: [],
          },
        ],
      },
      {
        id: "s2",
        title: "向量空间",
        level: 1,
        startChunk: 6,
        endChunk: 11,
        children: [],
      },
    ],
  },
};

const NOTE = {
  id: 1,
  deckId: 201,
  docId: 1,
  title: "线性代数笔记",
  content:
    "# 线性代数笔记\n\n## 核心概念\n\n矩阵乘法不满足交换律，这是理解线性变换的关键。",
  sourceSummary: "矩阵与向量空间",
  createdAt: "2026-01-01T08:05:00Z",
};

export const FLASHCARD_DECK = {
  id: 401,
  docId: 1,
  subjectId: null,
  title: "矩阵与行列式 · 闪卡",
  type: "FLASHCARD",
  createdAt: "2026-01-01T08:06:00Z",
};

export const FLASHCARDS = [
  {
    id: 4011,
    question: "矩阵乘法满足交换律吗？",
    answer: "不满足，一般 AB ≠ BA。",
    explanation: "交换律只在特殊矩阵（如数量矩阵）之间成立。",
    isImportant: false,
  },
];

export const QUIZ_DECK = {
  id: 501,
  docId: 1,
  subjectId: null,
  title: "矩阵与行列式 · 测验",
  type: "QUIZ",
  createdAt: "2026-01-01T08:07:00Z",
};

const QUIZZES = [
  {
    id: 5011,
    question: "矩阵乘法是否满足交换律？",
    options: ["满足", "不满足"],
    answer: "不满足",
    explanation: "AB 与 BA 通常不相等。",
    quizType: "SINGLE",
    difficulty: 1,
  },
];

const CORS_HEADERS = {
  "Access-Control-Allow-Origin": "*",
  "Access-Control-Allow-Headers": "*",
  "Access-Control-Allow-Methods": "*",
};

const AUTH_SET_COOKIE = `edumerge_token=${TOKEN}; Path=/; HttpOnly; SameSite=Lax`;
const AUTH_CLEAR_COOKIE = "edumerge_token=; Path=/; Max-Age=0; HttpOnly; SameSite=Lax";

function jsonBody(data: unknown) {
  return JSON.stringify({ code: 0, message: "ok", data });
}

/**
 * 注册 /api/** 拦截。返回可变状态，便于测试断言“真的写入了”。
 */
export async function installMockApi(page: Page): Promise<MockApiState> {
  const state: MockApiState = {
    uploaded: false,
    noteGenerated: false,
    flashcardsGenerated: false,
    quizGenerated: false,
    quizAttempts: 0,
  };

  await page.route("**/api/**", async (route: Route) => {
    const request = route.request();
    const method = request.method();
    const url = new URL(request.url());
    const path = url.pathname.replace(/^\/api/, "");

    const json = (data: unknown, status = 200, extraHeaders: Record<string, string> = {}) =>
      route.fulfill({
        status,
        contentType: "application/json; charset=utf-8",
        headers: { ...CORS_HEADERS, ...extraHeaders },
        body: jsonBody(data),
      });
    const unauthorized = () =>
      route.fulfill({
        status: 401,
        contentType: "application/json; charset=utf-8",
        headers: CORS_HEADERS,
        body: JSON.stringify({ code: 401, message: "未登录或登录已过期" }),
      });
    const isAuthed = () => (request.headers()["cookie"] ?? "").includes("edumerge_token=");

    // ── 认证 ──
    if (path === "/auth/login" && method === "POST") {
      return json(
        {
          token: TOKEN,
          refreshToken: "refresh-token-e2e",
          user: {
            id: 1,
            username: "testuser",
            email: "test@example.com",
            displayName: "测试用户",
            role: "USER",
            autoPrepare: 1,
          },
        },
        200,
        { "set-cookie": AUTH_SET_COOKIE },
      );
    }
    if (path === "/auth/profile" && method === "GET") {
      if (!isAuthed()) return unauthorized();
      return json({
        id: 1,
        username: "testuser",
        email: "test@example.com",
        displayName: "测试用户",
        role: "USER",
        autoPrepare: 1,
      });
    }
    if (path === "/auth/logout") {
      return json(null, 200, { "set-cookie": AUTH_CLEAR_COOKIE });
    }
    if (path === "/auth/refresh") {
      if (!isAuthed()) return unauthorized();
      return json(
        {
          token: TOKEN,
          refreshToken: "refresh-token-e2e",
          user: {
            id: 1,
            username: "testuser",
            email: "test@example.com",
            displayName: "测试用户",
            role: "USER",
            autoPrepare: 1,
          },
        },
        200,
        { "set-cookie": AUTH_SET_COOKIE },
      );
    }

    // ── 文档 / 会话 ──
    if (path === "/sessions" && method === "GET") {
      if (!isAuthed()) return unauthorized();
      return json(state.uploaded ? [SESSION] : []);
    }
    if (path === "/documents/upload" && method === "POST") {
      state.uploaded = true;
      return json({
        documentId: SESSION.docUuid,
        sessionId: SESSION.id,
        fileName: SESSION.fileName,
        size: 2048,
        status: "COMPLETED",
      });
    }
    if (path === `/documents/${SESSION.docId}/outline` && method === "GET") {
      return json(OUTLINE);
    }
    if (path === "/folders" && method === "GET") return json([]);
    if (path === "/slides/feature" && method === "GET") return json({ enabled: false });
    if (path === "/exam/documents/1/study-profile" && method === "GET") {
      return json({
        docId: 1,
        studyMode: "UNDERSTAND",
        examTrack: null,
        examDate: null,
        suggestedExamTrack: null,
        suggestedStudyMode: null,
        subjectType: null,
      });
    }

    // ── 学习笔记 ──
    if (path === "/notes/history" && method === "GET") {
      return json(state.noteGenerated ? [NOTE] : []);
    }
    if (path === "/notes" && method === "GET") {
      return json(state.noteGenerated ? NOTE : null);
    }
    if (path === "/notes/stream" && method === "POST") {
      state.noteGenerated = true;
      const sse = [
        `data: ${JSON.stringify({ token: "# 线性代数笔记\n\n" })}`,
        "",
        `data: ${JSON.stringify({ token: "## 核心概念\n\n矩阵乘法不满足交换律。" })}`,
        "",
        `data: ${JSON.stringify({
          done: {
            deckId: NOTE.deckId,
            docId: NOTE.docId,
            title: NOTE.title,
            createdAt: NOTE.createdAt,
          },
        })}`,
        "",
        "data: [DONE]",
        "",
      ].join("\n");
      // 留一点“流式”时间，让前端先渲染实时预览再收尾
      await new Promise((resolve) => setTimeout(resolve, 150));
      return route.fulfill({
        status: 200,
        contentType: "text/event-stream; charset=utf-8",
        headers: { ...CORS_HEADERS, "Cache-Control": "no-cache" },
        body: sse,
      });
    }

    // ── 闪卡 ──
    if (path === "/decks" && method === "GET") {
      const type = url.searchParams.get("type");
      if (type === "FLASHCARD") {
        return json(state.flashcardsGenerated ? [FLASHCARD_DECK] : []);
      }
      if (type === "QUIZ") {
        return json(state.quizGenerated ? [QUIZ_DECK] : []);
      }
      return json([]);
    }
    if (path === "/flashcards/generate" && method === "POST") {
      state.flashcardsGenerated = true;
      return json(FLASHCARDS);
    }
    if (path === "/flashcards" && method === "GET") {
      return json(url.searchParams.has("deckId") ? FLASHCARDS : []);
    }
    if (path === "/flashcards/due" && method === "GET") return json([]);
    if (path === "/flashcards/4011/review" && method === "PUT") {
      return json(FLASHCARDS[0]);
    }

    // ── 测验 ──
    if (path === "/quizzes/generate" && method === "POST") {
      state.quizGenerated = true;
      return json(QUIZZES);
    }
    if (path === "/quizzes" && method === "GET") {
      return json(url.searchParams.has("deckId") ? QUIZZES : []);
    }
    if (path === "/quizzes/attempts" && method === "POST") {
      state.quizAttempts += 1;
      return json({
        id: 9001,
        userId: 1,
        docId: SESSION.docId,
        deckId: QUIZ_DECK.id,
        totalQuestions: 1,
        correctCount: 1,
        scorePercent: 100,
        answerDetails: "[]",
        createdAt: "2026-01-01T08:10:00Z",
      });
    }
    if (path === "/quizzes/attempts" && method === "GET") return json([]);
    if (path === "/quizzes/weakness" && method === "GET") return json([]);

    // ── 工作区周边 ──
    if (path === "/notifications/unread-count") return json(0);
    if (path === "/notifications") return json([]);
    if (path === "/learning/dashboard") return json({ dueDocs: [] });
    if (path === "/flownote" && method === "GET") return json([]);
    if (path === "/agent/plan" && method === "POST") return json(null);

    // 未知接口不阻塞主链路：GET 列表类返回空数组，其余返回 null。
    if (method === "GET" && /(?:list|history|due|attempts|weakness)$/.test(path)) {
      return json([]);
    }
    console.warn(`[mock-api] unhandled ${method} ${path}${url.search}`);
    return json(null);
  });

  return state;
}
