// @vitest-environment jsdom
import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { cleanup, fireEvent, render, screen } from "@testing-library/react";
import { afterEach, describe, expect, it, vi } from "vitest";

import { fail, fakeServer, ok, renderPage } from "../../jobs/_lib/test-page";
import { summary } from "../_lib/fixture";
import { AnalysisList } from "./analysis-list";

afterEach(() => {
  cleanup();
  vi.unstubAllGlobals();
});

const page = (items: unknown[], nextCursor: string | null = null) =>
  ok({ items, nextCursor, hasNext: nextCursor !== null });

/** 목록 화면이 부르는 주소마다 다른 답을 준다. */
function server(answers: Record<string, (url: URL) => Response | Promise<Response>> = {}) {
  return fakeServer((url) => {
    const path = url.pathname.replace("/api/v1", "");
    if (answers[path]) return answers[path](url);
    if (path === "/ai-usage") return ok({ ANALYSIS: { limit: 5, remaining: 3 } });
    if (path === "/analyses/current") return ok(null);
    return page([summary(31)]);
  });
}

/** 화면을 닫았다가 다시 열 때처럼, 받아 둔 응답을 남긴 채 다시 그린다. */
function renderWith(client: QueryClient) {
  return render(
    <QueryClientProvider client={client}>
      <AnalysisList />
    </QueryClientProvider>,
  );
}

describe("지난 분석", () => {
  it("줄마다 회사와 공고, 읽은 문서, 시각, 일치율을 적고 결과로 잇는다", async () => {
    server();
    renderPage(<AnalysisList />);

    const row = await screen.findByRole("link", { name: /데일리랩 · 백엔드 개발자 31/ });
    expect(row.getAttribute("href")).toBe("/analyses/31");
    expect(row.textContent).toContain("이력서 v3, 포트폴리오 v2 · 12.20 15:58");
    expect(row.textContent).toContain("일치율 75%");
  });

  it("분석 불가는 일치율 대신 분석 불가라고 적는다", async () => {
    server({
      "/analyses": () =>
        page([
          summary(31, {
            status: "UNAVAILABLE",
            requiredMatchRate: null,
            verdict: null,
            documentLabels: [],
          }),
        ]),
    });
    renderPage(<AnalysisList />);

    const row = await screen.findByRole("link", { name: /데일리랩/ });
    expect(row.textContent).toContain("분석 불가");
    expect(row.textContent).not.toContain("null");
    expect(row.textContent).not.toContain("· 12.20");
  });

  it("오늘 남은 횟수를 알려 준다", async () => {
    server();
    renderPage(<AnalysisList />);

    expect((await screen.findByText("3 / 5")).closest("p")?.textContent).toBe(
      "분석은 공고 상세나 지원 상세의 '맞춤 서류 분석하기'에서 시작해요. 오늘 남은 횟수는 3 / 5이에요.",
    );
  });

  it("남은 횟수를 못 읽어도 목록은 보여 준다", async () => {
    server({ "/ai-usage": () => fail(500, "INTERNAL_ERROR", "잠시 뒤에 해 주세요.") });
    renderPage(<AnalysisList />);

    expect(await screen.findByRole("link", { name: /데일리랩/ })).toBeTruthy();
    expect(screen.queryByText(/남은 횟수/)).toBeNull();
    expect(screen.getByText(/맞춤 서류 분석하기/)).toBeTruthy();
  });

  it("더 보기를 누르면 다음 쪽을 이어 붙인다", async () => {
    const calls = server({
      "/analyses": (url) =>
        url.searchParams.get("cursor") ? page([summary(30)]) : page([summary(31)], "31"),
    });
    renderPage(<AnalysisList />);

    fireEvent.click(await screen.findByRole("button", { name: "더 보기" }));

    expect(await screen.findByRole("link", { name: /백엔드 개발자 30/ })).toBeTruthy();
    expect(screen.getByRole("link", { name: /백엔드 개발자 31/ })).toBeTruthy();
    expect(screen.queryByRole("button", { name: "더 보기" })).toBeNull();
    expect(calls).toContain("/analyses?cursor=31");
  });

  it("다음 쪽을 못 받으면 받은 목록은 두고 다시 시도를 둔다", async () => {
    server({
      "/analyses": (url) =>
        url.searchParams.get("cursor")
          ? fail(500, "INTERNAL_ERROR", "잠시 뒤에 해 주세요.")
          : page([summary(31)], "31"),
    });
    renderPage(<AnalysisList />);

    fireEvent.click(await screen.findByRole("button", { name: "더 보기" }));

    expect(await screen.findByRole("button", { name: "다시 시도" })).toBeTruthy();
    expect(screen.getByRole("link", { name: /데일리랩/ })).toBeTruthy();
  });

  it("분석한 적이 없으면 공고를 보러 가게 한다", async () => {
    server({ "/analyses": () => page([]) });
    renderPage(<AnalysisList />);

    expect(await screen.findByText("아직 분석한 공고가 없어요")).toBeTruthy();
    expect(screen.getByRole("link", { name: "공고 보러 가기" }).getAttribute("href")).toBe("/jobs");
  });

  it("목록을 못 읽으면 다시 시도를 둔다", async () => {
    server({ "/analyses": () => fail(500, "INTERNAL_ERROR", "잠시 뒤에 해 주세요.") });
    renderPage(<AnalysisList />);

    expect(await screen.findByRole("button", { name: "다시 시도" })).toBeTruthy();
  });

  it.each([
    ["지난 결과가 있어도", [summary(31)]],
    ["목록이 비어도", []],
  ])("%s 마지막 시도가 실패했으면 알리고 그 공고로 잇는다", async (_, items) => {
    server({
      "/analyses": () => page(items),
      "/analyses/current": () => ok({ postingId: 8, status: "FAILED" }),
    });
    renderPage(<AnalysisList />);

    const link = await screen.findByRole("link", { name: "공고 보기" });
    expect(link.getAttribute("href")).toBe("/jobs/8");
    expect(link.closest("p")?.textContent).toContain("마지막 분석을 마치지 못했어요.");
  });

  it("실패한 분석의 공고가 지워졌으면 링크 없이 알린다", async () => {
    server({ "/analyses/current": () => ok({ postingId: null, status: "FAILED" }) });
    renderPage(<AnalysisList />);

    expect(await screen.findByText("마지막 분석을 마치지 못했어요.")).toBeTruthy();
    expect(screen.queryByRole("link", { name: "공고 보기" })).toBeNull();
  });

  it("받아 둔 목록을 다시 읽는 동안에는 더 보기를 누를 수 없다", async () => {
    let answer: ((response: Response) => void) | undefined;
    let reopened = false;
    server({
      "/analyses": () =>
        reopened ? new Promise((resolve) => (answer = resolve)) : page([summary(31)], "31"),
    });
    const client = new QueryClient();
    const first = renderWith(client);
    await screen.findByRole("button", { name: "더 보기" });
    first.unmount();

    reopened = true;
    renderWith(client);
    const more = screen.getByRole("button", { name: "더 보기" }) as HTMLButtonElement;
    expect(more.disabled).toBe(true);

    // 토큰을 확인한 뒤에 보내므로, 요청이 서버에 닿은 다음에 답한다.
    await vi.waitFor(() => expect(answer).toBeDefined());
    answer!(page([summary(32), summary(31)], "31"));
    expect(await screen.findByRole("link", { name: /백엔드 개발자 32/ })).toBeTruthy();
    await vi.waitFor(() => expect(more.disabled).toBe(false));
  });

  it("실패를 알린 뒤 다시 열 때 상태를 못 읽으면 안내를 지운다", async () => {
    let broken = false;
    server({
      "/analyses/current": () =>
        broken
          ? fail(500, "INTERNAL_ERROR", "잠시 뒤에 해 주세요.")
          : ok({ postingId: 8, status: "FAILED" }),
    });
    const client = new QueryClient();
    const first = renderWith(client);
    await screen.findByRole("link", { name: "공고 보기" });
    first.unmount();

    broken = true;
    renderWith(client);

    await vi.waitFor(() => expect(screen.queryByText("마지막 분석을 마치지 못했어요.")).toBeNull());
    expect(screen.queryByRole("link", { name: "공고 보기" })).toBeNull();
  });
});
