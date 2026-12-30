// @vitest-environment jsdom
import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { act, cleanup, fireEvent, render, screen, waitFor, within } from "@testing-library/react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";

import { OnboardingProvider } from "@/app/_onboarding/onboarding";
import { JobList } from "@/app/(main)/jobs/_components/job-list";
import { posting } from "@/app/(main)/jobs/_lib/fixture";
import { LoginPromptProvider } from "@/components/login-prompt";
import { SiteHeader } from "@/components/site-header";
import { ToastProvider } from "@/components/toast";
import { SessionProvider } from "@/lib/auth/session";
import { SessionKeeper } from "@/lib/auth/session-keeper";
import { endSession, startSession } from "@/lib/auth/token";

import type { CareerProfile } from "./api";

vi.mock("next/navigation", () => ({
  useRouter: () => ({ push: vi.fn(), replace: vi.fn() }),
  usePathname: () => "/jobs",
  useSearchParams: () => new URLSearchParams("view=recommended"),
}));

const USER = { id: 1, email: "a@example.com", nickname: "지원", careerProfileFilled: false };
const PROFILE = "/users/me/career-profile";
const JAVA = { id: 3, name: "Java", maxScore: null };
const JPA = { id: 4, name: "JPA", maxScore: null };
const TOEIC = { id: 57, name: "TOEIC", maxScore: 990 };
const SKILLS = [JAVA, JPA, TOEIC];
const REGIONS = [
  { id: 1, name: "서울" },
  { id: 17, name: "원격" },
];
const EMPTY: CareerProfile = {
  jobCategories: [],
  careerYears: null,
  education: null,
  skills: [],
  companySizes: [],
  regions: [],
  updatedAt: null,
};
const SAVED: CareerProfile = {
  jobCategories: ["BACKEND"],
  careerYears: 2,
  education: "BACHELOR",
  skills: [
    { ...JAVA, score: null },
    { ...TOEIC, score: 900 },
  ],
  companySizes: ["STARTUP"],
  regions: [REGIONS[0]],
  updatedAt: "2026-12-28T09:00:00+09:00",
};

let profile: CareerProfile;
let calls: { key: string; search: string; body: unknown }[];
/** 이 요청은 실패시킨다. */
let failures: Record<string, { status: number; message: string; code?: string }>;
/** 이 요청은 부를 때까지 응답을 미룬다. */
let holds: Record<string, Promise<void>>;
const sent = (key: string) => calls.filter((call) => call.key === key);
const saves = () => sent(`PUT ${PROFILE}`).map((call) => call.body);
const isFilled = () =>
  profile.jobCategories.length > 0 && profile.careerYears !== null && profile.skills.length > 0;

/** 서버가 하는 일. 모르는 스킬이나 지역이면 실패한다. */
function save(body: Record<string, never>): CareerProfile {
  const { regionIds, skills, ...rest } = body as unknown as {
    regionIds: number[];
    skills: { id: number; score: number | null }[];
  };
  return {
    ...EMPTY,
    ...rest,
    skills: skills
      .map(({ id, score }) => ({ ...SKILLS.find((skill) => skill.id === id)!, score }))
      .sort((a, b) => a.id - b.id),
    regions: REGIONS.filter(({ id }) => regionIds.includes(id)),
    updatedAt: "2026-12-28T10:00:00+09:00",
  };
}

beforeEach(() => {
  HTMLDialogElement.prototype.showModal = function () {
    this.open = true;
  };
  HTMLDialogElement.prototype.close = function () {
    this.open = false;
  };
  profile = SAVED;
  calls = [];
  failures = {};
  holds = {};
  vi.stubGlobal("fetch", async (input: string, init: RequestInit) => {
    const url = new URL(input);
    const key = `${init.method ?? "GET"} ${url.pathname.replace("/api/v1", "")}`;
    const body = init.body ? JSON.parse(String(init.body)) : undefined;
    calls.push({ key, search: url.search, body });
    const error = (status: number, code: string, message = code) =>
      Response.json({ error: { code, message } }, { status });
    const ok = (data: unknown) => Response.json({ success: true, data });
    await holds[key];
    if (key.endsWith("/auth/token/refresh")) return error(401, "INVALID_REFRESH_TOKEN");
    if (failures[key]) {
      const { status, code = "FAILED", message } = failures[key];
      return error(status, code, message);
    }
    if (key === `PUT ${PROFILE}`) return ok((profile = save(body)));
    if (key === `GET ${PROFILE}`) return ok(profile);
    if (key === "GET /regions") return ok(REGIONS);
    if (key === "GET /skills") {
      const query = url.searchParams.get("query")!.toLowerCase();
      return ok(SKILLS.filter(({ name }) => name.toLowerCase().includes(query)));
    }
    if (key === "GET /users/me/onboarding") {
      return ok({ phoneVerified: true, careerProfileFilled: isFilled(), hasBaseResume: false });
    }
    if (key === "GET /postings") {
      if (!isFilled()) return error(409, "CAREER_PROFILE_REQUIRED");
      return ok({ items: [posting()], nextCursor: null, hasNext: false, totalCount: 1 });
    }
    return new Response(null, { status: 204 });
  });
});

afterEach(() => {
  vi.useRealTimers();
  cleanup();
  act(() => endSession());
  vi.unstubAllGlobals();
});

async function open() {
  render(
    <QueryClientProvider
      client={new QueryClient({ defaultOptions: { queries: { retry: false } } })}
    >
      <SessionProvider restoring>
        <SessionKeeper />
        <ToastProvider>
          <LoginPromptProvider>
            <OnboardingProvider>
              <SiteHeader />
              <JobList />
            </OnboardingProvider>
          </LoginPromptProvider>
        </ToastProvider>
      </SessionProvider>
    </QueryClientProvider>,
  );
  await screen.findByRole("link", { name: "로그인" });
  act(() => startSession({ accessToken: "token", user: USER }));
}
const press = (name: string) => fireEvent.click(screen.getByRole("button", { name }));
const dialog = () => within(screen.getByRole("dialog"));
const chip = async (label: string) =>
  (await screen.findByLabelText(label, { selector: ".chip input" })) as HTMLInputElement;
const pick = async (label: string) => fireEvent.click(await chip(label));
const searchBox = () => screen.getByLabelText<HTMLInputElement>("스킬 검색");
const search = (value: string) => fireEvent.change(searchBox(), { target: { value } });
const score = () => screen.findByLabelText<HTMLInputElement>(/TOEIC 점수/);
const notified = (message: RegExp) =>
  waitFor(() =>
    expect(screen.getAllByRole("status").map((status) => status.textContent)).toContainEqual(
      expect.stringMatching(message),
    ),
  );
/** 저장하지 않고 나갈지 묻는 창 */
const asked = () => screen.queryByRole("heading", { name: "저장하지 않은 내용이 있어요" });
/** 맨 위 창에서 Esc를 누른다. */
const pressEsc = () =>
  void fireEvent(screen.getAllByRole("dialog").at(-1)!, new Event("cancel", { cancelable: true }));
function pressOutside() {
  const top = screen.getAllByRole("dialog").at(-1)!;
  fireEvent.pointerDown(top);
  fireEvent.click(top);
}
function openTab() {
  press("마이페이지 열기");
  press("커리어 프로필");
}
async function openMyCareer() {
  await open();
  openTab();
  await chip("백엔드");
}

describe("마이페이지의 커리어 프로필", () => {
  it("저장된 값을 보여 주고, 고친 칸만 바꿔 전체를 저장하며, 다시 열어도 그대로다", async () => {
    await openMyCareer();
    for (const label of ["백엔드", "1~3년", "학사", "스타트업", "서울"]) {
      expect((await chip(label)).checked, label).toBe(true);
    }
    expect((await chip("원격")).checked).toBe(false);
    expect((await score()).value).toBe("900");

    await pick("프론트엔드");
    await pick("백엔드");
    await pick("석사");
    await pick("대기업");
    await pick("서울");
    await pick("원격");
    fireEvent.change(await score(), { target: { value: "950" } });
    press("저장");
    await notified(/커리어 정보를 저장했어요/);

    expect(saves()).toEqual([
      {
        jobCategories: ["FRONTEND"],
        careerYears: 2, // 고르지 않은 연차는 구간의 첫 해로 바뀌지 않는다.
        education: "MASTER",
        skills: [
          { id: 3, score: null },
          { id: 57, score: 950 },
        ],
        companySizes: ["STARTUP", "LARGE"],
        regionIds: [17],
      },
    ]);

    press("닫기");
    openTab();
    for (const label of ["프론트엔드", "1~3년", "석사", "스타트업", "대기업", "원격"]) {
      expect((await chip(label)).checked, label).toBe(true);
    }
    expect((await chip("백엔드")).checked).toBe(false);
    expect((await chip("서울")).checked).toBe(false);
    expect((await score()).value).toBe("950");
    expect(screen.getByRole("button", { name: "Java 빼기" })).toBeTruthy();
  });

  it.each([
    ["신입", 0],
    ["4~6년", 4],
    ["7년 이상", 7],
  ])("연차 %s을 고르면 %i년으로 저장한다", async (label, careerYears) => {
    await openMyCareer();
    await pick(label);
    press("저장");
    await waitFor(() => expect(saves()).toMatchObject([{ careerYears }]));
  });

  it("다른 구간을 골랐다가 돌아오면 저장된 연수를 지키고, 지역은 더해진다", async () => {
    await openMyCareer();
    await pick("원격");
    await pick("신입");
    await pick("1~3년");
    press("저장");
    await waitFor(() => expect(saves()).toMatchObject([{ careerYears: 2, regionIds: [1, 17] }]));
  });

  it("스킬을 찾아 더하고 뺀다. 찾다가 누른 Enter로 저장하지 않는다", async () => {
    await openMyCareer();
    search("jp");
    expect(fireEvent.keyDown(searchBox(), { key: "Enter" })).toBe(false);
    await pick("JPA");
    expect(sent("GET /skills").map((call) => call.search)).toEqual(["?query=jp"]);
    // 키보드 위치는 옆의 스킬로 간다. 검색칸으로 가면 휴대폰에서 뺄 때마다 자판이 올라온다.
    const focused = () => document.activeElement?.getAttribute("aria-label");
    press("Java 빼기");
    expect(focused()).toBe("TOEIC 빼기");
    press("JPA 빼기");
    expect(focused()).toBe("TOEIC 빼기");
    press("TOEIC 빼기");
    expect(document.activeElement).toBe(searchBox());
    expect(screen.queryByLabelText(/TOEIC 점수/)).toBeNull();
    await pick("JPA");
    press("저장");
    await waitFor(() => expect(saves()).toMatchObject([{ skills: [{ id: 4, score: null }] }]));
  });

  it("찾은 결과를 화면 낭독기에 알리고, 찾지 못하면 다시 시도할 수 있다", async () => {
    await openMyCareer();
    // 글이 들어오기 전부터 있던 자리여야 읽는다.
    const announced = screen
      .getAllByRole("status")
      .find((status) => status.previousElementSibling === searchBox())!;
    expect(announced.textContent).toBe("");
    search("j");
    await waitFor(() => expect(announced.textContent).toBe("스킬 2개를 찾았어요"));
    search("없는 스킬");
    await waitFor(() => expect(announced.textContent).toBe("찾는 스킬이 없어요"));
    failures["GET /skills"] = { status: 500, message: "서버 오류" };
    search("java");
    expect(await screen.findByText("불러오지 못했어요")).toBeTruthy();
    failures = {};
    press("다시 시도");
    expect((await chip("Java")).checked).toBe(true);
  });

  it("점수를 비우면 없이 저장하고, 만점을 넘거나 소수면 보내지 않는다", async () => {
    await openMyCareer();
    for (const wrong of ["991", "-1", "900.5"]) {
      fireEvent.change(await score(), { target: { value: wrong } });
      press("저장");
    }
    expect(saves()).toHaveLength(0);
    fireEvent.change(await score(), { target: { value: "" } });
    press("저장");
    await waitFor(() =>
      expect(saves()).toMatchObject([{ skills: [{ id: 3 }, { id: 57, score: null }] }]),
    );
  });

  it("저장하지 못하면 알리고, 고친 값을 둔 채 다시 저장할 수 있다", async () => {
    await openMyCareer();
    failures[`PUT ${PROFILE}`] = { status: 500, message: "서버 오류" };
    await pick("데이터");
    press("저장");
    await notified(/서버 오류/);
    expect((await chip("데이터")).checked).toBe(true);
    failures = {};
    press("저장");
    await notified(/커리어 정보를 저장했어요/);
    expect(saves()).toHaveLength(2);
    expect(profile.jobCategories).toEqual(["BACKEND", "DATA"]);
  });

  it("빠르게 두 번 눌러도 한 번만 저장하고, 기다리는 사이에 고친 것은 지우지 않는다", async () => {
    await openMyCareer();
    let respond = () => {};
    holds[`PUT ${PROFILE}`] = new Promise((resolve) => (respond = resolve));
    await pick("데이터");
    press("저장");
    press("저장");
    await waitFor(() =>
      expect(screen.getByRole("button", { name: "저장" }).getAttribute("aria-disabled")).toBe(
        "true",
      ),
    );
    press("저장");
    await pick("박사");
    respond();
    await notified(/커리어 정보를 저장했어요/);
    expect(saves()).toHaveLength(1);
    expect(profile.education).toBe("BACHELOR");
    expect((await chip("박사")).checked).toBe(true);
    expect((await chip("데이터")).checked).toBe(true);
  });

  it("저장 중에 닫았다 열면 저장이 끝난 값으로 양식을 채워, 앞의 저장을 덮지 않는다", async () => {
    await openMyCareer();
    let respond = () => {};
    holds[`PUT ${PROFILE}`] = new Promise((resolve) => (respond = resolve));
    await pick("데이터");
    press("저장");
    await waitFor(() => expect(saves()).toHaveLength(1));
    press("닫기");
    openTab();
    expect(await screen.findByRole("status", { name: "불러오는 중" })).toBeTruthy();
    expect(screen.queryByRole("button", { name: "저장" })).toBeNull();
    respond();
    expect((await chip("데이터")).checked).toBe(true);
    await pick("박사");
    press("저장");
    await waitFor(() => expect(saves()).toHaveLength(2));
    expect(saves()[1]).toMatchObject({
      jobCategories: ["BACKEND", "DATA"],
      education: "DOCTOR",
    });
  });

  it("저장은 됐는데 답을 못 받았으면, 닫았다 연 양식을 서버의 값으로 채운다", async () => {
    await openMyCareer();
    let respond = () => {};
    holds[`PUT ${PROFILE}`] = new Promise((resolve) => (respond = resolve));
    failures[`PUT ${PROFILE}`] = { status: 502, message: "답을 받지 못함" };
    await pick("데이터");
    press("저장");
    await waitFor(() => expect(saves()).toHaveLength(1));
    press("닫기");
    openTab();
    await waitFor(() => expect(sent(`GET ${PROFILE}`)).toHaveLength(2));
    profile = { ...SAVED, jobCategories: ["BACKEND", "DATA"] };
    respond();
    await notified(/답을 받지 못함/);
    await waitFor(async () => expect((await chip("데이터")).checked).toBe(true));
  });

  it("저장할 때 로그인이 끝나 있으면 저장을 확인하지 못했다고 알린다", async () => {
    await openMyCareer();
    failures[`PUT ${PROFILE}`] = { status: 401, message: "만료", code: "TOKEN_EXPIRED" };
    await pick("데이터");
    press("저장");
    await notified(/로그인이 끝나서 저장을 확인하지 못했어요/);
    expect(screen.queryByRole("dialog")).toBeNull();
  });

  describe("저장하지 않고 나갈 때", () => {
    const ways: [string, () => void][] = [
      ["닫기", () => press("닫기")],
      ["창 밖", pressOutside],
      ["Esc", pressEsc],
      ["다른 탭", () => press("화면 설정")],
    ];

    it.each(ways)("%s: 고친 것이 있으면 묻고, 취소하면 고른 것이 남는다", async (_, leave) => {
      await openMyCareer();
      await pick("데이터");
      leave();
      expect(asked()).toBeTruthy();
      press("취소");
      expect(asked()).toBeNull();
      expect((await chip("데이터")).checked).toBe(true);
    });

    it.each(ways)("%s: 나가기를 고르면 나가고 고친 것을 버린다", async (_, leave) => {
      await openMyCareer();
      await pick("데이터");
      leave();
      press("나가기");
      expect(asked()).toBeNull();
      expect(screen.queryByLabelText("데이터")).toBeNull();
      if (!screen.queryByRole("dialog")) press("마이페이지 열기");
      press("커리어 프로필");
      expect((await chip("데이터")).checked).toBe(false);
      expect(saves()).toHaveLength(0);
    });

    it.each(ways)("%s: 고친 것이 없으면 묻지 않는다", async (_, leave) => {
      await openMyCareer();
      leave();
      expect(asked()).toBeNull();
      expect(screen.queryByLabelText("데이터")).toBeNull();
    });

    it("처음 값으로 되돌렸으면 고른 순서가 달라도 묻지 않는다", async () => {
      profile = { ...SAVED, jobCategories: ["BACKEND", "DATA"] };
      await openMyCareer();
      await pick("백엔드");
      await pick("백엔드");
      await pick("신입");
      await pick("1~3년");
      press("Java 빼기");
      search("java");
      await pick("Java");
      fireEvent.change(await score(), { target: { value: "950" } });
      fireEvent.change(await score(), { target: { value: "900" } });
      press("닫기");
      expect(screen.queryByRole("dialog")).toBeNull();
    });

    it("점수만 고쳐도 묻고, 보고 있는 탭을 다시 누르면 묻지 않는다", async () => {
      await openMyCareer();
      fireEvent.change(await score(), { target: { value: "950" } });
      press("커리어 프로필");
      expect(asked()).toBeNull();
      press("닫기");
      expect(asked()).toBeTruthy();
    });

    it("저장이 끝났으면 묻지 않는다", async () => {
      await openMyCareer();
      await pick("데이터");
      press("저장");
      await notified(/커리어 정보를 저장했어요/);
      press("닫기");
      expect(screen.queryByRole("dialog")).toBeNull();
    });

    it("저장하지 못했으면 묻는다", async () => {
      await openMyCareer();
      failures[`PUT ${PROFILE}`] = { status: 500, message: "서버 오류" };
      await pick("데이터");
      press("저장");
      await notified(/서버 오류/);
      press("닫기");
      expect(asked()).toBeTruthy();
    });

    it("저장 중에는 보낸 뒤에 더 고친 것이 있을 때만 묻는다", async () => {
      await openMyCareer();
      holds[`PUT ${PROFILE}`] = new Promise(() => {});
      await pick("데이터");
      press("저장");
      await waitFor(() => expect(saves()).toHaveLength(1));
      await pick("박사");
      press("닫기");
      expect(asked()).toBeTruthy();
      press("취소");
      await pick("학사");
      press("닫기");
      expect(screen.queryByRole("dialog")).toBeNull();
    });

    it("로그아웃도 묻고, 나가기를 골라야 로그아웃한다", async () => {
      await openMyCareer();
      await pick("데이터");
      press("로그아웃");
      expect(asked()).toBeTruthy();
      expect(sent("POST /auth/logout")).toHaveLength(0);
      press("나가기");
      await waitFor(() => expect(sent("POST /auth/logout")).toHaveLength(1));
    });

    it("브라우저가 창을 스스로 닫아 다시 열어도 묻는 창이 맨 위에 있다", async () => {
      await openMyCareer();
      await pick("데이터");
      const myPage = screen.getByRole<HTMLDialogElement>("dialog");
      const shown = vi.spyOn(HTMLDialogElement.prototype, "showModal");
      pressEsc();
      // Esc를 거듭 누르면 크롬은 막아도 닫고 나중에 알린다.
      myPage.open = false;
      fireEvent(myPage, new Event("close"));
      expect(shown.mock.contexts).toContain(myPage);
      expect((shown.mock.contexts.at(-1) as HTMLElement).contains(asked())).toBe(true);
      press("나가기");
      expect(screen.queryByRole("dialog")).toBeNull();
    });

    it("묻는 사이에 뒤로 가면 함께 닫히고, 다시 열어도 묻는 창이 남아 있지 않다", async () => {
      await openMyCareer();
      await pick("데이터");
      press("닫기");
      act(() => void window.dispatchEvent(new PopStateEvent("popstate")));
      expect(screen.queryByRole("dialog")).toBeNull();
      openTab();
      await pick("데이터");
      expect(asked()).toBeNull();
    });
  });

  it("지역을 불러오지 못해도 저장된 지역을 지우지 않는다", async () => {
    failures["GET /regions"] = { status: 500, message: "서버 오류" };
    await openMyCareer();
    await screen.findByText("불러오지 못했어요");
    press("저장");
    await waitFor(() => expect(saves()).toMatchObject([{ regionIds: [1] }]));
  });

  it("불러오지 못하면 다시 시도할 수 있고, 저장한 적이 없으면 시작하기로 보낸다", async () => {
    profile = EMPTY;
    failures[`GET ${PROFILE}`] = { status: 500, message: "서버 오류" };
    await open();
    openTab();
    // 한 번은 저절로 다시 읽는다.
    await screen.findByText("불러오지 못했어요", {}, { timeout: 3000 });
    failures = {};
    press("다시 시도");
    expect(await screen.findByText("아직 커리어 정보가 없어요")).toBeTruthy();
    press("시작하기");
    expect(await screen.findByText("시작하기 2 / 2")).toBeTruthy();
  });
});

describe("시작하기 2/2", () => {
  async function openFillIn() {
    profile = EMPTY;
    await open();
    fireEvent.click(await screen.findByRole("button", { name: "입력하기" }));
    fireEvent.click(await screen.findByRole("button", { name: /직접 채우기/ }));
    await chip("백엔드");
  }

  it("이력서로 채우는 두 방법은 누를 수 없고 준비 중이라고 알린다", async () => {
    profile = EMPTY;
    await open();
    fireEvent.click(await screen.findByRole("button", { name: "입력하기" }));
    expect(await screen.findByText("커리어 정보를 알려 주세요")).toBeTruthy();
    expect(dialog().getAllByText("준비 중")).toHaveLength(2);
    expect(
      dialog()
        .getAllByRole("button")
        .map((button) => button.textContent),
    ).toEqual(["직접 채우기항목을 하나씩 골라요.", "나중에 하기"]);
  });

  it("직접 채워 저장하면 창이 닫히고, 막혔던 추천 공고가 나온다", async () => {
    await openFillIn();
    expect(screen.getByText("커리어 정보를 골라 주세요")).toBeTruthy();
    expect(document.activeElement).toBe(await chip("백엔드"));
    press("저장하기");
    await notified(/관심 직무, 연차, 스킬을 골라 주세요/);
    expect(saves()).toHaveLength(0);

    await pick("백엔드");
    await pick("신입");
    search("java");
    await pick("Java");
    vi.useFakeTimers({ shouldAdvanceTime: true });
    press("저장하기");
    expect(await screen.findByRole("article")).toBeTruthy();
    expect(screen.queryByText("시작하기 2 / 2")).toBeNull();
    expect(screen.queryByText("커리어 정보를 넣으면 볼 수 있어요")).toBeNull();
    expect(saves()).toEqual([
      {
        jobCategories: ["BACKEND"],
        careerYears: 0,
        education: null,
        skills: [{ id: 3, score: null }],
        companySizes: [],
        regionIds: [],
      },
    ]);

    // 서버의 계산이 늦게 끝났을 수 있어 조금 뒤에 한 번 더 받는다. 다른 것은 다시 받지 않는다.
    calls = [];
    await act(() => vi.advanceTimersByTimeAsync(3000));
    expect(calls.map((call) => call.key)).toEqual(["GET /postings"]);
  });

  it("이전을 누르면 방법 고르기로 돌아간다", async () => {
    await openFillIn();
    press("이전");
    expect(await screen.findByText("커리어 정보를 알려 주세요")).toBeTruthy();
    expect(saves()).toHaveLength(0);
  });

  it.each([
    ["이전", () => press("이전"), "커리어 정보를 알려 주세요"],
    ["창 밖", pressOutside, null],
    ["Esc", pressEsc, null],
  ])("고른 것이 있으면 %s에서 묻고, 나가기를 골라야 나간다", async (_, leave, next) => {
    await openFillIn();
    await pick("백엔드");
    leave();
    expect(asked()).toBeTruthy();
    press("취소");
    expect(asked()).toBeNull();
    expect((await chip("백엔드")).checked).toBe(true);

    leave();
    press("나가기");
    expect(asked()).toBeNull();
    expect(screen.queryByLabelText("백엔드", { selector: ".chip input" })).toBeNull();
    if (next) expect(screen.getByRole("heading", { name: next })).toBeTruthy();
    else expect(screen.queryByRole("dialog")).toBeNull();
  });

  it("고른 것이 없으면 묻지 않고 닫는다", async () => {
    await openFillIn();
    pressEsc();
    expect(screen.queryByRole("dialog")).toBeNull();
  });

  it("저장 중에는 이전을 눌러도 남아 있다가, 저장되면 창이 닫힌다", async () => {
    await openFillIn();
    let respond = () => {};
    holds[`PUT ${PROFILE}`] = new Promise((resolve) => (respond = resolve));
    await pick("백엔드");
    await pick("신입");
    search("java");
    await pick("Java");
    press("저장하기");
    await waitFor(() =>
      expect(screen.getByRole("button", { name: "이전" }).getAttribute("aria-disabled")).toBe(
        "true",
      ),
    );
    press("이전");
    expect(screen.getByText("커리어 정보를 골라 주세요")).toBeTruthy();
    respond();
    await waitFor(() => expect(screen.queryByRole("dialog")).toBeNull());
  });

  it("저장된 값을 불러오지 못해도 이전으로 돌아갈 수 있다", async () => {
    profile = EMPTY;
    failures[`GET ${PROFILE}`] = { status: 500, message: "서버 오류" };
    await open();
    fireEvent.click(await screen.findByRole("button", { name: "입력하기" }));
    fireEvent.click(await screen.findByRole("button", { name: /직접 채우기/ }));
    expect(document.activeElement).toBe(screen.getByRole("button", { name: "이전" }));
    await screen.findByText("불러오지 못했어요", {}, { timeout: 3000 });
    press("이전");
    expect(await screen.findByText("커리어 정보를 알려 주세요")).toBeTruthy();
  });

  it("저장하지 못하면 창을 닫지 않고 고른 것을 둔다", async () => {
    await openFillIn();
    failures[`PUT ${PROFILE}`] = { status: 409, message: "휴대폰 인증이 필요해요" };
    await pick("백엔드");
    await pick("신입");
    search("java");
    await pick("Java");
    press("저장하기");
    await notified(/휴대폰 인증이 필요해요/);
    expect((await chip("백엔드")).checked).toBe(true);
  });
});
