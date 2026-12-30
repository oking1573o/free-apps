import { createRootRoute, HeadContent, Outlet, Scripts } from "@tanstack/react-router";
export const Route = createRootRoute({ head: () => ({ meta: [{ charSet: "utf-8" }, { name: "viewport", content: "width=device-width, initial-scale=1" }, { title: "Grok App" }] }), component: Root });
function Root() { return (<html lang="zh-CN"><head><HeadContent /></head><body><Outlet /><Scripts /></body></html>); }
