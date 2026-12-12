import { fileURLToPath, URL } from "node:url";
import tailwindcss from "@tailwindcss/vite";
import react from "@vitejs/plugin-react";
import { defineConfig } from "vite";

const chatPageBase = "/chat/";
const h5ApiPrefixes = ["/api/chat/h5", "/api/user/h5"];

export default defineConfig(({ command, isPreview }) => ({
  base: command === "build" || isPreview ? chatPageBase : "/",
  plugins: [react(), tailwindcss()],
  resolve: {
    alias: { "@": fileURLToPath(new URL("./src", import.meta.url)) },
  },
  server: {
    proxy: Object.fromEntries(h5ApiPrefixes.map(prefix => [prefix, {
      target: process.env.H5_DEV_API_TARGET ?? "http://127.0.0.1:8080",
      changeOrigin: true,
    }])),
  },
}));
