// @vitest-environment jsdom
import { act, cleanup, fireEvent, screen } from "@testing-library/react";
import { useSyncExternalStore } from "react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";

import { posting } from "../_lib/fixture";
import { fail, fakeServer, ok, renderPage } from "../_lib/test-page";
import { JobList } from "./job-list";

// 주소창 대신 쓰는 값. router.replace 가 바꾸면 화면이 다시 그려진다.
const address = vi.hoisted(() => {
  const listeners = new Set<() => void>();
  return {
    query: "",
    replace(href: string) {
      this.query = href.split("?")[1] ?? "";
      listeners.forEach((listener) => listener());
    },
    subscribe(listener: () => void) {
      listeners.add(listener);
      return () => listeners.delete(listener);
    },
  };
});

vi.mock("next/navigation", () => ({
  useRouter: () => ({ replace: (href: string) => address.replace(href) }),
  useSearchParams: () => {
    const query = useSyncExternalStore(address.subscribe, () => address.query);
    return new URLSearchParams(query);
  },
}));

const page = (ids: number[], totalCount = ids.length, nextCursor: string | null = null) => ({
  items: ids.map((id) => posting({ id, title: `공고 ${id}` })),
  nextCursor,
  hasNext: nextCursor !== null,
  totalCount,
});

/** 목록 말고 고를 보기를 부르는 요청에도 답한다. */
function server(list: (url: URL) => Response = () => ok(page([1, 2]))) {
  return fakeServer((url) => {
    if (url.pathname.endsWith("/regions")) {
      return ok([{ id: 1, name: "서울" }]);
    }
    if (url.pathname.endsWith("/skills")) {
      const skills = [
        { id: 3, name: "Java", maxScore: null },
        { id: 4, name: "Kotlin", maxScore: null },
      ];
      const query = url.searchParams.get("query");
      return ok(skills.filter((skill) => !query || skill.name.includes(query)));
    }
    return list(url);
  });
}

beforeEach(() => {
  address.query = "";
});

afterEach(() => {
  cleanup();
  vi.unstubAllGlobals();
});

describe("공고 목록: 로그인 없이 보기", () => {
  it("토큰 없이 불러 카드와 공고 수를 보여 준다", async () => {
    const calls = server();
    renderPage(<JobList />);

    expect(await screen.findByText("공고 1")).toBeTruthy();
    expect(screen.getByText("공고 2")).toBeTruthy();
    expect(screen.getByText("2개")).toBeTruthy();
    expect(calls).toContain("/postings");
  });

  it("추천 공고와 담은 공고는 잠겨 있고, 주소에 있어도 보내지 않는다", async () => {
    address.query = "view=saved";
    const calls = server();
    renderPage(<JobList />);
    await screen.findByText("공고 1");

    for (const name of [/추천 공고/, /담은 공고/]) {
      expect(screen.getByRole<HTMLButtonElement>("button", { name }).disabled).toBe(true);
    }
    expect(calls).toContain("/postings");
  });

  it("불러오지 못하면 서버 메시지를 보여 주고 다시 시도한다", async () => {
    let broken = true;
    server(() => (broken ? fail(500, "ERROR", "잠시 뒤에 다시 해 주세요.") : ok(page([1]))));
    renderPage(<JobList />);

    expect(await screen.findByText("잠시 뒤에 다시 해 주세요.")).toBeTruthy();
    broken = false;
    screen.getByRole("button", { name: "다시 시도" }).click();
    expect(await screen.findByText("공고 1")).toBeTruthy();
  });
});

const type = (value: string) =>
  fireEvent.change(screen.getByRole("searchbox", { name: "공고 검색" }), { target: { value } });

describe("공고 목록: 검색", () => {
  it("검색어를 넣으면 그 조건으로 부르고, 결과가 없으면 알린다", async () => {
    const calls = server((url) => ok(page(url.searchParams.has("query") ? [] : [1])));
    renderPage(<JobList />);
    await screen.findByText("공고 1");

    type("백엔드");

    expect(await screen.findByText("'백엔드'가 들어간 공고가 없어요")).toBeTruthy();
    expect(calls).toContain("/postings?query=백엔드");
    // 치는 동안에는 부르지 않는다.
    expect(calls.filter((call) => call.includes("query="))).toHaveLength(1);
  });

  it("한 글자면 부르지 않고 안내한다", async () => {
    const calls = server();
    renderPage(<JobList />);
    await screen.findByText("공고 1");

    type("백");

    expect(screen.getByText("두 글자부터 찾아요")).toBeTruthy();
    await new Promise((resolve) => setTimeout(resolve, 400));
    expect(calls.filter((call) => call.startsWith("/postings"))).toEqual(["/postings"]);
    expect(screen.getByText("공고 1")).toBeTruthy();
  });

  it("주소의 검색어를 입력칸에 채우고, 주소가 바뀌면 따라간다", async () => {
    address.query = "q=서버";
    server();
    renderPage(<JobList />);
    const box = screen.getByRole<HTMLInputElement>("searchbox", { name: "공고 검색" });
    expect(box.value).toBe("서버");

    act(() => address.replace("/jobs"));

    expect(box.value).toBe("");
  });
});

const press = (name: string | RegExp) => fireEvent.click(screen.getByRole("button", { name }));

const pick = (name: string) => fireEvent.click(screen.getByRole("checkbox", { name }));

/** 마지막으로 목록을 부른 조건 */
const lastList = (calls: string[]) =>
  new URLSearchParams(
    calls
      .filter((call) => call.startsWith("/postings"))
      .at(-1)
      ?.split("?")[1] ?? "",
  );

describe("공고 목록: 조건", () => {
  it("경력, 지역, 기술, 직무를 고르면 그 조건으로 부르고 칩을 보여 준다", async () => {
    const calls = server();
    renderPage(<JobList />);
    await screen.findByText("공고 1");

    press(/^경력/);
    pick("신입");
    press(/^지역/);
    fireEvent.click(await screen.findByRole("checkbox", { name: "서울" }));
    press(/^기술/);
    await screen.findByRole("checkbox", { name: "Java" });
    pick("Java");
    press(/^직무/);
    pick("백엔드");

    await vi.waitFor(() => expect(lastList(calls).get("jobCategories")).toBe("BACKEND"));
    expect(lastList(calls).get("careerRanges")).toBe("NEW");
    expect(lastList(calls).get("regionIds")).toBe("1");
    expect(lastList(calls).get("skillIds")).toBe("3");
    for (const name of ["경력 신입", "지역 서울", "기술 Java", "직무 백엔드"]) {
      expect(screen.getByRole("button", { name: `${name} 빼기` })).toBeTruthy();
    }
  });

  it("기술은 검색해서 찾는다", async () => {
    const calls = server();
    renderPage(<JobList />);
    press(/^기술/);
    await screen.findByRole("checkbox", { name: "Java" });

    fireEvent.change(screen.getByRole("searchbox", { name: "기술 검색" }), {
      target: { value: "Kot" },
    });

    await vi.waitFor(() => expect(screen.queryByRole("checkbox", { name: "Java" })).toBeNull());
    expect(await screen.findByRole("checkbox", { name: "Kotlin" })).toBeTruthy();
    expect(calls).toContain("/skills?query=Kot");
  });

  it("칩 하나를 빼거나 모두 지운다. 검색어는 남는다", async () => {
    address.query = "q=서버&career=NEW&career=Y1_3&job=DATA";
    const calls = server();
    renderPage(<JobList />);
    await screen.findByText("공고 1");

    press("경력 신입 빼기");
    await vi.waitFor(() => expect(lastList(calls).getAll("careerRanges")).toEqual(["Y1_3"]));

    press("모두 지우기");
    await vi.waitFor(() => expect(lastList(calls).toString()).toBe("query=%EC%84%9C%EB%B2%84"));
    expect(screen.queryByRole("button", { name: /빼기$/ })).toBeNull();
  });

  it("마감 공고 숨기기를 끄고 다시 켠다", async () => {
    const calls = server();
    renderPage(<JobList />);
    const toggle = screen.getByRole("switch", { name: "마감 공고 숨기기" });
    expect(toggle.getAttribute("aria-checked")).toBe("true");

    fireEvent.click(toggle);
    await vi.waitFor(() => expect(lastList(calls).get("hideClosed")).toBe("false"));

    fireEvent.click(toggle);
    await vi.waitFor(() => expect(toggle.getAttribute("aria-checked")).toBe("true"));
    expect(address.query).toBe("");
  });

  it("조건에 맞는 공고가 없으면 알리고 모두 지울 수 있다", async () => {
    address.query = "career=NEW";
    server((url) => ok(page(url.searchParams.has("careerRanges") ? [] : [1])));
    renderPage(<JobList />);
    expect(await screen.findByText("조건에 맞는 공고가 없어요")).toBeTruthy();

    press("모두 지우기");

    expect(await screen.findByText("공고 1")).toBeTruthy();
  });

  it("펼친 메뉴는 Esc 와 바깥 누르기로 닫힌다", () => {
    server();
    renderPage(<JobList />);
    press(/^경력/);
    fireEvent.keyDown(document, { key: "Escape" });
    expect(screen.queryByRole("checkbox", { name: "신입" })).toBeNull();

    press(/^경력/);
    fireEvent.pointerDown(document.body);
    expect(screen.queryByRole("checkbox", { name: "신입" })).toBeNull();
  });
});

describe("공고 목록: 더 보기", () => {
  const two = (url: URL) =>
    ok(url.searchParams.get("cursor") ? page([3], 3) : page([1, 2], 3, "2027-01-01_2"));

  it("남은 수를 보여 주고, 누르면 cursor 로 이어 붙인다", async () => {
    const calls = server(two);
    renderPage(<JobList />);
    await screen.findByText("공고 1");

    press("더 보기 1개 남음");

    expect(await screen.findByText("공고 3")).toBeTruthy();
    expect(screen.getByText("공고 1")).toBeTruthy();
    expect(calls).toContain("/postings?cursor=2027-01-01_2");
    expect(screen.queryByRole("button", { name: /더 보기/ })).toBeNull();
  });

  it("더 보기가 실패해도 받은 목록은 남고 다시 시도할 수 있다", async () => {
    let broken = true;
    server((url) =>
      broken && url.searchParams.has("cursor") ? fail(500, "ERROR", "실패") : two(url),
    );
    renderPage(<JobList />);
    await screen.findByText("공고 1");

    press("더 보기 1개 남음");
    const retry = await screen.findByRole("button", { name: "다시 시도" });
    expect(screen.getByText("공고 2")).toBeTruthy();

    broken = false;
    fireEvent.click(retry);
    expect(await screen.findByText("공고 3")).toBeTruthy();
  });
});
