// @vitest-environment jsdom
import { act, cleanup, fireEvent, screen } from "@testing-library/react";
import Link from "next/link";
import { Activity, type ReactNode, useSyncExternalStore } from "react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";

import { posting } from "../_lib/fixture";
import { fail, fakeServer, ok, renderPage } from "../_lib/test-page";
import { JobList } from "./job-list";

// 주소창 대신 쓰는 값. router.replace 가 바꾸면 화면이 다시 그려진다.
const address = vi.hoisted(() => {
  const listeners = new Set<() => void>();
  return {
    query: "",
    /** 켜면 replace 를 바로 반영하지 않고 모아 둔다. 실제 화면에서는 주소가 늦게 바뀐다. */
    delayed: false,
    waiting: [] as string[],
    replace(href: string) {
      if (this.delayed) {
        this.waiting.push(href);
        return;
      }
      this.apply(href);
    },
    /** 모아 둔 것 가운데 가장 오래된 하나를 반영한다. */
    arrive() {
      this.apply(this.waiting.shift()!);
    },
    apply(href: string) {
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
  address.delayed = false;
  address.waiting = [];
});

afterEach(() => {
  vi.useRealTimers();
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

  it("기술 검색은 치기를 멈춘 뒤 한 번만 부른다", async () => {
    const calls = server();
    renderPage(<JobList />);
    press(/^기술/);
    await screen.findByRole("checkbox", { name: "Java" });
    const search = screen.getByRole("searchbox", { name: "기술 검색" });

    for (const value of ["K", "Ko", "Kot"]) {
      fireEvent.change(search, { target: { value } });
    }

    await vi.waitFor(() => expect(calls).toContain("/skills?query=Kot"));
    expect(calls.filter((call) => call.startsWith("/skills?"))).toEqual(["/skills?query=Kot"]);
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

describe("공고 목록: 주소가 늦게 반영될 때", () => {
  const box = () => screen.getByRole<HTMLInputElement>("searchbox", { name: "공고 검색" });
  const checked = (name: string) =>
    screen.getByRole<HTMLInputElement>("checkbox", { name }).checked;

  it("앞선 검색어가 늦게 도착해도 이어서 친 글자를 지우지 않는다", async () => {
    address.delayed = true;
    const calls = server();
    renderPage(<JobList />);

    type("개발");
    await vi.waitFor(() => expect(address.waiting).toHaveLength(1));
    type("개발자");
    act(() => address.arrive());

    expect(box().value).toBe("개발자");
    await vi.waitFor(() => expect(address.waiting).toHaveLength(1));
    act(() => address.arrive());
    expect(box().value).toBe("개발자");
    await vi.waitFor(() => expect(lastList(calls).get("query")).toBe("개발자"));
  });

  it("조건을 이어서 바꾸면 앞의 선택이 남는다", async () => {
    address.delayed = true;
    const calls = server();
    renderPage(<JobList />);

    press(/^경력/);
    pick("신입");
    expect(checked("신입")).toBe(true);
    pick("1~3년");
    act(() => address.arrive());

    expect(checked("신입")).toBe(true);
    expect(checked("1~3년")).toBe(true);
    act(() => address.arrive());
    expect(address.query).toBe("career=NEW&career=Y1_3");
    await vi.waitFor(() => expect(lastList(calls).getAll("careerRanges")).toEqual(["NEW", "Y1_3"]));
  });

  it("검색어가 반영되기 전에 조건을 골라도 검색어가 남는다", async () => {
    address.delayed = true;
    server();
    renderPage(<JobList />);

    type("개발");
    await vi.waitFor(() => expect(address.waiting).toHaveLength(1));
    press(/^경력/);
    pick("신입");

    expect(new URLSearchParams(address.waiting.at(-1)!.split("?")[1]).get("q")).toBe("개발");
  });

  it("반영을 기다리는 중에도 뒤로 가기는 따라간다", async () => {
    address.delayed = true;
    server();
    renderPage(<JobList />);
    type("개발");
    await vi.waitFor(() => expect(address.waiting).toHaveLength(1));

    act(() => address.apply("/jobs?q=서버"));

    expect(box().value).toBe("서버");
  });

  it("켰다 바로 끄고 뒤로 가면, 중간 주소가 건너뛰어졌어도 따라간다", () => {
    address.delayed = true;
    server();
    renderPage(<JobList />);
    press(/^경력/);
    pick("신입");
    pick("신입");
    // 라우터가 중간 주소를 건너뛰고 마지막 것(처음과 같은 주소)만 반영한다.
    act(() => address.apply(address.waiting.at(-1)!));

    act(() => {
      window.dispatchEvent(new PopStateEvent("popstate"));
      address.apply("/jobs?career=NEW");
    });

    expect(checked("신입")).toBe(true);
  });
});

describe("공고 목록: 검색을 보낸 직후, 주소가 바뀌기 전", () => {
  const box = () => screen.getByRole<HTMLInputElement>("searchbox", { name: "공고 검색" });
  const lastSent = () => new URLSearchParams(address.waiting.at(-1)!.split("?")[1]);

  /** 치기를 멈춘 때를 만든다. act 로 감싸지 않아 다음 동작이 곧바로 이어진다. */
  function send(value: string) {
    type(value);
    vi.advanceTimersByTime(300);
  }

  /** 경력 메뉴를 열어 둔 채 "개발"을 보낸다. */
  async function sent(page: ReactNode = <JobList />) {
    server();
    const view = renderPage(page);
    await screen.findByText("공고 1");
    press(/^경력/);
    address.delayed = true;
    vi.useFakeTimers({ toFake: ["setTimeout", "clearTimeout"] });
    send("개발");
    expect(address.waiting).toHaveLength(1);
    return view;
  }

  /** 위쪽 메뉴의 "공고"처럼 같은 창에서 옮기는 링크. 누른 것만 흉내 낸다. */
  const menu = (
    <Link href="/jobs" onClick={(event) => event.preventDefault()}>
      메뉴 공고
    </Link>
  );
  const withMenu = (
    <>
      {menu}
      <JobList />
    </>
  );
  const clickMenu = (init?: MouseEventInit) =>
    fireEvent.click(screen.getByRole("link", { name: "메뉴 공고" }), init);

  /** 방문 기록을 옮긴다. 라우터는 보낸 주소를 버리고 옮긴 곳을 보여 준다. */
  function travel(href: string) {
    act(() => {
      window.dispatchEvent(new PopStateEvent("popstate"));
      address.waiting = [];
      address.apply(href);
    });
  }

  it("더 친 글자를 지우지 않는다", async () => {
    await sent();

    type("개발자");

    expect(box().value).toBe("개발자");
  });

  it("지우면 빈 칸으로 남고 검색어를 뺀 주소를 보낸다", async () => {
    await sent();

    send("");

    expect(box().value).toBe("");
    expect(lastSent().get("q")).toBeNull();
  });

  it("조건을 골라도 검색어가 남는다", async () => {
    await sent();

    pick("신입");

    expect(box().value).toBe("개발");
    expect(lastSent().get("q")).toBe("개발");
  });

  it("검색어를 연달아 바꾸면 마지막 것이 남는다", async () => {
    await sent();

    send("개발자");
    pick("신입");
    act(() => address.arrive());

    expect(box().value).toBe("개발자");
    expect(lastSent().get("q")).toBe("개발자");
  });

  it("조건이 같은 방문 기록으로 옮기면, 버려진 검색어가 다음 조건에 붙지 않는다", async () => {
    await sent();

    travel("/jobs");
    pick("신입");

    expect(box().value).toBe("");
    expect(lastSent().toString()).toBe("career=NEW");
  });

  it("조건이 다른 방문 기록으로 뒤로, 앞으로 가면 그 주소를 따른다", async () => {
    await sent();

    travel("/jobs?q=서버");
    expect(box().value).toBe("서버");
    travel("/jobs?q=디자인");
    pick("신입");

    expect(box().value).toBe("디자인");
    expect(lastSent().get("q")).toBe("디자인");
  });

  it("주소가 같은 화면으로 가는 링크를 누르면, 버려진 검색어가 남지 않는다", async () => {
    await sent(withMenu);

    clickMenu();
    // 라우터는 보낸 주소를 버린다. 옮긴 주소는 처음과 같아 주소 값은 그대로다.
    address.waiting = [];
    act(() => address.apply("/jobs"));

    expect(box().value).toBe("");
    pick("신입");
    expect(lastSent().toString()).toBe("career=NEW");
  });

  it.each([{ metaKey: true }, { ctrlKey: true }, { shiftKey: true }, { button: 1 }])(
    "링크를 새 탭이나 새 창으로 열면(%o) 검색어는 그대로다",
    async (init) => {
      await sent(withMenu);

      clickMenu(init);

      expect(box().value).toBe("개발");
    },
  );

  it("검색어를 보내기 전에 링크를 누르면 보내지 않는다. 옮겨 가는 것을 되돌리지 않는다", async () => {
    server();
    renderPage(withMenu);
    await screen.findByText("공고 1");
    address.delayed = true;
    vi.useFakeTimers({ toFake: ["setTimeout", "clearTimeout"] });
    type("개발");

    clickMenu();
    act(() => void vi.advanceTimersByTime(300));

    expect(address.waiting).toEqual([]);
    expect(box().value).toBe("");
  });

  it("주소에 반영되기 전에 다른 화면에 갔다 오면, 버려진 검색어가 남지 않는다", async () => {
    const screenAt = (mode: "visible" | "hidden") => (
      <Activity mode={mode}>
        <JobList />
      </Activity>
    );
    const view = await sent(screenAt("visible"));

    // 다른 화면으로 옮기면 목록은 지워지지 않고 숨는다. 라우터는 보낸 주소를 버린다.
    act(() => view.rerenderPage(screenAt("hidden")));
    address.waiting = [];
    act(() => view.rerenderPage(screenAt("visible")));

    expect(box().value).toBe("");
  });
});

describe("공고 목록: 새 조건의 응답을 기다릴 때", () => {
  /** `검색어` 가 든 요청의 응답은 release 를 부를 때까지 보류한다. */
  function slowServer(keyword: string, ids: number[]) {
    let release = () => {};
    const held = new Promise<void>((resolve) => (release = resolve));
    server((url) => ok(page(url.searchParams.get("query") === "없음" ? [] : ids)));
    const answer = globalThis.fetch;
    vi.stubGlobal("fetch", async (input: string, init?: RequestInit) => {
      if (new URL(input).searchParams.get("query") === keyword) {
        await held;
      }
      return answer(input, init);
    });
    return () => release();
  }

  it("결과 0건에서 검색어를 바꾸면 응답 전에는 없다고 하지 않는다", async () => {
    address.query = "q=없음";
    const release = slowServer("있음", [1]);
    renderPage(<JobList />);
    await screen.findByText("'없음'가 들어간 공고가 없어요");

    act(() => address.apply("/jobs?q=있음"));

    expect(screen.queryByText(/들어간 공고가 없어요/)).toBeNull();
    expect(screen.getByRole("status", { name: "불러오는 중" })).toBeTruthy();
    release();
    expect(await screen.findByText("공고 1")).toBeTruthy();
  });

  it("이전 목록이 보이는 동안에는 찾는 중이라고 알린다", async () => {
    const release = slowServer("있음", [1]);
    renderPage(<JobList />);
    await screen.findByText("공고 1");

    act(() => address.apply("/jobs?q=있음"));

    expect(screen.getByRole("status").textContent).toBe("찾는 중이에요");
    expect(screen.getByText("공고 1")).toBeTruthy();
    release();
    await vi.waitFor(() => expect(screen.queryByRole("status")).toBeNull());
  });
});

describe("공고 목록: 조건 메뉴", () => {
  /** 보기 목록 요청이 broken 이면 실패하게 한다. */
  function breakable(path: "/regions" | "/skills") {
    const state = { broken: true };
    server();
    const answer = globalThis.fetch;
    vi.stubGlobal("fetch", async (input: string, init?: RequestInit) =>
      state.broken && new URL(input).pathname.endsWith(path)
        ? fail(500, "ERROR", "보기를 못 불렀어요")
        : answer(input, init),
    );
    return state;
  }

  it.each([
    ["/regions", /^지역/, "서울"],
    ["/skills", /^기술/, "Java"],
  ] as const)("%s 가 실패하면 알리고 다시 시도한다", async (path, menu, option) => {
    const state = breakable(path);
    renderPage(<JobList />);
    press(menu);
    expect(await screen.findByText("보기를 못 불렀어요")).toBeTruthy();

    state.broken = false;
    press("다시 시도");

    expect(await screen.findByRole("checkbox", { name: option })).toBeTruthy();
  });

  it("불러오는 중과 검색 결과 없음을 구분한다", async () => {
    server();
    renderPage(<JobList />);
    press(/^기술/);
    const menu = screen.getByRole("group", { name: "기술 고르기" });
    expect(menu.querySelector('[role="status"]')).toBeTruthy();
    expect(screen.queryByText("찾는 기술이 없어요")).toBeNull();
    await screen.findByRole("checkbox", { name: "Java" });

    fireEvent.change(screen.getByRole("searchbox", { name: "기술 검색" }), {
      target: { value: "zzz" },
    });

    expect(await screen.findByText("찾는 기술이 없어요")).toBeTruthy();
  });

  it("검색 결과가 없던 뒤 다시 치면, 부르기 전에는 없다고 하지 않는다", async () => {
    server();
    renderPage(<JobList />);
    press(/^기술/);
    const search = screen.getByRole("searchbox", { name: "기술 검색" });
    fireEvent.change(search, { target: { value: "zzz" } });
    await screen.findByText("찾는 기술이 없어요");

    fireEvent.change(search, { target: { value: "Kot" } });

    expect(screen.queryByText("찾는 기술이 없어요")).toBeNull();
    expect(await screen.findByRole("checkbox", { name: "Kotlin" })).toBeTruthy();
  });

  it("Esc 로 닫으면 열었던 버튼으로 초점이 돌아온다", () => {
    server();
    renderPage(<JobList />);
    const opener = screen.getByRole("button", { name: /^경력/ });
    fireEvent.click(opener);
    screen.getByRole("checkbox", { name: "신입" }).focus();

    fireEvent.keyDown(document, { key: "Escape" });

    expect(document.activeElement).toBe(opener);
  });
});
