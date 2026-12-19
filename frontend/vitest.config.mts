import { fileURLToPath } from "node:url";
import react from "@vitejs/plugin-react";
import { defineConfig } from "vitest/config";

// Vitest configuration for frontend unit/component tests (task T007).
// Next.js itself does not use this file; next.config.ts remains the Next.js configuration.
export default defineConfig({
  plugins: [react()],
  resolve: {
    alias: {
      // Mirrors the "@/*" -> "./src/*" path alias in tsconfig.json.
      "@": fileURLToPath(new URL("./src", import.meta.url)),
      // Next.js resolves `import "server-only"` internally during its own builds (the build still fails if a
      // Client Component imports a server-only module). Vitest has no such handling and the npm package is not
      // installed, so tests resolve it to an empty module.
      "server-only": fileURLToPath(new URL("./src/test/server-only-stub.ts", import.meta.url)),
    },
  },
  test: {
    environment: "jsdom",
    include: ["src/**/*.test.{ts,tsx}"],
    setupFiles: ["./src/test/setup.ts"],
  },
});
