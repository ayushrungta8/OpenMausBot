import type { RoutineRequestOperation } from "../shared/routine-request.ts";
import { routineModelRefusal, type RoutineModelChecks } from "./routine-input.ts";
import type { Routine } from "./routines.ts";

export function routineModelRequestRefusal(
  checks: RoutineModelChecks,
  operation: RoutineRequestOperation,
  owner: string,
  existing: Pick<Routine, "botId" | "botIds" | "modelSelection"> | undefined,
): { status: number; error: string } | null {
  if (operation.action !== "create" && operation.action !== "update") return null;
  const body = operation.action === "create"
    ? { botId: owner, modelSelection: operation.routine.modelSelection }
    : { modelSelection: operation.changes.modelSelection };
  return routineModelRefusal(body, checks, existing);
}
