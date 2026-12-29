// @vitest-environment jsdom
import { act, cleanup, fireEvent, screen, waitFor, within } from "@testing-library/react";
import { useLayoutEffect } from "react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";

import { LoginPromptProvider } from "@/components/login-prompt";
import { ToastProvider } from "@/components/toast";
import { type SessionUser, useSession } from "@/lib/auth/session";
import { endSession, onSessionChange, startSession } from "@/lib/auth/token";

import { fail, ok, renderPage } from "../jobs/_lib/test-page";
import type { ApplicationBoard, ApplicationList, ApplicationSummary } from "./_lib/api";
import ApplicationsPage from "./page";

vi.mock("next/navigation", () => ({
  useRouter: () => ({ push: () => {}, replace: () => {} }),
  usePathname: () => "/applications",
}));

const member: SessionUser = {
  id: 1,
  email: "a@example.com",
  nickname: "회원",
  careerProfileFilled: true,
};

const app = (id: number, over: Partial<ApplicationSummary> = {}): ApplicationSummary => ({
  id,
  status: "PREPARING",
  posting: {
    id: id * 10,
    companyName: `회사${id}`,
    logoUrl: null,
    title: `공고${id}`,
    deadline: null,
    status: "OPEN",
  },
  documents: { RESUME: null, PORTFOLIO: null, COVER_LETTER: null },
  deadlineAlertOn: true,
  createdAt: "2026-12-15T12:00:00+09:00",
  ...over,
});

const resume = { documentName: "백엔드 이력서", label: "v3에서 시작, 공고 안 v2" };

const board = (...items: ApplicationSummary[]) => {
  const columns: ApplicationBoard = {
    PREPARING: [],
    APPLIED: [],
    DOC_PASSED: [],
    INTERVIEW: [],
    FINAL_PASSED: [],
    REJECTED: [],
  };
  for (const item of items) columns[item.status].push(item);
  return ok(columns);
};

const page = (
  items: ApplicationSummary[],
  countsByStatus: Partial<ApplicationList["countsByStatus"]> = {},
  nextCursor: string | null = null,
) =>
  ok({
    items,
    countsByStatus: {
      PREPARING: 0,
      APPLIED: 0,
      DOC_PASSED: 0,
      INTERVIEW: 0,
      FINAL_PASSED: 0,
      REJECTED: 0,
      ...countsByStatus,
    },
    nextCursor,
    hasNext: nextCursor !== null,
    totalCount: items.length,
  });

type Answer = (query: URLSearchParams) => Response | Promise<Response>;

/** "GET /applications/board" 같은 이름마다 답을 바꿔 끼운다. 부른 요청을 모아 돌려준다. */
function server(answers: Record<string, Answer> = {}) {
  const calls: { key: string; query: string; body: unknown }[] = [];
  vi.stubGlobal("fetch", async (input: string, init?: RequestInit) => {
    const url = new URL(input);
    const key = `${init?.method ?? "GET"} ${url.pathname.replace("/api/v1", "")}`;
    const body = typeof init?.body === "string" ? JSON.parse(init.body) : undefined;
    calls.push({ key, query: decodeURIComponent(url.search), body });
    return answers[key](url.searchParams);
  });
  return calls;
}

/** `SessionKeeper` 처럼 로그인한 회원이 바뀌면 화면에 알린다. */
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
        <ApplicationsPage />
      </LoginPromptProvider>
    </ToastProvider>,
    user,
  );
};

beforeEach(() => {
  startSession({ accessToken: "token", user: member });
  HTMLDialogElement.prototype.showModal = function () {
    this.open = true;
  };
  HTMLDialogElement.prototype.close = function () {
    this.open = false;
  };
});

const column = (name: string) => screen.getByRole("region", { name: new RegExp(`^${name} `) });
const card = (company: string) => screen.getByRole("link", { name: new RegExp(company) });

const button = (name: RegExp | string) => screen.getByRole<HTMLButtonElement>("button", { name });
const openList = async () => fireEvent.click(await screen.findByRole("button", { name: "목록" }));

const boardCard = (company: string) => card(company).closest<HTMLElement>("[draggable]")!;
const companiesIn = (name: string) =>
  within(column(name))
    .queryAllByRole("link")
    .map((link) => link.querySelector("b")!.textContent);

/** jsdom 에는 `DataTransfer` 가 없다. */
function transfer() {
  const data = new Map<string, string>();
  return {
    setData: (type: string, value: string) => data.set(type, value),
    getData: (type: string) => data.get(type) ?? "",
  };
}

function drag(company: string, to: string) {
  const dataTransfer = transfer();
  const source = boardCard(company);
  fireEvent.dragStart(source, { dataTransfer });
  fireEvent.dragOver(column(to), { dataTransfer });
  fireEvent.drop(column(to), { dataTransfer });
  fireEvent.dragEnd(source, { dataTransfer });
}

/** 답을 나중에 주는 요청 */
function hold() {
  let done: (response: Response) => void = () => {};
  return {
    wait: () => new Promise<Response>((resolve) => (done = resolve)),
    answer: (response: Response) => act(async () => done(response)),
  };
}

const patches = (calls: { key: string; body: unknown }[]) =>
  calls.filter(({ key }) => key.startsWith("PATCH")).map(({ key, body }) => [key, body]);

const dialog = () => document.querySelector<HTMLDialogElement>("dialog[open]");
const press = (name: string) => fireEvent.click(within(dialog()!).getByRole("button", { name }));

const LOCK_NOTICE =
  "바꾸면 붙인 문서를 고칠 수 없어요. '준비 중'으로 되돌리면 다시 고칠 수 있어요.";
const NO_DOCUMENTS = "붙인 문서가 없어요. 그래도 바꿀까요?";
const attached = { RESUME: resume, PORTFOLIO: null, COVER_LETTER: null };

afterEach(() => {
  cleanup();
  vi.useRealTimers();
  vi.unstubAllGlobals();
});

describe("지원 현황", () => {
  it("로그인 전에는 로그인 안내를 보여 주고 지원을 부르지 않는다", async () => {
    const calls = server();
    show(null);

    expect(await screen.findByText("로그인이 필요한 기능이에요")).toBeTruthy();
    expect(calls.filter(({ key }) => key.includes("/applications"))).toEqual([]);
  });

  it("보드는 상태 여섯 칸에 개수와 카드를 보여 주고 카드는 지원 상세로 잇는다", async () => {
    vi.useFakeTimers({ toFake: ["Date"] });
    vi.setSystemTime(new Date("2026-12-28T12:00:00+09:00"));
    const toss = app(1, {
      posting: { ...app(1).posting, companyName: "토스", deadline: "2026-12-31" },
      documents: {
        RESUME: resume,
        PORTFOLIO: null,
        COVER_LETTER: { documentName: "자소서", label: "v1에서 시작" },
      },
    });
    server({
      "GET /applications/board": () => board(app(2, { status: "INTERVIEW" }), toss),
    });
    show();

    await screen.findByRole("link", { name: /토스/ });
    expect(screen.getAllByRole("region").map((each) => each.getAttribute("aria-label"))).toEqual([
      "준비 중 1건",
      "지원 완료 0건",
      "서류 합격 0건",
      "면접 1건",
      "최종 합격 0건",
      "불합격 0건",
    ]);
    expect(card("토스").getAttribute("href")).toBe("/applications/1");
    expect(card("토스").textContent).toBe("토스공고1");
    const prepared = column("준비 중").textContent;
    expect(prepared).toContain("D-3");
    expect(prepared).toContain("이력서");
    expect(prepared).toContain("자기소개서");
    expect(column("면접").textContent).toContain("붙인 문서 없음");
    expect(column("면접").textContent).toContain("상시");
    expect(column("불합격").textContent).toContain("여기로 끌어 놓기");
  });

  it("목록은 붙인 문서 이름과 버전, 담은 때, 상태별 개수를 보여 준다", async () => {
    server({
      "GET /applications/board": () => board(),
      "GET /applications": () =>
        page(
          [
            app(1, {
              status: "APPLIED",
              documents: { RESUME: resume, PORTFOLIO: null, COVER_LETTER: null },
            }),
          ],
          { PREPARING: 2, APPLIED: 1 },
        ),
    });
    show();
    await openList();

    const link = await screen.findByRole("link", { name: /회사1/ });
    expect(link.getAttribute("href")).toBe("/applications/1");
    expect(link.textContent).toBe(
      "회사1 · 공고1이력서: 백엔드 이력서 v3에서 시작, 공고 안 v2 · 포트폴리오: 없음 · 자기소개서: 없음12.15 12:00에 담음",
    );
    expect(screen.getByText("상시")).toBeTruthy();
    expect(screen.getByText("지원 완료", { selector: ".status" })).toBeTruthy();
    for (const name of ["전체 3", "준비 중 2", "지원 완료 1", "면접 0", "불합격 0"]) {
      expect(button(name)).toBeTruthy();
    }
    expect(button("목록").getAttribute("aria-pressed")).toBe("true");
    expect(screen.getByText("담은 공고와 진행 상태를 관리해요.")).toBeTruthy();
  });

  it("목록에서 상태를 고르면 그 상태를 보내고, 더 보기는 커서로 다음 쪽을 붙인다", async () => {
    let failNext = true;
    const calls = server({
      "GET /applications/board": () => board(),
      "GET /applications": (query) => {
        if (!query.has("status")) return page([app(1)], { PREPARING: 1, INTERVIEW: 2 });
        const counts = { PREPARING: 1, INTERVIEW: 2 };
        if (!query.has("cursor")) {
          return page([app(3, { status: "INTERVIEW" })], counts, "next");
        }
        if (failNext) {
          failNext = false;
          return fail(400, "BAD", "못 읽었어요");
        }
        return page([app(2, { status: "INTERVIEW" })], counts);
      },
    });
    show();
    await openList();

    fireEvent.click(await screen.findByRole("button", { name: "면접 2" }));
    // 새 상태의 답을 기다리는 동안에도 개수는 남는다.
    expect(button("전체 3")).toBeTruthy();
    await screen.findByRole("link", { name: /회사3/ });
    expect(screen.queryByRole("link", { name: /회사1/ })).toBeNull();
    expect(button("면접 2").getAttribute("aria-pressed")).toBe("true");

    fireEvent.click(button("더 보기"));
    fireEvent.click(await screen.findByRole("button", { name: "다시 시도" }));
    await screen.findByRole("link", { name: /회사2/ });
    expect(screen.getByRole("link", { name: /회사3/ })).toBeTruthy();
    expect(screen.queryByRole("button", { name: "더 보기" })).toBeNull();
    expect(
      calls.filter(({ key }) => key === "GET /applications").map(({ query }) => query),
    ).toEqual([
      "",
      "?status=INTERVIEW",
      "?status=INTERVIEW&cursor=next",
      "?status=INTERVIEW&cursor=next",
    ]);
  });

  it("담은 공고가 하나도 없으면 두 보기 모두 공고 보러 가기를 권한다", async () => {
    server({
      "GET /applications/board": () => board(),
      "GET /applications": () => page([]),
    });
    show();

    for (const view of ["보드", "목록"]) {
      fireEvent.click(await screen.findByRole("button", { name: view }));
      expect(await screen.findByText("아직 담은 공고가 없어요")).toBeTruthy();
      expect(screen.getByText("공고를 담으면 준비 중으로 들어와요.")).toBeTruthy();
      const link = screen.getByRole("link", { name: "공고 보러 가기" });
      expect(link.getAttribute("href")).toBe("/jobs");
      expect(screen.queryByRole("region")).toBeNull();
      expect(screen.queryByRole("button", { name: /전체/ })).toBeNull();
    }
  });

  it("고른 상태만 비었으면 다른 상태를 고르라고 알린다", async () => {
    server({
      "GET /applications/board": () => board(),
      "GET /applications": (query) => page(query.has("status") ? [] : [app(1)], { PREPARING: 1 }),
    });
    show();
    await openList();

    fireEvent.click(await screen.findByRole("button", { name: "면접 0" }));
    expect(await screen.findByText("'면접' 상태인 지원이 없어요")).toBeTruthy();
    expect(screen.getByText("다른 상태를 골라 보세요.")).toBeTruthy();
    expect(screen.queryByText("아직 담은 공고가 없어요")).toBeNull();
    expect(button("준비 중 1")).toBeTruthy();
  });

  it("지원 완료 카드를 면접에 놓으면 묻지 않고 보내고, 답을 기다리는 동안에도 옮겨 보인다", async () => {
    const items = [app(1, { status: "APPLIED" }), app(2, { status: "INTERVIEW" })];
    const held = hold();
    const calls = server({
      "GET /applications/board": () => board(...items),
      "PATCH /applications/1/status": held.wait,
    });
    show();
    await screen.findByRole("link", { name: /회사1/ });

    drag("회사1", "지원 완료");
    expect(patches(calls)).toEqual([]);

    drag("회사1", "면접");
    await waitFor(() => expect(companiesIn("면접")).toEqual(["회사2", "회사1"]));
    expect(companiesIn("지원 완료")).toEqual([]);
    expect(screen.queryByRole("dialog")).toBeNull();
    expect(patches(calls)).toEqual([
      ["PATCH /applications/1/status", { status: "INTERVIEW", confirmNoDocuments: false }],
    ]);

    items[0] = app(1, { status: "INTERVIEW" });
    await held.answer(ok({}));
    expect(await screen.findAllByText("'면접'(으)로 바꿨어요")).not.toEqual([]);
    expect(companiesIn("면접")).toEqual(["회사2", "회사1"]);
    expect(calls.filter(({ key }) => key === "GET /applications/board")).toHaveLength(2);
  });

  it("우리 카드가 아닌 것을 놓으면 아무것도 하지 않는다", async () => {
    const calls = server({
      "GET /applications/board": () => board(app(1, { status: "APPLIED" })),
    });
    show();
    await screen.findByRole("link", { name: /회사1/ });

    const dataTransfer = transfer();
    dataTransfer.setData("text/plain", "1");
    fireEvent.dragOver(column("면접"), { dataTransfer });
    fireEvent.drop(column("면접"), { dataTransfer });

    expect(column("면접").className).not.toContain("is-over");
    expect(patches(calls)).toEqual([]);
  });

  it("끄는 동안에는 가리키는 칸만 표시하고, 보드를 벗어나면 지운다", async () => {
    server({ "GET /applications/board": () => board(app(1, { status: "APPLIED" })) });
    show();
    await screen.findByRole("link", { name: /회사1/ });
    const dataTransfer = transfer();

    fireEvent.dragStart(boardCard("회사1"), { dataTransfer });
    fireEvent.dragOver(column("면접"), { dataTransfer });
    expect(column("면접").className).toContain("is-over");
    fireEvent.dragOver(column("불합격"), { dataTransfer });
    expect(column("면접").className).not.toContain("is-over");
    expect(column("불합격").className).toContain("is-over");
    fireEvent.dragLeave(column("불합격"), { relatedTarget: document.body });
    expect(column("불합격").className).not.toContain("is-over");
  });

  it("준비 중에서 옮기면 문서가 잠긴다고 묻고, 취소하면 보내지 않고 카드가 남는다", async () => {
    const calls = server({
      "GET /applications/board": () => board(app(1, { documents: attached })),
    });
    show();
    await screen.findByRole("link", { name: /회사1/ });

    drag("회사1", "지원 완료");
    const asked = within(dialog()!);
    expect(asked.getByRole("heading").textContent).toBe(
      "'회사1' 지원을 '지원 완료'(으)로 바꿀까요?",
    );
    expect(dialog()!.textContent).toContain(LOCK_NOTICE);
    expect(dialog()!.textContent).not.toContain(NO_DOCUMENTS);

    press("취소");
    expect(dialog()).toBeNull();
    expect(companiesIn("준비 중")).toEqual(["회사1"]);
    expect(patches(calls)).toEqual([]);
  });

  it.each([
    ["붙인 문서가 없으면 그래도 바꿀지 함께 묻고, 확인하면 true 로 보낸다", {}, true],
    ["붙인 문서가 있으면 false 로 보낸다", { documents: attached }, false],
  ])("%s", async (_, over, confirmNoDocuments) => {
    const held = hold();
    const calls = server({
      "GET /applications/board": () => board(app(1, over)),
      "PATCH /applications/1/status": held.wait,
    });
    show();
    await screen.findByRole("link", { name: /회사1/ });

    drag("회사1", "지원 완료");
    expect(dialog()!.textContent!.includes(NO_DOCUMENTS)).toBe(confirmNoDocuments);
    press("바꾸기");

    expect(dialog()).toBeNull();
    await waitFor(() => expect(companiesIn("지원 완료")).toEqual(["회사1"]));
    expect(patches(calls)).toEqual([
      ["PATCH /applications/1/status", { status: "APPLIED", confirmNoDocuments }],
    ]);
  });

  it("그새 문서가 떼어졌다고 답하면 알리지 않고 다시 묻고, 확인하면 true 로 보낸다", async () => {
    let answered = 0;
    const calls = server({
      "GET /applications/board": () => board(app(1, { documents: attached })),
      "PATCH /applications/1/status": () =>
        answered++ === 0 ? fail(409, "NO_DOCUMENTS_ATTACHED", "붙인 문서가 없습니다.") : ok({}),
    });
    show();
    await screen.findByRole("link", { name: /회사1/ });

    drag("회사1", "지원 완료");
    press("바꾸기");
    await waitFor(() => expect(dialog()?.textContent).toContain(NO_DOCUMENTS));
    expect(companiesIn("준비 중")).toEqual(["회사1"]);
    expect(screen.queryByText("붙인 문서가 없습니다.")).toBeNull();
    press("바꾸기");

    expect(await screen.findAllByText("'지원 완료'(으)로 바꿨어요")).not.toEqual([]);
    expect(patches(calls).map(([, body]) => body)).toEqual([
      { status: "APPLIED", confirmNoDocuments: false },
      { status: "APPLIED", confirmNoDocuments: true },
    ]);
  });

  it("실패하면 카드를 원래 칸에 돌려놓고 이유를 알린다", async () => {
    const held = hold();
    server({
      "GET /applications/board": () => board(app(1, { status: "APPLIED" })),
      "PATCH /applications/1/status": held.wait,
    });
    show();
    await screen.findByRole("link", { name: /회사1/ });

    drag("회사1", "면접");
    await waitFor(() => expect(companiesIn("면접")).toEqual(["회사1"]));
    await held.answer(fail(500, "INTERNAL_ERROR", "잠시 뒤에 다시 시도해 주세요."));

    expect(await screen.findAllByText("잠시 뒤에 다시 시도해 주세요.")).not.toEqual([]);
    expect(companiesIn("지원 완료")).toEqual(["회사1"]);
    expect(companiesIn("면접")).toEqual([]);
  });

  it.each(["보드", "목록"])("%s의 상태 고르기도 같은 규칙으로 바꾼다", async (view) => {
    const items = [app(1, { documents: attached }), app(2, { status: "APPLIED" })];
    const calls = server({
      "GET /applications/board": () => board(...items),
      "GET /applications": () => page(items, { PREPARING: 1, APPLIED: 1 }),
      "PATCH /applications/1/status": () => ok({}),
      "PATCH /applications/2/status": () => ok({}),
    });
    show();
    fireEvent.click(await screen.findByRole("button", { name: view }));
    const select = async (company: string) =>
      screen.findByRole<HTMLSelectElement>("combobox", { name: `${company} 지원 상태 바꾸기` });
    const choose = async (company: string, status: string) =>
      fireEvent.change(await select(company), { target: { value: status } });

    await choose("회사1", "INTERVIEW");
    expect(dialog()!.textContent).toContain(LOCK_NOTICE);
    press("취소");
    expect((await select("회사1")).value).toBe("PREPARING");
    expect(patches(calls)).toEqual([]);

    await choose("회사2", "INTERVIEW");
    expect(dialog()).toBeNull();
    await waitFor(() =>
      expect(patches(calls)).toEqual([
        ["PATCH /applications/2/status", { status: "INTERVIEW", confirmNoDocuments: false }],
      ]),
    );
  });

  it("답을 기다리는 카드는 다시 바꿀 수 없고, 다른 카드는 함께 바꿀 수 있다", async () => {
    const items = [app(1, { status: "APPLIED" }), app(2, { status: "APPLIED" })];
    const calls = server({
      "GET /applications/board": () => board(...items),
      "GET /applications": () => page(items, { APPLIED: 2 }),
      "PATCH /applications/1/status": hold().wait,
      "PATCH /applications/2/status": hold().wait,
    });
    show();
    await screen.findByRole("link", { name: /회사1/ });
    const select = (company: string) =>
      screen.getByRole<HTMLSelectElement>("combobox", { name: `${company} 지원 상태 바꾸기` });

    drag("회사1", "면접");
    await waitFor(() => expect(companiesIn("면접")).toEqual(["회사1"]));
    expect(select("회사1").disabled).toBe(true);
    expect(boardCard("회사1").getAttribute("draggable")).toBe("false");

    drag("회사2", "불합격");
    await waitFor(() => expect(companiesIn("불합격")).toEqual(["회사2"]));
    expect(companiesIn("면접")).toEqual(["회사1"]);
    expect(patches(calls)).toHaveLength(2);

    await openList();
    await screen.findByRole("link", { name: /회사1/ });
    expect(select("회사1").value).toBe("INTERVIEW");
    expect(select("회사1").disabled).toBe(true);
    expect(select("회사2").value).toBe("REJECTED");
    expect(select("회사2").disabled).toBe(true);
  });

  it.each(["보드", "목록"])(
    "%s에서 바꾼 뒤 새로 받기만 실패하면 따로 알리고, 두 보기 모두 새 상태로 다룬다",
    async (view) => {
      let failing = false;
      const items = [app(1, { status: "INTERVIEW", documents: attached })];
      const read = (response: () => Response) => () =>
        failing ? fail(500, "INTERNAL_ERROR", "못 읽었어요") : response();
      const calls = server({
        "GET /applications/board": read(() => board(...items)),
        "GET /applications": read(() => page(items, { INTERVIEW: 1 })),
        "PATCH /applications/1/status": () => {
          failing = true;
          return ok({});
        },
      });
      show();
      const select = () =>
        screen.findByRole<HTMLSelectElement>("combobox", { name: "회사1 지원 상태 바꾸기" });
      // 두 보기가 모두 옛 상태를 받아 둔 채로 바꾼다.
      await select();
      await openList();
      await select();
      fireEvent.click(button(view));

      fireEvent.change(await select(), { target: { value: "PREPARING" } });
      const notice = "'준비 중'(으)로 바꿨어요. 지원 현황은 새로 불러오지 못했어요";
      await waitFor(async () => expect((await select()).disabled).toBe(false));
      expect.soft((await select()).value).toBe("PREPARING");
      expect.soft(screen.queryAllByText(notice)).not.toEqual([]);

      fireEvent.change(await select(), { target: { value: "APPLIED" } });
      expect.soft(dialog()?.textContent ?? "").toContain(LOCK_NOTICE);
      expect.soft(patches(calls)).toHaveLength(1);

      fireEvent.click(button(view === "보드" ? "목록" : "보드"));
      expect.soft((await select()).value).toBe("PREPARING");
    },
  );

  it("처음 받는 목록의 답이 늦게 와도 옛 상태로 덮지 않고, 실패했다고 알리지 않는다", async () => {
    const changes = [hold(), hold()];
    const lates = [hold(), hold()];
    const before = [app(1, { status: "APPLIED" }), app(2, { status: "APPLIED" })];
    const after = [app(1, { status: "INTERVIEW" }), app(2, { status: "REJECTED" })];
    const lists = lates.map(({ wait }) => wait);
    server({
      "GET /applications/board": () => board(...before),
      "GET /applications": () => lists.shift()?.() ?? page(after, { INTERVIEW: 1, REJECTED: 1 }),
      "PATCH /applications/1/status": changes[0].wait,
      "PATCH /applications/2/status": changes[1].wait,
    });
    show();
    await screen.findByRole("link", { name: /회사1/ });
    drag("회사1", "면접");
    drag("회사2", "불합격");
    await openList();

    await changes[0].answer(ok({}));
    await changes[1].answer(ok({}));
    for (const late of lates) await late.answer(page(before, { APPLIED: 2 }));

    const selects = await screen.findAllByRole<HTMLSelectElement>("combobox");
    await waitFor(() => expect(selects.some((select) => select.disabled)).toBe(false));
    expect(selects.map((select) => select.value)).toEqual(["INTERVIEW", "REJECTED"]);
    expect(screen.queryAllByText(/불러오지 못했어요/)).toEqual([]);
  });

  it("함께 바꾼 카드는 먼저 떠난 조회가 늦게 오고 다음 조회가 실패해도 모두 새 칸에 남는다", async () => {
    const changes = [hold(), hold()];
    const late = hold();
    const items = [app(1, { status: "APPLIED" }), app(2, { status: "APPLIED" })];
    const boards = [() => board(...items), late.wait];
    server({
      "GET /applications/board": () =>
        boards.shift()?.() ?? fail(500, "INTERNAL_ERROR", "못 읽었어요"),
      "PATCH /applications/1/status": changes[0].wait,
      "PATCH /applications/2/status": changes[1].wait,
    });
    show();
    await screen.findByRole("link", { name: /회사1/ });
    drag("회사1", "면접");
    drag("회사2", "불합격");
    await waitFor(() => expect(companiesIn("불합격")).toEqual(["회사2"]));

    await changes[0].answer(ok({}));
    await changes[1].answer(ok({}));
    await late.answer(board(app(1, { status: "INTERVIEW" }), items[1]));

    await waitFor(() =>
      expect(screen.getByRole("combobox", { name: /회사2/ }).matches(":disabled")).toBe(false),
    );
    expect(companiesIn("면접")).toEqual(["회사1"]);
    expect(companiesIn("불합격")).toEqual(["회사2"]);
  });
});
