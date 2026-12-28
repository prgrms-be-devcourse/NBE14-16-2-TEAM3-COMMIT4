// @vitest-environment jsdom
import { act, cleanup, fireEvent, screen, waitFor } from "@testing-library/react";
import { useLayoutEffect } from "react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";

import { LoginPromptProvider } from "@/components/login-prompt";
import { ToastProvider } from "@/components/toast";
import { type SessionUser, useSession } from "@/lib/auth/session";
import { endSession, onSessionChange, startSession } from "@/lib/auth/token";

import { fail, ok, renderPage } from "../jobs/_lib/test-page";
import type { DocumentSummary } from "./_lib/api";
import { fileProblem, fileSize } from "./_lib/format";
import DocumentsPage from "./page";

vi.mock("next/navigation", () => ({
  useRouter: () => ({ push: () => {}, replace: () => {} }),
  usePathname: () => "/documents",
}));

const MB = 1024 * 1024;
const member: SessionUser = {
  id: 1,
  email: "a@example.com",
  nickname: "회원",
  careerProfileFilled: true,
};

const doc = (id: number, over: Partial<DocumentSummary> = {}): DocumentSummary => ({
  id,
  docType: "RESUME",
  name: `문서 ${id}`,
  isBase: false,
  latestVersion: {
    id: id * 10,
    versionNo: 1,
    fileName: `파일${id}.pdf`,
    sizeBytes: 1000,
    uploadedAt: "2026-12-18T15:58:00+09:00",
    extractFailed: false,
  },
  versionCount: 1,
  attachedApplicationCount: 0,
  ...over,
});

const page = (items: DocumentSummary[], nextCursor: string | null = null) =>
  ok({
    items,
    countsByType: { ALL: 3, RESUME: 2, PORTFOLIO: 1, COVER_LETTER: 0, ETC: 0 },
    nextCursor,
    hasNext: nextCursor !== null,
  });

type Answer = (query: URLSearchParams, body: FormData) => Response | Promise<Response>;

/** "GET /documents" 같은 이름마다 답을 바꿔 끼운다. 부른 요청을 모아 돌려준다. */
function server(answers: Record<string, Answer> = {}) {
  const calls: { key: string; query: string; body: FormData }[] = [];
  const defaults: Record<string, Answer> = {
    "GET /documents": () => page([doc(1)]),
    "GET /documents/storage": () => ok({ usedBytes: 2.7 * MB, limitBytes: 200 * MB }),
    "GET /base-documents": () => ok({ RESUME: null, PORTFOLIO: null, COVER_LETTER: null }),
    "POST /documents": () => ok({ documentId: 9, version: { extractFailed: false } }),
  };
  vi.stubGlobal("fetch", async (input: string, init?: RequestInit) => {
    const url = new URL(input);
    const key = `${init?.method ?? "GET"} ${url.pathname.replace("/api/v1", "")}`;
    const body = init?.body as FormData;
    calls.push({ key, query: decodeURIComponent(url.search), body });
    return (answers[key] ?? defaults[key])(url.searchParams, body);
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
        <DocumentsPage />
      </LoginPromptProvider>
    </ToastProvider>,
    user,
  );
};

const button = (name: RegExp | string) => screen.getByRole<HTMLButtonElement>("button", { name });
const field = (name: RegExp) => screen.getByLabelText<HTMLInputElement>(name);
const dialog = () => document.querySelector<HTMLDialogElement>("dialog[open]");
const submit = () => fireEvent.submit(dialog()!.querySelector("form")!);
const posts = (calls: { key: string }[]) => calls.filter(({ key }) => key === "POST /documents");

function file(name = "이력서.pdf", size = 1000) {
  const made = new File(["x"], name);
  Object.defineProperty(made, "size", { value: size });
  return made;
}

/** jsdom 은 덮어쓴 `files` 를 `FormData` 에 넣지 않으므로 브라우저처럼 넣어 준다. */
class BrowserFormData extends FormData {
  constructor(form?: HTMLFormElement) {
    super(form);
    form?.querySelectorAll<HTMLInputElement>("input[type=file]").forEach((input) => {
      if (input.files?.[0]) this.set(input.name, input.files[0]);
    });
  }
}

const pick = (picked: File) => {
  const input = field(/^파일/);
  Object.defineProperty(input, "files", { value: [picked], configurable: true });
  fireEvent.change(input);
};

const MAY_BE_SAVED = "서버의 답을 받지 못했어요. 올라갔을 수 있으니 목록을 확인해 주세요.";

/** 답을 나중에 주는 올리기 */
function holdUpload() {
  let done: (response: Response) => void = () => {};
  return {
    wait: () => new Promise<Response>((resolve) => (done = resolve)),
    answer: (response: Response) => act(async () => done(response)),
  };
}

/** `from` 번째 뒤로 목록과 용량을 새로 부른 횟수 */
const refreshed = (calls: { key: string }[], from: number) =>
  ["GET /documents", "GET /documents/storage"].map(
    (key) => calls.slice(from).filter((call) => call.key === key).length,
  );

function fillIn(name = "백엔드 이력서") {
  fireEvent.click(button("문서 추가"));
  fireEvent.change(field(/문서 이름/), { target: { value: name } });
}

beforeEach(() => {
  startSession({ accessToken: "token", user: member });
  vi.stubGlobal("FormData", BrowserFormData);
  HTMLDialogElement.prototype.showModal = function () {
    this.open = true;
  };
  HTMLDialogElement.prototype.close = function () {
    this.open = false;
  };
});

afterEach(() => {
  cleanup();
  vi.unstubAllGlobals();
  vi.useRealTimers();
});

describe("내 문서 목록", () => {
  it("카드에 종류, 베이스, 버전, 파일과 날짜, 버전 수, 붙인 지원 수를 적고 상세로 잇는다", async () => {
    const latest = { ...doc(1).latestVersion, versionNo: 3, fileName: "이력서_v3.pdf" };
    server({
      "GET /documents": () =>
        page([
          doc(1, {
            name: "백엔드 이력서",
            isBase: true,
            latestVersion: latest,
            versionCount: 3,
            attachedApplicationCount: 5,
          }),
        ]),
      "GET /base-documents": () =>
        ok({ RESUME: { documentId: 1, versionNo: 2 }, PORTFOLIO: null, COVER_LETTER: null }),
    });
    show();

    const card = await screen.findByRole("link", { name: /백엔드 이력서/ });
    expect(card.getAttribute("href")).toBe("/documents/1");
    await screen.findByText("베이스 v2");
    expect(card.textContent).toBe(
      "이력서베이스 v2v3백엔드 이력서이력서_v3.pdf · 12.18 15:58버전 3개 · 지원 5곳에 붙임",
    );
  });

  it("쓴 용량과 종류별 개수를 보여 준다", async () => {
    server();
    show();

    expect(await screen.findByText(/200MB 중 2.7MB 사용/)).toBeTruthy();
    expect(await screen.findByRole("button", { name: "전체 3" })).toBeTruthy();
    expect(button("이력서 2")).toBeTruthy();
    expect(button("기타 0")).toBeTruthy();
  });

  it("용량과 베이스 버전을 못 읽어도 목록은 보여 준다", async () => {
    const broken = () => fail(500, "INTERNAL_ERROR", "잠시 뒤에 해 주세요.");
    server({
      "GET /documents": () => page([doc(1, { isBase: true })]),
      "GET /documents/storage": broken,
      "GET /base-documents": broken,
    });
    show();

    expect(await screen.findByText("베이스")).toBeTruthy();
    expect(screen.queryByText(/200MB 중/)).toBeNull();
  });

  it("글자를 못 뽑은 파일을 알린다", async () => {
    const latestVersion = { ...doc(1).latestVersion, extractFailed: true };
    server({ "GET /documents": () => page([doc(1, { latestVersion })]) });
    show();

    expect(await screen.findByText(/내용을 읽지 못한 파일/)).toBeTruthy();
  });

  it("탭과 검색을 서버에 넘기고, 기다리는 동안 이전 결과를 새 조건의 것처럼 두지 않는다", async () => {
    const calls = server({
      "GET /documents": (query) => (query.get("query") ? page([]) : page([doc(1)])),
    });
    show();
    await screen.findByRole("link", { name: /문서 1/ });

    fireEvent.click(button("포트폴리오 1"));
    expect(screen.queryByRole("link", { name: /문서 1/ })).toBeNull();
    expect(button("포트폴리오 1").getAttribute("aria-pressed")).toBe("true");
    await screen.findByRole("link", { name: /문서 1/ });

    fireEvent.change(screen.getByLabelText("문서 검색"), { target: { value: " 결제 " } });
    expect(await screen.findByText("'결제'가 들어간 문서가 없어요")).toBeTruthy();
    expect(calls.map(({ query }) => query)).toContain("?docType=PORTFOLIO");
    expect(calls.at(-1)?.query).toBe("?docType=PORTFOLIO&query=결제");
  });

  it("더 보기를 누르면 다음 쪽을 잇고, 실패하면 받은 목록을 둔 채 다시 시도한다", async () => {
    let broken = true;
    server({
      "GET /documents": (query) => {
        if (!query.get("cursor")) return page([doc(2)], "20");
        return broken ? fail(400, "VALIDATION_FAILED", "안 돼요.") : page([doc(1)]);
      },
    });
    show();

    fireEvent.click(await screen.findByRole("button", { name: "더 보기" }));
    const retry = await screen.findByRole("button", { name: "다시 시도" });
    expect(screen.getByRole("link", { name: /문서 2/ })).toBeTruthy();

    broken = false;
    fireEvent.click(retry);
    expect(await screen.findByRole("link", { name: /문서 1/ })).toBeTruthy();
    expect(screen.queryByRole("button", { name: "더 보기" })).toBeNull();
  });

  it("다른 탭을 못 읽어도 받은 개수는 둔다", async () => {
    server({
      "GET /documents": (query) =>
        query.get("docType") ? fail(400, "VALIDATION_FAILED", "안 돼요.") : page([doc(1)]),
    });
    show();
    fireEvent.click(await screen.findByRole("button", { name: "기타 0" }));

    await screen.findByRole("button", { name: "다시 시도" });
    expect(button("전체 3")).toBeTruthy();
  });

  it("문서가 없으면 추가하게 한다", async () => {
    server({ "GET /documents": () => page([]) });
    show();

    await screen.findByText("아직 올린 문서가 없어요");
    fireEvent.click(screen.getAllByRole("button", { name: "문서 추가" })[1]);
    expect(dialog()).toBeTruthy();
  });

  it("목록을 못 읽으면 다시 시도를 둔다", async () => {
    server({ "GET /documents": () => fail(500, "INTERNAL_ERROR", "잠시 뒤에 해 주세요.") });
    show();

    expect(await screen.findByRole("button", { name: "다시 시도" })).toBeTruthy();
  });

  it("로그인 전에는 서버를 부르지 않고, 문서 추가를 누르면 로그인을 안내한다", () => {
    const calls = server();
    show(null);
    fireEvent.click(button(/문서 추가/));

    expect(dialog()?.textContent).toContain("로그인이 필요한 기능이에요");
    expect(calls).toHaveLength(0);
  });
});

describe("문서 추가 창", () => {
  it("올리면 창을 닫고, 조건을 풀고, 목록과 용량을 새로 받는다", async () => {
    let uploaded = false;
    const calls = server({
      "GET /documents": () => page(uploaded ? [doc(9, { name: "새 이력서" })] : [doc(1)]),
      "GET /documents/storage": () =>
        ok({ usedBytes: (uploaded ? 5 : 2) * MB, limitBytes: 200 * MB }),
      "POST /documents": () => {
        uploaded = true;
        return ok({ documentId: 9, version: { extractFailed: false } });
      },
    });
    show();
    await screen.findByText(/중 2MB 사용/);
    fireEvent.click(await screen.findByRole("button", { name: "포트폴리오 1" }));

    fillIn("  새 이력서 ");
    fireEvent.click(screen.getByRole("radio", { name: "기타" }));
    fireEvent.change(field(/메모/), { target: { value: "첫 버전" } });
    pick(file("새이력서.pdf"));
    submit();

    expect(await screen.findByRole("link", { name: /새 이력서/ })).toBeTruthy();
    expect(await screen.findByText(/중 5MB 사용/)).toBeTruthy();
    expect(dialog()).toBeNull();
    expect(button("전체 3").getAttribute("aria-pressed")).toBe("true");
    expect(screen.getAllByText("문서를 올렸어요").length).toBeGreaterThan(0);

    const { body } = posts(calls)[0] as (typeof calls)[number];
    expect([body.get("docType"), body.get("name"), body.get("memo")]).toEqual([
      "ETC",
      "새 이력서",
      "첫 버전",
    ]);
    expect((body.get("file") as File).name).toBe("새이력서.pdf");
  });

  it("올리는 동안에는 다시 보내지 않고 이름과 메모를 고칠 수 없다", async () => {
    const upload = holdUpload();
    const calls = server({ "POST /documents": upload.wait });
    show();
    fillIn();
    expect(button("취소")).toBeTruthy();
    submit();
    submit();
    await screen.findByText("닫아도 계속 올라가요");
    submit();

    expect(field(/문서 이름/).readOnly).toBe(true);
    expect(field(/메모/).readOnly).toBe(true);
    await waitFor(() => expect(posts(calls)).toHaveLength(1));

    await upload.answer(ok({ documentId: 9, version: { extractFailed: true } }));
    await waitFor(() => expect(dialog()).toBeNull());
    expect(posts(calls)).toHaveLength(1);
    expect(screen.getAllByText("문서를 올렸어요. 내용은 읽지 못했어요").length).toBeGreaterThan(0);
  });

  it.each<[string, () => void]>([
    ["닫기를 누르면", () => fireEvent.click(button("닫기"))],
    ["Esc를 누르면", () => fireEvent(dialog()!, new Event("cancel", { cancelable: true }))],
    [
      "창 밖을 누르면",
      () => {
        fireEvent.pointerDown(dialog()!);
        fireEvent.click(dialog()!);
      },
    ],
    ["뒤로 가면", () => fireEvent(window, new PopStateEvent("popstate"))],
  ])("올리는 중에 %s 닫히고, 그 뒤에도 결과를 알리고 새로 받는다", async (_, leave) => {
    const upload = holdUpload();
    const calls = server({ "POST /documents": upload.wait });
    show();
    await screen.findByRole("link", { name: /문서 1/ });
    fillIn();
    submit();
    await waitFor(() => expect(posts(calls)).toHaveLength(1));
    leave();
    expect(dialog()).toBeNull();

    const before = calls.length;
    await upload.answer(ok({ documentId: 9, version: { extractFailed: false } }));
    expect((await screen.findAllByText("문서를 올렸어요")).length).toBeGreaterThan(0);
    await waitFor(() => expect(refreshed(calls, before)).toEqual([1, 1]));
    expect(posts(calls)).toHaveLength(1);
  });

  it("닫은 뒤에 실패해도 알리고 새로 받는다", async () => {
    const upload = holdUpload();
    const calls = server({ "POST /documents": upload.wait });
    show();
    await screen.findByRole("link", { name: /문서 1/ });
    fillIn();
    submit();
    await waitFor(() => expect(posts(calls)).toHaveLength(1));
    fireEvent.click(button("닫기"));

    const before = calls.length;
    await upload.answer(fail(400, "UNSUPPORTED_FILE_TYPE", "지원하지 않는 형식이에요."));
    expect((await screen.findAllByText("지원하지 않는 형식이에요.")).length).toBeGreaterThan(0);
    await waitFor(() => expect(refreshed(calls, before)).toEqual([1, 1]));
  });

  it.each<[string, Answer]>([
    ["연결 끊김", () => Promise.reject(new TypeError("Failed to fetch"))],
    ["읽을 수 없는 답", () => new Response("<html>", { status: 201 })],
    ["502", () => new Response("", { status: 502 })],
    ["504", () => new Response("", { status: 504 })],
  ])("저장됐는지 모르는 실패(%s)는 목록을 확인하라고 한다", async (_, answer) => {
    server({ "POST /documents": answer });
    show();
    fillIn();
    submit();

    expect((await screen.findAllByText(MAY_BE_SAVED)).length).toBeGreaterThan(0);
  });

  it("서버가 거절한 실패는 그 까닭을 그대로 알린다", async () => {
    server({ "POST /documents": () => fail(500, "INTERNAL_ERROR", "서버에 문제가 생겼어요.") });
    show();
    fillIn();
    submit();

    expect((await screen.findAllByText("서버에 문제가 생겼어요.")).length).toBeGreaterThan(0);
    expect(screen.queryByText(MAY_BE_SAVED)).toBeNull();
  });

  it("토큰을 못 받아 보내지도 않았으면 올라갔을 수 있다고 하지 않는다", async () => {
    const calls = server({
      "POST /auth/token/refresh": () => Promise.reject(new TypeError("Failed to fetch")),
    });
    show();
    await screen.findByRole("link", { name: /문서 1/ });
    fillIn();
    // 곧 끝나는 토큰이라 보내기 전에 새로 받는다.
    const expiring = `h.${btoa(JSON.stringify({ sub: "1", iat: 1, exp: 2 }))}.s`;
    act(() => startSession({ accessToken: expiring, user: member }));
    submit();

    expect((await screen.findAllByText("서버에 연결할 수 없습니다.")).length).toBeGreaterThan(0);
    expect(posts(calls)).toHaveLength(0);
  });

  it("남은 용량보다 큰 파일은 고르자마자 막는다", async () => {
    server({
      "GET /documents/storage": () => ok({ usedBytes: 199 * MB, limitBytes: 200 * MB }),
    });
    show();
    await screen.findByText(/중 199MB 사용/);
    fillIn();
    const clear = vi.spyOn(field(/^파일/), "value", "set");
    pick(file("a.pdf", 2 * MB));

    expect(screen.getAllByText(/지울 문서를 골라 주세요/).length).toBeGreaterThan(0);
    expect(clear).toHaveBeenCalledWith("");
  });

  it.each([
    ["형식", file("메모.txt"), "PDF, Word, HTML, PowerPoint 파일만 올릴 수 있어요"],
    ["크기", file("a.pdf", 30 * MB + 1), "한 파일은 30MB까지 올릴 수 있어요"],
  ])("%s이 맞지 않으면 고르자마자 알리고 비운다", async (_, picked, message) => {
    const calls = server();
    show();
    fillIn();
    const clear = vi.spyOn(field(/^파일/), "value", "set");
    pick(picked);

    expect(screen.getAllByText(message).length).toBeGreaterThan(0);
    expect(clear).toHaveBeenCalledWith("");
    expect(posts(calls)).toHaveLength(0);
  });

  it("서버가 용량 한도로 거절하면 지울 문서를 고르라고 하고, 적은 값은 남긴다", async () => {
    server({ "POST /documents": () => fail(409, "STORAGE_LIMIT_EXCEEDED", "넘어요.") });
    show();
    fillIn();
    submit();

    expect((await screen.findAllByText(/지울 문서를 골라 주세요/)).length).toBeGreaterThan(0);
    expect(field(/문서 이름/).value).toBe("백엔드 이력서");
  });

  it("이름이 빈칸뿐이면 보내지 않는다", () => {
    const calls = server();
    show();
    fillIn("   ");
    submit();

    expect(screen.getAllByText("문서 이름을 입력해 주세요").length).toBeGreaterThan(0);
    expect(posts(calls)).toHaveLength(0);
  });

  it("올리는 사이에 회원이 바뀌면 앞사람의 결과를 알리지 않는다", async () => {
    let answer: (response: Response) => void = () => {};
    const calls = server({ "POST /documents": () => new Promise((done) => (answer = done)) });
    show();
    fillIn();
    submit();
    await waitFor(() => expect(posts(calls)).toHaveLength(1));
    act(() => startSession({ accessToken: "other", user: { ...member, id: 2 } }));
    await act(async () => answer(ok({ documentId: 9, version: { extractFailed: false } })));

    expect(dialog()).toBeNull();
    expect(screen.queryByText("문서를 올렸어요")).toBeNull();
  });
});

describe("첫 문서 안내", () => {
  const uploaded = (reviewStatus: string | null) =>
    ok({
      documentId: 9,
      version: { id: 90, versionNo: 1, extractFailed: false },
      autoBase: true,
      reviewStatus,
    });
  const review = (id: number | null, status: string) =>
    ok({
      id,
      documentVersionId: 90,
      method: "AI",
      status,
      jobCategories: [],
      careerYears: null,
      education: null,
      regions: [],
      skills: [{ id: 3, name: "Java", score: null }],
      talentTags: [],
      experiences: [],
    });

  /** 첫 이력서를 올린다. */
  async function uploadFirst(answers: Record<string, Answer>) {
    const calls = server({
      "POST /documents": () => uploaded("PROCESSING"),
      "GET /talent-tags": () => ok([]),
      ...answers,
    });
    show();
    await screen.findByRole("link", { name: /문서 1/ });
    fillIn();
    submit();
    await waitFor(() => expect(dialog()).toBeNull());
    return calls;
  }

  it("AI가 읽기 시작했다고 알리고, 다 읽으면 결과 확인으로 잇는다", async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true });
    let done = false;
    await uploadFirst({
      "GET /document-versions/90/review": () =>
        done ? review(77, "DONE") : review(null, "PROCESSING"),
    });
    expect(
      screen.getAllByText("문서를 올렸어요. AI가 이력서를 읽기 시작했어요").length,
    ).toBeGreaterThan(0);
    expect(await screen.findByText(/AI가 이력서를 읽고 있어요/)).toBeTruthy();
    expect(screen.queryByRole("button", { name: "결과 확인하기" })).toBeNull();

    done = true;
    await act(() => vi.advanceTimersByTimeAsync(2000));
    expect(
      await screen.findByText("이력서를 다 읽었어요. 결과를 확인하고 저장하면 베이스가 돼요."),
    ).toBeTruthy();
    fireEvent.click(button("결과 확인하기"));
    await screen.findByRole("heading", { name: "읽은 내용을 확인해 주세요" });
    expect(dialog()?.textContent).toContain("'백엔드 이력서 v1'에서 찾은");
  });

  it("검토가 시작되지 않았으면 시작됐다고 하지 않는다", async () => {
    const calls = await uploadFirst({ "POST /documents": () => uploaded(null) });

    expect(screen.getAllByText("문서를 올렸어요").length).toBeGreaterThan(0);
    expect(screen.queryByText(/AI가/)).toBeNull();
    expect(calls.some(({ key }) => key.includes("/review"))).toBe(false);
  });

  it.each<[string, Answer]>([
    ["실패하면", () => review(null, "FAILED")],
    ["서버가 도중에 멈추면", () => fail(404, "REVIEW_NOT_FOUND", "아직 검토하지 않았어요.")],
  ])("읽다가 %s 못 읽었다고 알리고 다시 정하게 한다", async (_, answer) => {
    await uploadFirst({ "GET /document-versions/90/review": answer });

    expect(await screen.findByText(/AI가 이력서를 읽지 못했어요/)).toBeTruthy();
    expect(screen.queryByText(/다 읽었어요/)).toBeNull();
    expect(button("베이스로 정하기")).toBeTruthy();
  });

  it("확인하고 저장해 베이스가 되면 안내를 거둔다", async () => {
    let base: object | null = null;
    await uploadFirst({
      "GET /document-versions/90/review": () => review(77, "DONE"),
      "PUT /document-reviews/77": () => review(77, "DONE"),
      "PUT /base-documents/RESUME": () => {
        base = { documentId: 9, versionNo: 1 };
        return ok({});
      },
      "GET /base-documents": () => ok({ RESUME: base, PORTFOLIO: null, COVER_LETTER: null }),
    });
    fireEvent.click(await screen.findByRole("button", { name: "결과 확인하기" }));
    await screen.findByRole("heading", { name: "읽은 내용을 확인해 주세요" });
    submit();

    await waitFor(() => expect(base).not.toBeNull());
    await waitFor(() => expect(screen.queryByText(/다 읽었어요/)).toBeNull());
  });
});

describe("파일 검사", () => {
  it("한도에 꼭 맞으면 받고, 1바이트라도 넘으면 막는다", () => {
    const storage = { usedBytes: 190 * MB, limitBytes: 200 * MB };
    expect(fileProblem(file("A.PDF", 30 * MB), undefined)).toBeNull();
    expect(fileProblem(file("a.docx", 10 * MB), storage)).toBeNull();
    expect(fileProblem(file("a.docx", 10 * MB + 1), storage)).toContain("지울 문서");
    expect(fileProblem(file("a.pdf", 0), storage)).toBe("빈 파일은 올릴 수 없어요");
    expect(fileProblem(file("pdf"), storage)).toContain("파일만");
  });

  it("크기를 읽기 쉽게 적는다", () => {
    expect([0, 1, 1024 * 1024 - 1, 2.71 * MB, 200 * MB].map(fileSize)).toEqual([
      "0KB",
      "1KB",
      "1MB",
      "2.7MB",
      "200MB",
    ]);
  });
});
