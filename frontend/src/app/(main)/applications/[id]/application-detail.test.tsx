// @vitest-environment jsdom
import { act, cleanup, fireEvent, screen, waitFor, within } from "@testing-library/react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";

import { LoginPromptProvider } from "@/components/login-prompt";
import { ToastProvider } from "@/components/toast";
import type { SessionUser } from "@/lib/auth/session";
import { endSession, startSession } from "@/lib/auth/token";

import { fail, ok, renderPage } from "../../jobs/_lib/test-page";
import type { ApplicationDetail, AttachedDocument } from "../_lib/api";
import ApplicationPage from "./page";

const router = vi.hoisted(() => ({ push: vi.fn(), replace: vi.fn() }));
vi.mock("next/navigation", () => ({
  useRouter: () => router,
  usePathname: () => "/applications/1",
}));

const member: SessionUser = {
  id: 1,
  email: "a@example.com",
  nickname: "회원",
  careerProfileFilled: true,
};

const resume: AttachedDocument = {
  documentId: 10,
  documentName: "백엔드 이력서",
  sourceVersion: { id: 41, versionNo: 3 },
  versions: [],
};
const v2 = {
  id: 3,
  versionNo: 2,
  fileName: "resume_toss.pdf",
  uploadedAt: "2026-12-15T20:00:00+09:00",
};
const v3 = {
  id: 4,
  versionNo: 3,
  fileName: "resume_toss_v3.pdf",
  uploadedAt: "2026-12-16T09:30:00+09:00",
};
const edited: AttachedDocument = { ...resume, versions: [v3, v2] };

const prepared: ApplicationDetail["timeline"][number] = {
  historyId: 100,
  status: "PREPARING",
  changedAt: "2026-12-15T12:00:00+09:00",
  isCurrent: true,
  submittedDocuments: [],
  schedules: [],
};

const detail = (over: Partial<ApplicationDetail> = {}): ApplicationDetail => ({
  id: 1,
  status: "PREPARING",
  documentsLocked: false,
  deadlineAlertOn: true,
  posting: {
    id: 7,
    company: { id: 5, name: "토스", logoUrl: null, companySize: null },
    title: "서버 개발자",
    jobCategory: "BACKEND",
    experience: null,
    minCareerYears: null,
    maxCareerYears: null,
    region: null,
    skills: [],
    deadline: "2026-12-31",
    status: "OPEN",
    sourceType: "CRAWLED",
    isNew: false,
    sourceRemoved: false,
    myApplication: null,
    recommendation: null,
  },
  timeline: [prepared],
  documents: { RESUME: null, PORTFOLIO: null, COVER_LETTER: null },
  analyses: [],
  ...over,
});

const withResume = (document: AttachedDocument) =>
  detail({ documents: { RESUME: document, PORTFOLIO: null, COVER_LETTER: null } });

const interviewing = detail({
  status: "INTERVIEW",
  documentsLocked: true,
  documents: { RESUME: edited, PORTFOLIO: null, COVER_LETTER: null },
  timeline: [
    { ...prepared, isCurrent: undefined },
    {
      historyId: 104,
      status: "APPLIED",
      changedAt: "2026-12-16T09:00:00+09:00",
      submittedDocuments: [
        { docType: "RESUME", label: "이력서 v3 → 공고 안 v2", fileName: "resume_toss.pdf" },
      ],
      schedules: [],
    },
    {
      historyId: 109,
      status: "INTERVIEW",
      changedAt: "2026-12-20T18:00:00+09:00",
      isCurrent: true,
      submittedDocuments: [],
      schedules: [
        {
          id: 7,
          kind: "INTERVIEW",
          title: "토스 1차 면접",
          date: "2027-01-07",
          startTime: "14:00",
          endTime: "15:00",
        },
        {
          id: 8,
          kind: "CODING_TEST",
          title: "과제",
          date: "2027-01-09",
          startTime: null,
          endTime: null,
        },
      ],
    },
  ],
});

type Call = { key: string; query: string; body: unknown };
type Answer = (query: URLSearchParams) => Response | Promise<Response>;

/** "GET /applications/1" 같은 이름마다 답을 바꿔 끼운다. 부른 요청을 모아 돌려준다. */
function server(answers: Record<string, Answer>) {
  const calls: Call[] = [];
  vi.stubGlobal("fetch", async (input: string, init?: RequestInit) => {
    const url = new URL(input);
    const key = `${init?.method ?? "GET"} ${url.pathname.replace("/api/v1", "")}`;
    const body =
      init?.body instanceof FormData
        ? Object.fromEntries(
            [...init.body].map(([name, value]) => [
              name,
              value instanceof File ? value.name : value,
            ]),
          )
        : typeof init?.body === "string"
          ? JSON.parse(init.body)
          : undefined;
    calls.push({ key, query: decodeURIComponent(url.search), body });
    if (!answers[key]) throw new Error(`답을 정하지 않은 요청: ${key}`);
    return answers[key](url.searchParams);
  });
  return calls;
}

/** 화면에서 바꾸라고 보낸 요청만 */
const changes = (calls: Call[]) =>
  calls.filter(({ key }) => !key.startsWith("GET")).map(({ key, body }) => [key, body]);

const show = async (user: SessionUser | null = member, id = "1") => {
  if (!user) endSession();
  const params = Promise.resolve({ id });
  await act(async () =>
    renderPage(
      <ToastProvider>
        <LoginPromptProvider>
          <ApplicationPage params={params} searchParams={Promise.resolve({})} />
        </LoginPromptProvider>
      </ToastProvider>,
      user,
    ),
  );
};

/** 지원 상세 하나만 답하는 서버로 연다. */
async function open(application: ApplicationDetail, answers: Record<string, Answer> = {}) {
  const calls = server({ "GET /applications/1": () => ok(application), ...answers });
  await show();
  await screen.findByRole("heading", { name: "토스" });
  return calls;
}

/** 답을 나중에 주는 요청 */
function hold() {
  let done: (response: Response) => void = () => {};
  return {
    wait: () => new Promise<Response>((resolve) => (done = resolve)),
    answer: (response: Response) => act(async () => done(response)),
  };
}

const button = (name: RegExp | string) => screen.getByRole<HTMLButtonElement>("button", { name });
const noButton = (name: RegExp | string) =>
  expect(screen.queryByRole("button", { name })).toBeNull();
const dialogs = () => [...document.querySelectorAll<HTMLDialogElement>("dialog[open]")];
const dialog = () => dialogs().at(-1)!;
const press = (name: RegExp | string) =>
  fireEvent.click(within(dialog()).getByRole("button", { name }));
const steps = () =>
  within(screen.getByRole("region", { name: "진행 단계" })).getAllByRole("listitem");

beforeEach(() => {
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
  vi.clearAllMocks();
  vi.useRealTimers();
  vi.unstubAllGlobals();
});

describe("지원 상세 보기", () => {
  it("로그인 전에는 로그인 안내를 보여 주고 지원을 부르지 않는다", async () => {
    const calls = server({});
    await show(null);

    expect(await screen.findByText("로그인이 필요한 기능이에요")).toBeTruthy();
    expect(calls.filter(({ key }) => key.includes("/applications"))).toEqual([]);
  });

  it.each([
    ["주소가 숫자가 아니면", "abc"],
    ["지웠거나 남의 지원이면", "1"],
  ])("%s 찾는 지원이 없다고 알리고 목록으로 잇는다", async (_, id) => {
    server({ "GET /applications/1": () => fail(404, "NOT_FOUND", "찾을 수 없어요.") });
    await show(member, id);

    expect(await screen.findByText("찾는 지원이 없어요")).toBeTruthy();
    expect(screen.getByRole("link", { name: "지원 현황 보기" }).getAttribute("href")).toBe(
      "/applications",
    );
  });

  it("불러오지 못하면 이유와 다시 시도를 보여 준다", async () => {
    let broken = true;
    server({
      "GET /applications/1": () =>
        broken ? fail(500, "INTERNAL_ERROR", "못 읽었어요") : ok(detail()),
    });
    await show();

    await screen.findByText("못 읽었어요");
    broken = false;
    fireEvent.click(button("다시 시도"));
    expect(await screen.findByRole("heading", { name: "토스" })).toBeTruthy();
  });

  it("회사, 공고 제목, 마감일과 남은 날, 현재 상태를 보여 주고 공고와 목록으로 잇는다", async () => {
    vi.useFakeTimers({ toFake: ["Date"] });
    vi.setSystemTime(new Date("2026-12-29T12:00:00+09:00"));
    await open(detail({ posting: { ...detail().posting, sourceRemoved: true } }));

    expect(screen.getByText("서버 개발자")).toBeTruthy();
    expect(screen.getByText("D-2")).toBeTruthy();
    expect(screen.getByText("12월 31일 (목)")).toBeTruthy();
    expect(screen.getByText("원문이 내려간 공고")).toBeTruthy();
    expect(screen.getByText("준비 중", { selector: ".status" })).toBeTruthy();
    expect(screen.getByRole("link", { name: "공고 보기" }).getAttribute("href")).toBe("/jobs/7");
    expect(screen.getByRole("link", { name: "목록" }).getAttribute("href")).toBe("/applications");
  });

  it("진행 단계마다 바뀐 때, 그때 낸 문서, 일정을 보여 준다", async () => {
    await open(interviewing);

    expect(steps().map((step) => step.querySelector("b")!.textContent)).toEqual([
      "준비 중",
      "지원 완료",
      "면접",
    ]);
    expect(steps()[0].textContent).toContain("12.15 12:00");
    expect(steps()[1].textContent).toContain("이력서 v3 → 공고 안 v2");
    expect(steps()[1].textContent).toContain("resume_toss.pdf");
    expect(steps()[2].textContent).toContain("토스 1차 면접");
    expect(steps()[2].textContent).toContain("1월 7일 (목) 14:00~15:00");
    expect(steps()[2].textContent).toContain("코딩 테스트");
    expect(steps()[2].textContent).toContain("1월 9일 (토) 시간 미정");
  });
});

describe("상태 바꾸기", () => {
  it("준비 중에서 다음 단계 버튼을 누르면 문서가 잠긴다고 묻고, 바꾸면 새 단계를 바로 보여 준다", async () => {
    const applied = detail({
      status: "APPLIED",
      documentsLocked: true,
      documents: { RESUME: resume, PORTFOLIO: null, COVER_LETTER: null },
      timeline: [
        { ...prepared, isCurrent: undefined },
        { ...prepared, historyId: 101, status: "APPLIED" },
      ],
    });
    let failing = false;
    const calls = await open(withResume(resume), {
      "GET /applications/1": () =>
        failing ? fail(500, "INTERNAL_ERROR", "못 읽었어요") : ok(withResume(resume)),
      "PATCH /applications/1/status": () => {
        // 새로 받지 못해도 바꾼 결과는 보여야 한다.
        failing = true;
        return ok(applied);
      },
    });

    fireEvent.click(button("'지원 완료'(으)로 바꾸기"));
    expect(dialog().textContent).toContain("'토스' 지원을 '지원 완료'(으)로 바꿀까요?");
    expect(dialog().textContent).toContain("바꾸면 붙인 문서를 고칠 수 없어요.");
    press("취소");
    expect(changes(calls)).toEqual([]);

    fireEvent.click(button("'지원 완료'(으)로 바꾸기"));
    press("바꾸기");
    expect(await screen.findByRole("button", { name: "'서류 합격'(으)로 바꾸기" })).toBeTruthy();
    expect(steps()).toHaveLength(2);
    expect(changes(calls)).toEqual([
      ["PATCH /applications/1/status", { status: "APPLIED", confirmNoDocuments: false }],
    ]);
  });

  it("상태 칸에서 아무 상태나 고를 수 있고, 지원한 뒤에는 묻지 않는다", async () => {
    const held = hold();
    const calls = await open(interviewing, { "PATCH /applications/1/status": held.wait });
    const select = screen.getByRole<HTMLSelectElement>("combobox", {
      name: "토스 지원 상태 바꾸기",
    });
    expect(select.value).toBe("INTERVIEW");

    fireEvent.change(select, { target: { value: "REJECTED" } });
    await waitFor(() => expect(select.value).toBe("REJECTED"));
    expect(dialogs()).toEqual([]);
    expect(select.disabled).toBe(true);
    expect(changes(calls)).toEqual([
      ["PATCH /applications/1/status", { status: "REJECTED", confirmNoDocuments: false }],
    ]);
  });

  it("최종 합격과 불합격에는 다음 단계 버튼이 없다", async () => {
    await open(
      detail({ status: "FINAL_PASSED", timeline: [{ ...prepared, status: "FINAL_PASSED" }] }),
    );

    noButton(/\(으\)로 바꾸기/);
    expect(screen.getByRole("combobox")).toBeTruthy();
  });
});
