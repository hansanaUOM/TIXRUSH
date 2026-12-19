// Global setup for Vitest (see vitest.config.mts).
import "@testing-library/jest-dom/vitest";
import { cleanup } from "@testing-library/react";
import { afterEach } from "vitest";

// Vitest globals are not enabled, so React Testing Library cannot register its automatic cleanup.
afterEach(() => {
  cleanup();
});
