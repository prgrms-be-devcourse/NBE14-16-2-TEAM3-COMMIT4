import { APPLICATION_STATUSES } from "../../jobs/_lib/format";
import type { ApplicationStatus } from "../../jobs/_lib/types";
import { type ApplicationSummary, STATUS_ORDER } from "../_lib/api";
import type { StatusChange } from "./use-status-change";

export function StatusSelect({
  application,
  statusChange,
}: {
  application: ApplicationSummary;
  statusChange: StatusChange;
}) {
  return (
    <select
      className="mini"
      aria-label={`${application.posting.companyName} 지원 상태 바꾸기`}
      // 고른 값을 따로 두지 않아, 확인 창에서 취소하면 원래 값으로 돌아간다.
      value={statusChange.statusOf(application)}
      disabled={statusChange.isPending(application)}
      onChange={(event) =>
        statusChange.change(application, event.target.value as ApplicationStatus)
      }
    >
      {STATUS_ORDER.map((status) => (
        <option key={status} value={status}>
          {APPLICATION_STATUSES[status].name}
        </option>
      ))}
    </select>
  );
}
