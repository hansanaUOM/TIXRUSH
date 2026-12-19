// @vitest-environment node
import { afterEach, describe, expect, it, vi } from "vitest";
import { ConfigurationError, getBackendApiBaseUrl } from "./config";

const VARIABLE = "BACKEND_API_BASE_URL";

describe("getBackendApiBaseUrl", () => {
  afterEach(() => {
    // Restores BACKEND_API_BASE_URL to its original value (or unset state) after every test.
    vi.unstubAllEnvs();
  });

  it("returns a valid http URL", () => {
    vi.stubEnv(VARIABLE, "http://localhost:8080");
    expect(getBackendApiBaseUrl()).toBe("http://localhost:8080");
  });

  it("returns a valid https URL", () => {
    vi.stubEnv(VARIABLE, "https://api.example.test");
    expect(getBackendApiBaseUrl()).toBe("https://api.example.test");
  });

  it("keeps a path prefix", () => {
    vi.stubEnv(VARIABLE, "https://example.test/backend");
    expect(getBackendApiBaseUrl()).toBe("https://example.test/backend");
  });

  it("removes trailing slashes", () => {
    vi.stubEnv(VARIABLE, "http://localhost:8080/");
    expect(getBackendApiBaseUrl()).toBe("http://localhost:8080");

    vi.stubEnv(VARIABLE, "https://example.test/backend//");
    expect(getBackendApiBaseUrl()).toBe("https://example.test/backend");
  });

  it("trims surrounding whitespace", () => {
    vi.stubEnv(VARIABLE, "  http://localhost:8080  ");
    expect(getBackendApiBaseUrl()).toBe("http://localhost:8080");
  });

  it("throws when the variable is missing", () => {
    vi.stubEnv(VARIABLE, undefined);
    expect(() => getBackendApiBaseUrl()).toThrow(ConfigurationError);
    expect(() => getBackendApiBaseUrl()).toThrow(/BACKEND_API_BASE_URL is not set/);
  });

  it.each(["", "   "])("throws when the value is empty or whitespace (%j)", (value) => {
    vi.stubEnv(VARIABLE, value);
    expect(() => getBackendApiBaseUrl()).toThrow(/BACKEND_API_BASE_URL is not set/);
  });

  it.each(["localhost:8080/api", "not a url", "/api/v1"])("throws for an invalid URL (%j)", (value) => {
    vi.stubEnv(VARIABLE, value);
    expect(() => getBackendApiBaseUrl()).toThrow(ConfigurationError);
  });

  it("throws for an unsupported protocol", () => {
    vi.stubEnv(VARIABLE, "ftp://localhost:8080");
    expect(() => getBackendApiBaseUrl()).toThrow(/must use http or https/);
  });

  it("throws for a URL containing credentials", () => {
    vi.stubEnv(VARIABLE, "http://user:pass@localhost:8080");
    expect(() => getBackendApiBaseUrl()).toThrow(/must not contain credentials/);
  });

  it.each(["http://localhost:8080?debug=true", "http://localhost:8080#section"])(
    "throws for a URL with a query string or fragment (%j)",
    (value) => {
      vi.stubEnv(VARIABLE, value);
      expect(() => getBackendApiBaseUrl()).toThrow(/query string or a fragment/);
    },
  );

  it("does not include the configured value in error messages", () => {
    vi.stubEnv(VARIABLE, "http://user:pass@localhost:8080");
    expect(() => getBackendApiBaseUrl()).toThrow(
      expect.objectContaining({ message: expect.not.stringContaining("pass") }),
    );
  });
});
