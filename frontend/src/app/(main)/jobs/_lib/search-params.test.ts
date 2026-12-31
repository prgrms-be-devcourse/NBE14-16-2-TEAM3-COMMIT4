import { describe, expect, it } from "vitest";

import { toListQuery } from "./search-params";

const query = (address: string) => toListQuery(new URLSearchParams(address)).toString();

describe("주소의 조건을 목록 API 쿼리로 바꾼다", () => {
  it("조건이 없으면 빈 쿼리다", () => {
    expect(query("")).toBe("");
  });

  it("검색어와 고른 조건을 API 이름으로 옮긴다", () => {
    expect(
      query("q=백엔드&career=NEW&career=Y1_3&region=1&skill=3&skill=4&job=DATA&closed=1"),
    ).toBe(
      new URLSearchParams(
        "query=백엔드&careerRanges=NEW&careerRanges=Y1_3&regionIds=1&skillIds=3&skillIds=4&jobCategories=DATA&hideClosed=false",
      ).toString(),
    );
  });

  it("검색어는 앞뒤 빈칸을 빼고, 한 글자면 보내지 않는다", () => {
    expect(query("q=%20a%20")).toBe("");
    expect(query("q=%20ab%20")).toBe("query=ab");
  });

  it("검색어는 100글자까지만 보낸다", () => {
    expect(toListQuery(new URLSearchParams({ q: "a".repeat(101) })).get("query")).toHaveLength(100);
  });

  it("추천 보기는 대소문자를 가리지 않고 읽는다", () => {
    expect(query("view=recommended")).toBe("view=RECOMMENDED");
    expect(query("view=RECOMMENDED")).toBe("view=RECOMMENDED");
  });

  it("담은 보기는 마감한 공고까지 부른다", () => {
    expect(query("view=saved")).toBe("view=SAVED&hideClosed=false");
    expect(query("view=SAVED&closed=1")).toBe("view=SAVED&hideClosed=false");
  });

  it("모르는 view 는 보내지 않는다", () => {
    expect(query("view=all")).toBe("");
  });

  it("서버가 400 을 주는 값은 버린다", () => {
    expect(query("career=ABC&region=x&skill=-1&job=NOPE")).toBe("");
  });

  it("같은 조건을 두 번 적어도 한 번만 보낸다", () => {
    expect(query("skill=3&skill=3&career=NEW&career=NEW")).toBe("careerRanges=NEW&skillIds=3");
  });

  it("서버의 정수(Long) 범위를 넘는 id 는 버린다", () => {
    expect(query("region=9223372036854775807")).toBe("regionIds=9223372036854775807");
    expect(query("region=9223372036854775808&skill=99999999999999999999")).toBe("");
  });
});
