import { renderToStaticMarkup } from "react-dom/server";
import { describe, expect, it } from "vitest";

import { posting } from "../_lib/fixture";
import type { PostingDetail } from "../_lib/types";
import { Requirements } from "./requirements";

const html = (over: Partial<PostingDetail> = {}) =>
  renderToStaticMarkup(<Requirements posting={posting(over)} />);

const requirement = (id: number, content: string) => ({ id, content, criteria: null });

const count = (text: string, part: string) => text.split(part).length - 1;

describe("요건과 설명", () => {
  it("요건을 종류별로 보여 주고, 인재상은 꼬리표 이름(없으면 문장)이다", () => {
    const page = html({
      requirementStatus: "DONE",
      requirements: {
        required: [requirement(1, "Java 개발 경험")],
        preferred: [requirement(2, "Kafka 경험")],
        talent: [
          { id: 3, content: "함께 일해요", talentTag: { id: 1, name: "협업" } },
          { id: 4, content: "끝까지 해내요", talentTag: null },
        ],
      },
    });
    expect(page).toContain("Java 개발 경험");
    expect(page).toContain("Kafka 경험");
    expect(page).toContain('<span class="tag">협업</span>');
    expect(page).toContain('<span class="tag">끝까지 해내요</span>');
    expect(page).not.toContain("공고에 적혀 있지 않아요");
  });

  it("빈 종류는 공고에 적혀 있지 않다고 알린다", () => {
    const page = html({
      requirementStatus: "DONE",
      requirements: { required: [requirement(1, "Java")], preferred: [], talent: [] },
    });
    expect(count(page, "공고에 적혀 있지 않아요")).toBe(2);
  });

  it("요건이 없고 본문이 있으면 정리 상태를 알린다", () => {
    const description = "서버를 만듭니다";
    expect(html({ description, requirementStatus: "PENDING" })).toContain("요건을 정리하고 있어요");
    expect(html({ description, requirementStatus: "FAILED" })).toContain(
      "요건을 정리하지 못했어요",
    );
    expect(html({ description, requirementStatus: "DONE" })).toContain("공고에 적혀 있지 않아요");
    expect(html({ description })).toContain("서버를 만듭니다");
  });

  it("요건도 본문도 없으면 정리 중이어도 아무것도 그리지 않는다", () => {
    expect(html({ requirementStatus: "PENDING" })).toBe("");
    expect(html({ requirementStatus: "FAILED", description: "  " })).toBe("");
  });
});
