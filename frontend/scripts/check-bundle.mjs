/**
 * 首屏 JS 预算检查 — 读取 next build 产物中 / 路由引用的 chunks，
 * 计算 gzip 体积并设置硬上限，防止重依赖重新回流到首页主包。
 *
 * 运行时机：next build 之后
 */
import { readFileSync, statSync } from "node:fs";
import { gzipSync } from "node:zlib";

const BUDGET_KB = 400;
const htmlPath = ".next/server/app/index.html";

let html;
try {
  html = readFileSync(htmlPath, "utf8");
} catch {
  console.error(`[bundle-budget] 找不到 ${htmlPath}，请先执行 next build`);
  process.exit(1);
}

const chunks = [...new Set(html.match(/static\/chunks\/[^"]+\.js/g) ?? [])];
if (chunks.length === 0) {
  console.error("[bundle-budget] 未从首页 HTML 解析到任何 JS chunk，检查构建产物结构");
  process.exit(1);
}

let gzipBytes = 0;
for (const chunk of chunks) {
  gzipBytes += gzipSync(readFileSync(`.next/${chunk}`)).length;
}

const gzipKb = gzipBytes / 1024;
console.log(
  `[bundle-budget] / 首屏 JS：${gzipKb.toFixed(0)} KB gzip（${chunks.length} chunks，预算 ${BUDGET_KB} KB）`,
);

if (gzipKb > BUDGET_KB) {
  console.error(
    `[bundle-budget] 超出预算 ${(gzipKb - BUDGET_KB).toFixed(0)} KB。` +
      "请检查是否把 Mermaid/KaTeX/Markdown/模考等重依赖重新静态引入了首页。",
  );
  process.exit(1);
}

// 单独给出文件大小，便于定位体积来源（按 gzip 降序，最多 8 个）
const sized = chunks
  .map((chunk) => ({
    chunk,
    gzip: gzipSync(readFileSync(`.next/${chunk}`)).length,
    raw: statSync(`.next/${chunk}`).size,
  }))
  .sort((a, b) => b.gzip - a.gzip)
  .slice(0, 8);

for (const item of sized) {
  console.log(
    `  ${(item.gzip / 1024).toFixed(0).padStart(4)} KB gzip / ${(item.raw / 1024).toFixed(0).padStart(4)} KB raw  ${item.chunk}`,
  );
}
