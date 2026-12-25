// @vitest-environment jsdom
import { act, cleanup, fireEvent, render, screen, within } from "@testing-library/react";
import { type ReactNode, useState } from "react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";

import { SessionProvider, type SessionUser } from "@/lib/auth/session";

import { ConfirmDialog } from "./confirm-dialog";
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

function renderShell(children: ReactNode, user: SessionUser | null = null) {
  return render(
    <SessionProvider initialUser={user}>
      <ToastProvider>
        <LoginPromptProvider>{children}</LoginPromptProvider>
      </ToastProvider>
    </SessionProvider>,
  );
}

beforeEach(() => {
  // jsdom에는 창을 여닫는 기능이 없다.
  HTMLDialogElement.prototype.showModal = function () {
    this.open = true;
  };
  HTMLDialogElement.prototype.close = function () {
    this.open = false;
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

  it("취소, 창 밖, Esc로 닫고 실행하지 않는다", () => {
    const close = [
      () => fireEvent.click(screen.getByRole("button", { name: "취소" })),
      () => {
        fireEvent.pointerDown(screen.getByRole("dialog"));
        fireEvent.click(screen.getByRole("dialog"));
      },
      () => fireEvent(screen.getByRole("dialog"), new Event("cancel", { cancelable: true })),
    ];
    for (const act of close) {
      const onDelete = vi.fn();
      render(<Page onDelete={onDelete} />);
      act();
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

  it("기다리는 동안 실행 버튼을 막는다", () => {
    const onDelete = vi.fn();
    render(<Page onDelete={onDelete} pending />);
    fireEvent.click(screen.getByRole("button", { name: "삭제" }));
    expect(onDelete).not.toHaveBeenCalled();
  });
});

describe("짧은 알림 글", () => {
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
    expect(screen.getByText("저장했어요")).toBeTruthy();
    act(() => vi.advanceTimersByTime(2000));
    act(() => toast("지웠어요"));
    act(() => vi.advanceTimersByTime(2000));
    expect(isOn()).toBe(true);
    act(() => vi.advanceTimersByTime(1000));
    expect(isOn()).toBe(false);
  });
});
