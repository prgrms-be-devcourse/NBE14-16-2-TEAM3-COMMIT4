// @vitest-environment jsdom
import { act, cleanup, fireEvent, screen, within } from "@testing-library/react";
import { useLayoutEffect } from "react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";

import { OnboardingProvider } from "@/app/_onboarding/onboarding";
import { LoginPromptProvider } from "@/components/login-prompt";
import { ToastProvider } from "@/components/toast";
import { type SessionUser, useSession } from "@/lib/auth/session";
import { endSession, onSessionChange, startSession } from "@/lib/auth/token";

import type { Home } from "./_home/api";
import { fail, ok, renderPage } from "./jobs/_lib/test-page";
import HomePage from "./page";

vi.mock("next/navigation", () => ({
  useRouter: () => ({ push: () => {}, replace: () => {} }),
  usePathname: () => "/",
}));

const member: SessionUser = {
  id: 1,
  email: "a@example.com",
  nickname: "회원",
  careerProfileFilled: true,
};

const DATES = [29, 30, 31, 1, 2, 3, 4].map((day, index) =>
  index < 3 ? `2026-12-${day}` : `2027-01-0${day}`,
);

const week = (days: Record<number, Partial<Home["week"][number]>> = {}): Home["week"] =>
  DATES.map((date, index) => ({
    date,
    isToday: index === 0,
    isWeekend: index === 4 || index === 5,
    items: [],
    moreCount: 0,
    ...days[index],
  }));

const home = (over: Partial<Home> = {}): Home => ({
  nickname: "회원",
  isFirstVisit: false,
  headline: { nextItem: null, weekCount: 0, todayCount: 0 },
  onboarding: { show: false, steps: [], doneCount: 0 },
  summary: {
    preparingCount: 0,
    inProgressCount: 0,
    deadlineWithin7DaysCount: 0,
    schedulesWithin7DaysCount: 0,
  },
  week: week(),
  upcoming: [],
  statusCounts: {
    PREPARING: 1,
    APPLIED: 0,
    DOC_PASSED: 0,
    INTERVIEW: 0,
    FINAL_PASSED: 0,
    REJECTED: 0,
  },
  recommendations: { conditionText: null, items: [], unavailableReason: "NO_RECOMMENDATIONS" },
  ...over,
});

const next = (
  date: string,
  title: string,
  over: Partial<NonNullable<Home["headline"]["nextItem"]>> = {},
): Home["headline"]["nextItem"] => ({
  type: "SCHEDULE",
  date,
  startTime: null,
  title,
  applicationId: 7,
  ...over,
});

type Answer = (query: URLSearchParams) => Response | Promise<Response>;

function server(answers: Record<string, Answer> = {}) {
  const calls: { key: string; query: string; body: unknown }[] = [];
  vi.stubGlobal("fetch", async (input: string, init?: RequestInit) => {
    const url = new URL(input);
    const key = `${init?.method ?? "GET"} ${url.pathname.replace("/api/v1", "")}`;
    calls.push({ key, query: decodeURIComponent(url.search), body: init?.body });
    return answers[key](url.searchParams);
  });
  return calls;
}

function SessionWire() {
  const { setUser } = useSession();
  useLayoutEffect(() => onSessionChange(setUser), [setUser]);
  return null;
}

const show = (user: SessionUser | null = member) => {
  if (!user) endSession();
  return renderPage(
    <ToastProvider>
      <SessionWire />
      <LoginPromptProvider>
        <OnboardingProvider>
          <HomePage />
        </OnboardingProvider>
      </LoginPromptProvider>
    </ToastProvider>,
    user,
  );
};

const settle = () => act(() => new Promise<void>((resolve) => setTimeout(resolve, 20)));

beforeEach(() => {
  vi.useFakeTimers({ toFake: ["Date"] });
  vi.setSystemTime(new Date("2026-12-29T01:00:00+09:00"));
  startSession({ accessToken: "token", user: member });
  HTMLDialogElement.prototype.showModal = function () {
    this.open = true;
  };
  HTMLDialogElement.prototype.close = function () {
    this.open = false;
  };
});

afterEach(() => {
  cleanup();
  vi.useRealTimers();
  vi.unstubAllGlobals();
});

describe("홈", () => {
  it("로그인 전에는 안내만 보여 주고 홈을 부르지 않는다", async () => {
    const calls = server();

    show(null);
    await settle();

    expect(screen.getByText(/한눈에 볼 수 있어요/)).toBeTruthy();
    expect(calls).toEqual([]);
  });

  it("가장 가까운 항목을 제목에 적고, 7일이 비면 비었다고 말한다", async () => {
    const cases: [Home["headline"]["nextItem"], string][] = [
      [next("2026-12-29", "당근 코테", { startTime: "09:00" }), "오늘 09:00, 당근 코테"],
      [next("2026-12-30", "토스 1차 면접", { startTime: "14:00" }), "내일 14:00, 토스 1차 면접"],
      [next("2027-01-01", "카카오 백엔드", { type: "DEADLINE" }), "3일 뒤, 카카오 백엔드 마감"],
      [null, "7일 동안 비어 있어요"],
    ];
    for (const [nextItem, title] of cases) {
      server({
        "GET /home": () => ok(home({ headline: { nextItem, weekCount: 5, todayCount: 2 } })),
      });

      show();
      await settle();

      expect(screen.getByRole("heading", { level: 1 }).textContent).toBe(title);
      expect(
        screen.getByText("회원님, 오늘부터 7일 동안 챙길 일이 5개 있어요. 오늘은 2개예요."),
      ).toBeTruthy();
      cleanup();
    }
  });

  const steps = (done: number, blocked = false): Home["onboarding"] => ({
    show: true,
    doneCount: done,
    steps: (["UPLOAD_RESUME", "CAREER_PROFILE", "SAVE_POSTING", "ADD_SCHEDULE"] as const).map(
      (key, index) => ({
        key,
        done: index < done,
        blockedReason: blocked && key === "ADD_SCHEDULE" ? "NO_SAVED_POSTING" : null,
      }),
    ),
  });

  it("처음 방문하면 시작해 보자고 하고 첫 단계 카드를 보여 준다", async () => {
    server({ "GET /home": () => ok(home({ isFirstVisit: true, onboarding: steps(0) })) });

    show();
    await settle();

    expect(screen.getByRole("heading", { level: 1 }).textContent).toBe("회원님, 시작해 볼까요");
    expect(
      screen.getByText("아래 순서대로 하면 일정과 지원을 한곳에서 챙길 수 있어요."),
    ).toBeTruthy();
    const card = within(screen.getByRole("region", { name: "처음이라면 이것부터" }));
    expect(card.getByText("0 / 4 완료")).toBeTruthy();
    expect(card.getByRole("button", { name: "올리기" })).toBeTruthy();
    expect(card.getByRole("button", { name: "입력하기" })).toBeTruthy();
    expect(card.getByRole("link", { name: "공고 보기" }).getAttribute("href")).toBe("/jobs");
    expect(card.getByRole("button", { name: "등록하기" })).toBeTruthy();
  });

  it("끝낸 단계는 버튼 대신 완료라고 적고, 담은 공고가 없으면 일정 단계를 막는다", async () => {
    server({
      "GET /home": () => ok(home({ onboarding: steps(1, true) })),
      "GET /users/me/onboarding": () => new Promise<Response>(() => {}),
    });
    const row = (title: string) =>
      within(screen.getByText(title, { selector: "b" }).closest(".list-row")!);

    show();
    await settle();

    expect(screen.getByText("1 / 4 완료")).toBeTruthy();
    expect(row("이력서 올리기").getByText("완료")).toBeTruthy();
    expect(row("이력서 올리기").queryByRole("button")).toBeNull();
    expect(row("일정 등록").getByText("공고를 먼저 담아 주세요")).toBeTruthy();
    expect(row("일정 등록").queryByRole("button")).toBeNull();

    fireEvent.click(row("커리어 정보 입력").getByRole("button", { name: "입력하기" }));
    expect(screen.getByRole("dialog", { name: "시작하기" })).toBeTruthy();
    cleanup();

    server({ "GET /home": () => ok(home({ onboarding: { ...steps(4), show: false } })) });
    show();
    await settle();
    expect(screen.queryByText("처음이라면 이것부터")).toBeNull();
  });

  it("네 가지 숫자를 보여 주고 각각의 화면으로 잇는다", async () => {
    server({
      "GET /home": () =>
        ok(
          home({
            summary: {
              preparingCount: 11,
              inProgressCount: 12,
              deadlineWithin7DaysCount: 13,
              schedulesWithin7DaysCount: 14,
            },
          }),
        ),
    });

    show();
    await settle();

    const links = [
      ["준비 중인 공고11", "/applications"],
      ["진행 중인 지원12", "/applications"],
      ["7일 안에 마감13", "/jobs"],
      ["7일 안의 일정14", "/calendar"],
    ];
    for (const [text, href] of links) {
      const link = screen.getAllByRole("link").find((each) => each.textContent === text);
      expect(link?.getAttribute("href")).toBe(href);
    }
  });

  it("7일을 칸으로 보여 주고, 넘친 일정은 +N개로 줄이며 날짜는 캘린더로 잇는다", async () => {
    const item = (title: string, startTime: string | null = null) => ({
      type: "SCHEDULE" as const,
      startTime,
      title,
      applicationId: 7,
    });
    server({
      "GET /home": () =>
        ok(
          home({
            week: week({
              0: { items: [item("면접", "14:00"), item("코테"), item("과제")], moreCount: 2 },
              4: { items: [{ ...item("당근"), type: "DEADLINE" }] },
            }),
          }),
        ),
    });

    show();
    await settle();

    const section = within(screen.getByRole("region", { name: "다가오는 7일" }));
    expect(section.getByRole("link", { name: "달력 보기" }).getAttribute("href")).toBe("/calendar");
    const days = section.getAllByRole("link", { name: /일정 \d+개$/ });
    expect(days).toHaveLength(7);
    expect(days[0].getAttribute("aria-label")).toBe("12월 29일 (화), 일정 5개");
    expect(days[0].getAttribute("href")).toBe("/calendar?date=2026-12-29");
    expect(days[0].textContent).toBe("오늘29" + "14:00 면접" + "코테" + "과제" + "+2개");
    expect(days[1].getAttribute("aria-label")).toBe("12월 30일 (수), 일정 0개");
    expect(days[4].textContent).toBe("토2" + "당근");
  });

  it("다가오는 일정을 지원 상세로 잇고, 지원한 마감에만 지원함을 붙인다", async () => {
    const deadline = (title: string, applied: boolean, applicationId: number) => ({
      type: "DEADLINE" as const,
      scheduleKind: null,
      applied,
      title,
      date: "2027-01-01",
      startTime: null,
      applicationId,
    });
    server({
      "GET /home": () =>
        ok(
          home({
            upcoming: [
              {
                type: "SCHEDULE",
                scheduleKind: "INTERVIEW",
                applied: null,
                title: "토스 1차 면접",
                date: "2026-12-30",
                startTime: "14:00",
                applicationId: 7,
              },
              deadline("당근 백엔드", true, 8),
              deadline("카카오 서버", false, 9),
            ],
          }),
        ),
    });

    show();
    await settle();

    const section = within(screen.getByRole("region", { name: "다가오는 일정" }));
    expect(
      section.getAllByRole("link").map((row) => [row.getAttribute("href"), row.textContent]),
    ).toEqual([
      ["/applications/7", "D-1면접토스 1차 면접12월 30일 (수) 14:00"],
      ["/applications/8", "D-3마감당근 백엔드1월 1일 (금)지원함"],
      ["/applications/9", "D-3마감카카오 서버1월 1일 (금)"],
    ]);
    cleanup();

    server({ "GET /home": () => ok(home()) });
    show();
    await settle();

    expect(screen.getByText("7일 안에 일정이 없어요")).toBeTruthy();
    expect(
      screen.getByText(
        "지원 상세에서 면접, 코딩 테스트 일정을 추가하면 담은 공고의 마감과 함께 보여 줘요.",
      ),
    ).toBeTruthy();
  });

  it("상태를 누르면 그 상태인 지원을 아래에 보여 주고, 다시 누르면 접는다", async () => {
    let fails = true;
    const counts = { ...home().statusCounts, APPLIED: 2 };
    const application = {
      id: 7,
      status: "APPLIED",
      posting: {
        id: 70,
        companyName: "토스",
        title: "서버 개발자",
        deadline: null,
        status: "OPEN",
      },
      documents: {
        RESUME: { documentName: "백엔드 이력서", label: "v3" },
        PORTFOLIO: { documentName: "포트폴리오", label: "v1" },
        COVER_LETTER: null,
      },
    };
    const calls = server({
      "GET /home": () => ok(home({ statusCounts: counts })),
      "GET /applications": (query) => {
        if (query.get("status") === "PREPARING") return ok({ items: [], nextCursor: null });
        if (fails) return fail(400, "INVALID", "지원을 못 불러왔어요");
        return ok({
          items: [application, { ...application, id: 8, documents: {} }],
          nextCursor: "next",
        });
      },
    });
    const section = () => within(screen.getByRole("region", { name: "지원 현황" }));
    const status = (name: RegExp) => section().getByRole("button", { name });
    const HINT = "상태를 누르면 그 상태인 공고가 여기에 나와요.";

    show();
    await settle();

    expect(section().getByRole("link", { name: "보드 보기" }).getAttribute("href")).toBe(
      "/applications",
    );
    expect(
      section()
        .getAllByRole("button")
        .map((each) => each.textContent),
    ).toEqual(["1준비 중", "2지원 완료", "0서류 합격", "0면접", "0최종 합격", "0불합격"]);
    expect(section().getByText(HINT)).toBeTruthy();

    fireEvent.click(status(/지원 완료/));
    await settle();
    expect(status(/지원 완료/).getAttribute("aria-pressed")).toBe("true");
    expect(calls.at(-1)?.query).toBe("?status=APPLIED");
    expect(section().getByText("지원을 못 불러왔어요")).toBeTruthy();

    fails = false;
    fireEvent.click(status(/다시 시도/));
    await settle();
    const [detail] = section().getAllByRole("link", { name: /토스 ?서버 개발자/ });
    expect(detail.getAttribute("href")).toBe("/applications/7");
    expect(detail.textContent).toContain("백엔드 이력서 v3, 포트폴리오 v1");
    expect(section().getByText(/붙인 문서 없음/)).toBeTruthy();
    expect(section().getAllByRole("link", { name: "토스 공고 보기" })[0].getAttribute("href")).toBe(
      "/jobs/70",
    );
    expect(
      section().getByRole("link", { name: "지원 현황에서 모두 보기" }).getAttribute("href"),
    ).toBe("/applications");

    fireEvent.click(status(/지원 완료/));
    expect(section().getByText(HINT)).toBeTruthy();
    expect(section().queryByText(/백엔드 이력서/)).toBeNull();

    fireEvent.click(status(/준비 중/));
    await settle();
    expect(section().getByText("'준비 중' 상태인 지원이 없어요.")).toBeTruthy();
    cleanup();

    server({
      "GET /home": () => ok(home({ statusCounts: { ...counts, PREPARING: 0, APPLIED: 0 } })),
    });
    show();
    await settle();
    expect(section().getByText("아직 지원 내역이 없어요")).toBeTruthy();
    expect(section().getByText("공고를 담으면 준비 중으로 들어와요.")).toBeTruthy();
    expect(section().getByRole("link", { name: "공고 보러 가기" }).getAttribute("href")).toBe(
      "/jobs",
    );
    expect(section().queryByRole("button")).toBeNull();
  });

  it("추천 공고를 카드로 보여 주고, 볼 수 없으면 이유를 알려 준다", async () => {
    const posting: Home["recommendations"]["items"][number] = {
      id: 70,
      company: { id: 1, name: "(주)토스", logoUrl: null, companySize: null },
      title: "서버 개발자",
      jobCategory: "BACKEND",
      experience: null,
      minCareerYears: null,
      maxCareerYears: null,
      region: { id: 1, name: "서울" },
      skills: [],
      deadline: "2027-01-07",
      status: "OPEN",
      sourceType: "CRAWLED",
      isNew: true,
      sourceRemoved: false,
      myApplication: null,
      recommendation: { isRecommended: true, fitLevel: "HIGH" },
    };
    const section = () => within(screen.getByRole("region", { name: "내 서류와 맞는 공고" }));
    const answer = async (recommendations: Partial<Home["recommendations"]>) => {
      cleanup();
      server({
        "GET /home": () =>
          ok(home({ recommendations: { ...home().recommendations, ...recommendations } })),
      });
      show();
      await settle();
    };

    await answer({ conditionText: "백엔드 · 신입", items: [posting], unavailableReason: null });
    expect(section().getByText("조건: 백엔드 · 신입")).toBeTruthy();
    expect(section().getByRole("link", { name: "전체 보기" }).getAttribute("href")).toBe(
      "/jobs?view=recommended",
    );
    const card = section().getByRole("link", { name: /서버 개발자/ });
    expect(card.getAttribute("href")).toBe("/jobs/70");
    expect(card.textContent).toBe("토D-9서버 개발자(주)토스 · 서울추천 · 맞는 정도 높음새 공고");

    await answer({ unavailableReason: "CAREER_PROFILE_REQUIRED" });
    expect(section().getByText("커리어 정보를 넣으면 볼 수 있어요")).toBeTruthy();
    expect(section().queryByText(/^조건:/)).toBeNull();

    await answer({ unavailableReason: "BASE_RESUME_REQUIRED" });
    expect(section().getByText("베이스 이력서를 정하면 볼 수 있어요")).toBeTruthy();
    expect(section().getByText("내 문서에서 이력서를 올리고 베이스로 정해 주세요.")).toBeTruthy();
    expect(section().getByRole("link", { name: "내 문서로 가기" }).getAttribute("href")).toBe(
      "/documents",
    );

    await answer({ unavailableReason: "NO_RECOMMENDATIONS" });
    expect(section().getByText("추천할 공고가 없어요")).toBeTruthy();
    expect(
      section().getByText("커리어 프로필에서 스킬을 추가하거나 이력서를 올려 보세요."),
    ).toBeTruthy();
  });

  const homeCalls = (calls: { key: string }[], from = 0) =>
    calls.slice(from).filter(({ key }) => key === "GET /home").length;
  const submit = () => fireEvent.submit(document.querySelector("dialog[open] form")!);

  it("이력서를 올리면 홈을 다시 불러 새 값을 보여 준다", async () => {
    let done = 0;
    const calls = server({
      "GET /home": () => ok(home({ onboarding: steps(done) })),
      "POST /documents": () => {
        done = 1;
        return ok({ documentId: 9, version: { extractFailed: false } });
      },
    });

    show();
    await settle();
    fireEvent.click(screen.getByRole("button", { name: "올리기" }));
    const dialog = within(screen.getByRole("dialog", { name: "문서 추가" }));
    fireEvent.change(dialog.getByLabelText(/문서 이름/), { target: { value: "백엔드 이력서" } });
    const sent = calls.length;
    submit();
    await settle();

    expect(homeCalls(calls, sent)).toBe(1);
    expect(screen.getByText("1 / 4 완료")).toBeTruthy();
    expect(screen.queryByRole("dialog")).toBeNull();
  });

  it("시작하기에서 커리어 정보를 저장하면 홈을 다시 불러 새 값을 보여 준다", async () => {
    let done = 1;
    const profile = {
      jobCategories: ["BACKEND"],
      careerYears: 2,
      education: null,
      skills: [{ id: 3, name: "Java", maxScore: null, score: null }],
      companySizes: [],
      regions: [],
      updatedAt: null,
    };
    const calls = server({
      "GET /home": () => ok(home({ onboarding: steps(done) })),
      "GET /users/me/onboarding": () => ok({ phoneVerified: true, careerProfileFilled: false }),
      "GET /users/me/career-profile": () => ok(profile),
      "GET /regions": () => ok([]),
      "PUT /users/me/career-profile": () => {
        done = 2;
        return ok(profile);
      },
    });

    show();
    await settle();
    fireEvent.click(screen.getByRole("button", { name: "입력하기" }));
    await settle();
    fireEvent.click(screen.getByRole("button", { name: /직접 채우기/ }));
    await settle();
    const sent = calls.length;
    submit();
    await settle();

    expect(homeCalls(calls, sent)).toBe(1);
    expect(screen.getByText("2 / 4 완료")).toBeTruthy();
    expect(screen.queryByRole("dialog")).toBeNull();
  });

  const column = (...items: [number, string, string][]) =>
    items.map(([id, companyName, title]) => ({
      id,
      status: "PREPARING",
      posting: { id: id * 10, companyName, logoUrl: null, title, deadline: null, status: "OPEN" },
    }));
  const board = (items: unknown[] = []) =>
    ok({
      PREPARING: items,
      APPLIED: [],
      DOC_PASSED: [],
      INTERVIEW: [],
      FINAL_PASSED: [],
      REJECTED: [],
    });
  const saved = () => ok({ schedule: { id: 1, kind: "INTERVIEW", title: "면접" }, overlaps: [] });
  const WHICH = "어느 지원의 일정인가요";

  it("고른 지원에 일정을 등록하고 홈을 다시 부른다", async () => {
    let added = false;
    const calls = server({
      "GET /home": () =>
        ok(home({ headline: { nextItem: null, weekCount: added ? 1 : 0, todayCount: 0 } })),
      "GET /applications/board": () =>
        board(column([7, "토스", "서버 개발자"], [8, "당근", "백엔드"])),
      "POST /applications/8/schedules": () => {
        added = true;
        return saved();
      },
    });

    show();
    await settle();
    fireEvent.click(screen.getByRole("button", { name: "일정 등록" }));
    await settle();
    const dialog = within(screen.getByRole("dialog", { name: "일정 추가" }));
    const select = dialog.getByLabelText<HTMLSelectElement>(WHICH);
    expect(select.required).toBe(true);
    expect([...select.options].map((option) => option.textContent)).toEqual([
      "지원을 골라 주세요",
      "토스 · 서버 개발자 (준비 중)",
      "당근 · 백엔드 (준비 중)",
    ]);
    fireEvent.change(select, { target: { value: "8" } });
    const sent = calls.length;
    submit();
    await settle();

    const post = calls.find(({ key }) => key === "POST /applications/8/schedules");
    expect(JSON.parse(post?.body as string)).toEqual({
      kind: "INTERVIEW",
      title: null,
      date: "2026-12-29",
      startTime: null,
      endTime: null,
    });
    expect(homeCalls(calls, sent)).toBe(1);
    expect(screen.getByText(/챙길 일이 1개 있어요/)).toBeTruthy();
    expect(screen.queryByRole("dialog")).toBeNull();
  });

  it("담은 공고가 없으면 일정 등록을 막고 이유를 적는다", async () => {
    server({
      "GET /home": () => ok(home({ statusCounts: { ...home().statusCounts, PREPARING: 0 } })),
    });

    show();
    await settle();

    const button = screen.getByRole<HTMLButtonElement>("button", { name: "일정 등록" });
    expect(button.disabled).toBe(true);
    const reason = screen.getByText("공고를 담으면 일정을 등록할 수 있어요");
    expect(button.getAttribute("aria-describedby")).toBe(reason.id);
  });

  it("홈을 못 읽으면 다시 시도할 수 있다", async () => {
    let fails = true;
    server({
      "GET /home": () => (fails ? fail(400, "INVALID", "홈을 못 불러왔어요") : ok(home())),
    });

    show();
    await settle();
    expect(screen.getByRole("heading", { level: 1 }).textContent).toBe("홈");
    expect(screen.getByText("홈을 못 불러왔어요")).toBeTruthy();

    fails = false;
    fireEvent.click(screen.getByRole("button", { name: "다시 시도" }));
    await settle();
    expect(screen.getByRole("heading", { level: 1 }).textContent).toBe("7일 동안 비어 있어요");
  });
});
