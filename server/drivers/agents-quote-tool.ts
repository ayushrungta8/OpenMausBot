export const QUOTE_TOOL_DEFINITION = {
  name: "quote_message",
  description:
    "Attach a stored quote to this reply via session_search; never quote from memory or guess ids. kind: choice=one committed option, shortlist=unchosen options, recommendation=your suggestion; word the reply as the kind; call before final reply.",
  inputSchema: {
    type: "object",
    additionalProperties: false,
    properties: {
      thread_id: { type: "string" },
      message_id: { type: "string" },
      kind: { type: "string", enum: ["choice", "shortlist", "recommendation"] },
    },
    required: ["thread_id", "message_id", "kind"],
  },
};
