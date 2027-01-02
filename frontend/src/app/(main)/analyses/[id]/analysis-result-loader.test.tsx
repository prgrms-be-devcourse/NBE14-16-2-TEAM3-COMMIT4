// @vitest-environment jsdom
import { cleanup, fireEvent, screen, within } from "@testing-library/react";
import { afterEach, describe, expect, it, vi } from "vitest";

import { LoginPromptProvider } from "@/components/login-prompt";
import { ToastProvider } from "@/components/toast";

import { posting } from "../../jobs/_lib/fixture";
import { fail, fakeServer, ok, renderPage } from "../../jobs/_lib/test-page";
import { options, result } from "../_lib/fixture";
import { AnalysisResultLoader } from "./analysis-result-loader";

vi.mock("next/navigation", () => ({ useRouter: () => ({ push: vi.fn() }) }));

const USER = { id: 1, email: "a@b.c", nickname: "지원", careerProfileFilled: false };

afterEach(() => {
  cleanup();
  vi.unstubAllGlobals();
});

/** 결과 화면이 부르는 주소마다 다른 답을 준다. */
function server(analysis = result(), answers: Record<string, () => Response> = {}) {
  return fakeServer((url) => {
    const path = url.pathname.replace("/api/v1", "");
    if (answers[path]) return answers[path]();
    if (path === "/postings/7") return ok(posting({ title: "백엔드 개발자" }));
    if (path === "/analyses/current") return ok(null);
    return ok(analysis);
  });
}

const show = () =>
  renderPage(
    <ToastProvider>
      <LoginPromptProvider>
        <AnalysisResultLoader id="31" />
      </LoginPromptProvider>
    </ToastProvider>,
    USER,
  );

const section = (name: string) =>
  within(screen.getByRole("heading", { name }).closest("section") as HTMLElement);

describe("분석 결과", () => {
  it("일치율, 한 줄 평가, 확인한 개수를 보여 준다", async () => {
    const calls = server();
    show();

    expect(await screen.findByRole("heading", { name: "조금만 보완하면 돼요" })).toBeTruthy();
    expect(screen.getByRole("img", { name: "필수 요건 일치율 50%" }).textContent).toBe("50%");
    expect(screen.getByText("필수 요건 2개 중 1개에서 근거를 확인했어요.")).toBeTruthy();
    expect(await screen.findByText(/채움소프트 · 백엔드 개발자/)).toBeTruthy();
    expect(calls).toContain("/analyses/31");
  });

  it("필수 요건, 우대사항, 인재상을 나눠 결과를 적는다", async () => {
    server();
    show();
    await screen.findByRole("heading", { name: "필수 요건별 결과" });

    const required = section("필수 요건별 결과");
    expect(required.getByText("근거 확인")).toBeTruthy();
    expect(required.getByText("근거를 찾지 못함")).toBeTruthy();
    expect(required.getByText("이력서 v3에서 찾았어요.")).toBeTruthy();
    expect(section("우대사항").getByText("경험 있음")).toBeTruthy();
    expect(section("인재상").getByText("확인 어려움")).toBeTruthy();
  });

  it("근거에는 공고 문장과 문서 문장을 함께 둔다", async () => {
    server();
    show();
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
    server();
    show();
    await screen.findByRole("heading", { name: "보완 제안" });

    const fix = section("보완 제안");
    expect(fix.getByText("해 본 적이 있다면 프로젝트 설명에 적어 주세요.")).toBeTruthy();
    expect(fix.getByText("고치면 좋은 문서: 이력서 v3")).toBeTruthy();
    expect(screen.getByText(/AI 분석은 참고용이에요/).textContent).toContain(
      "읽은 문서: 이력서 v3, 포트폴리오 v2",
    );
  });

  it("머리에 회사, 공고 제목, 한국 시간으로 적은 분석 시각을 둔다", async () => {
    server(result({ createdAt: "2026-12-20T06:58:00Z" }));
    show();

    expect(await screen.findByText("채움소프트 · 백엔드 개발자 · 12.20 15:58에 분석")).toBeTruthy();
    expect(screen.getByRole("link", { name: "지난 분석" }).getAttribute("href")).toBe("/analyses");
  });

  it("공고를 못 읽어도 시각과 결과는 보여 준다", async () => {
    server(result(), { "/postings/7": () => fail(404, "NOT_FOUND", "찾는 대상이 없어요.") });
    show();

    expect(await screen.findByRole("heading", { name: "조금만 보완하면 돼요" })).toBeTruthy();
    expect(screen.getByText("12.20 15:58에 분석")).toBeTruthy();
  });

  it("다시 분석을 누르면 그 공고의 분석 창을 열고, 지원이 없으면 지원 상세를 두지 않는다", async () => {
    HTMLDialogElement.prototype.showModal = function () {
      this.open = true;
    };
    HTMLDialogElement.prototype.close = function () {
      this.open = false;
    };
    const calls = server(result(), { "/analyses/options": () => ok(options()) });
    show();

    fireEvent.click(await screen.findByRole("button", { name: "다시 분석" }));

    expect(await screen.findByLabelText("이력서")).toBeTruthy();
    expect(calls).toContain("/analyses/options?postingId=7");
    expect(screen.queryByRole("button", { name: "지원 상세" })).toBeNull();
  });

  it("지원이 있으면 눌리지 않는 지원 상세를 둔다", async () => {
    server(result({ applicationId: 12 }));
    show();

    const detail = await screen.findByRole("button", { name: "지원 상세" });
    expect((detail as HTMLButtonElement).disabled).toBe(true);
  });

  it("분석 불가는 이유를 알려 주고 일치율을 그리지 않는다", async () => {
    server(
      result({
        status: "UNAVAILABLE",
        unavailableReason: "이력서에서 글자를 읽지 못했어요.",
        requiredMatchRate: null,
        verdict: null,
        items: [],
      }),
    );
    show();

    expect(await screen.findByText("이력서에서 글자를 읽지 못했어요.")).toBeTruthy();
    expect(screen.getByRole("heading", { name: "분석할 수 없었어요" })).toBeTruthy();
    expect(screen.queryByRole("img")).toBeNull();
    expect(screen.queryByRole("heading", { name: "필수 요건별 결과" })).toBeNull();
    expect(screen.getByText(/읽은 문서/).textContent).toContain("이력서 v3");
  });

  it("비어 온 값이 있어도 깨지지 않는다", async () => {
    server(
      result({
        requiredMatchRate: 0,
        verdict: "NEEDS_WORK",
        documents: [],
        items: [
          {
            requirementId: null,
            kind: "REQUIRED",
            result: "NEEDS_CHECK",
            postingQuote: null,
            evidence: { docType: null, quote: null },
            suggestion: { docType: null, text: "확인해 주세요." },
          },
          {
            requirementId: null,
            kind: "REQUIRED",
            result: "CONFIRMED",
            postingQuote: "Java 경험",
            evidence: { docType: "COVER_LETTER", quote: "Java 로 만들었습니다." },
            suggestion: null,
          },
        ],
      }),
    );
    show();

    expect(await screen.findByRole("heading", { name: "보완이 필요해요" })).toBeTruthy();
    expect(screen.getAllByText("공고 요건")).toHaveLength(2);
    // 읽은 문서에 없는 종류는 종류 이름으로 적는다.
    expect(screen.getByText("자기소개서에서 찾았어요.")).toBeTruthy();
    expect(screen.queryByText(/고치면 좋은 문서/)).toBeNull();
    expect(screen.getByText("AI 분석은 참고용이에요.")).toBeTruthy();
  });

  it.each(["999", "abc"])("없는 분석(%s)은 알리고 지난 분석으로 보낸다", async (id) => {
    const calls = server(result(), {
      "/analyses/999": () => fail(404, "NOT_FOUND", "찾는 대상이 없어요."),
    });
    renderPage(<AnalysisResultLoader id={id} />);

    expect(await screen.findByText("찾는 분석이 없어요")).toBeTruthy();
    expect(screen.getByRole("link", { name: "지난 분석 보기" }).getAttribute("href")).toBe(
      "/analyses",
    );
    expect(calls.filter((call) => call === "/analyses/999").length).toBe(id === "999" ? 1 : 0);
  });

  it("서버 오류는 다시 시도를 둔다", async () => {
    server(result(), { "/analyses/31": () => fail(500, "INTERNAL_ERROR", "잠시 뒤에 해 주세요.") });
    show();

    expect(await screen.findByRole("button", { name: "다시 시도" })).toBeTruthy();
    expect(screen.getByRole("heading", { name: "분석 결과" })).toBeTruthy();
  });

  const FAILED = "마지막 분석을 마치지 못했어요. 아래는 이전에 분석한 결과예요.";

  it("같은 공고의 마지막 시도가 실패했으면 이전 결과라고 알린다", async () => {
    server(result(), { "/analyses/current": () => ok({ postingId: 7, status: "FAILED" }) });
    show();

    expect(await screen.findByText(FAILED)).toBeTruthy();
    expect(screen.getByRole("heading", { name: "조금만 보완하면 돼요" })).toBeTruthy();
  });

  it.each([
    ["다른 공고의 실패", () => ok({ postingId: 8, status: "FAILED" })],
    ["진행 중", () => ok({ postingId: 7, status: "PENDING" })],
    ["상태를 못 읽음", () => fail(400, "VALIDATION_FAILED", "값을 확인해 주세요.")],
  ])("%s 에는 실패 안내를 띄우지 않는다", async (_, current) => {
    const calls = server(result(), { "/analyses/current": current });
    show();

    expect(await screen.findByRole("heading", { name: "조금만 보완하면 돼요" })).toBeTruthy();
    await vi.waitFor(() => expect(calls).toContain("/analyses/current"));
    await new Promise((resolve) => setTimeout(resolve, 20));
    expect(screen.queryByText(FAILED)).toBeNull();
  });

  it("추가 확인 필요는 문장이 있어도 찾았다고 적지 않는다", async () => {
    server(
      result({
        items: [
          {
            requirementId: 501,
            kind: "REQUIRED",
            result: "NEEDS_CHECK",
            postingQuote: "Kubernetes 운영 경험",
            evidence: { docType: "RESUME", quote: "Docker 로 배포했습니다." },
            suggestion: null,
          },
        ],
      }),
    );
    show();

    expect(await screen.findByText("추가 확인 필요")).toBeTruthy();
    expect(screen.queryByText(/에서 찾았어요/)).toBeNull();
    expect(screen.getByText("근거 보기").closest("details")?.textContent).toContain(
      "Docker 로 배포했습니다.",
    );
  });
});
