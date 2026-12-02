import type { Bot } from "@/state/store";
import type { Routine, RoutineRunOn } from "@/lib/routines";
import { atLocalTime } from "@/lib/routine-calendar";
import { EventEditor, nextHour } from "./RoutineCalendarPage";

export function RoutineEditor({
  routine,
  bots,
  lockedBotId, initialBotId,
  defaultRunOn, plain,
  onClose,
}: {
  routine?: Routine;
  bots: Bot[];
  lockedBotId?: string; initialBotId?: string;
  defaultRunOn?: RoutineRunOn; plain?: boolean;
  onClose: () => void;
}) {
  const at = routine?.schedule.type === "once"
    ? routine.schedule.at
    : routine?.schedule.type === "daily"
      ? atLocalTime(Date.now(), routine.schedule.time)
      : routine?.schedule.type === "interval"
        ? routine.schedule.anchorAt
      : routine?.schedule.type === "cron"
        ? routine.nextRunAt ?? nextHour()
      : nextHour();
  return <EventEditor seed={{ kind: "routine", at, durationMinutes: routine?.durationMinutes ?? 30, botIds: lockedBotId ? [lockedBotId] : routine ? [routine.botId] : initialBotId ? [initialBotId] : bots.length === 1 ? [bots[0]!.id] : [], routine }} bots={bots} lockedBotId={lockedBotId} defaultRunOn={defaultRunOn} plain={plain} onClose={onClose} onSavedCall={() => {}} />;
}
