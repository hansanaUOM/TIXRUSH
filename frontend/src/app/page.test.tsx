import { render, screen } from "@testing-library/react";
import { describe, expect, it } from "vitest";
import Home from "./page";

// Home is a synchronous Server Component without server-only APIs, so it renders directly in jsdom.
// (Async Server Components are not supported by Vitest; those will be covered by E2E tests later.)
describe("Home page", () => {
  it("shows the TixRush name as the main heading", () => {
    render(<Home />);
    expect(screen.getByRole("heading", { level: 1, name: "TixRush" })).toBeInTheDocument();
  });

  it("shows the tagline", () => {
    render(<Home />);
    expect(screen.getByText("Beat the rush. Secure your spot.")).toBeInTheDocument();
  });

  it("states honestly that ticket sales are not available yet", () => {
    render(<Home />);
    expect(screen.getByText(/ticket sales are not available yet/i)).toBeInTheDocument();
  });

  it("does not offer links or buttons for unimplemented features", () => {
    render(<Home />);
    expect(screen.queryAllByRole("link")).toHaveLength(0);
    expect(screen.queryAllByRole("button")).toHaveLength(0);
  });
});
