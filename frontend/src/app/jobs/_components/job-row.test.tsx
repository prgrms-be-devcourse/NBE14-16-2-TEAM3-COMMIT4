import { renderToStaticMarkup } from "react-dom/server";
import { describe, expect, it } from "vitest";

import { posting } from "../_lib/fixture";
import type { PostingSummary } from "../_lib/types";
import { JobRow } from "./job-row";

const NOW = new Date("2027-01-01T00:00:00+09:00");
const html = (over: Partial<PostingSummary> = {}) =>
  renderToStaticMarkup(<JobRow posting={posting(over)} now={NOW} />);

describe("공고 카드", () => {
  it("누르면 상세로 가는 링크다", () => {
    expect(html()).toMatch(/<a class="job-link" href="\/jobs\/7"><h3>백엔드 개발자<\/h3><\/a>/);
  });

  it("빈 칸이 많아도 회사 첫 글자와 상시가 보인다", () => {
    const card = html();
    expect(card).toContain(">채</span>");
    expect(card).toContain("상시");
    expect(card).toContain(">수집</div>");
    expect(card).not.toContain("null");
  });

  it("로그인 전 담기는 눌리지 않고 자물쇠가 붙는다", () => {
    expect(html()).toMatch(/<button[^>]*disabled=""[^>]*aria-label="채움소프트 공고 담기"/);
    expect(html()).toContain('class="lock"');
  });

  it("새 공고, 기술, 내 지원 상태를 보여 준다", () => {
    const card = html({
      isNew: true,
      skills: [{ id: 1, name: "Java" }],
      myApplication: { id: 3, status: "APPLIED" },
    });
    expect(card).toContain("새 공고");
    expect(card).toContain('<span class="tag">Java</span>');
    expect(card).toContain('<span class="status tone-accent">지원 완료</span>');
    expect(card).not.toContain("공고 담기");
  });

  it("첫 글자는 앞의 괄호 표시를 건너뛴다", () => {
    const tile = (name: string) =>
      html({ company: { id: 1, name, logoUrl: null, companySize: null } });
    for (const name of ["(주)채움", "[시험] 채움", "㈜채움"]) {
      expect(tile(name)).toContain(">채</span>");
    }
    expect(tile("(주)")).toContain(">(</span>");
  });
});
