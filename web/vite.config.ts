import react from "@vitejs/plugin-react"
import { defineConfig, type Plugin } from "vite"

// The page holds a Google access token, so the published build may only load code from itself and Google sign-in.
const policy = [
  "default-src 'self'",
  "script-src 'self' 'wasm-unsafe-eval' https://accounts.google.com/gsi/client",
  "style-src 'self' 'unsafe-inline' https://accounts.google.com/gsi/style",
  "connect-src 'self' https://www.googleapis.com https://accounts.google.com/gsi/",
  "frame-src https://accounts.google.com/gsi/",
  "img-src 'self' data: blob: https://*.googleusercontent.com",
  "font-src 'self' data:",
  "worker-src 'self' blob:",
  "object-src 'none'",
  "base-uri 'none'",
].join("; ")

const contentSecurityPolicy: Plugin = {
  name: "content-security-policy",
  apply: "build",
  transformIndexHtml: () => [
    { tag: "meta", attrs: { "http-equiv": "Content-Security-Policy", content: policy }, injectTo: "head-prepend" },
  ],
}

export default defineConfig({
  base: "./",
  plugins: [react(), contentSecurityPolicy],
  // This port is the one registered with Google for sign-in.
  server: { port: 5173, strictPort: true },
  test: { include: ["test/**/*.test.ts"] },
} as Parameters<typeof defineConfig>[0])
