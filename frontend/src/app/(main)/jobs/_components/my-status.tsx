import { APPLICATION_STATUSES } from "../_lib/format";
import type { ApplicationStatus } from "../_lib/types";

/** 내 지원 상태. '준비 중'은 꼬리표, 지원한 뒤는 색 점이 붙은 글자다. */
export function MyStatus({ status }: { status: ApplicationStatus }) {
  const { name, tone } = APPLICATION_STATUSES[status];
  return status === "PREPARING" ? (
    <span className="tag is-match">{name}</span>
  ) : (
    <span className={`status ${tone}`}>{name}</span>
  );
}
