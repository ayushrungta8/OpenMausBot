import { describe, expect, it } from "vitest";

import { callTool, type ToolCallContext } from "./agents-call.ts";
import { availableTools, catalogProfileFromEnv, fullInputSchema } from "./agents-catalog.ts";
import type { Json } from "./agents-client.ts";

const confirmation: Json = {
  ok: true,
  threadId: "thread-source",
  messageId: "message-source",
  kind: "choice",
  role: "user",
  author: "Ada Lovelace",
  at: 1_760_000_000_000,
};

async function run(args: Json, response: { ok: boolean; status: number; body: Json } = { ok: true, status: 200, body: confirmation }) {
  const sent: Array<{ path: string; method?: string; body?: Json }> = [];
  const client: ToolCallContext["client"] = {
    api: async () => { throw new Error("quote_message should use apiResponse"); },
    apiResponse: async (path, init) => {
      sent.push({ path, ...(init?.method ? { method: init.method } : {}), ...(init?.body ? { body: JSON.parse(init.body!) as Json } : {}) });
      return response;
    },
  };
  const result = await callTool("quote_message", args, {
    botId: "bot-a", threadId: "thread-a", externalRuntime: false, sharedComputers: true, client,
  });
  return { result, sent };
}

describe("quote_message tool", () => {
  it("is listed as a core tool with snake_case arguments and quoting instructions", () => {
    const listed = availableTools(catalogProfileFromEnv({ OMB_BOT_ID: "bot-a" })).find((tool) => tool.name === "quote_message");
    expect(listed).toBeDefined();
    expect(listed!.description).toContain("session_search");
    expect(listed!.description).toContain("never quote from memory");
    expect(listed!.description).toContain("shortlist");
    expect(listed!.description).toContain("recommendation");
    const schema = fullInputSchema("quote_message") as {
      type?: string;
      additionalProperties?: boolean;
      required?: string[];
      properties?: Record<string, { type?: string; enum?: string[] }>;
    };
    expect(schema.type).toBe("object");
    expect(schema.additionalProperties).toBe(false);
    expect(schema.required).toEqual(["thread_id", "message_id", "kind"]);
    expect(schema.properties?.thread_id?.type).toBe("string");
    expect(schema.properties?.message_id?.type).toBe("string");
    expect(schema.properties?.kind?.enum).toEqual(["choice", "shortlist", "recommendation"]);
  });

  it.each(["choice", "shortlist", "recommendation"] as const)("posts a trimmed %s quote request and confirms the stored source", async (kind) => {
    const { result, sent } = await run({ thread_id: "  thread-source  ", message_id: " message-source ", kind }, {
      ok: true, status: 200, body: { ...confirmation, kind },
    });
    expect(sent).toEqual([{
      path: "/api/internal/quote-message",
      method: "POST",
      body: { threadId: "thread-source", messageId: "message-source", kind },
    }]);
    expect(result.isError).toBeUndefined();
    expect(result.text).toContain(`Quote attached to this reply: ${kind}`);
    expect(result.text).toContain("Ada Lovelace");
    expect(result.text).toContain("message message-source");
    expect(result.text).toContain("thread thread-source");
    expect(result.text).toContain(`Word your reply as a ${kind}`);
  });

  it("refuses blank ids and an unknown kind without calling the server", async () => {
    for (const args of [
      { thread_id: "   ", message_id: "message-source", kind: "choice" },
      { thread_id: "thread-source", message_id: "", kind: "choice" },
      { thread_id: "thread-source", message_id: "  ", kind: "recommendation" },
      { thread_id: "thread-source", message_id: "message-source", kind: "suggestion" },
      { thread_id: "thread-source", message_id: "message-source" },
      { thread_id: "thread-source", message_id: "message-source", kind: 3 },
    ]) {
      const { result, sent } = await run(args);
      expect(result.isError).toBe(true);
      expect(result.text.length).toBeGreaterThan(0);
      expect(sent).toEqual([]);
    }
  });

  it("reports the server's refusal with isError", async () => {
    const { result, sent } = await run(
      { thread_id: "thread-source", message_id: "message-source", kind: "choice" },
      { ok: false, status: 400, body: { error: "choice quotes a user message" } },
    );
    expect(sent).toHaveLength(1);
    expect(result).toEqual({ text: "Couldn't attach that quote: choice quotes a user message", isError: true });
  });

  it("falls back to a clear error when the refusal carries no message", async () => {
    const { result } = await run(
      { thread_id: "thread-source", message_id: "message-source", kind: "recommendation" },
      { ok: false, status: 404, body: {} },
    );
    expect(result).toEqual({ text: "Couldn't attach that quote: HTTP 404", isError: true });
  });
});
