// 날짜는 `YYYY-MM-DD` 문자열로 주고받고 UTC 로만 계산해서 브라우저 시간대에 흔들리지 않게 한다.
const DAY_MS = 24 * 60 * 60 * 1000;

function addDays(date: string, days: number): string {
  return new Date(Date.parse(date) + days * DAY_MS).toISOString().slice(0, 10);
}

/** `value`가 실제로 있는 `YYYY-MM-DD` 날짜인지. `2026-02-30`은 3월로 넘어가므로 아니다. */
export function isDate(value: string): boolean {
  const time = Date.parse(value);
  return !Number.isNaN(time) && new Date(time).toISOString().slice(0, 10) === value;
}

/** `date`가 든 달에서 `months`만큼 옮긴 달의 1일 */
export function monthStart(date: string, months: number): string {
  const moved = new Date(`${date.slice(0, 7)}-01`);
  moved.setUTCMonth(moved.getUTCMonth() + months);
  return moved.toISOString().slice(0, 10);
}

/** `date`가 든 달을 덮는 주의 날짜들. 일요일부터 토요일까지다. */
export function monthGrid(date: string): string[] {
  const first = monthStart(date, 0);
  const last = addDays(monthStart(date, 1), -1);
  const start = addDays(first, -new Date(first).getUTCDay());
  const end = addDays(last, 6 - new Date(last).getUTCDay());
  const length = (Date.parse(end) - Date.parse(start)) / DAY_MS + 1;
  return Array.from({ length }, (_, index) => addDays(start, index));
}
