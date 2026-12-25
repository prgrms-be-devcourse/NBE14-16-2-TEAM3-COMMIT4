// @vitest-environment jsdom
import { cleanup, screen, within } from "@testing-library/react";
import { afterEach, describe, expect, it, vi } from "vitest";

import { fakeServer, ok, renderPage } from "../../jobs/_lib/test-page";
import { result } from "../_lib/fixture";
import { AnalysisResultLoader } from "./analysis-result-loader";

afterEach(() => {
  cleanup();
  vi.unstubAllGlobals();
});

const section = (name: string) =>
  within(screen.getByRole("heading", { name }).closest("section") as HTMLElement);

describe("분석 결과", () => {
  it("일치율, 한 줄 평가, 확인한 개수를 보여 준다", async () => {
    const calls = fakeServer(() => ok(result()));
    renderPage(<AnalysisResultLoader id="31" />);

    expect(await screen.findByRole("heading", { name: "조금만 보완하면 돼요" })).toBeTruthy();
    expect(screen.getByRole("img", { name: "필수 요건 2개 중 1개 근거 확인" }).textContent).toBe(
      "50%",
    );
    expect(screen.getByText("필수 요건 2개 중 1개에서 근거를 확인했어요.")).toBeTruthy();
    expect(calls).toContain("/analyses/31");
  });

  it("필수 요건, 우대사항, 인재상을 나눠 결과를 적는다", async () => {
    fakeServer(() => ok(result()));
    renderPage(<AnalysisResultLoader id="31" />);
    await screen.findByRole("heading", { name: "필수 요건별 결과" });

    const required = section("필수 요건별 결과");
    expect(required.getByText("근거 확인")).toBeTruthy();
    expect(required.getByText("근거를 찾지 못함")).toBeTruthy();
    expect(required.getByText("이력서 v3에서 찾았어요.")).toBeTruthy();
    expect(section("우대사항").getByText("경험 있음")).toBeTruthy();
    expect(section("인재상").getByText("확인 어려움")).toBeTruthy();
  });

  it("근거에는 공고 문장과 문서 문장을 함께 둔다", async () => {
    fakeServer(() => ok(result()));
    renderPage(<AnalysisResultLoader id="31" />);
    await screen.findByRole("heading", { name: "필수 요건별 결과" });

    const [confirmed, missing] = screen
      .getAllByText("근거 보기")
      .map((summary) => summary.closest("details") as HTMLElement);
    expect(confirmed.textContent).toContain("공고 문장Java로 서버를 개발한 경험");
    expect(confirmed.textContent).toContain(
      "문서 문장 · 이력서 v3Spring Boot 결제 서버를 운영했습니다.",
    );
    expect(missing.textContent).toContain("문서 문장고른 문서에서 찾지 못했어요.");
  });

  it("보완 제안과 고치면 좋은 문서, 읽은 문서를 보여 준다", async () => {
    fakeServer(() => ok(result()));
    renderPage(<AnalysisResultLoader id="31" />);
    await screen.findByRole("heading", { name: "보완 제안" });

    const fix = section("보완 제안");
    expect(fix.getByText("해 본 적이 있다면 프로젝트 설명에 적어 주세요.")).toBeTruthy();
    expect(fix.getByText("고치면 좋은 문서: 이력서 v3")).toBeTruthy();
    expect(screen.getByText(/AI 분석은 참고용이에요/).textContent).toContain(
      "읽은 문서: 이력서 v3, 포트폴리오 v2",
    );
  });
});
