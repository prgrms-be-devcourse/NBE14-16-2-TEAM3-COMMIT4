import { describe, expect, it } from "vitest";

import { dday, metaLine } from "./format";

// 한국 시간 2027-01-01 00:30. UTC 로는 아직 12월 31일이다.
const NOW = new Date("2026-12-31T15:30:00Z");

describe("D-day", () => {
  it("한국 날짜로 남은 날을 센다", () => {
    expect(dday("2027-01-11", "OPEN", NOW)).toEqual({ label: "D-10", state: null });
  });

  it("3일 이내는 급하다", () => {
    expect(dday("2027-01-01", "OPEN", NOW)).toEqual({ label: "D-DAY", state: "urgent" });
    expect(dday("2027-01-04", "OPEN", NOW)).toEqual({ label: "D-3", state: "urgent" });
    expect(dday("2027-01-05", "OPEN", NOW)).toEqual({ label: "D-4", state: null });
  });

  it("지났거나 닫힌 공고는 마감이다", () => {
    const closed = { label: "마감", state: "closed" };
    expect(dday("2026-12-31", "OPEN", NOW)).toEqual(closed);
    expect(dday("2027-01-11", "CLOSED", NOW)).toEqual(closed);
    expect(dday(null, "CLOSED", NOW)).toEqual(closed);
  });

  it("마감일이 없으면 상시다", () => {
    expect(dday(null, "OPEN", NOW)).toEqual({ label: "상시", state: null });
  });
});

describe("카드 설명줄", () => {
  it("직무, 경력, 규모, 지역, 넣은 사람 순서로 잇는다", () => {
    expect(
      metaLine({
        jobCategory: "BACKEND",
        experience: "신입",
        company: { id: 1, name: "회사", logoUrl: null, companySize: "STARTUP" },
        region: { id: 1, name: "서울" },
        sourceType: "CRAWLED",
      }),
    ).toBe("백엔드 · 신입 · 스타트업 · 서울 · 수집");
  });

  it("빈 칸은 빼서 가운뎃점이 남지 않는다", () => {
    const empty = {
      jobCategory: null,
      experience: null,
      company: { id: 1, name: "회사", logoUrl: null, companySize: null },
      region: null,
      sourceType: null,
    };
    expect(metaLine(empty)).toBe("");
    expect(metaLine({ ...empty, experience: "  ", sourceType: "USER" })).toBe("사용자");
  });
});
