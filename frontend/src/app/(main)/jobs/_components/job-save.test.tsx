// @vitest-environment jsdom
import { type QueryClient, useQuery, useQueryClient } from "@tanstack/react-query";
import { act, cleanup, fireEvent, screen, waitFor, within } from "@testing-library/react";
import { useEffect, useSyncExternalStore } from "react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";

import { LoginPromptProvider } from "@/components/login-prompt";
import { ToastProvider } from "@/components/toast";
import type { SessionUser } from "@/lib/auth/session";
import { endSession, startSession } from "@/lib/auth/token";

import { fetchBoard } from "../../applications/_lib/api";
import { posting } from "../_lib/fixture";
import { fail, ok, renderPage } from "../_lib/test-page";
import type { PostingDetail } from "../_lib/types";
import { JobDetailLoader } from "../[id]/job-detail-loader";
import { JobList } from "./job-list";

const router = vi.hoisted(() => ({
  query: "",
  pushed: [] as string[],
  listeners: new Set<() => void>(),
}));

vi.mock("next/navigation", () => ({
  useRouter: () => ({
    push: (href: string) => router.pushed.push(href),
    replace: (href: string) => {
      router.query = href.split("?")[1] ?? "";
      router.listeners.forEach((notify) => notify());
    },
  }),
  usePathname: () => "/jobs",
  useSearchParams: () =>
    new URLSearchParams(
      useSyncExternalStore(
        (notify) => {
          router.listeners.add(notify);
          return () => router.listeners.delete(notify);
        },
        () => router.query,
      ),
    ),
}));

const member: SessionUser = {
  id: 1,
  email: "a@example.com",
  nickname: "회원",
  careerProfileFilled: true,
};

const nothingToLose = {
  attachedDocumentCount: 0,
  applicationVersionCount: 0,
  scheduleCount: 0,
  historyCount: 1,
  analysisCount: 0,
  exclusiveFileCount: 0,
};

/** 담은 상태를 기억하는 서버. `respond` 가 답하면 그 답을 쓴다. */
function server(
  items: PostingDetail[],
  respond: (method: string, path: string) => Response | Promise<Response> | undefined = () =>
    undefined,
) {
  const calls: string[] = [];
  vi.stubGlobal("fetch", async (input: string, init?: RequestInit) => {
    const url = new URL(input);
    const method = init?.method ?? "GET";
    const path = url.pathname.replace("/api/v1", "");
    calls.push(`${method} ${path}${url.search}${init?.body ? ` ${String(init.body)}` : ""}`);
    const own = await respond(method, path);
    if (own) return own;
    if (method === "POST" && path === "/applications") {
      const { postingId } = JSON.parse(String(init!.body));
      items.find((item) => item.id === postingId)!.myApplication = { id: 45, status: "PREPARING" };
      return ok({ id: 45, status: "PREPARING" });
    }
    if (path.endsWith("/delete-preview")) return ok(nothingToLose);
    if (method === "DELETE") {
      const id = Number(path.split("/").at(-1));
      items
        .filter((item) => item.myApplication?.id === id)
        .forEach((item) => {
          item.myApplication = null;
        });
      return new Response(null, { status: 204 });
    }
    if (path === "/postings") {
      const shown =
        url.searchParams.get("view") === "SAVED"
          ? items.filter((item) => item.myApplication)
          : items;
      return ok({
        items: structuredClone(shown),
        nextCursor: null,
        hasNext: false,
        totalCount: shown.length,
      });
    }
    if (path === "/postings/7") return ok(structuredClone(items[0]));
    if (path === "/postings/7/fit-summary") {
      return ok({
        isRecommended: true,
        reason: "필수 요건 0개 중 0개가 맞아요.",
        fitLevel: "HIGH",
        required: { matchedCount: 0, totalCount: 0, items: [], uncountedItems: [] },
        preferred: { matchedItems: [] },
        talent: { matchedTags: [] },
        calculatedAt: "2027-01-01T00:00:00+09:00",
      });
    }
    return ok([]);
  });
  return calls;
}

const saved = () => posting({ myApplication: { id: 45, status: "PREPARING" } });

/** 지원 현황이 한 번 받아 둔 상황판. 스스로는 다시 받지 않는다. */
function Board() {
  useQuery({
    queryKey: ["applications", "board"],
    queryFn: ({ signal }) => fetchBoard(signal),
    staleTime: Infinity,
  });
  return null;
}

let cache: QueryClient;

/** 화면이 쓰는 캐시를 테스트에서 들여다본다. */
function Cache() {
  const client = useQueryClient();
  useEffect(() => {
    cache = client;
  }, [client]);
  return null;
}

function show(page: "list" | "detail", user: SessionUser | null = member, board = false) {
  if (user) startSession({ accessToken: "token", user });
  else endSession();
  renderPage(
    <ToastProvider>
      <LoginPromptProvider>
        {page === "list" ? <JobList /> : <JobDetailLoader id="7" />}
        {board && <Board />}
        <Cache />
      </LoginPromptProvider>
    </ToastProvider>,
    user,
  );
}

const SAVE = "채움소프트 백엔드 개발자 공고 담기";
const REMOVE = "채움소프트 백엔드 개발자 담은 공고에서 빼기";
const button = (name: string | RegExp) => screen.findByRole<HTMLButtonElement>("button", { name });
const toasted = (text: RegExp) => screen.findAllByText(text);
const dialog = () => document.querySelector<HTMLDialogElement>("dialog[open]");
const sent = (calls: string[], prefix: string) => calls.filter((call) => call.startsWith(prefix));
const settle = () => act(() => new Promise((resolve) => setTimeout(resolve, 20)));

beforeEach(() => {
  router.query = "";
  router.pushed = [];
  window.history.replaceState(null, "", "/jobs");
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
});

describe("담기", () => {
  it("목록에서 담으면 지원을 만들고 버튼이 담은 모양이 된다", async () => {
    const calls = server([posting()]);
    show("list");
    const save = await button(SAVE);
    expect(save.getAttribute("aria-pressed")).toBe("false");

    fireEvent.click(save);

    const remove = await button(REMOVE);
    expect(remove.getAttribute("aria-pressed")).toBe("true");
    expect(remove.className).toContain("is-active");
    expect(sent(calls, "POST")).toEqual(['POST /applications {"postingId":7}']);
    await toasted(/공고를 담았어요. 지원 현황의 '준비 중'에 들어갔어요/);
  });

  it("담으면 받아 둔 지원 현황을 다시 받는다", async () => {
    const calls = server([posting()]);
    show("list", member, true);
    const save = await button(SAVE);
    await waitFor(() => expect(sent(calls, "GET /applications/board")).toHaveLength(1));

    fireEvent.click(save);

    await waitFor(() => expect(sent(calls, "GET /applications/board")).toHaveLength(2));
  });

  it("상세에서 담고 빼도 맞춤 요약은 그대로 보인다", async () => {
    const calls = server([posting()]);
    show("detail");
    expect(await screen.findByText("추천해요")).toBeTruthy();

    fireEvent.click(await button(/☆ 담기/));
    await button(/담음/);
    await waitFor(() => expect(sent(calls, "GET /postings/7/fit-summary")).toHaveLength(2));
    expect(screen.getByText("추천해요")).toBeTruthy();
    fireEvent.click(await button(/담음/));
    await button(/☆ 담기/);
    expect(screen.getByText("추천해요")).toBeTruthy();
  });

  it("상세에서 담으면 '담음'이 된다", async () => {
    const calls = server([posting()]);
    show("detail");

    fireEvent.click(await button(/담기/));

    expect((await button(/담음/)).getAttribute("aria-pressed")).toBe("true");
    expect(sent(calls, "POST")).toHaveLength(1);
  });

  it("서버에 담은 공고는 새로 열어도 담은 모양이다", async () => {
    server([saved()]);
    show("list");

    expect((await button(REMOVE)).getAttribute("aria-pressed")).toBe("true");
  });

  it("빠르게 두 번 눌러도 한 번만 보낸다", async () => {
    let answer: (response: Response) => void = () => {};
    const calls = server([posting()], (method) =>
      method === "POST" ? new Promise<Response>((resolve) => (answer = resolve)) : undefined,
    );
    show("list");
    const save = await button(SAVE);

    fireEvent.click(save);
    fireEvent.click(save);
    await settle();
    fireEvent.click(save);
    await settle();

    expect(sent(calls, "POST")).toHaveLength(1);
    expect(save.getAttribute("aria-disabled")).toBe("true");
    await act(async () => answer(ok({ id: 45, status: "PREPARING" })));
  });

  it("실패하면 원래 모양 그대로고 까닭을 알린다", async () => {
    server([posting()], (method) =>
      method === "POST" ? fail(404, "NOT_FOUND", "찾을 수 없어요.") : undefined,
    );
    show("list");

    fireEvent.click(await button(SAVE));

    await toasted(/찾을 수 없어요/);
    expect((await button(SAVE)).getAttribute("aria-pressed")).toBe("false");
  });

  it("다른 곳에서 이미 담은 공고면 새로 받아 담은 모양으로 바꾼다", async () => {
    const items = [posting()];
    server(items, (method) => {
      if (method !== "POST") return undefined;
      items[0].myApplication = { id: 45, status: "PREPARING" };
      return fail(409, "ALREADY_SAVED", "이미 담은 공고예요.");
    });
    show("list");

    fireEvent.click(await button(SAVE));

    expect(await button(REMOVE)).toBeTruthy();
    await toasted(/이미 담은 공고예요/);
  });

  it.each([
    ["list", "/jobs?region=1", SAVE],
    ["detail", "/jobs/7", /담기/],
  ] as const)(
    "로그인 전에 %s에서 누르면 보내지 않고, 로그인 화면에 돌아올 주소를 담는다",
    async (page, from, name) => {
      window.history.replaceState(null, "", from);
      const calls = server([posting()]);
      show(page, null);

      fireEvent.click(await button(name));
      fireEvent.click(within(dialog()!).getByRole("button", { name: "로그인" }));

      expect(router.pushed).toEqual([`/login?next=${encodeURIComponent(from)}`]);
      expect(sent(calls, "POST")).toEqual([]);
    },
  );
});

describe("빼기", () => {
  it("함께 지울 것이 없으면 묻지 않고 뺀다", async () => {
    const calls = server([saved()]);
    show("list");

    fireEvent.click(await button(REMOVE));

    expect(await button(SAVE)).toBeTruthy();
    expect(dialog()).toBeNull();
    expect(sent(calls, "DELETE")).toEqual(["DELETE /applications/45"]);
    await toasted(/담은 공고에서 뺐어요/);
  });

  it.each([
    ["attachedDocumentCount", 1, "붙인 문서 1개"],
    ["applicationVersionCount", 2, "이 공고에서 고친 버전 2개"],
    ["scheduleCount", 1, "일정 1개"],
    ["analysisCount", 3, "분석 결과 3개"],
    ["historyCount", 2, "진행 기록 2개"],
  ])("%s 가 있으면 함께 지워진다고 묻는다", async (field, count, text) => {
    const calls = server([saved()], (_method, path) =>
      path.endsWith("/delete-preview") ? ok({ ...nothingToLose, [field]: count }) : undefined,
    );
    show("list");

    fireEvent.click(await button(REMOVE));

    await waitFor(() => expect(dialog()).not.toBeNull());
    expect(dialog()!.textContent).toContain("담은 공고에서 뺄까요?");
    expect(dialog()!.textContent).toContain(text);
    expect(dialog()!.textContent).toContain("함께 지워져요");
    expect(sent(calls, "DELETE")).toEqual([]);

    fireEvent.click(within(dialog()!).getByRole("button", { name: "빼기" }));
    expect(await button(SAVE)).toBeTruthy();
    expect(sent(calls, "DELETE")).toHaveLength(1);
  });

  it("확인 창에서 취소하면 지우지 않는다", async () => {
    const calls = server([saved()], (_method, path) =>
      path.endsWith("/delete-preview") ? ok({ ...nothingToLose, scheduleCount: 1 }) : undefined,
    );
    show("detail");

    fireEvent.click(await button(/담음/));
    await waitFor(() => expect(dialog()).not.toBeNull());
    fireEvent.click(within(dialog()!).getByRole("button", { name: "취소" }));

    expect(dialog()).toBeNull();
    expect(sent(calls, "DELETE")).toEqual([]);
    expect(await button(/담음/)).toBeTruthy();
  });

  it.each(["/delete-preview", "/applications/45"])(
    "%s 가 실패하면 담은 모양 그대로고 까닭을 알린다",
    async (broken) => {
      server([saved()], (method, path) =>
        path.endsWith(broken) && (method === "DELETE" || broken === "/delete-preview")
          ? fail(500, "ERROR", "지금은 뺄 수 없어요.")
          : undefined,
      );
      show("list");

      fireEvent.click(await button(REMOVE));

      await toasted(/지금은 뺄 수 없어요/);
      expect(await button(REMOVE)).toBeTruthy();
    },
  );

  it("이미 다른 곳에서 뺐으면 뺀 것으로 본다", async () => {
    const items = [saved()];
    const calls = server(items, (_method, path) => {
      if (!path.endsWith("/delete-preview")) return undefined;
      items[0].myApplication = null;
      return fail(404, "NOT_FOUND", "찾을 수 없어요.");
    });
    show("list");

    fireEvent.click(await button(REMOVE));

    expect(await button(SAVE)).toBeTruthy();
    await toasted(/담은 공고에서 뺐어요/);
    expect(sent(calls, "DELETE")).toEqual([]);
  });

  it("삭제가 NOT_FOUND 면 그새 뺀 것으로 본다", async () => {
    const items = [saved()];
    server(items, (method) => {
      if (method !== "DELETE") return undefined;
      items[0].myApplication = null;
      return fail(404, "NOT_FOUND", "찾을 수 없어요.");
    });
    show("list");

    fireEvent.click(await button(REMOVE));

    await toasted(/담은 공고에서 뺐어요/);
    expect(await button(SAVE)).toBeTruthy();
  });

  it.each(["GET", "DELETE"])(
    "NOT_FOUND 가 아닌 404(%s)는 실패로 알리고 뺐다고 하지 않는다",
    async (broken) => {
      const calls = server([saved()], (method, path) =>
        method === broken && path.startsWith("/applications/")
          ? new Response("<html></html>", { status: 404 })
          : undefined,
      );
      show("list");

      fireEvent.click(await button(REMOVE));

      await toasted(/요청을 처리하지 못했습니다/);
      expect(await button(REMOVE)).toBeTruthy();
      expect(screen.queryByText("담은 공고에서 뺐어요")).toBeNull();
      expect(sent(calls, "DELETE")).toHaveLength(broken === "GET" ? 0 : 1);
    },
  );

  it("확인 창을 띄운 사이 지원이 바뀌어도 물어본 지원만 지운다", async () => {
    const items = [saved()];
    const calls = server(items, (_method, path) =>
      path.endsWith("/delete-preview") ? ok({ ...nothingToLose, scheduleCount: 1 }) : undefined,
    );
    show("list");
    fireEvent.click(await button(REMOVE));
    await waitFor(() => expect(dialog()).not.toBeNull());

    items[0].myApplication = { id: 99, status: "PREPARING" };
    await act(() => cache.refetchQueries({ queryKey: ["postings"] }));
    await settle();
    fireEvent.click(within(dialog()!).getByRole("button", { name: "빼기" }));

    await waitFor(() => expect(sent(calls, "DELETE")).toEqual(["DELETE /applications/45"]));
  });

  it("이 지원에서만 쓰는 파일이 있으면 몇 개가 지워지는지 적는다", async () => {
    server([saved()], (_method, path) =>
      path.endsWith("/delete-preview")
        ? ok({ ...nothingToLose, attachedDocumentCount: 1, exclusiveFileCount: 2 })
        : undefined,
    );
    show("list");

    fireEvent.click(await button(REMOVE));

    await waitFor(() => expect(dialog()).not.toBeNull());
    expect(dialog()!.textContent).toContain(
      "붙인 문서 1개가 함께 지워져요. 이 공고에서만 올린 파일 2개도 지워져요.",
    );
  });

  it("파일만 있어도 묻는다", async () => {
    const calls = server([saved()], (_method, path) =>
      path.endsWith("/delete-preview")
        ? ok({ ...nothingToLose, exclusiveFileCount: 1 })
        : undefined,
    );
    show("list");

    fireEvent.click(await button(REMOVE));

    await waitFor(() => expect(dialog()).not.toBeNull());
    expect(dialog()!.textContent).toContain("이 공고에서만 올린 파일 1개가 함께 지워져요.");
    expect(sent(calls, "DELETE")).toEqual([]);
  });

  it("빼면 받아 둔 분석 상세를 버린다", async () => {
    server([saved()]);
    show("list");
    const remove = await button(REMOVE);
    cache.setQueryData(["analysis", "5"], { id: 5 });

    fireEvent.click(remove);

    expect(await button(SAVE)).toBeTruthy();
    await waitFor(() => expect(cache.getQueryData(["analysis", "5"])).toBeUndefined());
  });

  it.each(["list", "detail"] as const)("지원 완료부터는 %s에 버튼이 없다", async (page) => {
    server([posting({ myApplication: { id: 45, status: "APPLIED" } })]);
    show(page);

    expect(await screen.findByText("지원 완료")).toBeTruthy();
    expect(screen.queryByRole("button", { name: /담기|담음|빼기/ })).toBeNull();
  });
});

describe("담은 공고 보기", () => {
  const two = () => [
    saved(),
    posting({ id: 8, title: "프론트 개발자", company: { ...posting().company, name: "다른곳" } }),
  ];

  it("담은 것만 마감 공고까지 부르고, 마감 숨기기 스위치를 감춘다", async () => {
    const calls = server(two());
    show("list");
    await screen.findByText("프론트 개발자");

    fireEvent.click(await button(/담은 공고$/));

    await waitFor(() => expect(screen.queryByText("프론트 개발자")).toBeNull());
    expect(await screen.findByText("백엔드 개발자")).toBeTruthy();
    expect(calls).toContain("GET /postings?view=SAVED&hideClosed=false");
    expect(screen.queryByRole("switch")).toBeNull();
    expect((await button(/담은 공고$/)).getAttribute("aria-pressed")).toBe("true");
  });

  it("빼면 목록에서 사라지고, 비면 안내와 전체 보기 버튼을 보여 준다", async () => {
    router.query = "view=saved";
    server(two());
    show("list");

    fireEvent.click(await button(REMOVE));

    expect(await screen.findByText("아직 담은 공고가 없어요")).toBeTruthy();
    expect(screen.getByText("공고를 담으면 지원 현황의 준비 중에 들어가요.")).toBeTruthy();
    fireEvent.click(await button("전체 공고 보기"));
    expect(await screen.findByText("프론트 개발자")).toBeTruthy();
  });

  it("로그인 전에 주소로 들어오면 부르지 않고 로그인 안내를 보여 준다", async () => {
    router.query = "view=saved";
    const calls = server(two());
    show("list", null);

    expect(await screen.findByText("로그인하면 담은 공고를 볼 수 있어요.")).toBeTruthy();
    expect(sent(calls, "GET /postings")).toEqual([]);
  });
});

describe("공고 화면의 안내 글", () => {
  it("로그인 전에는 로그인 없이 볼 수 있다고 알린다", async () => {
    server([posting()]);
    show("list", null);

    expect(await screen.findByText(/로그인하지 않아도 공고를 찾아볼 수 있어요/)).toBeTruthy();
  });

  it("로그인한 회원에게는 보이지 않는다", async () => {
    server([posting()]);
    show("list");

    expect(await screen.findByText("수집한 공고와 내가 가져온 공고를 함께 봐요.")).toBeTruthy();
    expect(screen.queryByText(/로그인하지 않아도/)).toBeNull();
  });
});
