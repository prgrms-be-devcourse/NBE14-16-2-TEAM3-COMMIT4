// @vitest-environment jsdom
import { cleanup, fireEvent, screen } from "@testing-library/react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";

import { LoginPromptProvider } from "@/components/login-prompt";

import { posting } from "../../jobs/_lib/fixture";
import { renderPage } from "../../jobs/_lib/test-page";
import { options } from "../_lib/fixture";
import { AnalyzeButton } from "./analyze-button";

const router = { push: vi.fn() };
vi.mock("next/navigation", () => ({ useRouter: () => router }));

const USER = { id: 1, email: "a@b.c", nickname: "지원", careerProfileFilled: false };

const ok = (data: unknown) => Response.json({ success: true, data });
const fail = (status: number, code: string, message: string, details = {}) =>
  Response.json({ error: { code, message, details } }, { status });

let calls: string[];
let answers: Record<string, () => Response>;

beforeEach(() => {
  HTMLDialogElement.prototype.showModal = function () {
    this.open = true;
  };
  HTMLDialogElement.prototype.close = function () {
    this.open = false;
  };
  calls = [];
  answers = {
    "GET /analyses/options": () => ok(options()),
    "GET /analyses/current": () => ok(null),
    "GET /postings/7": () => ok(posting()),
  };
  vi.stubGlobal("fetch", async (input: string, init?: RequestInit) => {
    const url = new URL(input);
    const key = `${init?.method ?? "GET"} ${url.pathname.replace("/api/v1", "")}`;
    calls.push(key);
    return answers[key]();
  });
});

afterEach(() => {
  cleanup();
  vi.unstubAllGlobals();
  router.push.mockReset();
});

function show(user: typeof USER | null = USER) {
  renderPage(
    <LoginPromptProvider>
      <AnalyzeButton postingId={7} />
    </LoginPromptProvider>,
    user,
  );
}

const openButton = () => screen.getByRole("button", { name: /맞춤 서류 분석하기/ });

async function openDialog() {
  show();
  fireEvent.click(openButton());
  await screen.findByLabelText("이력서");
}

const select = (name: string) => screen.getByLabelText<HTMLSelectElement>(name);
const submit = () => screen.getByRole<HTMLButtonElement>("button", { name: "분석하기" });

describe("분석 창 열기", () => {
  it("로그인 전에는 자물쇠가 붙고, 누르면 로그인 안내만 띄운다", () => {
    show(null);
    expect(openButton().querySelector("svg")).toBeTruthy();

    fireEvent.click(openButton());

    expect(screen.getByText("로그인이 필요한 기능이에요")).toBeTruthy();
    expect(calls).toEqual([]);
  });

  it("공고, 남은 횟수, 종류마다 처음 값을 보여 준다", async () => {
    await openDialog();

    expect(screen.getByText("오늘 남은 횟수 3 / 5")).toBeTruthy();
    expect(await screen.findByText("채움소프트 · 백엔드 개발자")).toBeTruthy();
    expect(select("이력서").value).toBe("DOCUMENT_VERSION:11");
    expect(select("포트폴리오").value).toBe("APPLICATION_VERSION:21");
    expect(select("자기소개서").value).toBe("");
    expect(submit().disabled).toBe(false);
    expect(
      screen.getByText(
        "직접 고른 내용은 그 문서를 대표(베이스)로 정했을 때만 추천 점수에 들어가요.",
      ),
    ).toBeTruthy();
  });

  it("하나도 고르지 않으면 분석할 수 없다", async () => {
    await openDialog();

    fireEvent.change(select("이력서"), { target: { value: "" } });
    fireEvent.change(select("포트폴리오"), { target: { value: "" } });

    expect(submit().disabled).toBe(true);
  });

  it("못 읽은 문서는 고를 수 없고 이유를 적는다", async () => {
    await openDialog();

    const unreadable = screen.getByRole<HTMLOptionElement>("option", { name: "스캔 이력서 v1" });
    expect(unreadable.disabled).toBe(true);
    expect(screen.getByText("스캔 이력서 v1 · 글자를 읽지 못한 파일이에요")).toBeTruthy();
  });

  it("오늘 횟수를 다 썼으면 막고 언제 다시 차는지 알린다", async () => {
    answers["GET /analyses/options"] = () => ok(options({ usage: { limit: 5, remaining: 0 } }));
    await openDialog();

    expect(submit().disabled).toBe(true);
    expect(screen.getByText("오늘 횟수를 다 썼어요. 자정에 다시 채워져요.")).toBeTruthy();
  });

  it("요건 정리가 안 된 공고는 열자마자 알리고 원문을 잇는다", async () => {
    const message = "이 공고는 아직 요건이 정리되지 않아 분석할 수 없어요.";
    answers["GET /analyses/options"] = () => fail(409, "REQUIREMENTS_NOT_READY", message);
    show();
    fireEvent.click(openButton());

    expect(await screen.findByText(message)).toBeTruthy();
    const link = await screen.findByRole("link", { name: "원문 보기" });
    expect(link.getAttribute("href")).toBe("https://example.com/jobs/7");
    expect(screen.queryByRole("button", { name: "분석하기" })).toBeNull();
    expect(calls.filter((call) => call === "GET /analyses/options")).toHaveLength(1);
  });

  it("처음 값을 못 읽으면 다시 시도할 수 있다", async () => {
    answers["GET /analyses/options"] = () => fail(404, "NOT_FOUND", "찾는 대상이 없어요.");
    show();
    fireEvent.click(openButton());

    expect(await screen.findByText("찾는 대상이 없어요.")).toBeTruthy();
    expect(screen.getByRole("button", { name: "다시 시도" })).toBeTruthy();
  });
});
