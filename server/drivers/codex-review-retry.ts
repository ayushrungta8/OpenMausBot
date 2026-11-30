import { redactSecretsInText } from "../redact.ts";
import { safetyFloorClears } from "../safety-floor-gate.ts";
import { plainRecord } from "./codex-app-approval.ts";
import { permissionCommand } from "./permission-command.ts";

export function codexReviewText(value: string): string {
  return redactSecretsInText(value).replace(/https?:\/\/[^\s<>"']+/gi, "[link omitted]");
}

/** Codex 0.170's retry RPC takes the internal snake_case assessment, not the app-server notification. */
export function codexDeniedRetry(params: Record<string, unknown>, userAgent: unknown) {
  const version = typeof userAgent === "string" && /\/(\d+)\.(\d+)\.\d+/.exec(userAgent);
  if (!version || (Number(version[1]) === 0 && Number(version[2]) < 170)) return null;
  const review = plainRecord(params.review);
  const action = plainRecord(params.action);
  if (review?.status !== "denied" || params.decisionSource !== "agent" || !action ||
      typeof params.reviewId !== "string" || !params.reviewId ||
      typeof params.turnId !== "string" || !params.turnId) return null;

  const exactCommand = action.type === "command" ? permissionCommand(action.command, action.cwd) : undefined;
  const commandSource = action.source === "unifiedExec" ? "unified_exec" : action.source;
  const command = exactCommand && (commandSource === "shell" || commandSource === "unified_exec") &&
    exactCommand.command.length <= 400 && codexReviewText(exactCommand.command) === exactCommand.command &&
    codexReviewText(exactCommand.cwd) === exactCommand.cwd && safetyFloorClears(exactCommand.command)
    ? exactCommand : undefined;
  const mcp = action.type === "mcpToolCall" && typeof params.targetItemId === "string" &&
    typeof action.server === "string" && typeof action.toolName === "string" &&
    /^[\w.-]{1,100}$/.test(action.server) && /^[\w.-]{1,100}$/.test(action.toolName)
    ? { server: action.server, tool_name: action.toolName } : undefined;
  if (!command && !mcp) return null;

  const description = command ? `${command.command} (in ${command.cwd})` : `${mcp!.server} · ${mcp!.tool_name}`;
  const reason = typeof review.rationale === "string" ? codexReviewText(review.rationale).slice(0, 350).trim() : "";
  return {
    command,
    summary: `Codex blocked ${description}.${reason ? ` ${reason}` : ""} Allow one retry?`,
    event: {
      id: params.reviewId,
      target_item_id: params.targetItemId,
      turn_id: params.turnId,
      status: "denied",
      decision_source: "agent",
      action: command ? { type: "command", source: commandSource, ...command } : { type: "mcp_tool_call", ...mcp },
    },
  };
}
