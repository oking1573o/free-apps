import { createFileRoute } from "@tanstack/react-router";
export const Route = createFileRoute("/")({ component: Home });
function Home() { return (<main style={{fontFamily:"system-ui",padding:32}}><h1>Grok App</h1><p>已由 GitHub Actions 构建。</p></main>); }
