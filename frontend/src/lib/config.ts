import "server-only";

/**
 * Server-only configuration for the TixRush frontend.
 *
 * `import "server-only"` makes the build fail if this module is ever imported from a Client Component,
 * so server-side settings cannot leak into browser bundles. Values are read lazily (when a getter is
 * called), so a missing variable only fails the code path that needs it, not the whole build.
 */

/** Thrown when a required environment variable is missing or invalid. */
export class ConfigurationError extends Error {
  constructor(message: string) {
    super(message);
    this.name = "ConfigurationError";
  }
}

const BACKEND_API_BASE_URL = "BACKEND_API_BASE_URL";

/**
 * Returns the base URL of the Spring Boot backend (e.g. `http://localhost:8080`), without a trailing slash.
 *
 * Read from the server-side environment variable `BACKEND_API_BASE_URL` (set it in `frontend/.env.local`).
 * There is deliberately no fallback address.
 *
 * @throws ConfigurationError if the variable is missing, not an absolute URL, not http/https, or contains
 *   credentials, a query string or a fragment.
 */
export function getBackendApiBaseUrl(): string {
  const raw = process.env[BACKEND_API_BASE_URL]?.trim();
  if (!raw) {
    throw new ConfigurationError(
      `${BACKEND_API_BASE_URL} is not set. Copy frontend/.env.example to frontend/.env.local ` +
        `and set it to the backend address, e.g. http://localhost:8080.`,
    );
  }

  let url: URL;
  try {
    url = new URL(raw);
  } catch {
    throw new ConfigurationError(
      `${BACKEND_API_BASE_URL} must be an absolute http(s) URL, e.g. http://localhost:8080.`,
    );
  }

  if (url.protocol !== "http:" && url.protocol !== "https:") {
    throw new ConfigurationError(`${BACKEND_API_BASE_URL} must use http or https.`);
  }
  if (url.username || url.password || url.search || url.hash) {
    throw new ConfigurationError(
      `${BACKEND_API_BASE_URL} must not contain credentials, a query string or a fragment.`,
    );
  }

  return `${url.origin}${url.pathname}`.replace(/\/+$/, "");
}
