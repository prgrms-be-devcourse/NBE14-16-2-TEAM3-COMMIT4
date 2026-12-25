// @vitest-environment jsdom
import { onlineManager, QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { act, cleanup, fireEvent, render, screen, waitFor } from "@testing-library/react";
import { type ReactNode, StrictMode } from "react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";

import { ToastProvider } from "@/components/toast";
import { SessionProvider } from "@/lib/auth/session";
import { SessionKeeper } from "@/lib/auth/session-keeper";
import { endSession } from "@/lib/auth/token";

import { PROVIDERS } from "./_lib/social";
import { LoginForm } from "./login/login-form";
import { SocialCallback } from "./oauth/[provider]/social-callback";
import { PasswordReset } from "./password-reset/password-reset";
import { SignupForm } from "./signup/signup-form";

const router = vi.hoisted(() => ({ push: vi.fn(), replace: vi.fn() }));
vi.mock("next/navigation", () => ({
  useRouter: () => router,
  useParams: () => ({ provider: window.location.pathname.split("/")[2] }),
  useSearchParams: () => new URLSearchParams(window.location.search),
}));

const LOGIN = {
  accessToken: "token",
  user: { id: 1, email: "a@b.c", nickname: "지원", careerProfileFilled: false },
};
type Reply = { status: number; data?: unknown; error?: object };
const ok = (data?: unknown): Reply => ({ status: data ? 200 : 204, data });
const fail = (status: number, code: string, details?: object): Reply => ({
  status,
  error: { code, message: code, details },
});

let calls: { path: string; body: Record<string, unknown> }[];
let replies: Record<string, Reply>;
/** 답하지 않는 경로 */
let silent: Set<string>;
const sent = (path: string) => calls.filter((call) => call.path === path);

beforeEach(() => {
  HTMLDialogElement.prototype.showModal = function () {
    this.open = true;
  };
  HTMLDialogElement.prototype.close = function () {
    this.open = false;
  };
  calls = [];
  replies = {};
  silent = new Set();
  vi.stubGlobal("fetch", async (url: string, init: RequestInit) => {
    const path = new URL(url).pathname.replace("/api/v1", "");
    calls.push({ path, body: init.body ? JSON.parse(String(init.body)) : {} });
    if (silent.has(path)) {
      await new Promise((_, reject) =>
        init.signal?.addEventListener("abort", () => reject(init.signal?.reason)),
      );
    }
    const { status, data, error } = replies[path] ?? fail(401, "INVALID_REFRESH_TOKEN");
    return new Response(
      status === 204 ? null : JSON.stringify(error ? { error } : { success: true, data }),
      { status },
    );
  });
});

afterEach(() => {
  cleanup();
  endSession();
  vi.clearAllMocks();
  vi.unstubAllGlobals();
  sessionStorage.clear();
});

function show(address: string, screenToShow: ReactNode) {
  window.history.replaceState(null, "", address);
  render(
    <StrictMode>
      <QueryClientProvider client={new QueryClient()}>
        <SessionProvider restoring>
          <SessionKeeper />
          <ToastProvider>{screenToShow}</ToastProvider>
        </SessionProvider>
      </QueryClientProvider>
    </StrictMode>,
  );
}
const type = (label: RegExp, value: string) =>
  fireEvent.change(screen.getByLabelText(label), { target: { value } });
/** 짧은 알림 글이 뜰 때까지 기다린다. */
const notified = (message: RegExp) =>
  waitFor(() => expect(screen.getByRole("status").textContent).toMatch(message));
const press = (name: string) => fireEvent.click(screen.getByRole("button", { name }));

/** 사이트 저장소를 막은 브라우저처럼 만든다. */
function blockStorage() {
  const blocked = () => {
    throw new DOMException("막힘", "SecurityError");
  };
  vi.stubGlobal("sessionStorage", { getItem: blocked, setItem: blocked, removeItem: blocked });
}

describe("로그인", () => {
  const submit = () => {
    type(/이메일/, "a@b.c");
    type(/비밀번호/, "Abcd123!");
    press("로그인");
    press("로그인");
  };

  it("두 번 눌러도 한 번만 보내고, 보던 화면으로 돌아간다", async () => {
    replies["/auth/login"] = ok(LOGIN);
    show("/login?next=%2Fjobs%3Fq%3Da", <LoginForm />);
    submit();
    await waitFor(() => expect(router.replace).toHaveBeenCalledWith("/jobs?q=a"));
    expect(sent("/auth/login")).toHaveLength(1);
  });

  it("인터넷이 끊겼으면 나중에 보내지 않고 바로 알린다", async () => {
    vi.spyOn(navigator, "onLine", "get").mockReturnValue(false);
    onlineManager.setOnline(false);
    show("/login", <LoginForm />);
    vi.stubGlobal("fetch", () => Promise.reject(new TypeError("offline")));
    submit();
    expect(await screen.findAllByText("서버에 연결할 수 없습니다.")).not.toHaveLength(0);
    onlineManager.setOnline(true);
    vi.restoreAllMocks();
  });

  it("다른 사이트로는 보내지 않는다", async () => {
    replies["/auth/login"] = ok(LOGIN);
    show("/login?next=//evil.com", <LoginForm />);
    submit();
    await waitFor(() => expect(router.replace).toHaveBeenCalledWith("/"));
  });

  it("브라우저가 저장소를 막았으면 소셜 사이트로 보내지 않고 알린다", async () => {
    PROVIDERS.google.clientId = "app-key";
    blockStorage();
    show("/login", <LoginForm />);
    press("구글로 로그인");
    await notified(/저장소를 막고 있어/);
    expect(window.location.pathname).toBe("/login");
  });

  it("소셜로 가입한 이메일이면 어느 계정인지 알려 준다", async () => {
    replies["/auth/login"] = fail(401, "SOCIAL_ACCOUNT", { provider: "KAKAO" });
    show("/login", <LoginForm />);
    submit();
    await notified(/카카오로 로그인해 주세요/);
    expect(router.replace).not.toHaveBeenCalled();
  });
});

describe("회원가입", () => {
  const fill = (password = "Abcd123!") => {
    type(/^이메일/, "a@b.c");
    type(/닉네임/, "지원");
    type(/^비밀번호 확인/, password);
    fireEvent.change(document.querySelector("input[name=password]")!, {
      target: { value: password },
    });
    fireEvent.click(screen.getByLabelText(/이용약관/));
    fireEvent.click(screen.getByLabelText(/개인정보/));
    press("이메일 인증하고 가입하기");
  };

  it("코드를 보내고, 틀린 코드면 창을 둔 채 알리고, 맞으면 로그인한다", async () => {
    replies["/auth/email-codes"] = ok();
    replies["/auth/signup"] = fail(400, "INVALID_VERIFICATION_CODE");
    show("/signup", <SignupForm />);
    fill();
    await screen.findByLabelText(/인증 코드/);
    // 코드를 보낸 뒤 이메일 칸이 바뀌어도 코드를 받은 이메일로 가입한다.
    fireEvent.change(document.querySelector("input[name=email]")!, {
      target: { value: "other@b.c" },
    });
    type(/인증 코드/, " 123 456");
    press("인증하고 가입하기");
    expect(await screen.findAllByText("INVALID_VERIFICATION_CODE")).not.toHaveLength(0);
    expect(document.querySelector("dialog")!.open).toBe(true);

    replies["/auth/signup"] = ok(LOGIN);
    press("인증하고 가입하기");
    await waitFor(() => expect(router.replace).toHaveBeenCalledWith("/"));
    expect(sent("/auth/signup")[1].body).toEqual({
      email: "a@b.c",
      emailCode: "123456",
      nickname: "지원",
      password: "Abcd123!",
      passwordConfirm: "Abcd123!",
      agreements: { service: true, privacy: true, recommendNotification: false },
    });
  });

  it("답이 오지 않으면 가입이 끝났을 수 있다고 알린다", async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true });
    try {
      replies["/auth/email-codes"] = ok();
      show("/signup", <SignupForm />);
      fill();
      await screen.findByLabelText(/인증 코드/);
      type(/인증 코드/, "123456");
      silent.add("/auth/signup");
      press("인증하고 가입하기");
      await waitFor(() => expect(sent("/auth/signup")).toHaveLength(1));
      await act(() => vi.advanceTimersByTimeAsync(30_500));
      await waitFor(() =>
        expect(screen.getAllByText(/가입이 끝났을 수 있으니/)).not.toHaveLength(0),
      );
    } finally {
      vi.useRealTimers();
    }
  });

  it("비밀번호 조건이 모자라면 메일을 보내지 않는다", async () => {
    show("/signup", <SignupForm />);
    fill("abcd");
    await notified(/비밀번호 조건을 확인해 주세요/);
    expect(sent("/auth/email-codes")).toHaveLength(0);
  });

  it("코드가 아닌 이유로 실패하면 창을 닫고, 다시 눌러도 코드를 또 보내지 않는다", async () => {
    replies["/auth/email-codes"] = ok();
    replies["/auth/signup"] = fail(409, "EMAIL_ALREADY_EXISTS");
    show("/signup", <SignupForm />);
    fill();
    await screen.findByLabelText(/인증 코드/);
    type(/인증 코드/, "123456");
    press("인증하고 가입하기");
    await waitFor(() => expect(document.querySelector("dialog")!.open).toBe(false));
    press("이메일 인증하고 가입하기");
    expect(document.querySelector("dialog")!.open).toBe(true);
    expect(sent("/auth/email-codes")).toHaveLength(1);
  });
});

describe("비밀번호 재설정", () => {
  it("답이 오지 않으면 비밀번호가 바뀌었을 수 있다고 알린다", async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true });
    try {
      silent.add("/auth/password-reset/confirm");
      show("/password-reset?token=t", <PasswordReset />);
      for (const name of ["password", "passwordConfirm"]) {
        fireEvent.change(document.querySelector(`input[name=${name}]`)!, {
          target: { value: "Abcd123!" },
        });
      }
      fireEvent.submit(document.querySelector("form")!);
      await waitFor(() => expect(sent("/auth/password-reset/confirm")).toHaveLength(1));
      await act(() => vi.advanceTimersByTimeAsync(30_500));
      await notified(/비밀번호가 바뀌었을 수 있어요/);
    } finally {
      vi.useRealTimers();
    }
  });

  it("메일을 보내지 못하면 알려 준다", async () => {
    replies["/auth/password-reset"] = fail(500, "INTERNAL_SERVER_ERROR");
    show("/password-reset", <PasswordReset />);
    type(/이메일/, "a@b.c");
    press("재설정 링크 보내기");
    await notified(/메일을 보내지 못했어요/);
  });

  it("기다리는 사이에 화면을 떠났으면 끌고 가지 않는다", async () => {
    let respond = () => {};
    show("/password-reset?token=t", <PasswordReset />);
    vi.stubGlobal(
      "fetch",
      () =>
        new Promise((resolve) => {
          respond = () =>
            resolve(
              new Response(JSON.stringify({ error: { code: "INVALID_RESET_TOKEN" } }), {
                status: 400,
              }),
            );
        }),
    );
    fireEvent.change(document.querySelector("input[name=password]")!, {
      target: { value: "Abcd123!" },
    });
    type(/확인/, "Abcd123!");
    press("비밀번호 바꾸기");
    await new Promise((done) => setTimeout(done, 20));
    cleanup();
    respond();
    await new Promise((done) => setTimeout(done, 20));
    expect(router.replace).not.toHaveBeenCalled();
  });

  it("쓸 수 없는 링크면 다시 받는 화면으로 보낸다", async () => {
    replies["/auth/password-reset/confirm"] = fail(400, "INVALID_RESET_TOKEN");
    show("/password-reset?token=t", <PasswordReset />);
    fireEvent.change(document.querySelector("input[name=password]")!, {
      target: { value: "Abcd123!" },
    });
    type(/확인/, "Abcd123!");
    press("비밀번호 바꾸기");
    await waitFor(() => expect(router.replace).toHaveBeenCalledWith("/password-reset"));
    expect(sent("/auth/password-reset/confirm")[0].body).toEqual({
      token: "t",
      newPassword: "Abcd123!",
      newPasswordConfirm: "Abcd123!",
    });
  });
});

describe("소셜 로그인에서 돌아왔을 때", () => {
  const attempt = (state = "s") =>
    sessionStorage.setItem("oauth:naver", JSON.stringify({ state, next: "/jobs" }));

  it("인가 코드를 한 번만 보내고 보던 화면으로 간다", async () => {
    attempt();
    replies["/auth/social/naver"] = ok({ signupRequired: false, ...LOGIN });
    show("/oauth/naver?code=c&state=s", <SocialCallback />);
    await waitFor(() => expect(router.replace).toHaveBeenCalledWith("/jobs"));
    expect(sent("/auth/social/naver")).toHaveLength(1);
    expect(sessionStorage.getItem("oauth:naver")).toBeNull();
  });

  it("내가 시작한 로그인이 아니면 서버를 부르지 않는다", async () => {
    attempt("other");
    show("/oauth/naver?code=c&state=s", <SocialCallback />);
    expect(await screen.findByText(/처음부터 다시/)).toBeTruthy();
    expect(sent("/auth/social/naver")).toHaveLength(0);
  });

  it("브라우저가 저장소를 막았으면 서버를 부르지 않고 이유와 돌아갈 버튼을 보여 준다", async () => {
    blockStorage();
    show("/oauth/naver?code=c&state=s", <SocialCallback />);
    expect(await screen.findByText(/저장소를 막고 있어/)).toBeTruthy();
    expect(screen.getByRole("link", { name: "로그인 화면으로" })).toBeTruthy();
    expect(sent("/auth/social/naver")).toHaveLength(0);
  });

  it("이메일 인증이 필요하면 코드까지 받아 가입을 마친다", async () => {
    attempt();
    replies["/auth/social/naver"] = ok({
      signupRequired: true,
      signupToken: "t",
      email: "a@b.c",
      suggestedNickname: "소셜",
      emailVerificationRequired: true,
    });
    replies["/auth/email-codes"] = ok();
    replies["/auth/social/signup"] = ok(LOGIN);
    show("/oauth/naver?code=c&state=s", <SocialCallback />);
    fireEvent.click(await screen.findByLabelText(/이용약관/));
    fireEvent.click(screen.getByLabelText(/개인정보/));
    press("이메일 인증하고 가입하기");
    await screen.findByLabelText(/인증 코드/);
    type(/인증 코드/, "123456");
    press("인증하고 가입하기");
    await waitFor(() => expect(router.replace).toHaveBeenCalledWith("/jobs"));
    expect(sent("/auth/social/signup")[0].body).toEqual({
      signupToken: "t",
      emailCode: "123456",
      nickname: "소셜",
      agreements: { service: true, privacy: true, recommendNotification: false },
    });
  });
});
