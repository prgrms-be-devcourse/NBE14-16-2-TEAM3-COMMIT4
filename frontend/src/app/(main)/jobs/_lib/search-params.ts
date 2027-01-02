// 주소(`/jobs?q=...`)에 둔 조건을 목록 API 의 쿼리로 바꾼다.
import { CAREER_RANGE_NAMES, JOB_CATEGORY_NAMES } from "./format";
import { isId } from "./ids";

// [주소의 이름, API 의 이름, 받는 값]. 그 밖의 값은 서버가 400 을 주므로 버린다.
const LIST_CONDITIONS: [string, string, (value: string) => boolean][] = [
  ["career", "careerRanges", (value) => Object.hasOwn(CAREER_RANGE_NAMES, value)],
  ["region", "regionIds", isId],
  ["skill", "skillIds", isId],
  ["job", "jobCategories", (value) => Object.hasOwn(JOB_CATEGORY_NAMES, value)],
];

/** 보기(view)는 추천 공고와 담은 공고만 보낸다. 서버의 처음 값이 전체다. */
export function toListQuery(address: URLSearchParams): URLSearchParams {
  const query = new URLSearchParams();

  // 알림의 링크는 대문자로 온다.
  const view = address.get("view")?.toLowerCase();
  if (view === "recommended" || view === "saved") {
    query.set("view", view.toUpperCase());
  }

  // 서버는 두 글자부터 100글자까지 받는다.
  const keyword = (address.get("q") ?? "").trim().slice(0, 100).trim();
  if (keyword.length >= 2) {
    query.set("query", keyword);
  }

  for (const [from, to, accepts] of LIST_CONDITIONS) {
    for (const value of new Set(address.getAll(from).filter(accepts))) {
      query.append(to, value);
    }
  }

  // 담은 공고는 마감한 것까지 모두 보여 준다.
  if (view === "saved" || address.get("closed") === "1") {
    query.set("hideClosed", "false");
  }

  return query;
}
