// @vitest-environment jsdom
import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { act, cleanup, fireEvent, render, screen, within } from "@testing-library/react";
import { Activity, type ReactNode, useState } from "react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";

import { SessionProvider, type SessionUser, useSession } from "@/lib/auth/session";
import { THEME_SCRIPT } from "@/lib/theme";

import { ConfirmDialog } from "./confirm-dialog";
import { Dialog } from "./dialog";
import { EnterMotion } from "./enter-motion";
import { LoginGate } from "./login-gate";
import { LoginLock, LoginPromptProvider, useRequireLogin } from "./login-prompt";
import { SiteHeader } from "./site-header";
import { ToastProvider, useToast } from "./toast";

const nav = vi.hoisted(() => ({ pathname: "/", push: vi.fn() }));
vi.mock("next/navigation", () => ({
  usePathname: () => nav.pathname,
  useRouter: () => ({ push: nav.push }),
}));

const USER: SessionUser = {
  id: 1,
  email: "dev@example.com",
  nickname: "김개발",
  careerProfileFilled: true,
};

function renderShell(
  children: ReactNode,
  user: SessionUser | null = null,
  { restoring = false } = {},
) {
  return render(
    <QueryClientProvider client={new QueryClient()}>
      <SessionProvider initialUser={user} restoring={restoring}>
        <ToastProvider>
          <LoginPromptProvider>{children}</LoginPromptProvider>
        </ToastProvider>
      </SessionProvider>
    </QueryClientProvider>,
  );
}

beforeEach(() => {
  // jsdom에는 창을 여닫는 기능이 없다. 브라우저처럼 닫힌 뒤에 `close`를 늦게 알린다.
  HTMLDialogElement.prototype.showModal = function () {
    if (this.open) throw new DOMException("이미 열린 창", "InvalidStateError");
    this.open = true;
  };
  HTMLDialogElement.prototype.close = function () {
    if (!this.open) return;
    this.open = false;
    queueMicrotask(() => act(() => void this.dispatchEvent(new Event("close"))));
  };
});

afterEach(() => {
  cleanup();
  vi.useRealTimers();
  nav.pathname = "/";
  nav.push.mockReset();
  window.history.replaceState(null, "", "/");
  localStorage.clear();
  delete document.documentElement.dataset.theme;
});

describe("위쪽 메뉴", () => {
  it("로그인 전에는 로그인과 회원가입을 두고 로고는 공고로 간다", () => {
    renderShell(<SiteHeader />);

    expect(within(screen.getByRole("navigation")).getAllByRole("link")).toHaveLength(6);
    expect(screen.getByRole("link", { name: "로그인" })).toBeTruthy();
    expect(screen.getByRole("link", { name: "회원가입" })).toBeTruthy();
    expect(screen.queryByRole("link", { name: "알림" })).toBeNull();
    expect(screen.getByRole("link", { name: "최최종" }).getAttribute("href")).toBe("/jobs");
  });

  it("로그인하면 알림 종과 프로필을 두고 로고는 홈으로 간다", () => {
    renderShell(<SiteHeader />, USER);

    expect(screen.getByRole("link", { name: "알림" })).toBeTruthy();
    expect(screen.getByRole("button", { name: "마이페이지 열기" }).textContent).toBe("김김개발");
    expect(screen.queryByRole("link", { name: "로그인" })).toBeNull();
    expect(screen.getByRole("link", { name: "최최종" }).getAttribute("href")).toBe("/");
  });

  it.each([
    ["/", "홈"],
    ["/jobs", "공고"],
    ["/jobs/7", "공고"],
  ])("%s에서는 '%s'만 강조한다", (pathname, label) => {
    nav.pathname = pathname;
    renderShell(<SiteHeader />);

    const current = screen.getAllByRole("link").filter((link) => link.ariaCurrent === "page");
    expect(current.map((link) => link.textContent)).toEqual([label]);
  });

  it("밝은 화면과 어두운 화면을 바꾸고 저장한다", () => {
    renderShell(<SiteHeader />);
    const button = screen.getByRole("button", { name: "밝은·어두운 화면 바꾸기" });

    fireEvent.click(button);
    expect(document.documentElement.dataset.theme).toBe("dark");
    expect(localStorage.getItem("theme")).toBe("dark");

    fireEvent.click(button);
    expect(document.documentElement.dataset.theme).toBe("light");
    expect(localStorage.getItem("theme")).toBe("light");
  });
});

describe("로그인이 필요한 버튼", () => {
  function SaveButton({ onSave }: { onSave: () => void }) {
    const requireLogin = useRequireLogin();
    return (
      <button type="button" onClick={() => requireLogin(onSave)}>
        담기
        <LoginLock />
      </button>
    );
  }

  it("로그인 전에는 하지 않고 안내 창을 띄우며, 보던 주소를 들고 로그인으로 간다", () => {
    window.history.replaceState(null, "", "/jobs?q=서버&region=SEOUL");
    const save = vi.fn();
    renderShell(<SaveButton onSave={save} />);

    expect(screen.getByTitle("로그인이 필요해요")).toBeTruthy();
    fireEvent.click(screen.getByRole("button", { name: /담기/ }));
    expect(save).not.toHaveBeenCalled();

    const dialog = screen.getByRole("dialog", { name: "로그인이 필요한 기능이에요" });
    fireEvent.click(within(dialog).getByRole("button", { name: "로그인" }));
    const target = new URL(nav.push.mock.calls[0][0], "http://localhost");
    expect(target.pathname).toBe("/login");
    expect(decodeURI(target.searchParams.get("next") ?? "")).toBe("/jobs?q=서버&region=SEOUL");
    expect(screen.queryByRole("dialog")).toBeNull();
  });

  it("안내 창을 띄운 채 뒤로 가면 닫는다", () => {
    renderShell(<SaveButton onSave={vi.fn()} />);
    fireEvent.click(screen.getByRole("button", { name: /담기/ }));
    expect(screen.getByRole("dialog")).toBeTruthy();
    fireEvent.popState(window);
    expect(screen.queryByRole("dialog")).toBeNull();
  });

  it.each([
    ["/login?next=%2Fjobs%3Fq%3Da", "/signup?next=%2Fjobs%3Fq%3Da"],
    ["/login", "/signup"],
  ])("%s에서 회원가입으로 가면 %s가 된다", (here, expected) => {
    window.history.replaceState(null, "", here);
    renderShell(<SaveButton onSave={vi.fn()} />);
    fireEvent.click(screen.getByRole("button", { name: /담기/ }));
    fireEvent.click(screen.getByRole("button", { name: "회원가입" }));
    expect(nav.push).toHaveBeenCalledWith(expected);
  });

  it("로그인하면 바로 하고 자물쇠가 없다", () => {
    const save = vi.fn();
    renderShell(<SaveButton onSave={save} />, USER);

    fireEvent.click(screen.getByRole("button", { name: "담기" }));
    expect(save).toHaveBeenCalledOnce();
    expect(screen.queryByTitle("로그인이 필요해요")).toBeNull();
    expect(screen.queryByRole("dialog")).toBeNull();
  });
});

describe("내 데이터가 필요한 화면", () => {
  const gate = (
    <LoginGate title="내 문서" description="설명" ability="할 수 있는 일" sections={["이력서"]}>
      <p>내 이력서</p>
    </LoginGate>
  );

  it("로그인 전에는 틀과 안내만 보여 준다", () => {
    renderShell(gate);
    expect(screen.getByRole("heading", { name: "내 문서" })).toBeTruthy();
    expect(screen.getByText("할 수 있는 일")).toBeTruthy();
    expect(screen.getByRole("heading", { name: "이력서" })).toBeTruthy();
    expect(screen.queryByText("내 이력서")).toBeNull();
  });

  it("로그인하면 화면을 보여 준다", () => {
    renderShell(gate, USER);
    expect(screen.getByText("내 이력서")).toBeTruthy();
    expect(screen.queryByText("할 수 있는 일")).toBeNull();
  });
});

describe("확인 창", () => {
  function Page({ onDelete, pending }: { onDelete: () => void; pending?: boolean }) {
    const [open, setOpen] = useState(true);
    return (
      <ConfirmDialog
        open={open}
        onClose={() => setOpen(false)}
        title="문서를 지울까요?"
        description="버전 3개가 모두 지워지고 되돌릴 수 없어요."
        confirmLabel="삭제"
        onConfirm={onDelete}
        pending={pending}
      />
    );
  }

  const waysToClose = [
    () => fireEvent.click(screen.getByRole("button", { name: "취소" })),
    () => {
      fireEvent.pointerDown(screen.getByRole("dialog"));
      fireEvent.click(screen.getByRole("dialog"));
    },
    () => fireEvent(screen.getByRole("dialog"), new Event("cancel", { cancelable: true })),
  ];

  it("화면 낭독기가 제목에 이어 무엇이 지워지는지 읽게 한다", () => {
    render(<Page onDelete={vi.fn()} />);
    const id = screen.getByRole("dialog").getAttribute("aria-describedby");
    expect(document.getElementById(id!)?.textContent).toBe(
      "버전 3개가 모두 지워지고 되돌릴 수 없어요.",
    );
  });

  it("취소, 창 밖, Esc로 닫고 실행하지 않는다", () => {
    for (const close of waysToClose) {
      const onDelete = vi.fn();
      render(<Page onDelete={onDelete} />);
      close();
      expect(screen.queryByRole("dialog")).toBeNull();
      expect(onDelete).not.toHaveBeenCalled();
      cleanup();
    }
  });

  it("창 안에서 누르기 시작해 밖에서 떼면 닫지 않는다", () => {
    render(<Page onDelete={vi.fn()} />);
    fireEvent.pointerDown(screen.getByRole("heading"));
    fireEvent.click(screen.getByRole("dialog"));
    expect(screen.getByRole("dialog")).toBeTruthy();
  });

  it("기다리는 동안 다시 실행하거나 닫지 못한다. 브라우저가 억지로 닫아도 다시 연다", async () => {
    const onDelete = vi.fn();
    render(<Page onDelete={onDelete} pending />);
    fireEvent.click(screen.getByRole("button", { name: "삭제" }));
    expect(onDelete).not.toHaveBeenCalled();

    for (const close of waysToClose) {
      close();
      expect(screen.getByRole("dialog")).toBeTruthy();
    }
    await closeByBrowser();
    expect(screen.getByRole("dialog")).toBeTruthy();
  });
});

/** Esc를 거듭 누르면 브라우저가 `cancel`을 막아도 창을 닫는다. */
async function closeByBrowser() {
  await act(async () => screen.getByRole<HTMLDialogElement>("dialog").close());
}

describe("가운데 창", () => {
  it("다른 화면으로 가서 숨겨지면 닫고, 돌아와도 닫혀 있다", async () => {
    function Page() {
      const [open, setOpen] = useState(true);
      return (
        <Dialog open={open} onClose={() => setOpen(false)} title="일정 추가">
          내용
        </Dialog>
      );
    }
    const page = (mode: "visible" | "hidden") => (
      <Activity mode={mode}>
        <Page />
      </Activity>
    );
    const { rerender } = render(page("visible"));
    const dialog = screen.getByRole<HTMLDialogElement>("dialog");

    await act(async () => rerender(page("hidden")));
    expect(dialog.open).toBe(false);
    await act(async () => rerender(page("visible")));
    expect(dialog.open).toBe(false);
  });

  it("열린 채 사라져도 닫아서 키보드 위치를 돌려준다", () => {
    const { unmount } = render(
      <Dialog open onClose={vi.fn()} title="일정 추가">
        내용
      </Dialog>,
    );
    const dialog = screen.getByRole<HTMLDialogElement>("dialog");
    unmount();
    expect(dialog.open).toBe(false);
  });

  it("브라우저가 닫으면 알리고, 부르는 쪽이 닫지 않으면 다시 연다", async () => {
    const onClose = vi.fn();
    render(
      <Dialog open onClose={onClose} title="일정 추가">
        내용
      </Dialog>,
    );
    await closeByBrowser();
    expect(onClose).toHaveBeenCalledOnce();
    expect(screen.getByRole("dialog")).toBeTruthy();
  });
});

describe("로그인했는지 아직 모를 때", () => {
  it("로그인 안내를 보여 주지 않다가, 알게 되면 화면을 보여 준다", () => {
    const save = vi.fn();
    function Page() {
      const { setUser } = useSession();
      const requireLogin = useRequireLogin();
      return (
        <>
          <button onClick={() => requireLogin(save)}>담기</button>
          <button onClick={() => setUser(USER)}>되살림</button>
        </>
      );
    }
    renderShell(
      <>
        <SiteHeader />
        <LoginGate title="내 문서" description="설명" ability="할 수 있는 일" sections={[]}>
          내 이력서
        </LoginGate>
        <Page />
      </>,
      null,
      { restoring: true },
    );

    fireEvent.click(screen.getByText("담기"));
    expect(screen.queryByRole("dialog")).toBeNull();
    expect(screen.queryByText("할 수 있는 일")).toBeNull();
    expect(screen.queryByRole("link", { name: "로그인" })).toBeNull();
    expect(screen.queryByRole("button", { name: "마이페이지 열기" })).toBeNull();

    fireEvent.click(screen.getByText("되살림"));
    expect(screen.getByText("내 이력서")).toBeTruthy();
    expect(save).not.toHaveBeenCalled();
  });
});

describe("처음 그릴 때의 화면", () => {
  it.each([
    ["dark", "dark"],
    ["junk", "light"],
    [null, "light"],
  ])("저장한 값이 %s이면 %s로 그린다", (saved, expected) => {
    if (saved) localStorage.setItem("theme", saved);
    document.documentElement.dataset.theme = "light";
    new Function(THEME_SCRIPT)();
    expect(document.documentElement.dataset.theme).toBe(expected);
  });

  it("화면을 옮겼을 때만 본문을 움직이고, 끝나면 뗀다", () => {
    vi.useFakeTimers();
    const page = () => (
      <main>
        <EnterMotion />
      </main>
    );
    const { rerender } = render(page());
    const main = screen.getByRole("main");
    expect(main.className).toBe("");

    nav.pathname = "/jobs";
    rerender(page());
    expect(main.className).toBe("is-entering");
    act(() => vi.advanceTimersByTime(1200));
    expect(main.className).toBe("");
  });
});

describe("짧은 알림 글", () => {
  it("창보다 위에 그리고, 창이 떠 있으면 창 안에서도 읽어 준다", () => {
    const showPopover = vi.fn();
    HTMLElement.prototype.showPopover = showPopover;
    function Save() {
      const toast = useToast();
      return <button onClick={() => toast("코드가 맞지 않아요")}>확인</button>;
    }
    renderShell(
      <Dialog open onClose={vi.fn()} title="휴대폰 인증">
        <Save />
      </Dialog>,
    );
    const dialog = within(screen.getByRole("dialog"));
    expect(dialog.getByRole("status").textContent).toBe("");

    fireEvent.click(dialog.getByText("확인"));
    expect(dialog.getByRole("status").textContent).toBe("코드가 맞지 않아요");
    expect(showPopover).toHaveBeenCalledOnce();
    Reflect.deleteProperty(HTMLElement.prototype, "showPopover");
  });

  it("잠깐 보였다가 사라지고, 새 글이 오면 시간을 다시 잰다", () => {
    vi.useFakeTimers();
    let toast: (message: string) => void = () => {};
    function Grab() {
      const show = useToast();
      return <button onClick={() => (toast = show)}>잡기</button>;
    }
    renderShell(<Grab />);
    fireEvent.click(screen.getByText("잡기"));
    const isOn = () => document.querySelector(".toast")?.classList.contains("is-on");

    act(() => toast("저장했어요"));
    expect(screen.getByRole("status").textContent).toBe("저장했어요");
    act(() => vi.advanceTimersByTime(2000));
    act(() => toast("지웠어요"));
    act(() => vi.advanceTimersByTime(2000));
    expect(isOn()).toBe(true);
    act(() => vi.advanceTimersByTime(1000));
    expect(isOn()).toBe(false);
    // 화면에서 사라진 글을 화면 낭독기가 계속 읽지 않는다.
    expect(screen.getByRole("status").textContent).toBe("");
  });
});
