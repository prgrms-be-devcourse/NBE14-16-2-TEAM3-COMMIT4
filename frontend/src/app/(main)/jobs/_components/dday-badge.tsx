import { dday } from "../_lib/format";
import type { PostingSummary } from "../_lib/types";

export function DdayBadge({
  posting,
  now,
}: {
  posting: Pick<PostingSummary, "deadline" | "status">;
  now: Date;
}) {
  const { label, state } = dday(posting.deadline, posting.status, now);
  return <span className={state ? `dday is-${state}` : "dday"}>{label}</span>;
}
