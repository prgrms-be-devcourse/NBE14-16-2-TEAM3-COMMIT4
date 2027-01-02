// @vitest-environment jsdom
import { onlineManager, useQuery } from "@tanstack/react-query";
import { act, cleanup, fireEvent, screen, waitFor } from "@testing-library/react";
import type { ReactNode } from "react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";

import { LoginPromptProvider } from "@/components/login-prompt";
import { ToastProvider } from "@/components/toast";
import type { SessionUser } from "@/lib/auth/session";
import { startSession } from "@/lib/auth/token";

import { fail, ok, renderPage } from "../../jobs/_lib/test-page";
import type { DocumentDetail, DocumentReview, DocumentVersion } from "../_lib/api";
import { DocumentLoader } from "./document-loader";

const replace = vi.fn();
vi.mock("next/navigation", () => ({
  useRouter: () => ({ push: () => {}, replace }),
  usePathname: () => "/documents/1",
}));

const member: SessionUser = {
  id: 1,
  email: "a@example.com",
  nickname: "회원",
  careerProfileFilled: true,
};

const version = (versionNo: number, over: Partial<DocumentVersion> = {}): DocumentVersion => ({
  id: versionNo * 10,
  versionNo,
  fileName: `이력서_v${versionNo}.pdf`,
  sizeBytes: 200 * 1024,
  uploadedAt: "2026-12-18T15:58:00+09:00",
  memo: null,
  isBase: false,
  extractFailed: false,
  attachedCount: 0,
  review: null,
  ...over,
});

const detail = (over: Partial<DocumentDetail> = {}): DocumentDetail => ({
  id: 1,
  docType: "RESUME",
  name: "백엔드 이력서",
  versions: [version(2, { isBase: true }), version(1)],
  attachedApplications: [],
  ...over,
});

const review = (over: Partial<DocumentReview> = {}): DocumentReview => ({
  id: 77,
  documentVersionId: 10,
  method: "AI",
  status: "DONE",
  jobCategories: [{ value: "BACKEND" }],
  careerYears: 2,
  education: "BACHELOR",
  regions: [{ id: 1, name: "서울" }],
  skills: [
    { id: 3, name: "Java", score: null },
    { id: 4, name: "TOEIC", score: 900 },
  ],
  talentTags: [{ id: 2, name: "협업" }],
  experiences: [{ id: 901, content: "결제 API 개발" }],
  ...over,
});

const BASES = {
  RESUME: { documentId: 1, versionNo: 2 },
  PORTFOLIO: null,
  COVER_LETTER: null,
};
const NO_BASES = { ...BASES, RESUME: null };

const LINES = [
  { type: "SAME", text: "같은 줄" },
  { type: "REMOVED", text: "빠진 줄" },
  { type: "ADDED", text: "더한 줄" },
];

type Answer = (body: unknown) => Response | Promise<Response>;

/** "GET /documents/1" 같은 이름마다 답을 바꿔 끼운다. 부른 요청을 모아 돌려준다. */
function server(answers: Record<string, Answer> = {}) {
  const calls: { key: string; query: string; body: unknown }[] = [];
  const defaults: Record<string, Answer> = {
    "GET /documents/1": () => ok(detail()),
    "GET /documents/storage": () => ok({ usedBytes: 0, limitBytes: 200 * 1024 * 1024 }),
    "GET /base-documents": () => ok(BASES),
    "GET /documents/1/compare": () => ok({ lines: LINES }),
    "GET /talent-tags": () =>
      ok([
        { id: 1, name: "주도성" },
        { id: 2, name: "협업" },
      ]),
    "GET /skills": () => ok([{ id: 8, name: "Spring Boot", maxScore: null }]),
    "POST /document-versions/10/reviews": () =>
      Response.json(
        { success: true, data: { documentVersionId: 10, status: "PROCESSING" } },
        { status: 202 },
      ),
    "GET /document-versions/10/review": () => ok(review()),
    "PUT /document-reviews/77": () => ok(review()),
    "PUT /base-documents/RESUME": () => ok(BASES),
    "POST /users/me/ai-consent": () => new Response(null, { status: 204 }),
  };
  vi.stubGlobal("fetch", async (input: string, init?: RequestInit) => {
    const url = new URL(input);
    const key = `${init?.method ?? "GET"} ${url.pathname.replace("/api/v1", "")}`;
    const body = typeof init?.body === "string" ? JSON.parse(init.body) : init?.body;
    calls.push({ key, query: decodeURIComponent(url.search), body });
    const answer = answers[key] ?? defaults[key];
    if (!answer) throw new Error(`답을 정하지 않은 요청: ${key}`);
    return answer(body);
  });
  return calls;
}

const show = (id = "1", beside: ReactNode = null) =>
  renderPage(
    <ToastProvider>
      <LoginPromptProvider>
        <DocumentLoader id={id} />
        {beside}
      </LoginPromptProvider>
    </ToastProvider>,
    member,
  );

const button = (name: RegExp | string) => screen.getByRole<HTMLButtonElement>("button", { name });
const press = async (name: RegExp | string) =>
  fireEvent.click(await screen.findByRole("button", { name }));
const dialog = () => document.querySelector<HTMLDialogElement>("dialog[open]");
const heading = (name: string) => screen.findByRole("heading", { name });
const toasted = async (text: string | RegExp) =>
  expect((await screen.findAllByText(text)).length).toBeGreaterThan(0);
const sent = (calls: { key: string }[], key: string) => calls.filter((call) => call.key === key);
const checked = (name: string) => screen.getByRole<HTMLInputElement>("checkbox", { name }).checked;

/** 직접 고르기 전에 알리는 글 */
const MANUAL_ONLY = "직접 고르면 이 버전은 AI로 읽지 않아요";
const PAUSED = "지금은 맞춤 분석과 AI 문서 읽기를 잠시 멈췄어요.";
/** `v1`을 베이스로 정하려고 누른다. */
const START = "POST /document-versions/10/reviews";
const REVIEW = "GET /document-versions/10/review";

beforeEach(() => {
  replace.mockClear();
  startSession({ accessToken: "token", user: member });
  HTMLElement.prototype.scrollIntoView = vi.fn();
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

describe("문서 상세", () => {
  it("머리말과 버전마다 크기, 시각, 메모, 표시를 보여 준다", async () => {
    server({
      "GET /documents/1": () =>
        ok(
          detail({
            versions: [
              version(2, { isBase: true, memo: "경험 추가" }),
              version(1, { extractFailed: true, attachedCount: 1 }),
            ],
          }),
        ),
    });
    show();

    await heading("백엔드 이력서");
    expect(screen.getByText("이력서 · 베이스 이력서 · 버전 2개")).toBeTruthy();
    const [latest, first] = [2, 1].map(
      (no) => screen.getByText(`이력서_v${no}.pdf`).closest(".list-row")!.textContent,
    );
    expect(latest).toBe("v2이력서_v2.pdf 200KB · 12.18 15:58경험 추가베이스비교삭제");
    expect(first).toBe(
      "v1이력서_v1.pdf 200KB · 12.18 15:58내용을 읽지 못한 파일지원에 붙임베이스로 정하기비교삭제",
    );
  });

  it("붙인 지원을 보여 주고 지원 상세로 잇는다. 없으면 없다고 한다", async () => {
    let attached: DocumentDetail["attachedApplications"] = [
      {
        applicationId: 12,
        companyName: "채움소프트",
        postingTitle: "백엔드 개발자",
        versionNo: 2,
        status: "APPLIED",
      },
    ];
    server({ "GET /documents/1": () => ok(detail({ attachedApplications: attached })) });
    show();
    const link = await screen.findByRole("link", { name: /채움소프트/ });
    expect(link.getAttribute("href")).toBe("/applications/12");
    expect(link.textContent).toBe("채움소프트 · 백엔드 개발자v2를 붙였어요지원 완료");

    cleanup();
    attached = [];
    show();
    expect(await screen.findByText("아직 붙인 곳이 없어요")).toBeTruthy();
  });

  it("기타 문서는 베이스로 정할 수 없다", async () => {
    server({ "GET /documents/1": () => ok(detail({ docType: "ETC", versions: [version(1)] })) });
    show();
    await heading("백엔드 이력서");

    expect(screen.queryByRole("button", { name: /베이스로 정하기/ })).toBeNull();
    expect(button("v1 비교").disabled).toBe(true);
    expect(screen.getByText("버전이 두 개 이상이면 비교할 수 있어요.")).toBeTruthy();
  });

  it.each([
    ["숫자가 아닌 주소", "abc", 0],
    ["없는 문서", "1", 1],
  ])("%s는 찾는 문서가 없다고 한다", async (_, id, count) => {
    const calls = server({ "GET /documents/1": () => fail(404, "NOT_FOUND", "없어요.") });
    show(id);

    expect(await screen.findByText("찾는 문서가 없어요")).toBeTruthy();
    expect(calls).toHaveLength(count);
  });

  it("못 읽으면 다시 시도하게 한다", async () => {
    let broken = true;
    server({
      "GET /documents/1": () =>
        broken ? fail(500, "INTERNAL_ERROR", "문제가 생겼어요.") : ok(detail()),
    });
    show();
    const retry = await screen.findByRole("button", { name: "다시 시도" });
    broken = false;
    fireEvent.click(retry);
    expect(await heading("백엔드 이력서")).toBeTruthy();
  });
});

describe("버전 비교", () => {
  const three = () => ok(detail({ versions: [version(5), version(3), version(1)] }));
  const compared = (calls: { key: string; query: string }[]) =>
    sent(calls, "GET /documents/1/compare").map((call) => (call as (typeof calls)[number]).query);
  const cells = () =>
    Array.from(document.querySelectorAll(".diff > div")).map((cell) => cell.textContent);

  it("처음에는 최신 두 버전의 바뀐 곳만, '전체 보기'를 누르면 같은 줄까지 나란히 보여 준다", async () => {
    const calls = server({ "GET /documents/1": three });
    show();
    const removed = await screen.findByText("빠진 줄");
    expect(cells()).toEqual(["v3", "v5", "빠짐 빠진 줄", "", "", "더함 더한 줄"]);
    expect(removed.className).toBe("is-removed");
    expect(screen.getByText("더한 줄").className).toBe("is-added");

    fireEvent.click(button("전체 보기"));
    expect(cells()).toEqual([
      "v3",
      "v5",
      "같은 줄",
      "같은 줄",
      "빠짐 빠진 줄",
      "",
      "",
      "더함 더한 줄",
    ]);
    expect(button("전체 보기").getAttribute("aria-pressed")).toBe("true");
    expect(compared(calls)).toEqual(["?from=30&to=50&mode=FULL"]);
  });

  it("버전 줄의 '비교'는 바로 앞 버전과, 가장 오래된 버전은 다음 버전과 견준다", async () => {
    const calls = server({ "GET /documents/1": three });
    show();
    await press("v3 비교");
    await waitFor(() => expect(compared(calls).at(-1)).toContain("from=10&to=30"));
    expect(document.activeElement?.textContent).toBe("버전 비교");
    fireEvent.change(screen.getByLabelText("새 버전"), { target: { value: "50" } });
    await waitFor(() => expect(compared(calls).at(-1)).toContain("from=10&to=50"));
    fireEvent.change(screen.getByLabelText("이전 버전"), { target: { value: "50" } });
    expect(screen.getByText("서로 다른 버전을 골라 주세요.")).toBeTruthy();
    fireEvent.click(button("v1 비교"));
    await screen.findByText("빠진 줄");
    expect(cells().slice(0, 2)).toEqual(["v1", "v3"]);
  });

  it("글자를 못 뽑은 버전은 서버를 부르지 않고 비교할 수 없다고 한다", async () => {
    const calls = server({
      "GET /documents/1": () =>
        ok(detail({ versions: [version(2), version(1, { extractFailed: true })] })),
    });
    show();
    expect(await screen.findByText("글자를 뽑지 못한 버전은 비교할 수 없어요.")).toBeTruthy();
    expect(compared(calls)).toHaveLength(0);
  });

  it("바뀐 곳이 없으면 없다고, 너무 길면 그 까닭을 알린다", async () => {
    server({ "GET /documents/1/compare": () => ok({ lines: [LINES[0]] }) });
    show();
    expect(await screen.findByText("바뀐 곳이 없어요.")).toBeTruthy();
    cleanup();

    server({
      "GET /documents/1/compare": () => fail(409, "COMPARE_TOO_LARGE", "너무 길어요."),
    });
    show();
    expect(await screen.findByText("너무 길어요.")).toBeTruthy();
    expect(screen.queryByRole("button", { name: "다시 시도" })).toBeNull();
  });
});

describe("새 버전 올리기", () => {
  it("그 문서에 올리고, 버전 기록을 새로 받는다", async () => {
    let uploaded = false;
    const calls = server({
      "GET /documents/1": () =>
        ok(detail(uploaded ? { versions: [version(3), version(2), version(1)] } : {})),
      "POST /documents/1/versions": () => {
        uploaded = true;
        return ok({ id: 30, versionNo: 3, fileName: "a.pdf", extractFailed: false });
      },
    });
    show();
    await press("새 버전 올리기");
    expect(dialog()?.textContent).toContain("'백엔드 이력서' 새 버전 올리기");
    expect(screen.queryByLabelText(/문서 이름/)).toBeNull();
    fireEvent.change(screen.getByLabelText(/메모/), { target: { value: "경험 추가" } });
    fireEvent.submit(dialog()!.querySelector("form")!);

    expect(await screen.findByText("이력서_v3.pdf")).toBeTruthy();
    await toasted("v3로 올렸어요");
    expect(dialog()).toBeNull();
    const [post] = sent(calls, "POST /documents/1/versions") as (typeof calls)[number][];
    expect((post.body as FormData).get("memo")).toBe("경험 추가");
    expect((post.body as FormData).has("file")).toBe(true);
  });

  it("답을 못 받으면 버전 기록을 확인하라고 한다", async () => {
    server({ "POST /documents/1/versions": () => new Response("", { status: 502 }) });
    show();
    await press("새 버전 올리기");
    fireEvent.submit(dialog()!.querySelector("form")!);
    await toasted(/올라갔을 수 있으니 버전 기록을 확인해 주세요/);
  });
});

describe("삭제", () => {
  it("버전을 지우면 상세를 새로 받고 이 화면에 남는다", async () => {
    let deleted = false;
    const calls = server({
      "GET /documents/1": () =>
        ok(detail(deleted ? { versions: [version(2, { isBase: true })] } : {})),
      "DELETE /documents/1/versions/10": () => {
        deleted = true;
        return new Response(null, { status: 204 });
      },
    });
    show();
    await press("v1 삭제");
    expect(dialog()?.textContent).toContain("v1을 지울까요?");
    expect(sent(calls, "DELETE /documents/1/versions/10")).toHaveLength(0);
    fireEvent.click(button("삭제"));

    await toasted("v1을 지웠어요");
    await waitFor(() => expect(screen.queryByText("이력서_v1.pdf")).toBeNull());
    expect(dialog()).toBeNull();
    expect(replace).not.toHaveBeenCalled();
  });

  it("마지막 버전을 지우면 문서도 없어지므로 목록으로 가고, 지운 상세는 다시 부르지 않는다", async () => {
    const calls = server({
      "GET /documents/1": () => ok(detail({ versions: [version(1)] })),
      "DELETE /documents/1/versions/10": () => new Response(null, { status: 204 }),
    });
    show();
    await press("v1 삭제");
    expect(dialog()?.textContent).toContain("문서도 함께 지워져요");
    fireEvent.click(button("삭제"));

    await waitFor(() => expect(replace).toHaveBeenCalledWith("/documents"));
    await waitFor(() => expect(sent(calls, "GET /documents/storage")).toHaveLength(2));
    expect(sent(calls, "GET /documents/1")).toHaveLength(1);
  });

  it("읽는 중인 문서를 지우면 그 상세를 더 부르지 않는다", async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true });
    const reading = version(1, { review: { id: null, status: "PROCESSING" } });
    let gone = false;
    server({
      "GET /documents/1": () =>
        gone ? fail(404, "NOT_FOUND", "없어요.") : ok(detail({ versions: [reading] })),
      "DELETE /documents/1": () => {
        gone = true;
        return ok({ clearedBaseType: null });
      },
    });
    show();
    await press("문서 삭제");
    fireEvent.click(button("삭제"));
    await waitFor(() => expect(replace).toHaveBeenCalledWith("/documents"));
    await act(() => vi.advanceTimersByTimeAsync(5000));
    expect(screen.queryByText("찾는 문서가 없어요")).toBeNull();
  });

  it("베이스 문서를 지우면 다시 정하라고 안내한다", async () => {
    server({ "DELETE /documents/1": () => ok({ clearedBaseType: "RESUME" }) });
    show();
    await press("문서 삭제");
    expect(dialog()?.textContent).toContain(
      "버전 2개가 모두 지워지고 되돌릴 수 없어요. 베이스 이력서도 비게 돼요.",
    );
    fireEvent.click(button("삭제"));

    await toasted("문서를 지웠어요. 베이스 이력서가 비었으니 다시 정해 주세요");
    expect(replace).toHaveBeenCalledWith("/documents");
  });

  it("지원에 붙인 문서와 버전, 베이스 버전은 묻지 않고 까닭을 알린다", async () => {
    server({
      "GET /documents/1": () =>
        ok(
          detail({
            versions: [version(2, { isBase: true }), version(1, { attachedCount: 1 })],
            attachedApplications: [
              {
                applicationId: 12,
                companyName: "채움소프트",
                postingTitle: "백엔드 개발자",
                versionNo: 1,
                status: "PREPARING",
              },
            ],
          }),
        ),
    });
    show();
    await press("v2 삭제");
    await toasted(/베이스 버전이라 지울 수 없어요/);
    await press("v1 삭제");
    await toasted(/지원에 붙인 버전이라 지울 수 없어요/);
    await press("문서 삭제");
    await toasted(/지원에 붙인 버전이 있어서 지울 수 없어요/);
    expect(dialog()).toBeNull();
  });

  it("서버가 거절하면 까닭을 알리고 새로 받는다", async () => {
    const calls = server({
      "DELETE /documents/1/versions/10": () => fail(409, "VERSION_ATTACHED", "붙인 버전이에요."),
    });
    show();
    await press("v1 삭제");
    fireEvent.click(button("삭제"));
    await toasted("붙인 버전이에요.");
    await waitFor(() => expect(sent(calls, "GET /documents/1")).toHaveLength(2));
    expect(replace).not.toHaveBeenCalled();
  });
});

describe("베이스로 정하기", () => {
  it("AI가 읽는 동안 기다리고, 고친 내용을 저장한 뒤 베이스로 정한다", async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true });
    let done = false;
    const calls = server({
      [REVIEW]: () => ok(done ? review() : review({ id: null, status: "PROCESSING", skills: [] })),
    });
    show();
    await press("v1 베이스로 정하기");
    expect(await screen.findByText("AI가 이력서를 읽고 있어요")).toBeTruthy();
    expect(sent(calls, START).map((call) => (call as (typeof calls)[number]).body)).toEqual([
      { method: "AI" },
    ]);

    done = true;
    await act(() => vi.advanceTimersByTimeAsync(2000));
    await heading("읽은 내용을 확인해 주세요");
    expect(sent(calls, "PUT /base-documents/RESUME")).toHaveLength(0);
    await screen.findByRole("checkbox", { name: "주도성" });
    expect([checked("Java"), checked("협업"), checked("주도성")]).toEqual([true, true, false]);

    // Java를 빼고, 찾아서 Spring Boot를 더하고, 꼬리표를 바꾼다.
    fireEvent.click(screen.getByRole("checkbox", { name: "Java" }));
    fireEvent.change(screen.getByLabelText("기술 검색"), { target: { value: "spr" } });
    await act(() => vi.advanceTimersByTimeAsync(400));
    fireEvent.click(await screen.findByRole("checkbox", { name: "Spring Boot" }));
    fireEvent.click(screen.getByRole("checkbox", { name: "협업" }));
    fireEvent.click(screen.getByRole("checkbox", { name: "주도성" }));
    fireEvent.submit(dialog()!.querySelector("form")!);
    fireEvent.submit(dialog()!.querySelector("form")!);

    await toasted("베이스 이력서를 정했어요. 추천을 다시 계산해요");
    expect(dialog()).toBeNull();
    const puts = calls.filter(({ key }) => key.startsWith("PUT"));
    expect(puts.map(({ key, body }) => [key, body])).toEqual([
      [
        "PUT /document-reviews/77",
        {
          jobCategories: ["BACKEND"],
          careerYears: 2,
          education: "BACHELOR",
          regionIds: [1],
          experiences: [{ id: 901, content: "결제 API 개발" }],
          skills: [
            { id: 4, score: 900 },
            { id: 8, score: null },
          ],
          talentTagIds: [1],
        },
      ],
      ["PUT /base-documents/RESUME", { documentVersionId: 10 }],
    ]);
    await waitFor(() => expect(sent(calls, "GET /base-documents").length).toBeGreaterThan(1));
  });

  it("이미 읽은 버전은 AI를 다시 부르지 않고 확인부터 한다", async () => {
    const calls = server({
      "GET /documents/1": () =>
        ok(detail({ versions: [version(2, { isBase: true }), readVersion()] })),
    });
    show();
    await press("v1 베이스로 정하기");
    await heading("읽은 내용을 확인해 주세요");
    expect(sent(calls, START)).toHaveLength(0);
  });

  it("같은 파일을 읽은 다른 버전이 있으면 그 버전의 결과로 정한다", async () => {
    const calls = server({
      [START]: () => ok(review({ documentVersionId: 40 })),
      [REVIEW]: () => fail(404, "REVIEW_NOT_FOUND", "없어요."),
      "GET /document-versions/40/review": () => ok(review({ documentVersionId: 40 })),
      "PUT /document-reviews/77": () => ok(review({ documentVersionId: 40 })),
    });
    show();
    await press("v1 베이스로 정하기");
    await heading("읽은 내용을 확인해 주세요");
    fireEvent.submit(dialog()!.querySelector("form")!);
    await waitFor(() =>
      expect(calls.find(({ key }) => key === "PUT /base-documents/RESUME")?.body).toEqual({
        documentVersionId: 40,
      }),
    );
  });

  it("AI 처리에 동의하지 않았으면 물어보고, 동의한 뒤에만 읽는다", async () => {
    let agreed = false;
    const calls = server({
      [START]: () =>
        agreed
          ? ok({ documentVersionId: 10, status: "PROCESSING" })
          : fail(409, "AI_CONSENT_REQUIRED", "동의해 주세요."),
      "POST /users/me/ai-consent": () => {
        agreed = true;
        return new Response(null, { status: 204 });
      },
    });
    show();
    await press("v1 베이스로 정하기");
    await heading("문서가 외부 AI 서비스에서 처리돼요");
    expect(dialog()!.textContent).toContain(MANUAL_ONLY);
    fireEvent.click(button("취소"));
    expect(dialog()).toBeNull();
    expect(agreed).toBe(false);

    await press("v1 베이스로 정하기");
    await press("동의하고 읽기");
    await heading("읽은 내용을 확인해 주세요");
    expect(sent(calls, "POST /users/me/ai-consent")).toHaveLength(1);
    expect(sent(calls, START)).toHaveLength(3);
  });

  it("AI 읽기를 멈춰 둔 서버면 안내 글을 보이고, 다시 읽기 없이 직접 골라 베이스를 정한다", async () => {
    const calls = server({
      [START]: (body) =>
        (body as { method: string }).method === "AI"
          ? fail(409, "AI_FEATURE_PAUSED", PAUSED)
          : ok(review({ id: 88, method: "MANUAL" })),
    });
    show();
    await press("v1 베이스로 정하기");
    await screen.findByText(PAUSED, { exact: false });
    expect(screen.queryByRole("button", { name: "다시 읽기" })).toBeNull();
    expect(dialog()!.textContent).toContain(MANUAL_ONLY);

    await press("직접 고르기");
    fireEvent.click(await screen.findByRole("checkbox", { name: "협업" }));
    fireEvent.submit(dialog()!.querySelector("form")!);
    await toasted(/베이스 이력서를 정했어요/);
    expect(calls.filter(({ key }) => key === START).at(-1)?.body).toMatchObject({
      method: "MANUAL",
    });
  });

  it.each(["DAILY_LIMIT_EXCEEDED", "DAILY_AI_CALL_LIMIT_EXCEEDED"])(
    "횟수를 다 썼으면(%s) 다시 읽기 없이 직접 고르게 한다",
    async (code) => {
      const calls = server({
        [START]: (body) =>
          (body as { method: string }).method === "AI"
            ? fail(429, code, "다 썼어요.")
            : ok(review({ id: 88, method: "MANUAL" })),
      });
      show();
      await press("v1 베이스로 정하기");
      await screen.findByText(/오늘 AI로 읽을 수 있는 횟수를 다 썼어요/);
      expect(screen.queryByRole("button", { name: "다시 읽기" })).toBeNull();
      expect(dialog()!.textContent).toContain(MANUAL_ONLY);

      await press("직접 고르기");
      fireEvent.click(await screen.findByRole("checkbox", { name: "협업" }));
      fireEvent.submit(dialog()!.querySelector("form")!);
      await toasted(/베이스 이력서를 정했어요/);
      expect(calls.filter(({ key }) => key === START).at(-1)?.body).toEqual({
        method: "MANUAL",
        jobCategories: [],
        careerYears: null,
        education: null,
        regionIds: [],
        experiences: [],
        skills: [],
        talentTagIds: [2],
      });
      expect(sent(calls, "PUT /base-documents/RESUME")).toHaveLength(1);
    },
  );

  it("읽지 못했으면 알리고 다시 읽게 한다", async () => {
    let failed = true;
    const calls = server({
      [REVIEW]: () => ok(failed ? review({ id: null, status: "FAILED" }) : review()),
    });
    show();
    await press("v1 베이스로 정하기");
    await heading("문서를 읽지 못했어요");
    expect(button("직접 고르기")).toBeTruthy();
    expect(dialog()!.textContent).toContain(MANUAL_ONLY);
    failed = false;
    fireEvent.click(button("다시 읽기"));
    await heading("읽은 내용을 확인해 주세요");
    expect(sent(calls, START)).toHaveLength(2);
  });

  it("다시 읽는 동안 지난 실패를 새 결과처럼 보여 주지 않는다", async () => {
    let hold = false;
    const calls = server({
      [REVIEW]: () =>
        hold ? new Promise(() => {}) : ok(review({ id: null, status: "FAILED", skills: [] })),
    });
    show();
    await press("v1 베이스로 정하기");
    await heading("문서를 읽지 못했어요");
    hold = true;
    const before = sent(calls, REVIEW).length;
    fireEvent.click(button("다시 읽기"));
    await waitFor(() => expect(sent(calls, REVIEW).length).toBeGreaterThan(before));
    expect(await heading("읽는 중")).toBeTruthy();
    expect(screen.queryByRole("heading", { name: "문서를 읽지 못했어요" })).toBeNull();
  });

  it("글자를 못 뽑은 파일은 AI를 부르지 않고 직접 고르게 한다", async () => {
    const calls = server({
      "GET /documents/1": () =>
        ok(detail({ versions: [version(2), version(1, { extractFailed: true })] })),
    });
    show();
    await press("v1 베이스로 정하기");
    expect(screen.getByText("이 파일은 내용을 읽지 못했어요. 직접 골라 주세요.")).toBeTruthy();
    expect(dialog()!.textContent).not.toContain(MANUAL_ONLY);
    expect(sent(calls, START)).toHaveLength(0);
  });

  it("이미 읽고 있으면 그것을 기다린다", async () => {
    server({
      [START]: () => fail(409, "REVIEW_IN_PROGRESS", "이미 읽고 있어요."),
    });
    show();
    await press("v1 베이스로 정하기");
    expect(await heading("읽은 내용을 확인해 주세요")).toBeTruthy();
  });

  it("직접 고른 것이 이미 저장돼 있으면 불러와서 확인받는다", async () => {
    let saved = false;
    server({
      [START]: () => {
        saved = true;
        return fail(409, "REVIEW_ALREADY_EXISTS", "이미 있어요.");
      },
      "GET /documents/1": () =>
        ok(detail({ versions: [version(2), version(1, { extractFailed: true })] })),
      [REVIEW]: () => (saved ? ok(review({ method: "MANUAL" })) : fail(404, "NOT_FOUND", "")),
    });
    show();
    await press("v1 베이스로 정하기");
    fireEvent.submit(dialog()!.querySelector("form")!);
    await heading("읽은 내용을 확인해 주세요");
    expect(checked("Java")).toBe(true);
  });

  it("베이스로 정하지 못하면 창을 두고 알리고, 새로 받는다", async () => {
    const calls = server({
      "GET /documents/1": () => ok(detail({ versions: [version(2), readVersion()] })),
      "PUT /base-documents/RESUME": () => fail(500, "INTERNAL_ERROR", "문제가 생겼어요."),
    });
    show();
    await press("v1 베이스로 정하기");
    await heading("읽은 내용을 확인해 주세요");
    const before = sent(calls, "GET /documents/1").length;
    fireEvent.submit(dialog()!.querySelector("form")!);
    await toasted("내용은 저장했어요. 베이스로 정하지 못했으니 다시 눌러 주세요");
    expect(dialog()).toBeTruthy();
    expect(screen.queryByText(/정했어요/)).toBeNull();
    await waitFor(() => expect(sent(calls, "GET /documents/1").length).toBeGreaterThan(before));
  });

  it("직접 고른 것이 저장된 뒤 베이스 지정만 실패하면, 다시 누를 때 고친 것으로 베이스까지 정한다", async () => {
    let broken = true;
    let saved = false;
    const calls = server({
      "GET /documents/1": () =>
        ok(detail({ versions: [version(2), version(1, { extractFailed: true })] })),
      [START]: () => {
        if (saved) return fail(409, "REVIEW_ALREADY_EXISTS", "이미 있어요.");
        saved = true;
        return ok(review({ id: 88, method: "MANUAL", skills: [], talentTags: [] }));
      },
      "PUT /document-reviews/88": () => ok(review({ id: 88, method: "MANUAL" })),
      "PUT /base-documents/RESUME": () =>
        broken ? fail(500, "INTERNAL_ERROR", "문제가 생겼어요.") : ok(BASES),
    });
    show();
    await press("v1 베이스로 정하기");
    fireEvent.click(await screen.findByRole("checkbox", { name: "협업" }));
    fireEvent.submit(dialog()!.querySelector("form")!);
    await toasted(/내용은 저장했어요/);

    broken = false;
    fireEvent.click(screen.getByRole("checkbox", { name: "주도성" }));
    fireEvent.submit(dialog()!.querySelector("form")!);
    await toasted(/베이스 이력서를 정했어요/);
    expect(sent(calls, START)).toHaveLength(1);
    expect(calls.find(({ key }) => key === "PUT /document-reviews/88")?.body).toMatchObject({
      talentTagIds: [2, 1],
    });
    expect(sent(calls, "PUT /base-documents/RESUME")).toHaveLength(2);
  });

  it("저장하는 동안에는 창을 닫을 수 없다", async () => {
    const calls = server({
      "GET /documents/1": () => ok(detail({ versions: [version(2), readVersion()] })),
      "PUT /document-reviews/77": () => new Promise(() => {}),
    });
    show();
    await press("v1 베이스로 정하기");
    await heading("읽은 내용을 확인해 주세요");
    fireEvent.submit(dialog()!.querySelector("form")!);
    await waitFor(() => expect(sent(calls, "PUT /document-reviews/77")).toHaveLength(1));
    fireEvent(dialog()!, new Event("cancel", { cancelable: true }));
    expect(dialog()).toBeTruthy();
  });

  it("베이스가 바뀌면 공고 추천을 새로 받는다", async () => {
    const recommended = vi.fn(async () => 1);
    function Postings() {
      useQuery({ queryKey: ["postings", "list"], queryFn: recommended });
      return null;
    }
    server({ "GET /documents/1": () => ok(detail({ versions: [version(2), readVersion()] })) });
    show("1", <Postings />);
    await press("v1 베이스로 정하기");
    await heading("읽은 내용을 확인해 주세요");
    expect(recommended).toHaveBeenCalledTimes(1);
    fireEvent.submit(dialog()!.querySelector("form")!);
    await waitFor(() => expect(recommended).toHaveBeenCalledTimes(2));
  });

  it("고치는 중에 다시 연결돼 결과를 못 받아도 고친 것이 남는다", async () => {
    let broken = false;
    const calls = server({
      // 베이스가 비어 있어 안내도 같은 결과를 지켜본다.
      "GET /documents/1": () => ok(detail({ versions: [readVersion()] })),
      "GET /base-documents": () => ok(NO_BASES),
      [REVIEW]: () => (broken ? fail(500, "INTERNAL_ERROR", "문제가 생겼어요.") : ok(review())),
    });
    show();
    await press("결과 확인하기");
    await heading("읽은 내용을 확인해 주세요");
    fireEvent.click(screen.getByRole("checkbox", { name: "Java" }));

    broken = true;
    const before = sent(calls, REVIEW).length;
    act(() => {
      onlineManager.setOnline(false);
      onlineManager.setOnline(true);
    });
    await waitFor(() => expect(sent(calls, REVIEW).length).toBeGreaterThanOrEqual(before + 3));
    await screen.findByText("이력서를 다 읽었는지 확인하지 못했어요.");
    expect(checked("Java")).toBe(false);

    broken = false;
    fireEvent.click(button("다시 확인"));
    await screen.findByText(/다 읽었어요/);
    expect(checked("Java")).toBe(false);
  });

  it("서버가 시작했다고 답하기 전에는 읽고 있다고 하지 않는다", async () => {
    let answer: (response: Response) => void = () => {};
    const calls = server({ [START]: () => new Promise((resolve) => (answer = resolve)) });
    show();
    await press("v1 베이스로 정하기");
    await waitFor(() => expect(sent(calls, START)).toHaveLength(1));
    expect(dialog()?.textContent).toContain("이력서를 읽을 준비를 하고 있어요");
    expect(button("닫기")).toBeTruthy();
    expect(dialog()?.textContent).not.toMatch(/읽고 있어요|계속 읽어요/);
    await act(async () => answer(ok({ documentVersionId: 10, status: "PROCESSING" })));
    await heading("읽은 내용을 확인해 주세요");
  });

  it.each([
    [409, "AI_CONSENT_REQUIRED", "AI 처리에 동의하지 않아서 이력서를 읽지 않았어요"],
    [429, "DAILY_LIMIT_EXCEEDED", "오늘 AI로 읽을 수 있는 횟수를 다 썼어요"],
    [500, "INTERNAL_ERROR", "이력서를 읽지 못했어요. 문제가 생겼어요."],
    [409, "AI_FEATURE_PAUSED", "문제가 생겼어요."],
  ])("창을 닫은 뒤 시작하지 못했다는 답(%s %s)이 오면 알린다", async (status, code, message) => {
    let answer: (response: Response) => void = () => {};
    const calls = server({ [START]: () => new Promise((resolve) => (answer = resolve)) });
    show();
    await press("v1 베이스로 정하기");
    await waitFor(() => expect(sent(calls, START)).toHaveLength(1));
    fireEvent(dialog()!, new Event("cancel", { cancelable: true }));
    expect(dialog()).toBeNull();
    await act(async () => answer(fail(status, code, "문제가 생겼어요.")));
    await toasted(message);
    expect(dialog()).toBeNull();
  });

  it("상태를 계속 못 읽으면 묻기를 멈추고, 버튼을 눌러야 다시 묻는다", async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true });
    let broken = true;
    const calls = server({
      [REVIEW]: () => (broken ? fail(500, "INTERNAL_ERROR", "문제가 생겼어요.") : ok(review())),
    });
    show();
    await press("v1 베이스로 정하기");
    const retry = await screen.findByRole("button", { name: "다시 시도" });
    expect(button("닫기")).toBeTruthy();
    const before = sent(calls, REVIEW).length;
    await act(() => vi.advanceTimersByTimeAsync(10_000));
    expect(sent(calls, REVIEW)).toHaveLength(before);
    expect(retry.isConnected).toBe(true);
    broken = false;
    fireEvent.click(retry);
    await heading("읽은 내용을 확인해 주세요");
  });

  it("새 검색의 답을 기다리는 동안 앞 검색처럼 없다고 하지 않는다", async () => {
    let hold = false;
    const calls = server({
      "GET /documents/1": () => ok(detail({ versions: [version(2), readVersion()] })),
      "GET /skills": () => (hold ? new Promise(() => {}) : ok([])),
    });
    show();
    await press("v1 베이스로 정하기");
    await heading("읽은 내용을 확인해 주세요");
    fireEvent.change(screen.getByLabelText("기술 검색"), { target: { value: "zz" } });
    await screen.findByText("찾는 기술이 없어요");
    hold = true;
    fireEvent.change(screen.getByLabelText("기술 검색"), { target: { value: "spr" } });
    expect(screen.queryByText("찾는 기술이 없어요")).toBeNull();
    await waitFor(() => expect(sent(calls, "GET /skills")).toHaveLength(2));
    expect(screen.queryByText("찾는 기술이 없어요")).toBeNull();
  });

  it("닫은 뒤에 온 답으로 창을 다시 열지 않고, 버전 줄에 '읽는 중'을 보여 준다", async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true });
    let status: "PROCESSING" | "DONE" | null = null;
    let answer: (response: Response) => void = () => {};
    const calls = server({
      "GET /documents/1": () =>
        ok(
          detail({
            versions: [
              version(2, { isBase: true }),
              version(1, { review: status && { id: status === "DONE" ? 77 : null, status } }),
            ],
          }),
        ),
      [START]: () => new Promise((resolve) => (answer = resolve)),
    });
    show();
    await press("v1 베이스로 정하기");
    fireEvent(dialog()!, new Event("cancel", { cancelable: true }));
    expect(dialog()).toBeNull();

    await waitFor(() => expect(sent(calls, START)).toHaveLength(1));
    status = "PROCESSING";
    await act(async () => answer(ok({ documentVersionId: 10, status })));
    expect(await screen.findByText("읽는 중")).toBeTruthy();
    expect(dialog()).toBeNull();
    status = "DONE";
    await act(() => vi.advanceTimersByTimeAsync(2000));
    await waitFor(() => expect(screen.queryByText("읽는 중")).toBeNull());
  });

  it("뒤로 가면 창을 닫는다", async () => {
    server();
    show();
    await press("v1 베이스로 정하기");
    fireEvent(window, new PopStateEvent("popstate"));
    expect(dialog()).toBeNull();
  });

  it("저장하는 사이에 회원이 바뀌면 새 회원으로 베이스를 바꾸지 않는다", async () => {
    let answer: (response: Response) => void = () => {};
    const calls = server({
      "GET /documents/1": () => ok(detail({ versions: [version(2), readVersion()] })),
      "PUT /document-reviews/77": () => new Promise((resolve) => (answer = resolve)),
    });
    show();
    await press("v1 베이스로 정하기");
    await heading("읽은 내용을 확인해 주세요");
    fireEvent.submit(dialog()!.querySelector("form")!);
    await waitFor(() => expect(sent(calls, "PUT /document-reviews/77")).toHaveLength(1));
    startSession({ accessToken: "other", user: { ...member, id: 2 } });
    await act(async () => answer(ok(review())));
    expect(sent(calls, "PUT /base-documents/RESUME")).toHaveLength(0);
    expect(screen.queryByText(/정했어요/)).toBeNull();
  });

  it("베이스가 비어 있는데 읽은 버전이 있으면 확인으로 잇는다", async () => {
    const versions = [readVersion()];
    let bases: object = NO_BASES;
    server({
      "GET /documents/1": () => ok(detail({ versions })),
      "GET /base-documents": () => ok(bases),
    });
    show();
    await press("결과 확인하기");
    await heading("읽은 내용을 확인해 주세요");
    bases = BASES;
    fireEvent.submit(dialog()!.querySelector("form")!);
    await waitFor(() => expect(screen.queryByText(/다 읽었어요/)).toBeNull());
  });

  it.each([
    ["다 읽은", { id: 77, status: "DONE" }, /다 읽었어요/],
    ["읽지 못한", { id: null, status: "FAILED" }, /읽지 못했어요/],
  ] as const)("%s 문서의 안내는 결과를 받기 전에도 상태에 맞게 말한다", async (_, state, text) => {
    server({
      "GET /documents/1": () => ok(detail({ versions: [version(1, { review: state })] })),
      "GET /base-documents": () => ok(NO_BASES),
      [REVIEW]: () => new Promise(() => {}),
    });
    show();
    expect(await screen.findByText(text)).toBeTruthy();
    expect(screen.queryByText(/읽고 있어요/)).toBeNull();
  });

  it("못 읽은 문서를 다시 읽기 시작하면, 창을 닫아도 안내가 따라 바뀐다", async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true });
    let state: DocumentReview = review({ id: null, status: "FAILED" });
    let answer: (response: Response) => void = () => {};
    const calls = server({
      "GET /documents/1": () =>
        ok(detail({ versions: [version(1, { review: { id: state.id, status: state.status } })] })),
      "GET /base-documents": () => ok(NO_BASES),
      [REVIEW]: () => ok(state),
      [START]: () => new Promise((resolve) => (answer = resolve)),
    });
    show();
    await press("베이스로 정하기");
    await waitFor(() => expect(sent(calls, START)).toHaveLength(1));
    fireEvent(dialog()!, new Event("cancel", { cancelable: true }));
    state = review({ id: null, status: "PROCESSING" });
    await act(async () => answer(ok({ documentVersionId: 10, status: "PROCESSING" })));
    await screen.findByText(/AI가 이력서를 읽고 있어요/);

    state = review();
    await act(() => vi.advanceTimersByTimeAsync(2000));
    await screen.findByText(/다 읽었어요/);
  });
});

/** 저장된 결과가 있는 v1 */
function readVersion() {
  return version(1, { review: { id: 77, status: "DONE" } });
}
