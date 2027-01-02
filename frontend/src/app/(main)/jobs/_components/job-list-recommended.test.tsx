// @vitest-environment jsdom
import { cleanup, fireEvent, screen } from "@testing-library/react";
import { useSyncExternalStore } from "react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";

import { OnboardingProvider } from "@/app/_onboarding/onboarding";
import { LoginPromptProvider } from "@/components/login-prompt";
import { ToastProvider } from "@/components/toast";
import type { SessionUser } from "@/lib/auth/session";

import { posting } from "../_lib/fixture";
import { fail, fakeServer, ok, renderPage } from "../_lib/test-page";
import { JobDetail } from "../[id]/job-detail";
import { JobList } from "./job-list";

const address = vi.hoisted(() => ({
  query: "",
  replaced: [] as string[],
  listeners: new Set<() => void>(),
}));

vi.mock("next/navigation", () => ({
  useRouter: () => ({
    replace: (href: string) => {
      address.replaced.push(href);
      address.query = href.split("?")[1] ?? "";
      address.listeners.forEach((notify) => notify());
    },
    push: () => {},
  }),
  useSearchParams: () =>
    new URLSearchParams(
      useSyncExternalStore(
        (notify) => {
          address.listeners.add(notify);
          return () => address.listeners.delete(notify);
        },
        () => address.query,
      ),
    ),
}));

const member: SessionUser = {
  id: 1,
  email: "a@example.com",
  nickname: "회원",
  careerProfileFilled: true,
};

const list = (...items: unknown[]) =>
  ok({ items, nextCursor: null, hasNext: false, totalCount: items.length });

const recommended = posting({ recommendation: { isRecommended: true, fitLevel: "HIGH" } });

beforeEach(() => {
  address.query = "";
  address.replaced = [];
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

const renderList = (user: SessionUser | null = null) =>
  renderPage(
    <ToastProvider>
      <LoginPromptProvider>
        <OnboardingProvider>
          <JobList />
        </OnboardingProvider>
      </LoginPromptProvider>
    </ToastProvider>,
    user,
  );

const toggle = () => screen.getByRole("button", { name: /추천 공고/ });

describe("추천 공고 보기", () => {
  it("로그인 전에 누르면 로그인 안내 창을 띄우고 보기를 바꾸지 않는다", async () => {
    fakeServer(() => list(posting()));
    renderList();

    fireEvent.click(toggle());

    expect(await screen.findByText("로그인이 필요한 기능이에요")).toBeTruthy();
    expect(address.replaced).toEqual([]);
  });

  it("로그인 전에 주소로 들어오면 서버를 부르지 않고 로그인 안내를 보여 준다", async () => {
    address.query = "view=recommended";
    const calls = fakeServer(() => list(recommended));
    renderList();

    expect(await screen.findByText("로그인하면 내 서류와 맞는 공고를 볼 수 있어요.")).toBeTruthy();
    expect(calls).toEqual([]);
  });

  it("회원이 누르면 주소에 보기를 둔다", () => {
    fakeServer(() => list(posting()));
    renderList(member);

    fireEvent.click(toggle());

    expect(address.replaced).toEqual(["/jobs?view=recommended"]);
  });

  it("추천 공고를 불러와 추천 표시를 붙이고, 마감 공고 숨기기는 감춘다", async () => {
    address.query = "view=recommended";
    const calls = fakeServer(() => list(recommended));
    renderList(member);

    expect(await screen.findByText("추천 · 맞는 정도 높음")).toBeTruthy();
    expect(calls).toEqual(["/postings?view=RECOMMENDED"]);
    expect(toggle().getAttribute("aria-pressed")).toBe("true");
    expect(screen.queryByRole("switch")).toBeNull();
  });

  it("알림에서 온 대문자 주소도 추천만 보여 준다", async () => {
    address.query = "view=RECOMMENDED";
    const calls = fakeServer(() => list(recommended));
    renderList(member);

    expect(await screen.findByText("추천 · 맞는 정도 높음")).toBeTruthy();
    expect(calls).toEqual(["/postings?view=RECOMMENDED"]);
    expect(toggle().getAttribute("aria-pressed")).toBe("true");
  });

  it("커리어 정보를 다 채우지 않았으면 채우라고 안내한다", async () => {
    address.query = "view=recommended";
    fakeServer(() => fail(409, "CAREER_PROFILE_REQUIRED", "커리어 정보가 필요해요"));
    renderList(member);

    expect(await screen.findByText("커리어 정보를 넣으면 볼 수 있어요")).toBeTruthy();
    expect(screen.getByRole("button", { name: "입력하기" })).toBeTruthy();
  });

  it("로그인이 끝난 요청이면 로그인 안내를 보여 준다", async () => {
    address.query = "view=recommended";
    fakeServer(() => fail(401, "TOKEN_EXPIRED", "로그인이 만료됐어요"));
    renderList(member);

    expect(await screen.findByText("로그인하면 내 서류와 맞는 공고를 볼 수 있어요.")).toBeTruthy();
  });

  it("추천이 없으면 프로필과 이력서를 채워 보라고 안내한다", async () => {
    address.query = "view=recommended";
    fakeServer(() => list());
    renderList(member);

    expect(await screen.findByText("추천할 공고가 없어요")).toBeTruthy();
    expect(
      screen.getByText("커리어 프로필에서 스킬을 추가하거나 이력서를 올려 보세요."),
    ).toBeTruthy();
  });

  it("조건을 걸어 비었으면 조건에 맞는 공고가 없다고 한다", async () => {
    address.query = "view=recommended&job=BACKEND";
    fakeServer(() => list());
    renderList(member);

    expect(await screen.findByText("조건에 맞는 공고가 없어요")).toBeTruthy();
  });
});

describe("보기 바꾸기", () => {
  /** 한쪽 보기의 응답만 오지 않게 한다. */
  function hang(held: (url: string) => boolean) {
    const respond = globalThis.fetch;
    vi.stubGlobal("fetch", (input: string, init?: RequestInit) =>
      held(input) ? new Promise<Response>(() => {}) : respond(input, init),
    );
  }

  it("추천 공고를 기다리는 동안 전체 공고를 보여 주지 않는다", async () => {
    fakeServer(() => list(posting()));
    hang((url) => url.includes("view=RECOMMENDED"));
    renderList(member);
    await screen.findByRole("article");

    fireEvent.click(toggle());

    expect(await screen.findByRole("status", { name: "불러오는 중" })).toBeTruthy();
    expect(screen.queryByRole("article")).toBeNull();
  });

  it("전체 공고를 기다리는 동안 추천 공고를 보여 주지 않는다", async () => {
    address.query = "view=recommended";
    fakeServer(() => list(recommended));
    hang((url) => !url.includes("view="));
    renderList(member);
    await screen.findByRole("article");

    fireEvent.click(screen.getByRole("button", { name: "전체" }));

    expect(await screen.findByRole("status", { name: "불러오는 중" })).toBeTruthy();
    expect(screen.queryByRole("article")).toBeNull();
  });
});

describe("추천 표시", () => {
  it("추천이 아니거나 점수가 없는 공고에는 붙이지 않는다", async () => {
    fakeServer(() =>
      list(posting({ recommendation: { isRecommended: false, fitLevel: "HIGH" } }), {
        ...posting(),
        id: 8,
      }),
    );
    renderList(member);

    await screen.findAllByRole("article");
    expect(screen.queryByText(/맞는 정도/)).toBeNull();
  });

  // 상세는 위의 맞춤 요약이 알린다. 저장해 둔 옛 값이 요약과 다른 말을 할 수 있다.
  it("상세에는 따로 붙이지 않는다", () => {
    renderPage(
      <ToastProvider>
        <LoginPromptProvider>
          <JobDetail posting={recommended} now={new Date()} />
        </LoginPromptProvider>
      </ToastProvider>,
      member,
    );

    expect(screen.queryByText("추천 · 맞는 정도 높음")).toBeNull();
  });
});
