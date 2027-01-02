// @vitest-environment jsdom
import { focusManager, type QueryClient, useQueryClient } from "@tanstack/react-query";
import { act, cleanup, fireEvent, screen, waitFor } from "@testing-library/react";
import { useEffect } from "react";
import { afterEach, describe, expect, it, vi } from "vitest";

import { LoginPromptProvider } from "@/components/login-prompt";
import { ToastProvider } from "@/components/toast";

import { posting } from "../_lib/fixture";
import { fail, fakeServer, ok, renderPage } from "../_lib/test-page";
import { FitSummary } from "./fit-summary";
import { JobDetailLoader } from "./job-detail-loader";

vi.mock("next/navigation", () => ({ useRouter: () => ({}) }));
const start = vi.fn();
vi.mock("@/app/_onboarding/onboarding", () => ({ useOnboarding: () => ({ start }) }));

let cache: QueryClient;

/** 다른 화면에서 저장한 뒤 다시 받게 하는 것을 흉내 낸다. */
function Cache() {
  const client = useQueryClient();
  useEffect(() => {
    cache = client;
  }, [client]);
  return null;
}

const member = {
  id: 1,
  email: "member@example.com",
  nickname: "회원",
  careerProfileFilled: true,
};

const summary = (over: object = {}) => ({
  isRecommended: false,
  reason: "필수 요건 2개 중 1개가 맞아요.",
  fitLevel: "MEDIUM",
  required: {
    matchedCount: 1,
    totalCount: 2,
    items: [
      { requirementId: 1, content: "Kafka 사용 경험", matched: false, foundIn: null },
      { requirementId: 2, content: "Java 개발 경험", matched: true, foundIn: "RESUME" },
    ],
    uncountedItems: [],
  },
  preferred: { matchedItems: [] },
  talent: { matchedTags: [] },
  calculatedAt: "2027-01-01T00:00:00+09:00",
  ...over,
});

const rowOf = (text: string) => screen.getByText(text).closest(".list-row")!.textContent;

function show(user: typeof member | null = member, shown = posting()) {
  return renderPage(
    <LoginPromptProvider>
      <FitSummary posting={shown} />
      <Cache />
    </LoginPromptProvider>,
    user,
  );
}

afterEach(() => {
  cleanup();
  vi.unstubAllGlobals();
  vi.useRealTimers();
  focusManager.setFocused(undefined);
});

describe("맞춤 요약", () => {
  it("로그인 전에는 부르지 않고 로그인 안내를 보여 준다", () => {
    const calls = fakeServer(() => ok(null));
    show(null);

    expect(screen.getByRole("heading", { name: "맞춤 요약" })).toBeTruthy();
    expect(screen.getByText("로그인이 필요한 기능이에요")).toBeTruthy();
    expect(screen.getByRole("button", { name: "로그인" })).toBeTruthy();
    expect(calls).toEqual([]);
  });

  it("맞는 요건과 부족한 요건, 추천 여부를 보여 준다", async () => {
    const calls = fakeServer(() => ok(summary()));
    show();

    expect(await screen.findByText("필수 요건 2개 중 1개가 맞아요.")).toBeTruthy();
    expect(calls).toEqual(["/postings/7/fit-summary"]);
    expect(screen.getByText("추천하지 않아요")).toBeTruthy();
    expect(screen.getByText("맞는 정도 보통")).toBeTruthy();
    expect(rowOf("Java 개발 경험")).toBe("✓Java 개발 경험이력서");
    expect(rowOf("Kafka 사용 경험")).toBe("✕Kafka 사용 경험없음");
    expect(screen.getByRole("img", { name: "맞음" })).toBeTruthy();
    expect(screen.getByRole("img", { name: "부족" })).toBeTruthy();
    // 맞는 것을 먼저 보여 준다
    const contents = screen.getAllByText(/사용 경험|개발 경험/).map((node) => node.textContent);
    expect(contents).toEqual(["Java 개발 경험", "Kafka 사용 경험"]);
  });

  it("맞는 우대사항과 인재상, 비교하지 않은 요건을 따로 보여 준다", async () => {
    fakeServer(() =>
      ok(
        summary({
          required: {
            matchedCount: 1,
            totalCount: 1,
            items: [{ requirementId: 1, content: "Git 사용", matched: true, foundIn: null }],
            uncountedItems: [{ requirementId: 2, content: "성실한 분" }],
          },
          preferred: {
            matchedItems: [{ requirementId: 3, content: "AWS 운영", foundIn: "PORTFOLIO" }],
          },
          talent: { matchedTags: [{ id: 4, name: "협업", foundIn: "COVER_LETTER" }] },
        }),
      ),
    );
    show();

    expect(await screen.findByText("AWS 운영")).toBeTruthy();
    expect(rowOf("Git 사용")).toBe("✓Git 사용커리어 프로필");
    expect(rowOf("AWS 운영")).toBe("✓AWS 운영포트폴리오");
    expect(rowOf("협업")).toBe("✓협업자기소개서");
    expect(screen.getByText("비교하지 않은 요건")).toBeTruthy();
    expect(rowOf("성실한 분")).toBe("성실한 분");
  });

  it("맞는 것이 없으면 공고에 적혀 있는지에 따라 알린다", async () => {
    fakeServer(() => ok(summary()));
    show(
      member,
      posting({
        requirements: {
          required: [],
          preferred: [{ id: 3, content: "AWS 운영", criteria: null }],
          talent: [],
        },
      }),
    );

    expect(await screen.findByText("맞는 우대사항이 없어요")).toBeTruthy();
    expect(screen.getByText("공고에 적혀 있지 않아요")).toBeTruthy();
  });

  it("비교할 요건이 모자라 점수가 없으면 까닭만 알리고 추천 여부는 말하지 않는다", async () => {
    const reason = "비교할 수 있는 필수 요건이 적어서 추천할지 정하지 못했어요.";
    fakeServer(() => ok(summary({ fitLevel: null, reason, calculatedAt: null })));
    show();

    expect(await screen.findByText(reason)).toBeTruthy();
    expect(screen.queryByText(/추천해요|추천하지 않아요|맞는 정도/)).toBeNull();
  });

  const calculating = () =>
    Response.json({ success: true, data: { status: "CALCULATING" } }, { status: 202 });
  const wait = (ms: number) => act(() => vi.advanceTimersByTimeAsync(ms));

  it("첫 응답을 기다리는 동안 불러오는 중 표시를 보여 주고, 계산 중 글은 아직 적지 않는다", async () => {
    let answer: (response: Response) => void = () => {};
    const calls = fakeServer(() => new Promise<Response>((resolve) => (answer = resolve)));
    show();

    expect(screen.getByRole("status", { name: "불러오는 중" })).toBeTruthy();
    expect(screen.queryByText("맞춤 요약을 계산하고 있어요")).toBeNull();

    await waitFor(() => expect(calls).toHaveLength(1));
    answer(calculating());

    expect(await screen.findByText("맞춤 요약을 계산하고 있어요")).toBeTruthy();
    expect(screen.queryByRole("status", { name: "불러오는 중" })).toBeNull();
  });

  it("계산 중이면 알리고, 다시 불러 끝난 요약을 보여 준다", async () => {
    vi.useFakeTimers();
    let done = false;
    const calls = fakeServer(() => (done ? ok(summary()) : calculating()));
    show();
    await wait(0);
    expect(screen.getByText("맞춤 요약을 계산하고 있어요")).toBeTruthy();

    done = true;
    await wait(2000);
    // 두 번째 답을 읽고 화면에 반영할 틈
    await wait(100);

    expect(screen.getByText("필수 요건 2개 중 1개가 맞아요.")).toBeTruthy();
    await wait(10_000);
    expect(calls).toHaveLength(2);
  });

  it("계산이 30초를 넘기면 그만 부르고 다시 열어 달라고 알린다", async () => {
    vi.useFakeTimers();
    const calls = fakeServer(calculating);
    show();
    await wait(31_000);

    expect(
      screen.getByText("계산이 오래 걸려요. 잠시 뒤에 이 화면을 다시 열어 주세요."),
    ).toBeTruthy();
    const stopped = calls.length;
    expect(stopped).toBeGreaterThan(10);
    expect(stopped).toBeLessThanOrEqual(16);
    await wait(60_000);
    expect(calls).toHaveLength(stopped);
  });

  it("커리어 정보가 덜 채워졌으면 채울 것과 채우러 가는 길을 보여 주고, 저장하면 요약을 보여 준다", async () => {
    let filled = false;
    const calls = fakeServer(() =>
      filled
        ? ok(summary())
        : fail(409, "CAREER_PROFILE_REQUIRED", "커리어 정보를 먼저 입력해 주세요."),
    );
    show();

    expect(await screen.findByText("커리어 정보를 넣으면 볼 수 있어요")).toBeTruthy();
    expect(screen.getByText(/관심 직무, 경력 연차, 기술/)).toBeTruthy();
    fireEvent.click(screen.getByRole("button", { name: "입력하기" }));
    expect(start).toHaveBeenCalled();
    expect(calls).toHaveLength(1);

    filled = true;
    await act(() => cache.invalidateQueries({ queryKey: ["posting"] }));

    expect(await screen.findByText("필수 요건 2개 중 1개가 맞아요.")).toBeTruthy();
  });

  it("베이스 이력서가 없으면 내 문서로 가는 길을 보여 준다", async () => {
    fakeServer(() => fail(409, "BASE_RESUME_REQUIRED", "베이스 이력서를 정하면 볼 수 있어요."));
    show();

    expect(await screen.findByText("베이스 이력서를 정하면 볼 수 있어요")).toBeTruthy();
    expect(screen.getByRole("link", { name: "내 문서로 가기" }).getAttribute("href")).toBe(
      "/documents",
    );
  });

  it.each([
    ["REQUIREMENTS_NOT_READY", "이 공고는 요건이 정리되지 않았어요."],
    ["REQUIREMENTS_FAILED", "이 공고의 요건을 읽지 못했어요."],
  ])(
    "요건을 비교할 수 없는 공고(%s)는 그렇다고 알리고 다시 부르지 않는다",
    async (code, message) => {
      const calls = fakeServer(() => fail(409, code, message));
      show();

      expect(await screen.findByText(message)).toBeTruthy();
      expect(screen.queryByRole("button", { name: "다시 시도" })).toBeNull();
      expect(calls).toHaveLength(1);
    },
  );

  it("불러오지 못하면 카드 안에서 알리고 다시 시도한다", async () => {
    let broken = true;
    fakeServer(() => (broken ? fail(500, "ERROR", "잠시 뒤에 다시 해 주세요.") : ok(summary())));
    show();

    expect(await screen.findByText("맞춤 요약을 불러오지 못했어요")).toBeTruthy();
    broken = false;
    fireEvent.click(screen.getByRole("button", { name: "다시 시도" }));

    expect(await screen.findByText("필수 요건 2개 중 1개가 맞아요.")).toBeTruthy();
  });

  it("로그인 전이든 뒤든 카드 아래에 분석 버튼을 둔다", () => {
    fakeServer(() => ok(summary()));
    show(null);

    expect(screen.getByRole("button", { name: /맞춤 서류 분석하기/ })).toBeTruthy();
  });

  it("계산을 기다리다 실패하면 그만 부르고 알린다", async () => {
    vi.useFakeTimers();
    let broken = false;
    const calls = fakeServer(() =>
      broken ? fail(403, "FORBIDDEN", "볼 수 없어요.") : calculating(),
    );
    show();
    await wait(0);

    broken = true;
    await wait(2000);
    await wait(100);
    expect(screen.getByText("맞춤 요약을 불러오지 못했어요")).toBeTruthy();
    await wait(10_000);
    expect(calls).toHaveLength(2);
  });

  it("화면이 뒤에 있어도 계산이 끝났는지 다시 부른다", async () => {
    vi.useFakeTimers();
    focusManager.setFocused(false);
    let done = false;
    fakeServer(() => (done ? ok(summary()) : calculating()));
    show();
    await wait(0);

    done = true;
    await wait(2000);
    await wait(100);

    expect(screen.getByText("필수 요건 2개 중 1개가 맞아요.")).toBeTruthy();
  });

  it("요약을 불러오지 못해도 공고 상세는 그대로 보인다", async () => {
    fakeServer((url) =>
      url.pathname.endsWith("/fit-summary")
        ? fail(500, "ERROR", "잠시 뒤에 다시 해 주세요.")
        : ok(posting({ description: "서버를 만듭니다" })),
    );
    renderPage(
      <ToastProvider>
        <LoginPromptProvider>
          <JobDetailLoader id="7" />
        </LoginPromptProvider>
      </ToastProvider>,
      member,
    );

    expect(await screen.findByText("맞춤 요약을 불러오지 못했어요")).toBeTruthy();
    expect(screen.getByRole("heading", { name: "채움소프트" })).toBeTruthy();
    expect(screen.getByText("서버를 만듭니다")).toBeTruthy();
  });

  it("계산이 끝나 추천하지 않게 되면 상세에 옛 추천 표시가 남지 않는다", async () => {
    vi.useFakeTimers();
    let done = false;
    fakeServer((url) => {
      if (!url.pathname.endsWith("/fit-summary")) {
        return ok(posting({ recommendation: { isRecommended: true, fitLevel: "HIGH" } }));
      }
      return done ? ok(summary()) : calculating();
    });
    renderPage(
      <ToastProvider>
        <LoginPromptProvider>
          <JobDetailLoader id="7" />
        </LoginPromptProvider>
      </ToastProvider>,
      member,
    );
    await wait(100);

    done = true;
    await wait(2000);
    await wait(100);

    expect(screen.getByText("추천하지 않아요")).toBeTruthy();
    expect(screen.queryByText(/추천 · 맞는 정도/)).toBeNull();
  });

  it.each([
    ["끝나면", () => ok(summary()), "맞춤 요약 계산이 끝났어요"],
    ["실패하면", () => fail(403, "FORBIDDEN", "볼 수 없어요."), "맞춤 요약 계산을 멈췄어요"],
    ["오래 걸리면", null, "계산이 오래 걸려요. 잠시 뒤에 이 화면을 다시 열어 주세요."],
  ])("계산이 %s 같은 안내 영역의 문구를 바꾼다", async (_, answer, message) => {
    vi.useFakeTimers();
    let done = false;
    fakeServer(() => (done && answer ? answer() : calculating()));
    show();
    await wait(0);
    const notice = screen.getByRole("status");
    expect(notice.textContent).toBe("맞춤 요약을 계산하고 있어요");

    done = true;
    await wait(31_000);
    await wait(100);

    expect(screen.getByRole("status")).toBe(notice);
    expect(notice.textContent).toBe(message);
  });
});
