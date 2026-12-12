import { readFileSync } from "node:fs";
import { Agent } from "node:https";
import { fileURLToPath, URL } from "node:url";
import tailwindcss from "@tailwindcss/vite";
import react from "@vitejs/plugin-react";
import { defineConfig, loadEnv } from "vite";

const chatPageBase = "/chat/";
const h5ApiPrefixes = ["/api/chat/h5", "/api/user/h5"];

export default defineConfig(({ command, isPreview, mode }) => {
  const dev = command === "serve" && !isPreview;
  const cert = dev && loadEnv(mode, process.cwd(), "H5_DEV_").H5_DEV_FILES_CERT;
  return {
    base: dev ? "/" : chatPageBase,
    plugins: [react(), tailwindcss()],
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
        ...Object.fromEntries(h5ApiPrefixes.map(prefix => [prefix, {
          target: process.env.H5_DEV_API_TARGET ?? "http://127.0.0.1:8080",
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
