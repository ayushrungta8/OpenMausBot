import { sameModelSelection } from "../shared/thread-model.ts";
import type { ModelSelection } from "../shared/wire.ts";
import { canManage } from "./peer-roster.ts";
import { routineThreadModel, type RoutineModelChecks } from "./routine-input.ts";
import type { Routine, RoutineManager, RoutineRun } from "./routines.ts";
import type { Store } from "./store.ts";

function previousEventRun(runs: readonly RoutineRun[], run: Pick<RoutineRun, "id" | "routineId" | "botId">): RoutineRun | undefined {
  if (!run.routineId) return undefined;
  return runs.find((other) => other.id !== run.id && other.routineId === run.routineId && other.botId === run.botId && other.threadId);
}

/** The conversation the same trigger's latest earlier run for this bot worked in. */
export function previousEventThread(runs: readonly RoutineRun[], run: Pick<RoutineRun, "id" | "routineId" | "botId">): string | null {
  return previousEventRun(runs, run)?.threadId ?? null;
}

type RunModel = Pick<Routine, "botId" | "modelSelection">;
export function createRoutineConversations({ store, modelChecks, routines, webhook, appEvent, waitConversation }: {
  store: Pick<Store, "bot" | "taskByThread" | "botByThread" | "groupByThread">;
  modelChecks: RoutineModelChecks;
  routines: () => Pick<RoutineManager, "listRuns" | "routineHeld"> | null;
  webhook: (id: string) => RunModel | undefined;
  appEvent: (id: string) => RunModel | null;
  waitConversation: (run: RoutineRun) => string | null;
}) {
  const routine = (id: string) => routines()?.routineHeld(id);

  function model(run: RoutineRun): ModelSelection | undefined {
    const definition = run.eventSource === "wait" ? undefined
      : run.eventSource === "app" ? appEvent(run.routineId)
      : run.triggerSource === "webhook" ? webhook(run.routineId)
      : routine(run.routineId);
    if (run.eventSource === "app" || run.triggerSource === "webhook") {
      return definition?.botId === run.botId ? routineThreadModel(definition, modelChecks) : undefined;
    }
    return routineThreadModel(definition ?? undefined, modelChecks, run.botId);
  }

  function runConversation(run: RoutineRun): string | null {
    if (run.eventSource === "wait") return waitConversation(run);
    if (run.sameConversation && run.target === "bot") {
      const previous = previousEventRun(routines()?.listRuns() ?? [], run);
      if (!previous?.threadId) return null;
      const task = store.taskByThread(run.botId, previous.threadId);
      if (!task) return null;
      const selection = model(run);
      const sameModel = selection ? sameModelSelection(task.modelSelection, selection) : !previous.modelSelection;
      return sameModel ? previous.threadId : null;
    }
    if (run.target !== "bot" || routine(run.routineId)?.schedule.type !== "limit_reset") return null;
    const source = routineSourceOwner(run);
    return source && !source.group && source.bot.id === run.botId ? source.threadId : null;
  }

  function routineSourceOwner(run: Pick<RoutineRun, "botId" | "sourceThreadId" | "resultsThreadId">) {
    if (run.resultsThreadId) {
      const bot = store.bot(run.botId);
      const task = bot && store.taskByThread(bot.id, run.resultsThreadId);
      return bot && !bot.hidden && task && !task.routineRunId
        ? { bot, group: undefined, threadId: task.threadId }
        : null;
    }
    const threadId = run.sourceThreadId?.trim();
    if (!threadId) return null;
    // Validate before messagesFor(): Store lazily opens transcript storage, so an orphan id would recreate a deleted conversation.
    const bot = store.bot(run.botId);
    if (!bot) return null;
    // Stamped from the confirmed request, never calendar input; recheck authority, since either bot may have moved since.
    const sourceBot = store.botByThread(threadId);
    if (sourceBot && !sourceBot.hidden && !store.taskByThread(sourceBot.id, threadId)?.routineRunId &&
      (sourceBot.id === bot.id || canManage(sourceBot, bot))) {
      return { bot: sourceBot, group: undefined, threadId };
    }
    const group = store.groupByThread(threadId);
    return group?.memberIds.includes(bot.id) ? { bot, group, threadId } : null;
  }

  return {
    model, runConversation, routineSourceOwner,
    routineSourceThread: (run: RoutineRun) => routineSourceOwner(run)?.threadId ?? null,
  };
}
