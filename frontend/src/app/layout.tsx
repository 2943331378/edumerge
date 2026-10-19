import type { Metadata } from "next";
import Script from "next/script";
import { AppProviders } from "@/components/app-providers";
import { ChunkReloadGuard } from "@/components/ChunkReloadGuard";
import "./globals.css";

export const metadata: Metadata = {
  title: "智融 EduMerge - AI 学习伴侣",
  description: "基于 RAG 的智能学习辅助平台",
  icons: { icon: "/logo-mark.svg" },
};

export default function RootLayout({
  children,
}: Readonly<{
  children: React.ReactNode;
}>) {
  return (
    <html lang="zh-CN"
      className="h-full antialiased"
      suppressHydrationWarning
    >
      <head>
        <link rel="preconnect" href="https://fonts.googleapis.com" />
        <link rel="preconnect" href="https://fonts.gstatic.com" crossOrigin="anonymous" />
        {/* App Router 的 root layout 对所有路由生效；此规则面向 pages/_document，属误报 */}
        {/* eslint-disable-next-line @next/next/no-page-custom-font */}
        <link href="https://fonts.googleapis.com/css2?family=Playfair+Display:ital,wght@0,400;0,500;0,600;0,700;1,400&display=swap" rel="stylesheet" />
        {/* eslint-disable-next-line @next/next/no-page-custom-font */}
        <link href="https://fonts.googleapis.com/css2?family=Noto+Serif+SC:wght@400;600;700&display=swap" rel="stylesheet" />
        <Script id="theme-init" strategy="beforeInteractive">{`
          try {
            var t = localStorage.getItem('theme') || 'light';
            if (t === 'dark') document.documentElement.classList.add('dark');
            else document.documentElement.classList.remove('dark');
            // 侧栏折叠状态预置到 <html>，避免首帧展开态闪烁
            // （React 接管后由 ShellProvider 移除该属性）
            if (localStorage.getItem('edumerge_sidebar_collapsed') === '1') {
              document.documentElement.setAttribute('data-sidebar', 'collapsed');
            }
          } catch(e) {}
        `}</Script>
      </head>
      <body className="h-full">
        <ChunkReloadGuard />
        <AppProviders>
          {children}
        </AppProviders>
      </body>
    </html>
  );
}
