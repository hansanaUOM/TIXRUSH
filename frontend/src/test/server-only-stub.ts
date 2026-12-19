// Test-only replacement for the "server-only" marker import (aliased in vitest.config.mts).
// Production protection is unaffected: `next build` still rejects server-only modules in Client Components.
export {};
