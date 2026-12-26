// @vitest-environment jsdom
import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { act, cleanup, fireEvent, render, screen, waitFor } from "@testing-library/react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";

import { LoginPromptProvider } from "@/components/login-prompt";
import { SiteHeader } from "@/components/site-header";
import { ToastProvider } from "@/components/toast";
import { SessionProvider } from "@/lib/auth/session";
import { SessionKeeper } from "@/lib/auth/session-keeper";
import { endSession, startSession } from "@/lib/auth/token";

import { OnboardingProvider, useOnboarding } from "./onboarding";
import { toPhoneNumber } from "./phone-number";

vi.mock("next/navigation", () => ({
  useRouter: () => ({ push: vi.fn(), replace: vi.fn() }),
  usePathname: () => "/",
}));

const USER = { id: 1, email: "a@b.c", nickname: "지원", careerProfileFilled: false };
const SEND = "POST /users/me/phone/codes";
const VERIFY = "POST /users/me/phone/verify";
const ONBOARDING = "GET /users/me/onboarding";

/** 서버에 저장된, 인증한 번호 */
let phone: string | null;
let calls: { key: string; body: Record<string, string> }[];
let failures: Record<string, { status: number; code: string }>;
/** 이 요청은 답하지 않는다. `after`면 처리는 한다. */
let silent: Record<string, "before" | "after">;
let holds: Record<string, Promise<void>>;
let offline: boolean;
const sent = (key: string) => calls.filter((call) => call.key === key);

beforeEach(() => {
  HTMLDialogElement.prototype.showModal = function () {
    this.open = true;
  };
  HTMLDialogElement.prototype.close = function () {
    this.open = false;
  };
  phone = null;
  calls = [];
  failures = {};
  silent = {};
  holds = {};
  offline = false;
  vi.stubGlobal("fetch", async (url: string, init: RequestInit) => {
    const key = `${init.method ?? "GET"} ${new URL(url).pathname.replace("/api/v1", "")}`;
    const body = init.body ? JSON.parse(String(init.body)) : {};
    calls.push({ key, body });
    // 읽은 값은 답이 늦어도 요청을 받은 때의 것이다.
    const saved = phone;
    if (offline) throw new TypeError("Failed to fetch");
    const aborted = new Promise<never>((_, reject) =>
      init.signal?.addEventListener("abort", () => reject(init.signal?.reason)),
    );
    if (silent[key] === "before") await aborted;
    await Promise.race([holds[key], aborted]);
    const error = ({ status, code }: { status: number; code: string }) =>
      new Response(JSON.stringify({ error: { code, message: code } }), { status });
    if (key.endsWith("/auth/token/refresh")) {
      return error({ status: 401, code: "INVALID_REFRESH_TOKEN" });
    }
    if (failures[key]) return error(failures[key]);
    if (key === VERIFY) phone = body.phoneNumber;
    if (silent[key] === "after") await aborted;
    const json = (data: unknown) => new Response(JSON.stringify({ success: true, data }));
    if (key === ONBOARDING) {
      return json({ phoneVerified: !!saved, careerProfileFilled: false, hasBaseResume: false });
    }
    if (key === "GET /users/me") {
      return json({
        ...USER,
        emailVerified: true,
        phoneNumber: saved?.replace(/^(\d{3})(\d{4})/, "$1-$2-") ?? null,
        phoneVerified: !!saved,
        socialProvider: null,
        hasPassword: false,
      });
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

function Start() {
  const { start } = useOnboarding();
  return <button onClick={start}>시작하기</button>;
}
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
              <Start />
            </OnboardingProvider>
          </LoginPromptProvider>
        </ToastProvider>
      </SessionProvider>
    </QueryClientProvider>,
  );
  await screen.findByRole("link", { name: "로그인" });
  signIn();
}
const signIn = (user = USER) => act(() => startSession({ accessToken: "token", user }));
const press = (name: string) => fireEvent.click(screen.getByRole("button", { name }));
const phoneInput = () => screen.findByLabelText<HTMLInputElement>(/휴대폰 번호/);
const codeInput = () => screen.findByLabelText<HTMLInputElement>(/인증 코드/);
async function askCode(number = "010-1234-5678") {
  fireEvent.change(await phoneInput(), { target: { value: number } });
  press("인증 코드 받기");
}
async function enterCode(code = "123456") {
  fireEvent.change(await codeInput(), { target: { value: code } });
  press("인증하기");
}
const notified = (message: RegExp) =>
  waitFor(() =>
    expect(screen.getAllByRole("status").map((status) => status.textContent)).toContainEqual(
      expect.stringMatching(message),
    ),
  );
const settle = () => act(() => new Promise((resolve) => setTimeout(resolve, 30)));
/** 답이 없는 요청을 그만둘 만큼 시간을 보낸다. */
const waitOut = (ms: number) => act(() => vi.advanceTimersByTimeAsync(ms));
const fakeTime = () => vi.useFakeTimers({ shouldAdvanceTime: true });

describe("시작하기 창", () => {
  it("번호와 코드를 넣어 인증하면 커리어 정보로 넘어간다", async () => {
    await open();
    press("시작하기");
    expect(await screen.findByText("시작하기 1 / 2")).toBeTruthy();
    const phoneField = await phoneInput();
    expect(document.activeElement).toBe(phoneField);
    await askCode();
    const code = await codeInput();
    expect(document.activeElement).toBe(code);
    expect(screen.getByText(/남은 시간 [23]:/)).toBeTruthy();
    expect((await phoneInput()).readOnly).toBe(true);
    await enterCode(" 123 456 ");
    expect(await screen.findByText("시작하기 2 / 2")).toBeTruthy();
    expect(sent(SEND)[0].body).toEqual({ phoneNumber: "01012345678" });
    expect(sent(VERIFY)[0].body).toEqual({ phoneNumber: "01012345678", code: "123456" });
    press("나중에 하기");
    expect(screen.queryByText("시작하기 2 / 2")).toBeNull();
  });

  it("이미 인증했으면 커리어 정보부터 보여 준다", async () => {
    phone = "01012345678";
    await open();
    press("시작하기");
    expect(await screen.findByText("시작하기 2 / 2")).toBeTruthy();
    expect(sent(SEND)).toHaveLength(0);
  });

  it("진행 상태를 읽는 동안에는 단계를 말하지 않는다", async () => {
    phone = "01012345678";
    let respond = () => {};
    holds[ONBOARDING] = new Promise((resolve) => (respond = resolve));
    await open();
    press("시작하기");
    expect(await screen.findByRole("status", { name: "불러오는 중" })).toBeTruthy();
    expect(screen.queryByText(/시작하기 1/)).toBeNull();
    expect(screen.queryByText("휴대폰 인증")).toBeNull();
    respond();
    expect(await screen.findByText("시작하기 2 / 2")).toBeTruthy();
  });

  it("인증하기 전에 떠난 조회가 늦게 와도 휴대폰 인증으로 되돌아가지 않는다", async () => {
    await open();
    press("시작하기");
    await askCode();
    await codeInput();
    press("나중에 하기");
    let respond = () => {};
    holds[ONBOARDING] = new Promise((resolve) => (respond = resolve));
    press("시작하기");
    await waitFor(() => expect(sent(ONBOARDING)).toHaveLength(2));
    press("인증 코드 받기");
    await enterCode();
    await screen.findByText("시작하기 2 / 2");
    respond();
    await settle();
    expect(screen.getByText("시작하기 2 / 2")).toBeTruthy();
  });

  it("창의 설명을 화면 낭독기에 잇는다", async () => {
    await open();
    press("시작하기");
    await phoneInput();
    const id = screen.getByRole("dialog").getAttribute("aria-describedby")!;
    expect(document.getElementById(id)?.textContent).toMatch(/인증해야 다음 단계로/);
  });

  it("진행 상태를 읽지 못하면 다시 시도할 수 있다", async () => {
    failures[ONBOARDING] = { status: 400, code: "BAD" };
    await open();
    press("시작하기");
    await screen.findByText("불러오지 못했어요", undefined, { timeout: 3_000 });
    failures = {};
    press("다시 시도");
    expect(await phoneInput()).toBeTruthy();
  });

  it("뒤로 가면 닫고, 로그아웃하면 다시 로그인해도 열리지 않는다", async () => {
    await open();
    press("시작하기");
    await phoneInput();
    fireEvent.popState(window);
    expect(screen.queryByText("휴대폰 인증")).toBeNull();
    press("시작하기");
    await phoneInput();
    act(() => endSession());
    signIn();
    await settle();
    expect(screen.queryByText("휴대폰 인증")).toBeNull();
  });
});

describe("코드 받기", () => {
  it("서버가 받는 번호만 보낸다", async () => {
    for (const ok of ["010 1234 5678", "+82 10-1234-5678", "+82010-1234-5678"]) {
      expect(toPhoneNumber(ok)).toBe("01012345678");
    }
    expect(toPhoneNumber("011-123-4567")).toBe("0111234567");
    for (const wrong of ["010-123-4567", "02-1234-5678", "0101234567a", "01512345678", ""]) {
      expect(toPhoneNumber(wrong)).toBeNull();
    }
    await open();
    press("시작하기");
    await askCode("010-123");
    await notified(/010-0000-0000처럼/);
    expect(sent(SEND)).toHaveLength(0);
  });

  it("빠르게 두 번 눌러도 한 번만 보낸다", async () => {
    await open();
    press("시작하기");
    await askCode();
    press("인증 코드 받기");
    await codeInput();
    expect(sent(SEND)).toHaveLength(1);
  });

  it("닫았다 열어 같은 번호를 넣으면 다시 보내지 않고, 다른 번호면 새로 보낸다", async () => {
    await open();
    press("시작하기");
    await askCode();
    await codeInput();
    press("나중에 하기");
    press("시작하기");
    expect((await phoneInput()).value).toBe("010-1234-5678");
    expect(screen.queryByLabelText(/인증 코드/)).toBeNull();
    press("인증 코드 받기");
    await codeInput();
    expect(sent(SEND)).toHaveLength(1);

    press("나중에 하기");
    press("시작하기");
    failures[SEND] = { status: 429, code: "TOO_MANY_REQUESTS" };
    await askCode("010-9999-8888");
    await notified(/1분에 한 번만/);
    expect(screen.queryByLabelText(/인증 코드/)).toBeNull();
    failures = {};
    press("인증 코드 받기");
    await codeInput();
    expect(sent(SEND).at(-1)!.body).toEqual({ phoneNumber: "01099998888" });
  });

  it("코드를 다시 받으면 시간을 새로 세고, 1분 안이면 기다리라고 알린다", async () => {
    fakeTime();
    await open();
    press("시작하기");
    await askCode();
    await codeInput();
    await waitOut(120_000);
    expect(screen.getByText(/남은 시간 0:5\d|남은 시간 1:00/)).toBeTruthy();
    fireEvent.change(await codeInput(), { target: { value: "111111" } });
    press("코드 다시 받기");
    await notified(/다시 보냈어요/);
    expect(screen.getByText(/남은 시간 [23]:/)).toBeTruthy();
    // 새 코드를 앞의 코드에 이어서 치지 않게 비운다.
    const code = await codeInput();
    expect(code.value).toBe("");
    expect(document.activeElement).toBe(code);
    fireEvent.change(code, { target: { value: "222" } });
    failures[SEND] = { status: 429, code: "TOO_MANY_REQUESTS" };
    press("코드 다시 받기");
    await notified(/1분에 한 번만/);
    expect(screen.getByText(/남은 시간 [23]:/)).toBeTruthy();
    expect((await codeInput()).value).toBe("222");
    await waitOut(181_000);
    expect(screen.getByText(/시간이 지났어요/)).toBeTruthy();
  });

  it("새로고침해서 보낸 것을 모르면 1분 제한에 걸려도 코드를 넣을 수 있다", async () => {
    failures[SEND] = { status: 429, code: "TOO_MANY_REQUESTS" };
    await open();
    press("시작하기");
    await askCode();
    await notified(/받은 코드가 있으면/);
    await enterCode();
    expect(await screen.findByText("시작하기 2 / 2")).toBeTruthy();
  });

  it("답이 없으면 30초 뒤에 알리고, 다시 누르면 코드를 넣을 수 있다", async () => {
    fakeTime();
    silent[SEND] = "after";
    await open();
    press("시작하기");
    await askCode();
    await waitOut(30_100);
    await notified(/문자가 왔을 수 있으니/);
    silent = {};
    failures[SEND] = { status: 429, code: "TOO_MANY_REQUESTS" };
    press("인증 코드 받기");
    expect(await codeInput()).toBeTruthy();
  });

  it("답이 없다가 연결이 끊겨도 문자가 왔을 수 있으므로 코드를 넣을 수 있다", async () => {
    fakeTime();
    silent[SEND] = "after";
    await open();
    press("시작하기");
    await askCode();
    await waitOut(30_100);
    await notified(/문자가 왔을 수 있으니/);
    silent = {};
    offline = true;
    press("인증 코드 받기");
    await notified(/서버에 연결할 수 없습니다/);
    offline = false;
    failures[SEND] = { status: 429, code: "TOO_MANY_REQUESTS" };
    press("인증 코드 받기");
    expect(await codeInput()).toBeTruthy();
  });

  it("보내는 사이에 닫아도 창이 저절로 열리지 않고, 다시 열면 받은 코드를 쓸 수 있다", async () => {
    let respond = () => {};
    holds[SEND] = new Promise((resolve) => (respond = resolve));
    await open();
    press("시작하기");
    await askCode();
    press("나중에 하기");
    respond();
    await notified(/코드를 보냈어요/);
    expect(screen.queryByText("휴대폰 인증")).toBeNull();
    press("시작하기");
    await phoneInput();
    press("인증 코드 받기");
    await codeInput();
    expect(sent(SEND)).toHaveLength(1);
  });
});

describe("창을 닫았다 열기", () => {
  it("보내는 사이에 닫았다 열어도 코드를 받은 번호가 보인다", async () => {
    await open();
    press("시작하기");
    await askCode();
    await codeInput();
    press("나중에 하기");
    press("시작하기");
    let respond = () => {};
    holds[SEND] = new Promise((resolve) => (respond = resolve));
    await askCode("010-9999-8888");
    press("나중에 하기");
    press("시작하기");
    expect((await phoneInput()).value).toBe("010-9999-8888");
    respond();
    await codeInput();
    expect((await phoneInput()).value).toBe("010-9999-8888");
    await enterCode();
    await screen.findByText("시작하기 2 / 2");
    expect(phone).toBe("01099998888");
  });

  it("다시 받기에 실패하면 앞의 코드도 못 쓰므로 새로 보낸다", async () => {
    await open();
    press("시작하기");
    await askCode();
    await codeInput();
    failures[SEND] = { status: 503, code: "SERVICE_UNAVAILABLE" };
    press("코드 다시 받기");
    await notified(/문자를 보내지 못했어요/);
    expect(await screen.findByText(/새 코드를 받아 주세요/)).toBeTruthy();
    failures = {};
    press("나중에 하기");
    press("시작하기");
    await phoneInput();
    press("인증 코드 받기");
    await codeInput();
    expect(sent(SEND)).toHaveLength(3);
    expect(screen.getByText(/남은 시간/)).toBeTruthy();
  });
});

describe("인증하기", () => {
  it("틀리면 그대로 두고, 못 쓰게 되면 새로 받게 한다", async () => {
    await open();
    press("시작하기");
    await askCode();
    await enterCode("12345");
    await notified(/6자리 숫자/);
    expect(sent(VERIFY)).toHaveLength(0);
    failures[VERIFY] = { status: 400, code: "INVALID_VERIFICATION_CODE" };
    await enterCode();
    await notified(/^INVALID_VERIFICATION_CODE/);
    expect((await codeInput()).value).toBe("123456");
    failures[VERIFY] = { status: 400, code: "VERIFICATION_CODE_EXPIRED" };
    press("인증하기");
    await notified(/^VERIFICATION_CODE_EXPIRED/);
    expect(await screen.findByText(/새 코드를 받아 주세요/)).toBeTruthy();
    press("나중에 하기");
    press("시작하기");
    await phoneInput();
    press("인증 코드 받기");
    await codeInput();
    expect(sent(SEND)).toHaveLength(2);
  });

  it("인증은 됐는데 답만 없으면 저장된 번호를 확인해 넘어간다", async () => {
    fakeTime();
    silent[VERIFY] = "after";
    await open();
    press("시작하기");
    await askCode();
    await enterCode();
    await waitOut(10_100);
    expect(await screen.findByText("시작하기 2 / 2")).toBeTruthy();
  });

  it("확인도 못 했으면 다시 누를 때 확인한다. 맞은 코드는 다시 쓸 수 없다", async () => {
    fakeTime();
    silent = { [VERIFY]: "after", "GET /users/me": "before" };
    await open();
    press("시작하기");
    await askCode();
    await enterCode();
    await waitOut(10_100);
    await waitOut(10_100);
    await notified(/인증이 끝났을 수 있으니/);
    silent = {};
    failures[VERIFY] = { status: 400, code: "VERIFICATION_CODE_EXPIRED" };
    press("인증하기");
    expect(await screen.findByText("시작하기 2 / 2")).toBeTruthy();
  });

  it("인증됐는지 모를 때 다시 받기가 1분 제한에 걸려도 저장된 번호를 확인한다", async () => {
    fakeTime();
    failures[SEND] = { status: 429, code: "TOO_MANY_REQUESTS" };
    silent = { [VERIFY]: "after", "GET /users/me": "before" };
    await open();
    press("시작하기");
    await askCode();
    await enterCode();
    await waitOut(10_100);
    await waitOut(10_100);
    await notified(/인증이 끝났을 수 있으니/);
    silent = {};
    press("코드 다시 받기");
    await notified(/받은 코드가 있으면/);
    failures[VERIFY] = { status: 400, code: "VERIFICATION_CODE_EXPIRED" };
    press("인증하기");
    expect(await screen.findByText("시작하기 2 / 2")).toBeTruthy();
  });

  it("인증되지 않았는데 답이 없으면 인증됐다고 하지 않는다", async () => {
    fakeTime();
    silent[VERIFY] = "before";
    phone = "01099998888";
    await open();
    press("마이페이지 열기");
    fireEvent.click(await screen.findByRole("button", { name: "번호 바꾸기" }));
    await askCode();
    await enterCode();
    await waitOut(10_100);
    await notified(/인증이 끝났을 수 있으니/);
    expect(await codeInput()).toBeTruthy();
  });

  it("마이페이지에서 번호를 바꾸면 창을 닫고 새 번호를 보여 준다", async () => {
    phone = "01099998888";
    await open();
    press("마이페이지 열기");
    expect(await screen.findByText(/010-9999-8888/)).toBeTruthy();
    press("번호 바꾸기");
    expect(screen.queryByText(/시작하기 1/)).toBeNull();
    await askCode();
    await enterCode();
    expect(await screen.findByText(/010-1234-5678/)).toBeTruthy();
    expect(screen.queryByLabelText(/인증 코드/)).toBeNull();
    expect(screen.getByRole("dialog", { name: "마이페이지" })).toBeTruthy();
  });

  it("저장된 번호를 확인하는 사이에 다른 사람이 로그인하면 앞사람의 오류를 알리지 않는다", async () => {
    let respond = () => {};
    await open();
    press("시작하기");
    await askCode();
    failures[VERIFY] = { status: 503, code: "SERVICE_UNAVAILABLE" };
    holds["GET /users/me"] = new Promise((resolve) => (respond = resolve));
    await enterCode();
    await waitFor(() => expect(sent("GET /users/me")).toHaveLength(1));
    act(() => endSession());
    signIn({ ...USER, id: 2, nickname: "다른" });
    respond();
    await settle();
    expect(document.body.textContent).not.toMatch(/SERVICE_UNAVAILABLE/);
  });

  it("인증을 기다리는 사이에 연 마이페이지에도 인증한 번호가 보인다", async () => {
    let verified = () => {};
    let read = () => {};
    holds[VERIFY] = new Promise((resolve) => (verified = resolve));
    await open();
    press("시작하기");
    await askCode();
    await enterCode();
    press("나중에 하기");
    holds["GET /users/me"] = new Promise((resolve) => (read = resolve));
    press("마이페이지 열기");
    await waitFor(() => expect(sent("GET /users/me")).toHaveLength(1));
    verified();
    await notified(/인증했어요/);
    read();
    expect(await screen.findByText(/010-1234-5678/)).toBeTruthy();
  });

  it("기다리는 사이에 다른 사람이 로그인하면 앞사람의 결과를 보이지 않는다", async () => {
    let respond = () => {};
    holds[VERIFY] = new Promise((resolve) => (respond = resolve));
    await open();
    press("시작하기");
    await askCode();
    await enterCode();
    act(() => endSession());
    signIn({ ...USER, id: 2, nickname: "다른" });
    respond();
    await settle();
    expect(document.body.textContent).not.toMatch(/인증했어요/);
    phone = null; // 뒤에 로그인한 사람은 인증한 적이 없다.
    press("시작하기");
    expect((await phoneInput()).value).toBe("");
  });
});
