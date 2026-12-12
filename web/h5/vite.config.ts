import { readFileSync } from "node:fs";
import { Agent } from "node:https";
import { fileURLToPath, URL } from "node:url";
import tailwindcss from "@tailwindcss/vite";
import react from "@vitejs/plugin-react";
import { defineConfig, loadEnv } from "vite";

const chatPageBase = "/chat/";

export default defineConfig(({ command, isPreview, mode }) => {
  const dev = command === "serve" && !isPreview;
  const env = dev ? loadEnv(mode, process.cwd(), ["H5_DEV_", "PLATFORM_API_"]) : {};
  const cert = env.H5_DEV_FILES_CERT;
  const prefix = env.PLATFORM_API_PREFIX ?? "/api";
  const chat = env.PLATFORM_API_MODULES_CHAT ?? "chat";
  const user = env.PLATFORM_API_MODULES_USER ?? "user";
  if (!/^(\/[a-z0-9-]+)+$/.test(prefix) || ![chat, user].every(s => /^[a-z0-9-]+$/.test(s))) {
    throw new Error("H5 API routes require literal path segments");
  }
  const chatApi = `${prefix}/${chat}/h5`;
  const authApi = `${prefix}/${user}/h5`;
  return {
    base: dev ? "/" : chatPageBase,
    plugins: [react(), tailwindcss(), dev && {
      name: "h5-dev-routes",
      transformIndexHtml: html => html.replace("data-h5-routes", `data-chat-api="${chatApi}" data-auth-api="${authApi}"`),
    }],
    // Cache the parser independently of the conversation UI and keep it off the login path.
    build: {
      rolldownOptions: {
        output: {
          codeSplitting: {
            groups: [{ name: "markdown", test: /node_modules\/(?:parse5|marked|remark-gfm|remark-parse|remark-rehype)\// }],
          },
        },
      },
    },
    define: { __LOCAL_FILES__: Boolean(cert) },
    resolve: {
      alias: { "@": fileURLToPath(new URL("./src", import.meta.url)) },
    },
    server: {
      proxy: {
        ...Object.fromEntries([chatApi, authApi].map(path => [path, {
          target: env.H5_DEV_API_TARGET ?? "http://127.0.0.1:8080",
          changeOrigin: true,
        }])),
        ...(cert && {
          "^/chat-files/chat/(uploads|generated)/[a-f0-9-]+(\\.preview\\.png)?[?]": {
            target: "https://localhost:9443",
            changeOrigin: true,
            agent: new Agent({ ca: readFileSync(cert) }),
            bypass(req) {
              if (req.method !== "GET") return false;
              delete req.headers.cookie;
              delete req.headers.authorization;
            },
          },
        }),
      },
    },
  };
});
