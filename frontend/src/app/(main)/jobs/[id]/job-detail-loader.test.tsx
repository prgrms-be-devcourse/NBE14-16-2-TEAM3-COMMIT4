// @vitest-environment jsdom
import { cleanup, fireEvent, screen } from "@testing-library/react";
import { afterEach, describe, expect, it, vi } from "vitest";

import { LoginPromptProvider } from "@/components/login-prompt";
import { ToastProvider } from "@/components/toast";

import { posting } from "../_lib/fixture";
import { rememberList } from "../_lib/last-list";
import { fail, fakeServer, ok, renderPage } from "../_lib/test-page";
import { JobDetailLoader } from "./job-detail-loader";

// 로그인 안내 창이 쓴다. 앱 밖에서는 라우터가 없다.
vi.mock("next/navigation", () => ({ useRouter: () => ({}) }));

const loader = (id: string) => (
  <ToastProvider>
    <LoginPromptProvider>
      <JobDetailLoader id={id} />
    </LoginPromptProvider>
  </ToastProvider>
);

afterEach(() => {
  cleanup();
  vi.unstubAllGlobals();
});

const notFound = () => screen.findByText("찾는 공고가 없어요");

describe("공고 상세 불러오기", () => {
  it("토큰 없이 불러 상세를 보여 준다", async () => {
    const calls = fakeServer(() => ok(posting()));
    renderPage(loader("7"));

    expect(await screen.findByRole("heading", { name: "채움소프트" })).toBeTruthy();
    expect(calls).toEqual(["/postings/7"]);
  });

  it("없는 공고는 알리고 목록으로 보내며, 다시 부르지 않는다", async () => {
    const calls = fakeServer(() => fail(404, "NOT_FOUND", "찾는 대상이 없어요."));
    renderPage(loader("999"));

    expect(await notFound()).toBeTruthy();
    expect(screen.getByRole("link", { name: "공고 보러 가기" }).getAttribute("href")).toBe("/jobs");
    expect(calls).toHaveLength(1);
  });

  it("없는 공고에서 목록으로 갈 때도 마지막에 본 조건을 남긴다", async () => {
    rememberList("q=java");
    fakeServer(() => fail(404, "NOT_FOUND", "찾는 대상이 없어요."));
    renderPage(loader("999"));

    expect(await notFound()).toBeTruthy();
    expect(screen.getByRole("link", { name: "공고 보러 가기" }).getAttribute("href")).toBe(
      "/jobs?q=java",
    );
    rememberList("");
  });

  it("숫자가 아닌 id 는 부르지 않는다", async () => {
    const calls = fakeServer(() => ok(posting()));
    renderPage(loader("abc"));

    expect(await notFound()).toBeTruthy();
    expect(calls).toEqual([]);
  });

  it("서버의 정수 범위를 넘는 id 는 부르지 않는다", async () => {
    const calls = fakeServer(() => ok(posting()));
    renderPage(loader("9223372036854775808"));

    expect(await notFound()).toBeTruthy();
    expect(calls).toEqual([]);
  });

  it("그 밖의 오류는 서버 메시지를 보여 주고 다시 시도한다", async () => {
    let broken = true;
    fakeServer(() => (broken ? fail(500, "ERROR", "잠시 뒤에 다시 해 주세요.") : ok(posting())));
    renderPage(loader("7"));
    expect(await screen.findByText("잠시 뒤에 다시 해 주세요.")).toBeTruthy();

    broken = false;
    fireEvent.click(screen.getByRole("button", { name: "다시 시도" }));

    expect(await screen.findByRole("heading", { name: "채움소프트" })).toBeTruthy();
  });
});
