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
          hasOverlap: false,
        },
        {
          id: 8,
          kind: "CODING_TEST",
          title: "과제",
          date: "2027-01-09",
          startTime: null,
          endTime: null,
          hasOverlap: false,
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
const slot = (name: string) => screen.getByRole("group", { name });
const steps = () =>
  within(screen.getByRole("region", { name: "진행 단계" })).getAllByRole("listitem");
const told = async (message: string) => expect(await screen.findAllByText(message)).not.toEqual([]);

beforeEach(() => {
  vi.stubGlobal("FormData", BrowserFormData);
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
  vi.unstubAllEnvs();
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

/** 내 문서 목록의 이력서 하나 */
const myResume = (id: number, over: object = {}) => ({
  id,
  docType: "RESUME",
  name: `이력서${id}`,
  isBase: false,
  latestVersion: {
    id: id * 10 + 1,
    versionNo: 1,
    fileName: `file${id}.pdf`,
    sizeBytes: 1000,
    uploadedAt: "2026-12-10T10:00:00+09:00",
    extractFailed: false,
  },
  versionCount: 1,
  attachedApplicationCount: 0,
  ...over,
});
const myDocuments = (...items: object[]) => ok({ items, nextCursor: null, hasNext: false });
const storage = () => ok({ usedBytes: 0, limitBytes: 200 * 1024 * 1024 });
/** 이력서 10 의 이 버전이 베이스다. null 이면 베이스를 정하지 않았다. */
const bases = (versionNo: number | null) => () =>
  ok({
    RESUME: versionNo && { documentId: 10, versionNo },
    PORTFOLIO: null,
    COVER_LETTER: null,
  });
const picker = (...items: object[]) => ({
  "GET /documents": () => myDocuments(...items),
  "GET /documents/storage": storage,
  "GET /base-documents": bases(items.includes(baseResume) ? 3 : null),
  "GET /documents/10": baseVersions,
});
const baseResume = myResume(10, {
  name: "백엔드 이력서",
  isBase: true,
  versionCount: 3,
  latestVersion: {
    id: 41,
    versionNo: 3,
    fileName: "resume.pdf",
    sizeBytes: 1000,
    uploadedAt: "2026-12-12T10:00:00+09:00",
    extractFailed: false,
  },
});
const baseVersions = () =>
  ok({
    id: 10,
    name: "백엔드 이력서",
    versions: [
      { id: 41, versionNo: 3, fileName: "resume.pdf", uploadedAt: "2026-12-12T10:00:00+09:00" },
      { id: 40, versionNo: 2, fileName: "resume_v2.pdf", uploadedAt: "2026-12-11T10:00:00+09:00" },
      { id: 39, versionNo: 1, fileName: "resume_v1.pdf", uploadedAt: "2026-12-10T10:00:00+09:00" },
    ],
  });

const pdf = (name = "new.pdf") => new File(["%PDF"], name, { type: "application/pdf" });
/** jsdom 은 덮어쓴 `files` 를 `FormData` 에 넣지 않으므로 브라우저처럼 넣어 준다. */
class BrowserFormData extends FormData {
  constructor(form?: HTMLFormElement) {
    super(form);
    for (const input of form?.querySelectorAll<HTMLInputElement>("input[type=file]") ?? []) {
      if (input.files?.[0]) this.set(input.name, input.files[0]);
    }
  }
}
function chooseFile(file: File) {
  const input = dialog().querySelector("input[type=file]")!;
  Object.defineProperty(input, "files", { value: [file], configurable: true });
  fireEvent.change(input);
}
/** jsdom 은 덮어쓴 파일을 빈 칸으로 보고 버튼으로는 보내지 않는다. */
const submitFile = () => fireEvent.submit(dialog().querySelector("form")!);

describe("붙인 문서", () => {
  it("칸마다 시작한 버전과 이 공고에서 쌓은 버전을 최신 순으로 보여 주고, 맨 아래에 v1 을 둔다", async () => {
    await open(withResume(edited));

    const attached = within(slot("이력서"));
    expect(attached.getByText("이력서 v3에서 시작")).toBeTruthy();
    expect(attached.getByRole("link", { name: "백엔드 이력서" }).getAttribute("href")).toBe(
      "/documents/10",
    );
    const versions = attached.getAllByRole("listitem").map((each) => each.textContent);
    expect(versions).toHaveLength(3);
    expect(versions[0]).toMatch(/^v3resume_toss_v3\.pdf12\.16 09:30최신/);
    expect(versions[1]).toMatch(/^v2resume_toss\.pdf12\.15 20:00/);
    expect(versions[2]).toMatch(/^v1처음 붙인 파일/);
    expect(slot("포트폴리오").textContent).toContain("없음");
    expect(
      within(slot("자기소개서")).getByRole("button", { name: "자기소개서 추가" }),
    ).toBeTruthy();
  });

  it("지원한 뒤에는 고치는 버튼을 숨기고 고칠 수 없다고 알리지만, 파일은 받을 수 있다", async () => {
    await open(interviewing);

    expect(screen.getByText("지원한 공고라 고칠 수 없어요")).toBeTruthy();
    expect(screen.getByText("상태를 '준비 중'으로 되돌리면 다시 고칠 수 있어요.")).toBeTruthy();
    const documents = within(screen.getByRole("region", { name: "붙인 문서" }));
    for (const name of [/추가$/, "바꾸기", "떼기", "새 버전 올리기"]) {
      expect(documents.queryByRole("button", { name })).toBeNull();
    }
    expect(button("이력서 v2 파일 받기")).toBeTruthy();
  });

  it("준비 중이면 고칠 수 없다는 안내가 없다", async () => {
    await open(withResume(resume));

    expect(screen.queryByText("지원한 공고라 고칠 수 없어요")).toBeNull();
  });

  describe("파일 받기", () => {
    const saved: { name: string; content: Blob }[] = [];
    beforeEach(() => {
      saved.length = 0;
      const files = new Map<string, Blob>();
      vi.stubGlobal(
        "URL",
        Object.assign(class extends URL {}, {
          createObjectURL: (blob: Blob) => {
            files.set("blob:file", blob);
            return "blob:file";
          },
          revokeObjectURL: () => {},
        }),
      );
      vi.spyOn(HTMLAnchorElement.prototype, "click").mockImplementation(function (
        this: HTMLAnchorElement,
      ) {
        saved.push({ name: this.download, content: files.get(this.href)! });
      });
    });

    it("이 공고에서 쌓은 버전은 그 파일 이름으로 받는다", async () => {
      await open(withResume(edited), {
        "GET /application-document-versions/3/file": () => new Response("고친 이력서"),
      });

      fireEvent.click(button("이력서 v2 파일 받기"));
      await waitFor(() => expect(saved).toHaveLength(1));
      expect(saved[0].name).toBe("resume_toss.pdf");
      await expect(saved[0].content.text()).resolves.toBe("고친 이력서");
    });

    it("v1 은 내 문서의 원래 버전을 그 파일 이름으로 받는다", async () => {
      await open(withResume(edited), {
        "GET /documents/10": baseVersions,
        "GET /document-versions/41/file": () => new Response("원래 이력서"),
      });

      fireEvent.click(button("이력서 v1 파일 받기"));
      await waitFor(() => expect(saved).toHaveLength(1));
      expect(saved[0].name).toBe("resume.pdf");
    });

    it("받지 못하면 이유를 알린다", async () => {
      await open(withResume(edited), {
        "GET /application-document-versions/3/file": () =>
          fail(404, "NOT_FOUND", "파일을 찾을 수 없어요."),
      });

      fireEvent.click(button("이력서 v2 파일 받기"));
      await told("파일을 찾을 수 없어요.");
      expect(saved).toEqual([]);
    });
  });
});

describe("문서 붙이기와 떼기", () => {
  it("내 문서의 최신 버전을 베이스부터 보여 주고, 고르면 바로 붙인다", async () => {
    let attached = detail();
    const calls = await open(detail(), {
      "GET /applications/1": () => ok(attached),
      ...picker(myResume(20), baseResume),
      "PUT /applications/1/documents/RESUME": () => {
        attached = withResume(resume);
        return ok(resume);
      },
    });

    fireEvent.click(button("이력서 추가"));
    await within(dialog()).findByRole("button", { name: /이력서20 v1/ });
    expect(calls.find(({ key }) => key === "GET /documents")!.query).toBe("?docType=RESUME");
    await within(dialog()).findByText("베이스 v3");
    const choices = within(dialog()).getAllByRole("button", { name: / v\d/ });
    expect(choices.map((choice) => choice.textContent)).toEqual([
      "백엔드 이력서 v3베이스 v3resume.pdf12.12 10:00",
      "이력서20 v1file20.pdf12.10 10:00",
    ]);

    press(/백엔드 이력서 v3/);
    await told("이력서를 붙였어요");
    expect(changes(calls)).toEqual([
      ["PUT /applications/1/documents/RESUME", { documentVersionId: 41 }],
    ]);
    expect(dialogs()).toEqual([]);
    expect(await within(slot("이력서")).findByText("이력서 v3에서 시작")).toBeTruthy();
  });

  it("앞선 버전도 펼쳐서 고를 수 있다", async () => {
    const calls = await open(detail(), {
      ...picker(baseResume),
      "GET /documents/10": baseVersions,
      "PUT /applications/1/documents/RESUME": () => ok(resume),
    });

    fireEvent.click(button("이력서 추가"));
    fireEvent.click(await within(dialog()).findByRole("button", { name: "앞선 버전 보기" }));
    fireEvent.click(await within(dialog()).findByRole("button", { name: /백엔드 이력서 v1/ }));
    await told("이력서를 붙였어요");
    expect(changes(calls)).toEqual([
      ["PUT /applications/1/documents/RESUME", { documentVersionId: 39 }],
    ]);
  });

  it.each([
    ["첫 쪽에", null],
    ["다음 쪽에", "201"],
  ])(
    "베이스가 %s 있고 최신 버전이 아니면, 어느 버전이 베이스인지 보여 준다",
    async (_, nextCursor) => {
      const items = nextCursor ? [myResume(20)] : [myResume(20), baseResume];
      await open(detail(), {
        ...picker(),
        "GET /documents": () => ok({ items, nextCursor, hasNext: nextCursor !== null }),
        "GET /base-documents": bases(2),
      });

      fireEvent.click(button("이력서 추가"));
      await within(dialog()).findByText("베이스 v2");
      fireEvent.click(within(dialog()).getByRole("button", { name: "앞선 버전 보기" }));
      await within(dialog()).findByRole("button", { name: /백엔드 이력서 v1/ });
      const choices = within(dialog()).getAllByRole("button", { name: / v\d/ });
      expect(choices.map((choice) => choice.querySelector(".row")!.textContent)).toEqual([
        "백엔드 이력서 v3베이스 v2",
        "백엔드 이력서 v2베이스 v2",
        "백엔드 이력서 v1",
        "이력서20 v1",
      ]);
    },
  );

  it("어느 버전이 베이스인지 조회하지 못하면 베이스라고 표시하지 않고, 맨 위에는 둔다", async () => {
    const calls = await open(detail(), {
      ...picker(myResume(20), baseResume),
      "GET /base-documents": () => fail(404, "NOT_FOUND", "찾을 수 없어요."),
    });

    fireEvent.click(button("이력서 추가"));
    await within(dialog()).findByRole("button", { name: /이력서20 v1/ });
    await waitFor(() => expect(calls.map(({ key }) => key)).toContain("GET /base-documents"));
    const choices = within(dialog()).getAllByRole("button", { name: / v\d/ });
    expect(choices.map((choice) => choice.querySelector(".row")!.textContent)).toEqual([
      "백엔드 이력서 v3",
      "이력서20 v1",
    ]);
  });

  describe("베이스 문서에 새 버전을 올린 뒤 창을 다시 열 때", () => {
    const newer = {
      ...baseResume,
      versionCount: 4,
      latestVersion: { ...baseResume.latestVersion, id: 42, versionNo: 4, fileName: "v4.pdf" },
    };
    const rows = () =>
      within(dialog())
        .getAllByRole("button", { name: / v\d/ })
        .map((choice) => choice.querySelector(".row")!.textContent);

    /** 창을 열어 v3 를 받아 두고 닫은 뒤, 목록과 베이스의 답을 바꾸고 다시 연다. */
    async function reopen(items: object[], nextCursor: string | null, answer: Answer) {
      let list = () => ok({ items: [baseResume], nextCursor: null, hasNext: false });
      let lookup: Answer = bases(3);
      const calls = await open(detail(), {
        ...picker(),
        "GET /documents": () => list(),
        "GET /base-documents": (query) => lookup(query),
      });
      fireEvent.click(button("이력서 추가"));
      await within(dialog()).findByText("베이스 v3");
      press("취소");
      // 닫은 창의 캐시는 다음 차례에 지워진다.
      await act(() => new Promise((resolve) => setTimeout(resolve)));

      list = () => ok({ items, nextCursor, hasNext: nextCursor !== null });
      lookup = answer;
      calls.length = 0;
      fireEvent.click(button("이력서 추가"));
      await waitFor(() => expect(calls.map(({ key }) => key)).toContain("GET /base-documents"));
    }

    it("베이스를 기다리는 동안에도, 받은 뒤에도 목록의 최신 버전을 보여 준다", async () => {
      const held = hold();
      await reopen([newer], null, held.wait);
      await within(dialog()).findByRole("button", { name: /이력서 v4/ });
      expect(rows()).toEqual(["백엔드 이력서 v4"]);

      // 문서 조회는 아직 v3 까지만 답한다.
      await held.answer(bases(3)());
      await within(dialog()).findByText("베이스 v3");
      expect(rows()).toEqual(["백엔드 이력서 v4베이스 v3"]);
    });

    it("베이스를 다시 조회하지 못하면 전에 받은 베이스를 쓰지 않는다", async () => {
      await reopen([newer], null, () => fail(500, "INTERNAL_ERROR", "못 읽었어요"));
      await within(dialog()).findByRole("button", { name: /이력서 v4/ });
      await waitFor(() => expect(rows()).toEqual(["백엔드 이력서 v4"]));
    });

    it("베이스가 다음 쪽으로 밀렸고 다시 조회하지 못하면, 받은 목록만 보여 준다", async () => {
      await reopen([myResume(20)], "201", () => fail(500, "INTERNAL_ERROR", "못 읽었어요"));
      await within(dialog()).findByRole("button", { name: /이력서20 v1/ });
      await waitFor(() => expect(rows()).toEqual(["이력서20 v1"]));
    });
  });

  describe("베이스보다 최근에 올린 문서가 한 쪽을 넘을 때", () => {
    const firstPage = () =>
      ok({ items: [myResume(30), myResume(20)], nextCursor: "201", hasNext: true });
    const paged = {
      "GET /documents": (query: URLSearchParams) =>
        query.get("cursor") ? myDocuments(myResume(15), baseResume) : firstPage(),
      "GET /base-documents": bases(3),
      "GET /documents/10": baseVersions,
    };
    const choices = () =>
      within(dialog())
        .getAllByRole("button", { name: / v\d/ })
        .map((choice) => choice.querySelector("b")!.textContent);

    it("베이스까지 받은 뒤 맨 위에 두고 한 번에 보여 주며, 바로 고를 수 있다", async () => {
      const held = hold();
      const calls = await open(detail(), {
        ...paged,
        "GET /documents/10": held.wait,
        "PUT /applications/1/documents/RESUME": () => ok(resume),
      });

      fireEvent.click(button("이력서 추가"));
      await waitFor(() => expect(calls.map(({ key }) => key)).toContain("GET /documents/10"));
      expect(within(dialog()).queryByRole("button", { name: / v\d/ })).toBeNull();
      expect(within(dialog()).getByRole("status", { name: "불러오는 중" })).toBeTruthy();

      await held.answer(baseVersions());
      await within(dialog()).findByRole("button", { name: /이력서30 v1/ });
      expect(choices()).toEqual(["백엔드 이력서 v3", "이력서30 v1", "이력서20 v1"]);
      const base = within(dialog()).getByRole("button", { name: /백엔드 이력서 v3/ });
      expect(base.textContent).toBe("백엔드 이력서 v3베이스 v3resume.pdf12.12 10:00");

      fireEvent.click(base);
      await told("이력서를 붙였어요");
      expect(changes(calls)).toEqual([
        ["PUT /applications/1/documents/RESUME", { documentVersionId: 41 }],
      ]);
    });

    it("'더 보기'로 베이스가 든 쪽을 받아도 한 번만 보여 주고, 펼친 앞선 버전을 닫지 않는다", async () => {
      await open(detail(), paged);

      fireEvent.click(button("이력서 추가"));
      fireEvent.click(await within(dialog()).findByRole("button", { name: "앞선 버전 보기" }));
      await within(dialog()).findByRole("button", { name: /백엔드 이력서 v1/ });
      press("더 보기");
      await within(dialog()).findByRole("button", { name: /이력서15 v1/ });
      expect(choices()).toEqual([
        "백엔드 이력서 v3",
        "백엔드 이력서 v2",
        "백엔드 이력서 v1",
        "이력서30 v1",
        "이력서20 v1",
        "이력서15 v1",
      ]);
    });

    it("창을 보는 중에 베이스를 다시 조회하지 못해도 보던 베이스를 남긴다", async () => {
      let lookup: Answer = bases(3);
      const calls = await open(detail(), {
        ...paged,
        "GET /base-documents": (query) => lookup(query),
        "PUT /applications/1/documents/RESUME": () => fail(409, "CONFLICT", "붙이지 못했어요."),
      });
      fireEvent.click(button("이력서 추가"));
      await within(dialog()).findByText("베이스 v3");

      lookup = () => fail(404, "NOT_FOUND", "찾을 수 없어요.");
      calls.length = 0;
      // 붙이지 못하면 창을 둔 채 문서를 새로 받는다.
      press(/이력서20 v1/);
      await told("붙이지 못했어요.");
      await waitFor(() => expect(calls.map(({ key }) => key)).toContain("GET /base-documents"));
      await act(() => new Promise((resolve) => setTimeout(resolve, 20)));
      expect(choices()).toEqual(["백엔드 이력서 v3", "이력서30 v1", "이력서20 v1"]);
      expect(within(dialog()).getByText("베이스 v3")).toBeTruthy();
    });

    it.each<[string, Record<string, Answer>, string]>([
      [
        "베이스를 조회하지 못해도",
        { "GET /base-documents": () => fail(500, "INTERNAL_ERROR", "못 읽었어요") },
        "GET /base-documents",
      ],
      [
        "베이스 문서를 읽지 못해도",
        { "GET /documents/10": () => fail(404, "NOT_FOUND", "찾을 수 없어요.") },
        "GET /documents/10",
      ],
      ["베이스를 정하지 않았어도", { "GET /base-documents": bases(null) }, "GET /base-documents"],
    ])("%s 나머지 문서를 고르고 더 볼 수 있다", async (_, answers, lookup) => {
      const calls = await open(detail(), {
        ...paged,
        ...answers,
        "PUT /applications/1/documents/RESUME": () => ok(resume),
      });

      fireEvent.click(button("이력서 추가"));
      await waitFor(() => expect(calls.map(({ key }) => key)).toContain(lookup));
      await within(dialog()).findByRole("button", { name: /이력서30 v1/ });
      expect(choices()).toEqual(["이력서30 v1", "이력서20 v1"]);
      expect(within(dialog()).getByRole("button", { name: "더 보기" })).toBeTruthy();

      press(/이력서20 v1/);
      await told("이력서를 붙였어요");
    });

    it("조회하지 못한 베이스를 다시 불러오는 동안에도 보던 목록을 남긴다", async () => {
      const held = hold();
      let answerBases: Answer = () => fail(404, "NOT_FOUND", "찾을 수 없어요.");
      const calls = await open(detail(), {
        ...paged,
        "GET /base-documents": (query) => answerBases(query),
        "PUT /applications/1/documents/RESUME": () => fail(409, "CONFLICT", "붙이지 못했어요."),
      });
      const lookups = () => calls.filter(({ key }) => key === "GET /base-documents");

      fireEvent.click(button("이력서 추가"));
      await within(dialog()).findByRole("button", { name: /이력서20 v1/ });
      expect(lookups()).toHaveLength(1);
      answerBases = held.wait;
      press(/이력서20 v1/);
      await told("붙이지 못했어요.");
      await waitFor(() => expect(lookups()).toHaveLength(2));
      expect(choices()).toEqual(["이력서30 v1", "이력서20 v1"]);
    });
  });

  it("올려 둔 문서가 없으면 새 파일을 올리라고 알린다", async () => {
    await open(detail(), picker());

    fireEvent.click(button("이력서 추가"));
    expect(await screen.findByText("올려 둔 이력서가 없어요. 새 파일을 올려 주세요.")).toBeTruthy();
  });

  it("바꿀 때는 지금 붙어 있는 버전을 다시 고를 수 없고, 쌓은 버전이 없으면 묻지 않는다", async () => {
    const calls = await open(withResume(resume), {
      ...picker(baseResume, myResume(20)),
      "PUT /applications/1/documents/RESUME": () => ok(resume),
    });

    fireEvent.click(button("바꾸기"));
    const current = await within(dialog()).findByRole<HTMLButtonElement>("button", {
      name: /백엔드 이력서 v3/,
    });
    expect(current.disabled).toBe(true);
    expect(current.textContent).toContain("지금 붙인 버전");

    press(/이력서20 v1/);
    await told("이력서를 붙였어요");
    expect(changes(calls)).toHaveLength(1);
  });

  it("쌓은 버전이 있으면 함께 지워지는 개수를 묻고, 취소하면 보내지 않는다", async () => {
    const calls = await open(withResume(edited), {
      ...picker(baseResume, myResume(20)),
      "PUT /applications/1/documents/RESUME": () => ok(resume),
    });

    fireEvent.click(button("바꾸기"));
    await within(dialog()).findByRole("button", { name: /이력서20 v1/ });
    press(/이력서20 v1/);
    expect(dialog().textContent).toContain("이력서를 바꿀까요?");
    expect(dialog().textContent).toContain("이 공고에서 고친 버전 2개도 함께 지워져요.");
    press("취소");
    expect(changes(calls)).toEqual([]);
    expect(dialogs()).toHaveLength(1);

    press(/이력서20 v1/);
    press("바꾸기");
    await told("이력서를 붙였어요");
    expect(changes(calls)).toEqual([
      ["PUT /applications/1/documents/RESUME", { documentVersionId: 201 }],
    ]);
  });

  it("새 파일은 파일 이름을 문서 이름으로 채워 두고, 고친 이름으로 올려서 붙인다", async () => {
    const calls = await open(detail(), {
      ...picker(),
      "POST /applications/1/documents/PORTFOLIO/files": () =>
        ok({ documentId: 30, version: { id: 301, versionNo: 1, extractFailed: false } }),
    });

    fireEvent.click(button("포트폴리오 추가"));
    chooseFile(pdf("대표 작업.pdf"));
    const name = within(dialog()).getByRole<HTMLInputElement>("textbox", { name: "문서 이름" });
    expect(name.value).toBe("대표 작업");
    fireEvent.change(name, { target: { value: " 대표 작업 3개 " } });
    submitFile();

    await told("포트폴리오를 올려서 붙였어요");
    expect(changes(calls)).toEqual([
      [
        "POST /applications/1/documents/PORTFOLIO/files",
        { name: "대표 작업 3개", file: "대표 작업.pdf" },
      ],
    ]);
    expect(dialogs()).toEqual([]);
  });

  it("새 파일로 바꿀 때도 함께 지워지는 버전 수를 먼저 묻는다", async () => {
    const calls = await open(withResume(edited), {
      ...picker(baseResume),
      "POST /applications/1/documents/RESUME/files": () =>
        ok({ documentId: 30, version: { id: 301, versionNo: 1, extractFailed: true } }),
    });

    fireEvent.click(button("바꾸기"));
    chooseFile(pdf());
    submitFile();
    expect(dialog().textContent).toContain("이 공고에서 고친 버전 2개도 함께 지워져요.");
    expect(changes(calls)).toEqual([]);
    press("바꾸기");
    await told("이력서를 올려서 붙였어요. 내용은 읽지 못했어요");
  });

  it("올릴 수 없는 파일은 이유를 알리고 받지 않는다", async () => {
    await open(detail(), picker());

    fireEvent.click(button("이력서 추가"));
    chooseFile(new File(["x"], "resume.txt"));
    await told("PDF, Word, HTML, PowerPoint 파일만 올릴 수 있어요");
    noButton("올려서 붙이기");
  });

  it("새 파일의 답을 받지 못하면 창을 닫고 문서 칸을 확인하라고 알린다", async () => {
    let reads = 0;
    await open(detail(), {
      "GET /applications/1": () => (reads++, ok(detail())),
      ...picker(),
      "POST /applications/1/documents/RESUME/files": () => new Response("", { status: 504 }),
    });
    const before = reads;

    fireEvent.click(button("이력서 추가"));
    chooseFile(pdf());
    submitFile();
    await told("서버의 답을 받지 못했어요. 이미 올라갔을 수 있으니 문서 칸을 확인해 주세요");
    expect(dialogs()).toEqual([]);
    await waitFor(() => expect(reads).toBeGreaterThan(before));
  });

  it("쌓은 버전이 없으면 바로 떼고, 있으면 개수를 알리고 묻는다", async () => {
    let current = withResume(resume);
    const calls = await open(current, {
      "GET /applications/1": () => ok(current),
      "DELETE /applications/1/documents/RESUME": () => {
        current = withResume(edited);
        return new Response(null, { status: 204 });
      },
    });

    fireEvent.click(button("떼기"));
    await told("이력서를 뗐어요");
    expect(changes(calls)).toHaveLength(1);

    await within(slot("이력서")).findByText("resume_toss.pdf");
    fireEvent.click(button("떼기"));
    expect(dialog().textContent).toContain("이력서를 뗄까요?");
    expect(dialog().textContent).toContain("이 공고에서 고친 버전 2개도 함께 지워져요.");
    press("취소");
    expect(changes(calls)).toHaveLength(1);

    fireEvent.click(button("떼기"));
    press("떼기");
    await waitFor(() => expect(changes(calls)).toHaveLength(2));
    await waitFor(() => expect(dialogs()).toEqual([]));
  });

  it("그새 다른 곳에서 지원했으면 이유를 알리고 잠긴 모습으로 바꾼다", async () => {
    let locked = false;
    await open(withResume(resume), {
      "GET /applications/1": () =>
        ok(
          locked
            ? { ...withResume(resume), status: "APPLIED", documentsLocked: true }
            : withResume(resume),
        ),
      "DELETE /applications/1/documents/RESUME": () => {
        locked = true;
        return fail(409, "DOCUMENTS_LOCKED", "지원한 공고의 문서는 고칠 수 없어요.");
      },
    });

    fireEvent.click(button("떼기"));
    await told("지원한 공고의 문서는 고칠 수 없어요.");
    expect(await screen.findByText("지원한 공고라 고칠 수 없어요")).toBeTruthy();
    noButton("떼기");
  });
});

const VERSIONS = "POST /applications/1/documents/RESUME/versions";
const APPLY = "POST /application-document-versions/4/apply-to-base";
const uploaded = (askApplyToBase: boolean) => () =>
  ok({ id: 4, versionNo: 3, fileName: "new.pdf", askApplyToBase });
const applied = (over: object = {}) =>
  ok({
    documentId: 10,
    newVersion: { id: 45, versionNo: 4 },
    status: "PROCESSING",
    reviewSkippedReason: null,
    ...over,
  });

describe("새 버전 올리기와 베이스에 반영", () => {
  /** 새 버전을 올려 베이스에도 반영할지 묻는 창까지 연다. */
  async function askReflect(answer: Answer) {
    const calls = await open(withResume(edited), { [VERSIONS]: uploaded(true), [APPLY]: answer });
    fireEvent.click(button("새 버전 올리기"));
    chooseFile(pdf());
    submitFile();
    await screen.findByText("이 버전을 베이스에도 반영할까요?");
    return calls;
  }
  const applies = (calls: Call[]) => calls.filter(({ key }) => key === APPLY);

  it("몇 번째 버전으로 쌓이는지 알리고 파일만 보낸다. 베이스가 아니면 반영을 묻지 않는다", async () => {
    const calls = await open(withResume(resume), { [VERSIONS]: uploaded(false) });

    fireEvent.click(button("새 버전 올리기"));
    expect(dialog().textContent).toContain(
      "이 공고의 v2로 쌓여요. 내 문서의 원래 문서는 바뀌지 않아요.",
    );
    chooseFile(pdf());
    submitFile();

    await told("새 버전을 올렸어요");
    expect(changes(calls)).toEqual([[VERSIONS, { file: "new.pdf" }]]);
    expect(dialogs()).toEqual([]);
  });

  it("올리는 동안 창을 닫아도, 다 올라가면 반영할지 묻는다", async () => {
    const held = hold();
    await open(withResume(resume), { [VERSIONS]: held.wait });

    fireEvent.click(button("새 버전 올리기"));
    chooseFile(pdf());
    submitFile();
    await screen.findByText(/닫아도 계속 올라가요/);
    press("취소");
    expect(dialogs()).toEqual([]);

    await held.answer(uploaded(true)());
    expect(await screen.findByText("이 버전을 베이스에도 반영할까요?")).toBeTruthy();
  });

  it("'이 공고에만'을 고르면 반영하지 않는다", async () => {
    const calls = await askReflect(() => applied());

    press("이 공고에만");
    expect(dialogs()).toEqual([]);
    expect(applies(calls)).toEqual([]);
  });

  it("반영을 연달아 눌러도 한 번만 보내고, 답을 기다리는 동안 닫히지 않는다", async () => {
    const held = hold();
    const calls = await askReflect(held.wait);

    const reflect = within(dialog()).getByRole("button", { name: "반영" });
    fireEvent.click(reflect);
    fireEvent.click(reflect);
    await waitFor(() => expect(applies(calls)).toHaveLength(1));
    fireEvent.click(reflect);
    press("이 공고에만");
    expect(dialogs()).toHaveLength(1);

    await held.answer(applied());
    await screen.findByText("내 문서에 새 버전(v4)으로 추가했어요");
    expect(within(dialog()).queryByRole("button", { name: "반영" })).toBeNull();
    expect(applies(calls)).toHaveLength(1);
  });

  it("검토를 시작했으면 결과를 저장해야 베이스가 바뀐다고 알리고 문서로 잇는다", async () => {
    await askReflect(() => applied());

    press("반영");
    await screen.findByText("내 문서에 새 버전(v4)으로 추가했어요");
    expect(dialog().textContent).toContain("AI가 새 버전을 검토하고 있어요.");
    expect(dialog().textContent).toContain("베이스는 검토 결과를 확인하고 저장할 때 바뀌어요.");
    expect(
      within(dialog()).getByRole("link", { name: "문서에서 확인하기" }).getAttribute("href"),
    ).toBe("/documents/10");
    press("닫기");
    expect(dialogs()).toEqual([]);
  });

  it.each([
    ["DAILY_LIMIT_EXCEEDED", "오늘 검토 횟수를 다 썼어요."],
    ["DAILY_AI_CALL_LIMIT_EXCEEDED", "오늘 서비스 전체의 AI 사용량이 다 찼어요."],
    ["AI_CONSENT_REQUIRED", "외부 AI 처리에 동의해야 AI 검토를 할 수 있어요."],
    ["TEXT_NOT_EXTRACTED", "파일에서 글자를 읽지 못했어요."],
    ["REVIEW_IN_PROGRESS", "다른 AI 검토가 진행 중이에요."],
    ["AI_FEATURE_PAUSED", "지금은 맞춤 분석과 AI 문서 읽기를 잠시 멈췄어요."],
    ["INTERNAL_ERROR", "새 버전은 추가됐고 검토만 시작하지 못했어요."],
    ["SOMETHING_NEW", "새 버전은 추가됐고 검토만 시작하지 못했어요."],
    [null, "새 버전은 추가됐고 검토만 시작하지 못했어요."],
  ])("검토를 시작하지 못한 이유가 %s 여도 새 버전은 남았다고 알린다", async (reason, message) => {
    await askReflect(() => applied({ status: null, reviewSkippedReason: reason }));

    press("반영");
    await screen.findByText("내 문서에 새 버전(v4)으로 추가했어요");
    expect(dialog().textContent).toContain(message);
    expect(dialog().textContent).toContain("베이스는 검토 결과를 확인하고 저장할 때 바뀌어요.");
    expect(dialog().textContent).not.toContain("검토하고 있어요");
  });

  it("답을 받지 못하면 다시 보내는 버튼 없이 문서를 확인하게 한다", async () => {
    const calls = await askReflect(() => new Response("", { status: 504 }));

    press("반영");
    await screen.findByText("서버의 답을 받지 못했어요");
    expect(dialog().textContent).toContain("이미 추가됐을 수 있으니 문서에서 확인해 주세요.");
    expect(within(dialog()).getByRole("link", { name: "문서에서 확인하기" })).toBeTruthy();
    expect(within(dialog()).queryByRole("button", { name: "반영" })).toBeNull();
    expect(applies(calls)).toHaveLength(1);
  });

  it("확실히 실패했으면 이유를 알리고 다시 누를 수 있다", async () => {
    let failing = true;
    const calls = await askReflect(() =>
      failing ? fail(500, "INTERNAL_ERROR", "잠시 뒤에 다시 시도해 주세요.") : applied(),
    );

    press("반영");
    await told("잠시 뒤에 다시 시도해 주세요.");
    failing = false;
    press("반영");
    await screen.findByText("내 문서에 새 버전(v4)으로 추가했어요");
    expect(applies(calls)).toHaveLength(2);
  });
});

describe("맞춤 서류 분석", () => {
  it("분석 버튼과 지난 결과를 보여 주고 결과 화면으로 잇는다. 분석하지 못한 것은 분석 불가로 적는다", async () => {
    await open(
      detail({
        analyses: [
          {
            id: 32,
            requiredMatchRate: null,
            verdict: null,
            createdAt: "2026-12-22T10:00:00+09:00",
          },
          {
            id: 31,
            requiredMatchRate: 75,
            verdict: "GOOD",
            createdAt: "2026-12-21T10:00:00+09:00",
          },
        ],
      }),
    );

    const card = within(screen.getByRole("region", { name: "맞춤 서류 분석" }));
    expect(card.getByRole("button", { name: "맞춤 서류 분석하기" })).toBeTruthy();
    const rows = card.getAllByRole("link");
    expect(rows.map((row) => [row.getAttribute("href"), row.textContent])).toEqual([
      ["/analyses/32", "분석하지 못했어요12.22 10:00분석 불가"],
      ["/analyses/31", "지원하기 좋아요12.21 10:00일치율 75%"],
    ]);
  });

  it("분석한 적이 없으면 없다고 알린다", async () => {
    await open(detail());

    expect(screen.getByText("아직 분석한 결과가 없어요.")).toBeTruthy();
  });
});

describe("지원 삭제", () => {
  const PREVIEW = "GET /applications/1/delete-preview";
  const REMOVE = "DELETE /applications/1";
  const counts = (over: object = {}) =>
    ok({
      attachedDocumentCount: 1,
      applicationVersionCount: 2,
      scheduleCount: 3,
      historyCount: 4,
      analysisCount: 5,
      exclusiveFileCount: 6,
      ...over,
    });

  it("함께 지워지는 개수를 알리고, 취소하면 지우지 않는다", async () => {
    const calls = await open(detail(), { [PREVIEW]: () => counts() });

    fireEvent.click(button("지원 삭제"));
    await screen.findByText("지원을 지울까요?");
    expect(dialog().textContent).toContain(
      "진행 기록 4개, 일정 3개, 붙인 문서 1개, 이 공고에서 고친 버전 2개, 분석 결과 5개가 함께 지워져요.",
    );
    expect(dialog().textContent).toContain("이 공고에서만 올린 파일 6개도 지워져요.");
    expect(dialog().textContent).toContain("내 문서의 파일은 그대로예요.");
    press("취소");
    expect(changes(calls)).toEqual([]);
  });

  it("없는 것은 적지 않고, 지우면 지원 현황으로 간다", async () => {
    const calls = await open(detail(), {
      [PREVIEW]: () =>
        counts({
          attachedDocumentCount: 0,
          applicationVersionCount: 0,
          scheduleCount: 0,
          historyCount: 1,
          analysisCount: 0,
          exclusiveFileCount: 0,
        }),
      [REMOVE]: () => new Response(null, { status: 204 }),
    });

    fireEvent.click(button("지원 삭제"));
    await screen.findByText("지원을 지울까요?");
    expect(dialog().textContent).toContain("진행 기록 1개가 함께 지워져요.");
    expect(dialog().textContent).not.toContain("파일 0개");
    press("삭제");

    await told("지원을 지웠어요");
    expect(changes(calls)).toEqual([[REMOVE, undefined]]);
    expect(router.replace).toHaveBeenCalledWith("/applications");
  });

  it("그새 다른 곳에서 지웠어도 지운 것으로 보고 지원 현황으로 간다", async () => {
    await open(detail(), {
      [PREVIEW]: () => counts(),
      [REMOVE]: () => fail(404, "NOT_FOUND", "찾을 수 없어요."),
    });

    fireEvent.click(button("지원 삭제"));
    await screen.findByText("지원을 지울까요?");
    press("삭제");
    await told("지원을 지웠어요");
    expect(router.replace).toHaveBeenCalledWith("/applications");
  });

  it("개수를 받지 못하면 묻는 창을 열지 않고 이유를 알린다", async () => {
    await open(detail(), {
      [PREVIEW]: () => fail(500, "INTERNAL_ERROR", "잠시 뒤에 다시 시도해 주세요."),
    });

    fireEvent.click(button("지원 삭제"));
    await told("잠시 뒤에 다시 시도해 주세요.");
    expect(dialogs()).toEqual([]);
  });

  it("지우지 못하면 이유를 알리고 창을 그대로 둔다", async () => {
    await open(detail(), {
      [PREVIEW]: () => counts(),
      [REMOVE]: () => fail(500, "INTERNAL_ERROR", "잠시 뒤에 다시 시도해 주세요."),
    });

    fireEvent.click(button("지원 삭제"));
    await screen.findByText("지원을 지울까요?");
    press("삭제");
    await told("잠시 뒤에 다시 시도해 주세요.");
    expect(dialogs()).toHaveLength(1);
    expect(router.replace).not.toHaveBeenCalled();
  });
});

describe("일정", () => {
  const field = (name: RegExp) => within(dialog()).getByLabelText<HTMLInputElement>(name);

  it("현재 상태 줄에서만 추가하고, 면접과 한국 날짜의 오늘이 채워져 있다", async () => {
    vi.stubEnv("TZ", "America/Los_Angeles");
    vi.useFakeTimers({ toFake: ["Date"] });
    vi.setSystemTime("2026-12-31T15:30:00Z");
    await open(interviewing);

    expect(within(steps()[2]).getByRole("button", { name: "일정 추가" })).toBeTruthy();
    expect(screen.getAllByRole("button", { name: "일정 추가" })).toHaveLength(1);
    fireEvent.click(button("일정 추가"));

    expect(within(dialog()).getByRole("heading", { name: "일정 추가" })).toBeTruthy();
    expect(dialog().textContent).toContain("토스, 서버 개발자, 면접 단계");
    expect(field(/^종류/).value).toBe("INTERVIEW");
    expect(field(/^날짜/).value).toBe("2027-01-01");
  });

  const ADD = "POST /applications/1/schedules";
  const created = {
    id: 9,
    kind: "INTERVIEW",
    title: "토스 면접",
    date: "2027-01-12",
    startTime: null,
    endTime: null,
    hasOverlap: false,
  } as const;
  const saved = (overlaps: object[] = []) => ok({ schedule: created, overlaps });
  const added = detail({ timeline: [{ ...prepared, schedules: [created] }] });
  const fill = (name: RegExp, value: string) =>
    fireEvent.change(field(name), { target: { value } });
  const openAdd = async (answers: Record<string, Answer>) => {
    let current = detail();
    const calls = await open(current, {
      "GET /applications/1": () => ok(current),
      ...answers,
    });
    fireEvent.click(button("일정 추가"));
    return { calls, change: (next: ApplicationDetail) => (current = next) };
  };

  it("저장하면 빈 제목과 시간은 null 로 보내고, 창을 닫고 새 일정을 보여 준다", async () => {
    const { calls, change } = await openAdd({ [ADD]: () => saved() });
    change(added);
    fill(/^날짜/, "2027-01-12");

    press("저장");

    await told("일정을 추가했어요");
    expect(changes(calls)).toEqual([
      [ADD, { kind: "INTERVIEW", title: null, date: "2027-01-12", startTime: null, endTime: null }],
    ]);
    expect(dialogs()).toEqual([]);
    await waitFor(() => expect(steps()[0].textContent).toContain("토스 면접"));
  });

  const other = (id: number, title: string) => ({
    id,
    title,
    startTime: "14:00",
    endTime: "15:00",
  });

  it.each([
    [[other(3, "과제")], "'과제' 일정과 시간이 겹쳐요"],
    [[other(3, "과제"), other(4, "면접"), other(5, "기타")], "'과제' 외 2개 일정과 시간이 겹쳐요"],
  ])("겹치는 일정이 있으면 저장한 뒤 알린다: %#", async (overlaps, message) => {
    await openAdd({ [ADD]: () => saved(overlaps) });

    press("저장");

    await told(message);
    expect(dialogs()).toEqual([]);
  });

  it.each([
    ["", "15:00", "끝 시간을 넣으려면 시작 시간도 넣어 주세요"],
    ["15:00", "15:00", "끝 시간은 시작 시간보다 늦어야 해요"],
    ["15:00", "14:00", "끝 시간은 시작 시간보다 늦어야 해요"],
  ])("시간이 맞지 않으면(%s~%s) 알리고 보내지 않는다", async (start, end, message) => {
    const { calls } = await openAdd({});
    fill(/^시작 시간/, start);
    fill(/^끝 시간/, end);

    press("저장");

    await told(message);
    expect(changes(calls)).toEqual([]);
    expect(dialogs()).toHaveLength(1);
  });

  const past = {
    id: 7,
    kind: "CODING_TEST",
    title: "토스 과제",
    date: "2027-01-07",
    startTime: "14:00",
    endTime: "15:00",
    hasOverlap: false,
  } as const;
  const withPast = (schedule: object = past) =>
    detail({
      status: "APPLIED",
      documentsLocked: true,
      timeline: [
        { ...prepared, isCurrent: undefined, schedules: [schedule as typeof past] },
        { ...prepared, historyId: 101, status: "APPLIED" },
      ],
    });
  const EDIT = "PATCH /schedules/7";
  const openEdit = async (answers: Record<string, Answer> = {}) => {
    let current = withPast();
    const calls = await open(current, {
      "GET /applications/1": () => ok(current),
      ...answers,
    });
    fireEvent.click(button(/토스 과제/));
    return { calls, change: (next: ApplicationDetail) => (current = next) };
  };

  it("지난 단계의 일정도 눌러 고치고, 지운 시간은 null 로 보낸다", async () => {
    const cleared = { ...past, startTime: null, endTime: null };
    const { calls, change } = await openEdit({
      [EDIT]: () => ok({ schedule: cleared, overlaps: [] }),
    });

    expect(within(dialog()).getByRole("heading", { name: "일정 고치기" })).toBeTruthy();
    expect(dialog().textContent).toContain("토스, 서버 개발자, 준비 중 단계");
    expect(field(/^종류/).value).toBe("CODING_TEST");
    expect(field(/^날짜/).value).toBe("2027-01-07");
    expect(field(/^제목/).value).toBe("토스 과제");
    expect(field(/^시작 시간/).value).toBe("14:00");
    expect(field(/^끝 시간/).value).toBe("15:00");

    change(withPast(cleared));
    fill(/^시작 시간/, "");
    fill(/^끝 시간/, "");
    press("저장");

    await told("일정을 고쳤어요");
    expect(changes(calls)).toEqual([
      [
        EDIT,
        {
          kind: "CODING_TEST",
          title: "토스 과제",
          date: "2027-01-07",
          startTime: null,
          endTime: null,
        },
      ],
    ]);
    expect(dialogs()).toEqual([]);
    await waitFor(() => expect(steps()[0].textContent).toContain("시간 미정"));
  });

  it("다른 일정과 시간이 겹치는 줄에만 표시한다", async () => {
    const schedules = [
      { ...past, hasOverlap: true },
      { ...past, id: 8, title: "당근 면접", hasOverlap: false },
    ];
    await open(detail({ timeline: [{ ...prepared, schedules }] }));

    expect(button(/토스 과제/).textContent).toContain("시간 겹침");
    expect(button(/당근 면접/).textContent).not.toContain("시간 겹침");
  });

  const REMOVE_SCHEDULE = "DELETE /schedules/7";

  it("삭제는 한 번 더 묻고, 취소하면 보내지 않는다", async () => {
    const { calls } = await openEdit();

    press("삭제");

    expect(within(dialog()).getByRole("heading", { name: "일정을 지울까요?" })).toBeTruthy();
    expect(dialog().textContent).toContain("'토스 과제' 일정이 진행 단계와 달력에서 사라져요.");
    press("취소");
    expect(changes(calls)).toEqual([]);
    expect(dialogs()).toHaveLength(1);
  });

  it.each([
    ["지우면", () => new Response(null, { status: 204 })],
    ["이미 지워졌어도", () => fail(404, "NOT_FOUND", "찾을 수 없어요.")],
  ])("%s 지운 것으로 알리고 일정이 사라진다", async (_, answer) => {
    const { calls, change } = await openEdit({ [REMOVE_SCHEDULE]: answer });
    change(detail());

    press("삭제");
    press("삭제");

    await told("일정을 지웠어요");
    expect(changes(calls)).toEqual([[REMOVE_SCHEDULE, undefined]]);
    expect(dialogs()).toEqual([]);
    await waitFor(() => expect(screen.queryByText("토스 과제")).toBeNull());
  });

  it("연달아 눌러도 한 번만 보내고, 실패하면 이유를 알리고 창과 입력을 남긴다", async () => {
    const held = hold();
    const { calls } = await openAdd({ [ADD]: held.wait });
    fill(/^제목/, "1차 면접");

    press("저장");
    press("저장");
    await waitFor(() => expect(changes(calls)).toHaveLength(1));
    fireEvent(dialog(), new Event("cancel", { cancelable: true }));
    press("취소");
    expect(dialogs()).toHaveLength(1);
    await held.answer(fail(500, "INTERNAL_ERROR", "잠시 뒤에 다시 시도해 주세요."));

    await told("잠시 뒤에 다시 시도해 주세요.");
    expect(changes(calls)).toHaveLength(1);
    expect(field(/^제목/).value).toBe("1차 면접");
  });

  it("추가 요청의 답을 받지 못하면 창을 닫고 확인하라고 알리고 지원을 새로 받는다", async () => {
    const { calls, change } = await openAdd({
      [ADD]: () => Promise.reject(new TypeError("network")),
    });
    change(added);

    press("저장");

    await told("서버의 답을 받지 못했어요. 이미 추가됐을 수 있으니 진행 단계를 확인해 주세요");
    expect(changes(calls)).toHaveLength(1);
    expect(dialogs()).toEqual([]);
    await waitFor(() => expect(steps()[0].textContent).toContain("토스 면접"));
  });

  it("고치기의 답을 기다리는 동안에는 삭제를 묻지 않는다", async () => {
    const held = hold();
    const { calls } = await openEdit({ [EDIT]: held.wait });

    press("저장");
    await waitFor(() => expect(changes(calls)).toHaveLength(1));
    press("삭제");

    expect(dialogs()).toHaveLength(1);
    await held.answer(ok({ schedule: past, overlaps: [] }));
  });
});
