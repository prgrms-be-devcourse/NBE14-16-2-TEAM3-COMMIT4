// @vitest-environment jsdom
import { QueryClient } from "@tanstack/react-query";
import { act, cleanup, fireEvent, screen, waitFor } from "@testing-library/react";
import { useLayoutEffect } from "react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";

import { LoginPromptProvider } from "@/components/login-prompt";
import { ToastProvider } from "@/components/toast";
import { type SessionUser, useSession } from "@/lib/auth/session";
import { endSession, onSessionChange, startSession } from "@/lib/auth/token";

import { posting } from "../_lib/fixture";
import { fail, ok, renderPage } from "../_lib/test-page";
import { ImportPosting } from "./import-posting";
import { JobList } from "./job-list";

const router = vi.hoisted(() => ({ pushed: [] as string[] }));

vi.mock("next/navigation", () => ({
  useRouter: () => ({ push: (href: string) => router.pushed.push(href), replace: () => {} }),
  usePathname: () => "/jobs",
  useSearchParams: () => new URLSearchParams(),
}));

const member: SessionUser = {
  id: 1,
  email: "a@example.com",
  nickname: "회원",
  careerProfileFilled: true,
};

const URL_TEXT = "https://careers.example.com/jobs/1/";

const read = (over: object = {}) =>
  ok({
    url: "https://careers.example.com/jobs/1",
    companyName: "채움소프트",
    title: "백엔드 개발자",
    deadline: "2027-01-15",
    existingPostingId: null,
    ...over,
  });

const added = (over: object = {}) =>
  ok({ postingId: 301, applicationId: 45, created: true, reused: false, ...over });

type Call = { path: string; body: unknown; signal: AbortSignal | null | undefined };

/** 부른 경로와 본문을 모은다. 응답을 나중에 주려면 Promise 를 돌려준다. */
function server(respond: (path: string) => Response | Promise<Response>) {
  const calls: Call[] = [];
  vi.stubGlobal("fetch", async (input: string, init?: RequestInit) => {
    const path = new URL(input).pathname.replace("/api/v1/postings/", "");
    calls.push({ path, body: JSON.parse(String(init?.body)), signal: init?.signal });
    return respond(path);
  });
  return calls;
}

const answers = (preview: () => Response, add: () => Response = added) =>
  server((path) => (path === "import/preview" ? preview() : add()));

/** 부를 때까지 답하지 않는 응답 */
function later() {
  let answer: (response: Response) => void = () => {};
  const response = new Promise<Response>((resolve) => (answer = resolve));
  return { response, answer: (value: Response) => act(async () => answer(value)) };
}

const other: SessionUser = { ...member, id: 2, email: "b@example.com" };

const login = (user: SessionUser) => startSession({ accessToken: `token-${user.id}`, user });

/** `SessionKeeper` 처럼 로그인한 회원이 바뀌면 화면에 알린다. 새로고침 되살리기는 하지 않는다. */
function SessionWire() {
  const { setUser } = useSession();
  useLayoutEffect(() => onSessionChange(setUser), [setUser]);
  return null;
}

function show(user: SessionUser | null = member) {
  if (!user) endSession();
  return renderPage(
    <ToastProvider>
      <SessionWire />
      <LoginPromptProvider>
        <ImportPosting />
      </LoginPromptProvider>
    </ToastProvider>,
    user,
  );
}

const button = (name: RegExp | string) => screen.getByRole<HTMLButtonElement>("button", { name });
const field = (name: RegExp) => screen.getByLabelText<HTMLInputElement>(name);
const dialog = () => document.querySelector<HTMLDialogElement>("dialog[open]");
const type = (name: RegExp, value: string) => fireEvent.change(field(name), { target: { value } });
const submit = () => fireEvent.submit(dialog()!.querySelector("form")!);
const toasted = (text: RegExp) => screen.findAllByText(text);

function openWindow() {
  fireEvent.click(button(/공고 가져오기/));
}

/** 주소를 넣고 가져오기를 누른다 */
function fetchPosting(url = URL_TEXT) {
  openWindow();
  type(/공고 주소/, url);
  submit();
}

async function confirmStep() {
  await screen.findByRole("heading", { name: "읽어 온 내용을 확인해 주세요" });
}

beforeEach(() => {
  login(member);
  router.pushed = [];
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
  vi.restoreAllMocks();
});

describe("공고 가져오기: 열기와 닫기", () => {
  it("로그인 전에 누르면 로그인 안내를 띄우고 서버를 부르지 않는다", () => {
    const calls = answers(read);
    show(null);
    openWindow();

    expect(screen.getByRole("heading", { name: "로그인이 필요한 기능이에요" })).toBeTruthy();
    expect(screen.queryByLabelText(/공고 주소/)).toBeNull();
    expect(calls).toHaveLength(0);
  });

  it("취소를 누르면 닫히고 다시 열면 빈 창이다", () => {
    show();
    openWindow();
    type(/공고 주소/, URL_TEXT);
    fireEvent.click(button("취소"));
    expect(dialog()).toBeNull();

    openWindow();
    expect(field(/공고 주소/).value).toBe("");
  });

  it("창 밖을 누르면 닫힌다", () => {
    show();
    openWindow();
    fireEvent.pointerDown(dialog()!);
    fireEvent.click(dialog()!);
    expect(dialog()).toBeNull();
  });

  it("뒤로 가면 닫힌다", () => {
    show();
    openWindow();
    fireEvent(window, new PopStateEvent("popstate"));
    expect(dialog()).toBeNull();
  });
});

describe("공고 가져오기: 읽고 추가하기", () => {
  it("읽어 온 값을 고쳐 추가하면 고친 값을 보내고 상세로 간다", async () => {
    const calls = answers(read);
    show();
    fetchPosting(`  ${URL_TEXT}  `);
    await confirmStep();
    expect(field(/회사/).value).toBe("채움소프트");
    expect(field(/공고 제목/).value).toBe("백엔드 개발자");
    expect(field(/마감일/).value).toBe("2027-01-15");

    type(/공고 제목/, " 서버 개발자 ");
    submit();
    await waitFor(() => expect(router.pushed).toEqual(["/jobs/301"]));

    expect(calls.map(({ path, body }) => ({ path, body }))).toEqual([
      { path: "import/preview", body: { url: URL_TEXT } },
      {
        path: "import",
        body: {
          url: URL_TEXT,
          companyName: "채움소프트",
          title: "서버 개발자",
          deadline: "2027-01-15",
        },
      },
    ]);
    expect(dialog()).toBeNull();
    await toasted(/공고를 가져와서 담았어요. '준비 중'에 들어갔어요/);
  });

  it("비어 온 회사와 마감일은 채울 수 있고, 빈 칸으로 먼저 간다", async () => {
    const calls = answers(() => read({ companyName: null, deadline: null }));
    show();
    fetchPosting();
    await confirmStep();
    expect(field(/회사/).value).toBe("");
    expect(document.activeElement).toBe(field(/회사/));

    type(/회사/, "새로운회사");
    type(/마감일/, "2027-02-01");
    submit();
    await waitFor(() => expect(calls).toHaveLength(2));
    expect(calls[1].body).toMatchObject({ companyName: "새로운회사", deadline: "2027-02-01" });
  });

  it("마감일을 비우면 null 로 보낸다", async () => {
    const calls = answers(read);
    show();
    fetchPosting();
    await confirmStep();
    type(/마감일/, "");
    submit();
    await waitFor(() => expect(calls).toHaveLength(2));
    expect(calls[1].body).toMatchObject({ deadline: null });
  });

  it("회사나 제목이 빈칸뿐이면 보내지 않고 알린다", async () => {
    const calls = answers(() => read({ companyName: null }));
    show();
    fetchPosting();
    await confirmStep();
    type(/회사/, "   ");
    submit();
    await toasted(/회사를 입력해 주세요/);

    type(/회사/, "새로운회사");
    type(/공고 제목/, " ");
    submit();
    await toasted(/공고 제목을 입력해 주세요/);
    expect(calls).toHaveLength(1);
  });

  it("이미 있는 공고는 확인 창 없이 담는다", async () => {
    const hold = later();
    const calls = server((path) =>
      path === "import/preview" ? read({ existingPostingId: 301 }) : hold.response,
    );
    show();
    fetchPosting();
    await screen.findByText(/이미 있는 공고예요. 담을게요/, { selector: "p" });
    expect(calls[1]).toMatchObject({ path: "import", body: { url: URL_TEXT } });

    await hold.answer(added({ created: false }));
    await waitFor(() => expect(router.pushed).toEqual(["/jobs/301"]));
    await toasted(/이미 있는 공고라서 그 공고를 담았어요/);
  });
});

describe("공고 가져오기: 기다리기", () => {
  it("읽는 동안 기다리는 표시를 보이고, 두 번 눌러도 한 번만 보낸다", async () => {
    const hold = later();
    const calls = server(() => hold.response);
    show();
    openWindow();
    type(/공고 주소/, URL_TEXT);
    act(() => {
      submit();
      submit();
    });

    await screen.findByText(/공고를 읽고 있어요/);
    expect(button("가져오기").getAttribute("aria-disabled")).toBe("true");
    submit();
    expect(calls).toHaveLength(1);
    await hold.answer(read());
    await confirmStep();
  });

  it.each([null, 301])(
    "읽는 중에 닫으면 요청을 끊고, 늦은 응답은 창을 열거나 담지 않는다 (있는 공고 %s)",
    async (existingPostingId) => {
      const hold = later();
      const calls = server(() => hold.response);
      show();
      fetchPosting();
      await waitFor(() => expect(calls).toHaveLength(1));
      fireEvent.click(button("취소"));
      expect(calls[0].signal?.aborted).toBe(true);

      await hold.answer(read({ existingPostingId }));
      expect(dialog()).toBeNull();
      expect(calls).toHaveLength(1);
    },
  );

  it("확인 칸이 막 나왔을 때 누른 것은 담지 않고, 잠깐 뒤에 누르면 담는다", async () => {
    let now = 1_000_000;
    vi.spyOn(Date, "now").mockImplementation(() => now);
    const calls = answers(read);
    show();
    fetchPosting();
    await confirmStep();

    // 화면을 누른 클릭은 detail 이 1 이상이다.
    now += 499;
    await act(async () => void fireEvent.click(button("추가"), { detail: 1 }));
    expect(calls.map((call) => call.path)).toEqual(["import/preview"]);

    now += 1;
    await act(async () => void fireEvent.click(button("추가"), { detail: 1 }));
    expect(calls.map((call) => call.path)).toEqual(["import/preview", "import"]);
  });

  it("확인 칸이 막 나왔어도 키보드로 누르면 담는다", async () => {
    vi.spyOn(Date, "now").mockReturnValue(1_000_000);
    const calls = answers(read);
    show();
    fetchPosting();
    await confirmStep();

    // Enter 와 Space 로 누른 클릭은 detail 이 0 이다.
    await act(async () => void fireEvent.click(button("추가"), { detail: 0 }));
    expect(calls.map((call) => call.path)).toEqual(["import/preview", "import"]);
  });

  it("추가를 두 번 눌러도 한 번만 보내고, 닫아도 계속 추가된다고 알린다", async () => {
    const hold = later();
    const calls = server((path) => (path === "import/preview" ? read() : hold.response));
    show();
    fetchPosting();
    await confirmStep();
    act(() => {
      submit();
      submit();
    });
    await screen.findByText("닫아도 계속 추가돼요");
    expect(screen.getByText("공고를 추가하고 있어요")).toBeTruthy();
    expect(document.querySelector("dialog[open] .spinner")).not.toBeNull();
    await waitFor(() => expect(calls).toHaveLength(2));
    await hold.answer(added());
    await waitFor(() => expect(dialog()).toBeNull());
    expect(calls).toHaveLength(2);
  });

  it.each([
    ["취소", () => fireEvent.click(button("취소"))],
    [
      "창 밖",
      () => {
        fireEvent.pointerDown(dialog()!);
        fireEvent.click(dialog()!);
      },
    ],
    ["뒤로 가기", () => fireEvent(window, new PopStateEvent("popstate"))],
  ])(
    "추가 중에 %s로 닫으면 요청은 두고, 성공하면 목록만 새로 부르고 창과 화면은 그대로다",
    async (_name, close) => {
      const hold = later();
      const calls = server((path) => (path === "import/preview" ? read() : hold.response));
      const invalidate = vi.spyOn(QueryClient.prototype, "invalidateQueries");
      show();
      fetchPosting();
      await confirmStep();
      submit();
      await waitFor(() => expect(calls).toHaveLength(2));
      close();
      expect(dialog()).toBeNull();
      expect(calls[1].signal?.aborted).toBeFalsy();

      await hold.answer(added());
      await toasted(/공고를 가져와서 담았어요/);
      expect(invalidate).toHaveBeenCalledWith({ queryKey: ["postings"] });
      expect(router.pushed).toEqual([]);
      expect(dialog()).toBeNull();
    },
  );

  it("추가 중에 닫은 뒤 실패하면 알림 글로 알린다", async () => {
    const hold = later();
    const calls = server((path) => (path === "import/preview" ? read() : hold.response));
    show();
    fetchPosting();
    await confirmStep();
    submit();
    await waitFor(() => expect(calls).toHaveLength(2));
    fireEvent.click(button("취소"));

    await hold.answer(fail(422, "POSTING_UNREADABLE", "이 주소는 읽지 못했어요."));
    await toasted(/이 주소는 읽지 못했어요/);
    expect(dialog()).toBeNull();
  });
});

describe("공고 가져오기: 회원이 바뀜", () => {
  const changes = [
    ["다른 회원이 로그인하면", () => login(other)],
    ["로그인이 풀리면", () => endSession()],
  ] as const;

  it.each(changes)("%s 창을 닫고 읽기를 끊고, 늦은 응답으로 담지 않는다", async (_name, change) => {
    const hold = later();
    const calls = server(() => hold.response);
    show();
    fetchPosting();
    await waitFor(() => expect(calls).toHaveLength(1));
    act(change);
    expect(dialog()).toBeNull();
    expect(calls[0].signal?.aborted).toBe(true);

    await hold.answer(read({ existingPostingId: 301 }));
    expect(calls).toHaveLength(1);
  });

  it("확인 단계에서 다른 회원이 로그인하면 창이 닫히고 다시 로그인해도 열리지 않는다", async () => {
    const calls = answers(read);
    show();
    fetchPosting();
    await confirmStep();
    act(() => login(other));
    expect(dialog()).toBeNull();
    act(() => login(member));
    expect(dialog()).toBeNull();
    expect(calls).toHaveLength(1);
  });

  it("화면이 새 회원을 그리기 전에 읽기 응답이 와도 그 회원으로 담지 않는다", async () => {
    const hold = later();
    const calls = server(() => hold.response);
    show();
    fetchPosting();
    await waitFor(() => expect(calls).toHaveLength(1));
    await act(async () => {
      login(other);
      await hold.answer(read({ existingPostingId: 301 }));
    });
    expect(calls).toHaveLength(1);
  });

  it.each([
    ["성공", () => added()],
    ["실패", () => fail(422, "POSTING_UNREADABLE", "이 주소는 읽지 못했어요.")],
  ])("추가 중에 회원이 바뀌면 %s 결과를 알리거나 화면을 옮기지 않는다", async (_name, result) => {
    const hold = later();
    const calls = server((path) => (path === "import/preview" ? read() : hold.response));
    show();
    fetchPosting();
    await confirmStep();
    submit();
    await waitFor(() => expect(calls).toHaveLength(2));
    act(() => login(other));

    await hold.answer(result());
    expect(screen.queryByText(/담았어요|읽지 못했어요/)).toBeNull();
    expect(router.pushed).toEqual([]);
  });
});

describe("공고 가져오기: 이미 있는 공고의 빈 값", () => {
  it.each([
    ["회사", { companyName: null }, /회사/],
    ["제목", { title: " " }, /공고 제목/],
  ])("%s이 비면 바로 담지 않고 고치게 한다", async (_name, blank, label) => {
    const calls = answers(() => read({ existingPostingId: 301, ...blank }));
    show();
    fetchPosting();
    await confirmStep();
    expect(screen.getByText(/이미 있는 공고예요/)).toBeTruthy();
    expect(calls).toHaveLength(1);

    type(label, "채운 값");
    submit();
    await waitFor(() => expect(router.pushed).toEqual(["/jobs/301"]));
    expect(calls).toHaveLength(2);
  });
});

describe("공고 가져오기: 오류", () => {
  it.each([
    [400, "INVALID_URL", "주소를 확인해 주세요."],
    [422, "POSTING_NOT_FOUND", "공고를 찾을 수 없어요."],
    [422, "POSTING_UNREADABLE", "이 주소는 읽지 못했어요. 회사 채용 페이지 링크를 넣어 주세요."],
    [409, "IMPORT_IN_PROGRESS", "앞에서 가져오는 공고를 처리하고 있어요."],
    [429, "TOO_MANY_REQUESTS", "잠시 뒤에 다시 시도해 주세요."],
  ])("읽기 %s %s: 알리고 창과 주소를 남긴다", async (status, code, message) => {
    answers(() => fail(status, code, message));
    show();
    fetchPosting();
    await toasted(new RegExp(message));
    expect(field(/공고 주소/).value).toBe(URL_TEXT);
    expect(button("가져오기").getAttribute("aria-disabled")).toBe("false");
  });

  it("하루 상한이면 언제 다시 되는지 알리고 고친 값을 남긴다", async () => {
    answers(read, () =>
      fail(429, "DAILY_IMPORT_LIMIT_EXCEEDED", "오늘 새로 가져올 수 있는 공고를 다 가져왔어요."),
    );
    show();
    fetchPosting();
    await confirmStep();
    type(/공고 제목/, "서버 개발자");
    submit();
    await toasted(/다 가져왔어요. 자정이 지나면 다시 가져올 수 있어요/);
    expect(field(/공고 제목/).value).toBe("서버 개발자");
    expect(router.pushed).toEqual([]);
  });

  it("추가의 답이 오지 않으면 담겼을 수 있다고 알린다", async () => {
    // 실제 fetch 처럼 요청을 끊으면 실패한다.
    const calls: Call[] = server((path) => {
      if (path === "import/preview") return read();
      return new Promise<Response>((_resolve, reject) => {
        calls[1].signal!.addEventListener("abort", () => reject(new DOMException("aborted")));
      });
    });
    show();
    fetchPosting();
    await confirmStep();
    vi.useFakeTimers();
    try {
      submit();
      await act(() => vi.advanceTimersByTimeAsync(30_000));
      expect(screen.getAllByText(/담겼을 수 있으니/).length).toBeGreaterThan(0);
    } finally {
      vi.useRealTimers();
    }
  });

  it("읽기의 답이 오지 않으면 담겼다고 말하지 않는다", async () => {
    const calls: Call[] = server(
      () =>
        new Promise<Response>((_resolve, reject) => {
          calls[0].signal!.addEventListener("abort", () => reject(new DOMException("aborted")));
        }),
    );
    show();
    openWindow();
    type(/공고 주소/, URL_TEXT);
    vi.useFakeTimers();
    try {
      submit();
      await act(() => vi.advanceTimersByTimeAsync(30_000));
      expect(screen.getAllByText(/서버가 답하지 않아요. 잠시 뒤에/).length).toBeGreaterThan(0);
      expect(screen.queryByText(/담겼을 수/)).toBeNull();
    } finally {
      vi.useRealTimers();
    }
  });
});

describe("공고 가져오기: 목록에서", () => {
  it("추가하면 다시 부른 목록에 '준비 중'으로 나온다", async () => {
    let saved = false;
    const hold = later();
    vi.stubGlobal("fetch", async (input: string) => {
      const path = new URL(input).pathname.replace("/api/v1", "");
      if (path === "/postings/import/preview") return read();
      if (path === "/postings/import") {
        const response = await hold.response;
        saved = true;
        return response;
      }
      const items = saved
        ? [posting({ id: 301, myApplication: { id: 45, status: "PREPARING" } })]
        : [];
      return path === "/postings"
        ? ok({ items, nextCursor: null, hasNext: false, totalCount: items.length })
        : ok([]);
    });
    renderPage(
      <ToastProvider>
        <LoginPromptProvider>
          <JobList />
        </LoginPromptProvider>
      </ToastProvider>,
      member,
    );
    await screen.findByText("조건에 맞는 공고가 없어요");

    fetchPosting();
    await confirmStep();
    submit();
    fireEvent.click(button("취소"));
    await hold.answer(added());

    expect(await screen.findByText("준비 중", { selector: ".job-list *" })).toBeTruthy();
    expect(router.pushed).toEqual([]);
  });
});
