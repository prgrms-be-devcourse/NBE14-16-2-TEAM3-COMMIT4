// @vitest-environment jsdom
import { cleanup, fireEvent, screen } from "@testing-library/react";
import {
  act as reactAct,
  Activity,
  createContext,
  type ReactNode,
  startTransition,
  use,
  useContext,
  useEffect,
  useLayoutEffect,
  useState,
} from "react";
import { flushSync } from "react-dom";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";

import { LoginPromptProvider } from "@/components/login-prompt";
import { startNavigation } from "@/lib/navigation-start";

import { posting } from "../_lib/fixture";
import { fail, fakeServer, ok, renderPage } from "../_lib/test-page";
import { JobDetail } from "../[id]/job-detail";
import { JobList } from "./job-list";

// 주소창과 라우터 대신 쓰는 것. Next 처럼 replace 는 transition 안에서 주소 상태를 바꾸고,
// 도착하기 전에는 그 transition 이 끝나지 않는다. 새 이동은 기다리던 것을 버린다.
const address = vi.hoisted(() => ({
  query: "",
  /** 켜면 replace 를 바로 반영하지 않는다. 실제 화면에서는 주소가 늦게 바뀐다. */
  delayed: false,
  waiting: [] as string[],
  // eslint-disable-next-line @typescript-eslint/no-unused-vars
  set: (_route: Route) => {},
  /** 라우터가 새 주소를 화면에 반영하면 부른다. */
  shown: () => {},
  replace(href: string) {
    if (this.delayed) {
      this.waiting.push(href);
      this.set(new Promise<never>(() => {}));
      return;
    }
    return this.apply(href);
  },
  /** 모아 둔 것 가운데 가장 오래된 것이 도착한다. 뒤에 보낸 것이 있으면 버려진 것이라 아무 일도 없다. */
  arrive() {
    const href = this.waiting.shift()!;
    return this.waiting.length === 0 ? this.apply(href) : undefined;
  },
  apply(href: string) {
    this.waiting = [];
    this.query = href.split("?")[1] ?? "";
    const shown = new Promise<void>((resolve) => (this.shown = resolve));
    // 같은 주소로 옮겨도 반영을 알 수 있게 매번 새 객체를 넣는다.
    startTransition(() => this.set({ query: this.query }));
    return shown;
  },
}));

type Route = { query: string } | Promise<never>;

const Query = createContext("");

/**
 * `act` 대신 쓴다. 대기 중인 transition 은 `act` 안에서 새 이동을 반영하지 못해 beforeEach 에서 act 환경을 끈다.
 *
 * 누르기와 입력의 갱신은 React 가 마이크로태스크에서 처리하므로 그것만 비운다. 주소 이동은 `address.apply` 가
 * 화면에 반영될 때 끝나는 약속을 돌려준다.
 */
async function act(run: () => unknown) {
  await run();
  await Promise.resolve();
}

vi.mock("next/navigation", () => ({
  useRouter: () => ({ replace: (href: string) => address.replace(href) }),
  useSearchParams: () => new URLSearchParams(useContext(Query)),
}));

function Router({ children }: { children: ReactNode }) {
  const [route, setRoute] = useState<Route>({ query: address.query });
  useLayoutEffect(() => {
    address.set = setRoute;
  }, []);
  const { query } = route instanceof Promise ? use(route) : route;
  useEffect(() => address.shown(), [route]);
  return <Query value={query}>{children}</Query>;
}

// eslint-disable-next-line @typescript-eslint/no-unused-vars
let setHidden = (_hidden: boolean) => {};

/** 다른 화면으로 옮기면 Next 는 화면을 지우지 않고 Activity 로 숨긴다(cacheComponents). */
function Hideable({ children }: { children: ReactNode }) {
  const [hidden, set] = useState(false);
  useLayoutEffect(() => {
    setHidden = set;
  }, []);
  return <Activity mode={hidden ? "hidden" : "visible"}>{children}</Activity>;
}

const hide = () => act(() => flushSync(() => setHidden(true)));
const comeBack = () => act(() => flushSync(() => setHidden(false)));

function show(page: ReactNode) {
  renderPage(
    <LoginPromptProvider>
      <Router>{page}</Router>
    </LoginPromptProvider>,
  );
}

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
  vi.stubGlobal("IS_REACT_ACT_ENVIRONMENT", false);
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
    show(<JobList />);

    expect(await screen.findByText("공고 1")).toBeTruthy();
    expect(screen.getByText("공고 2")).toBeTruthy();
    expect(screen.getByText("2개")).toBeTruthy();
    expect(calls).toContain("/postings");
  });

  it("담은 공고는 잠겨 있고, 주소에 있어도 보내지 않는다", async () => {
    address.query = "view=saved";
    const calls = server();
    show(<JobList />);
    await screen.findByText("공고 1");

    const saved = screen.getByRole<HTMLButtonElement>("button", { name: /담은 공고/ });
    expect(saved.disabled).toBe(true);
    expect(calls).toContain("/postings");
  });

  it("불러오지 못하면 서버 메시지를 보여 주고 다시 시도한다", async () => {
    let broken = true;
    server(() => (broken ? fail(500, "ERROR", "잠시 뒤에 다시 해 주세요.") : ok(page([1]))));
    show(<JobList />);

    expect(await screen.findByText("잠시 뒤에 다시 해 주세요.")).toBeTruthy();
    broken = false;
    screen.getByRole("button", { name: "다시 시도" }).click();
    expect(await screen.findByText("공고 1")).toBeTruthy();
  });
});

/** 검색창에 값을 넣기만 한다. */
function typeNow(value: string) {
  const box = screen.getByRole("searchbox", { name: "공고 검색" });
  // React 가 입력을 알아채도록 원래 setter 로 값을 넣는다.
  Object.getOwnPropertyDescriptor(HTMLInputElement.prototype, "value")!.set!.call(box, value);
  box.dispatchEvent(new Event("input", { bubbles: true }));
}

const type = (value: string) => act(() => typeNow(value));

describe("공고 목록: 검색", () => {
  it("검색어를 넣으면 그 조건으로 부르고, 결과가 없으면 알린다", async () => {
    const calls = server((url) => ok(page(url.searchParams.has("query") ? [] : [1])));
    show(<JobList />);
    await screen.findByText("공고 1");

    await type("백엔드");

    expect(await screen.findByText("'백엔드'가 들어간 공고가 없어요")).toBeTruthy();
    expect(calls).toContain("/postings?query=백엔드");
    // 치는 동안에는 부르지 않는다.
    expect(calls.filter((call) => call.includes("query="))).toHaveLength(1);
  });

  it("한 글자면 부르지 않고 안내한다", async () => {
    const calls = server();
    show(<JobList />);
    await screen.findByText("공고 1");

    await type("백");

    expect(screen.getByText("두 글자부터 찾아요")).toBeTruthy();
    await new Promise((resolve) => setTimeout(resolve, 400));
    expect(calls.filter((call) => call.startsWith("/postings"))).toEqual(["/postings"]);
    expect(screen.getByText("공고 1")).toBeTruthy();
  });

  it("주소의 검색어를 입력칸에 채우고, 주소가 바뀌면 따라간다", async () => {
    address.query = "q=서버";
    server();
    show(<JobList />);
    const box = screen.getByRole<HTMLInputElement>("searchbox", { name: "공고 검색" });
    expect(box.value).toBe("서버");

    await act(async () => address.replace("/jobs"));

    expect(box.value).toBe("");
  });
});

const press = (name: string | RegExp) => act(() => screen.getByRole("button", { name }).click());

const pick = (name: string) => act(() => screen.getByRole("checkbox", { name }).click());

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
    show(<JobList />);
    await screen.findByText("공고 1");

    await press(/^경력.*▾$/);
    await pick("신입");
    await press(/^지역/);
    fireEvent.click(await screen.findByRole("checkbox", { name: "서울" }));
    await press(/^기술/);
    await screen.findByRole("checkbox", { name: "Java" });
    await pick("Java");
    await press(/^직무/);
    await pick("백엔드");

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
    show(<JobList />);
    await press(/^기술/);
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
    show(<JobList />);
    await press(/^기술/);
    await screen.findByRole("checkbox", { name: "Java" });
    const search = screen.getByRole("searchbox", { name: "기술 검색" });
    const searched = () => calls.filter((call) => call.startsWith("/skills?"));
    vi.useFakeTimers({ toFake: ["setTimeout", "clearTimeout"] });

    for (const value of ["K", "Ko", "Kot"]) {
      fireEvent.change(search, { target: { value } });
    }

    // 대기 중인 transition 이 없어 React 의 act 를 쓴다. 남은 갱신을 모두 처리한 뒤에 봐야 0번이 뜻이 있다.
    vi.stubGlobal("IS_REACT_ACT_ENVIRONMENT", true);
    await reactAct(async () => void vi.advanceTimersByTime(299));
    expect(searched()).toEqual([]);
    // apiFetch 는 로그인 토큰을 확인한 뒤에 보내므로 한 박자 늦다.
    await reactAct(async () => void vi.advanceTimersByTime(1));
    expect(searched()).toEqual(["/skills?query=Kot"]);
  });

  it("칩 하나를 빼거나 모두 지운다. 검색어는 남는다", async () => {
    address.query = "q=서버&career=NEW&career=Y1_3&job=DATA";
    const calls = server();
    show(<JobList />);
    await screen.findByText("공고 1");

    await press("경력 신입 빼기");
    await vi.waitFor(() => expect(lastList(calls).getAll("careerRanges")).toEqual(["Y1_3"]));

    await press("모두 지우기");
    await vi.waitFor(() => expect(lastList(calls).toString()).toBe("query=%EC%84%9C%EB%B2%84"));
    expect(screen.queryByRole("button", { name: /빼기$/ })).toBeNull();
  });

  it("마감 공고 숨기기를 끄고 다시 켠다", async () => {
    const calls = server();
    show(<JobList />);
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
    show(<JobList />);
    expect(await screen.findByText("조건에 맞는 공고가 없어요")).toBeTruthy();

    await press("모두 지우기");

    expect(await screen.findByText("공고 1")).toBeTruthy();
  });

  it("펼친 메뉴는 Esc 와 바깥 누르기로 닫힌다", async () => {
    server();
    show(<JobList />);
    await press(/^경력.*▾$/);
    fireEvent.keyDown(document, { key: "Escape" });
    expect(screen.queryByRole("checkbox", { name: "신입" })).toBeNull();

    await press(/^경력.*▾$/);
    fireEvent.pointerDown(document.body);
    expect(screen.queryByRole("checkbox", { name: "신입" })).toBeNull();
  });
});

describe("공고 목록: 더 보기", () => {
  const two = (url: URL) =>
    ok(url.searchParams.get("cursor") ? page([3], 3) : page([1, 2], 3, "2027-01-01_2"));

  it("남은 수를 보여 주고, 누르면 cursor 로 이어 붙인다", async () => {
    const calls = server(two);
    show(<JobList />);
    await screen.findByText("공고 1");

    await press("더 보기 1개 남음");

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
    show(<JobList />);
    await screen.findByText("공고 1");

    await press("더 보기 1개 남음");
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
    show(<JobList />);

    await type("개발");
    await vi.waitFor(() => expect(address.waiting).toHaveLength(1));
    await type("개발자");
    await act(async () => address.arrive());

    expect(box().value).toBe("개발자");
    await vi.waitFor(() => expect(address.waiting).toHaveLength(1));
    await act(async () => address.arrive());
    expect(box().value).toBe("개발자");
    await vi.waitFor(() => expect(lastList(calls).get("query")).toBe("개발자"));
  });

  it("조건을 이어서 바꾸면 앞의 선택이 남는다", async () => {
    address.delayed = true;
    const calls = server();
    show(<JobList />);

    await press(/^경력.*▾$/);
    await pick("신입");
    expect(checked("신입")).toBe(true);
    await pick("1~3년");
    await act(async () => address.arrive());

    expect(checked("신입")).toBe(true);
    expect(checked("1~3년")).toBe(true);
    await act(async () => address.arrive());
    expect(address.query).toBe("career=NEW&career=Y1_3");
    await vi.waitFor(() => expect(lastList(calls).getAll("careerRanges")).toEqual(["NEW", "Y1_3"]));
  });

  it("검색어가 반영되기 전에 조건을 골라도 검색어가 남는다", async () => {
    address.delayed = true;
    server();
    show(<JobList />);

    await type("개발");
    await vi.waitFor(() => expect(address.waiting).toHaveLength(1));
    await press(/^경력.*▾$/);
    await pick("신입");

    expect(new URLSearchParams(address.waiting.at(-1)!.split("?")[1]).get("q")).toBe("개발");
  });

  it("반영을 기다리는 중에도 뒤로 가기는 따라간다", async () => {
    address.delayed = true;
    server();
    show(<JobList />);
    await type("개발");
    await vi.waitFor(() => expect(address.waiting).toHaveLength(1));

    await act(async () => address.apply("/jobs?q=서버"));

    expect(box().value).toBe("서버");
  });

  it("켰다 바로 끄고 뒤로 가면, 중간 주소가 건너뛰어졌어도 따라간다", async () => {
    address.delayed = true;
    server();
    show(<JobList />);
    await press(/^경력.*▾$/);
    await pick("신입");
    await pick("신입");
    // 라우터가 중간 주소를 건너뛰고 마지막 것(처음과 같은 주소)만 반영한다.
    await act(async () => address.apply(address.waiting.at(-1)!));

    await act(async () => {
      startNavigation("traverse");
      return address.apply("/jobs?career=NEW");
    });

    expect(checked("신입")).toBe(true);
  });
});

describe("공고 목록: 검색을 보낸 직후, 주소가 바뀌기 전", () => {
  const box = () => screen.getByRole<HTMLInputElement>("searchbox", { name: "공고 검색" });
  const lastSent = () => new URLSearchParams(address.waiting.at(-1)!.split("?")[1]);

  /** 치기를 멈춘 때를 만든다. 마이크로태스크만 비우고 곧바로 다음 동작을 한다. */
  async function send(value: string) {
    typeNow(value);
    await Promise.resolve();
    vi.advanceTimersByTime(300);
    await Promise.resolve();
  }

  /** 경력 메뉴를 열어 둔 채 "개발"을 보낸다. */
  async function sent(page: ReactNode = <JobList />) {
    server();
    show(page);
    await screen.findByText("공고 1");
    await press(/^경력.*▾$/);
    address.delayed = true;
    vi.useFakeTimers({ toFake: ["setTimeout", "clearTimeout"] });
    await send("개발");
    expect(address.waiting).toHaveLength(1);
  }

  /** 방문 기록을 옮긴다. */
  function travel(href: string) {
    return act(async () => {
      startTransition(() => startNavigation("traverse"));
      return address.apply(href);
    });
  }

  /** 위쪽 메뉴의 링크를 누른다. Next 처럼 이동의 transition 안에서 알리고, 도착은 따로 한다. */
  const clickLink = () =>
    act(() =>
      startTransition(() => {
        startNavigation("push");
        address.set(new Promise<never>(() => {}));
      }),
    );

  it("더 친 글자를 지우지 않는다", async () => {
    await sent();

    await type("개발자");

    expect(box().value).toBe("개발자");
  });

  it("지우면 빈 칸으로 남고 검색어를 뺀 주소를 보낸다", async () => {
    await sent();

    await send("");

    expect(box().value).toBe("");
    expect(lastSent().get("q")).toBeNull();
  });

  it("조건을 골라도 검색어가 남는다", async () => {
    await sent();

    await pick("신입");

    expect(box().value).toBe("개발");
    expect(lastSent().get("q")).toBe("개발");
  });

  it("검색어를 연달아 바꾸면 마지막 것이 남는다", async () => {
    await sent();

    await send("개발자");
    await pick("신입");
    await act(async () => address.arrive());

    expect(box().value).toBe("개발자");
    expect(lastSent().get("q")).toBe("개발자");
  });

  it("조건이 같은 방문 기록으로 옮기면, 버려진 검색어가 다음 조건에 붙지 않는다", async () => {
    await sent();

    await travel("/jobs");
    await pick("신입");

    expect(box().value).toBe("");
    expect(lastSent().toString()).toBe("career=NEW");
  });

  it("조건이 다른 방문 기록으로 뒤로, 앞으로 가면 그 주소를 따른다", async () => {
    await sent();

    await travel("/jobs?q=서버");
    expect(box().value).toBe("서버");
    await travel("/jobs?q=디자인");
    await pick("신입");

    expect(box().value).toBe("디자인");
    expect(lastSent().get("q")).toBe("디자인");
  });

  it("주소가 같은 화면으로 가는 링크를 누르면, 버려진 검색어가 남지 않는다", async () => {
    await sent();

    await clickLink();
    await act(async () => address.apply("/jobs"));

    expect(box().value).toBe("");
    await pick("신입");
    expect(lastSent().toString()).toBe("career=NEW");
  });

  it("주소가 바뀌기 전에 상세를 열면, '목록'은 취소된 검색 없이 앞의 조건으로 간다", async () => {
    address.query = "career=NEW";
    await sent(
      <Hideable>
        <JobList />
      </Hideable>,
    );

    // 공고를 열면 라우터는 보낸 주소를 버리고, 목록은 숨는다.
    await clickLink();
    await hide();
    await act(async () => address.apply("/jobs/7"));
    renderPage(
      <LoginPromptProvider>
        <JobDetail posting={posting()} now={new Date()} />
      </LoginPromptProvider>,
    );

    expect(screen.getByRole("link", { name: "목록" }).getAttribute("href")).toBe(
      "/jobs?career=NEW",
    );
  });

  it("보내기 전에 다른 검색어의 방문 기록으로 가면, 그 검색어를 보여 주고 지우지 않는다", async () => {
    address.query = "q=서버";
    server();
    show(<JobList />);
    await screen.findByText("공고 1");
    await act(async () => address.apply("/jobs"));
    address.delayed = true;
    vi.useFakeTimers({ toFake: ["setTimeout", "clearTimeout"] });
    await type("개발");

    await travel("/jobs?q=서버");
    await act(async () => void vi.advanceTimersByTime(300));

    expect(box().value).toBe("서버");
    expect(address.waiting).toEqual([]);
  });

  it("검색어를 보내기 전에 링크를 누르면 보내지 않는다. 옮겨 가는 것을 되돌리지 않는다", async () => {
    server();
    show(<JobList />);
    await screen.findByText("공고 1");
    address.delayed = true;
    vi.useFakeTimers({ toFake: ["setTimeout", "clearTimeout"] });
    await type("개발");

    await clickLink();
    await act(async () => void vi.advanceTimersByTime(300));

    expect(address.waiting).toEqual([]);
    // 입력칸은 도착할 때 비워진다.
    await act(async () => address.apply("/jobs"));
    expect(box().value).toBe("");
  });

  it("보내기 전에 뒤로 갔다가 앞으로 오면, 버려진 검색어를 다시 보내지 않는다", async () => {
    server();
    show(
      <Hideable>
        <JobList />
      </Hideable>,
    );
    await screen.findByText("공고 1");
    address.delayed = true;
    vi.useFakeTimers({ toFake: ["setTimeout", "clearTimeout"] });
    await type("개발");

    // 뒤로 가면 다른 화면이 되고 목록은 숨는다.
    await travel("/calendar");
    await hide();
    await comeBack();
    await act(async () => void vi.advanceTimersByTime(300));

    expect(address.waiting).toEqual([]);
    expect(box().value).toBe("");
  });

  it("주소에 반영되기 전에 다른 화면에 갔다 오면, 버려진 검색어가 남지 않는다", async () => {
    await sent(
      <Hideable>
        <JobList />
      </Hideable>,
    );

    // 다른 화면으로 옮기면 목록은 지워지지 않고 숨는다. 라우터는 보낸 주소를 버린다.
    await clickLink();
    await hide();
    await act(async () => address.apply("/calendar"));
    await comeBack();

    await vi.waitFor(() => expect(box().value).toBe(""));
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
    show(<JobList />);
    await screen.findByText("'없음'가 들어간 공고가 없어요");

    await act(async () => address.apply("/jobs?q=있음"));

    expect(screen.queryByText(/들어간 공고가 없어요/)).toBeNull();
    expect(screen.getByRole("status", { name: "불러오는 중" })).toBeTruthy();
    release();
    expect(await screen.findByText("공고 1")).toBeTruthy();
  });

  it("이전 목록이 보이는 동안에는 찾는 중이라고 알린다", async () => {
    const release = slowServer("있음", [1]);
    show(<JobList />);
    await screen.findByText("공고 1");

    await act(async () => address.apply("/jobs?q=있음"));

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
    show(<JobList />);
    await press(menu);
    expect(await screen.findByText("보기를 못 불렀어요")).toBeTruthy();

    state.broken = false;
    await press("다시 시도");

    expect(await screen.findByRole("checkbox", { name: option })).toBeTruthy();
  });

  it("불러오는 중과 검색 결과 없음을 구분한다", async () => {
    server();
    // 기술 목록의 응답은 release 를 부를 때까지 보류한다.
    let release = () => {};
    const held = new Promise<void>((resolve) => (release = resolve));
    const answer = globalThis.fetch;
    vi.stubGlobal("fetch", async (input: string, init?: RequestInit) => {
      if (new URL(input).pathname.endsWith("/skills")) {
        await held;
      }
      return answer(input, init);
    });
    show(<JobList />);
    await press(/^기술/);
    const menu = screen.getByRole("group", { name: "기술 고르기" });
    expect(menu.querySelector('[role="status"]')).toBeTruthy();
    expect(screen.queryByText("찾는 기술이 없어요")).toBeNull();
    release();
    await screen.findByRole("checkbox", { name: "Java" });

    fireEvent.change(screen.getByRole("searchbox", { name: "기술 검색" }), {
      target: { value: "zzz" },
    });

    expect(await screen.findByText("찾는 기술이 없어요")).toBeTruthy();
  });

  it("검색 결과가 없던 뒤 다시 치면, 부르기 전에는 없다고 하지 않는다", async () => {
    server();
    show(<JobList />);
    await press(/^기술/);
    const search = screen.getByRole("searchbox", { name: "기술 검색" });
    fireEvent.change(search, { target: { value: "zzz" } });
    await screen.findByText("찾는 기술이 없어요");

    fireEvent.change(search, { target: { value: "Kot" } });

    expect(screen.queryByText("찾는 기술이 없어요")).toBeNull();
    expect(await screen.findByRole("checkbox", { name: "Kotlin" })).toBeTruthy();
  });

  it("Esc 로 닫으면 열었던 버튼으로 초점이 돌아온다", () => {
    server();
    show(<JobList />);
    const opener = screen.getByRole("button", { name: /^경력/ });
    fireEvent.click(opener);
    screen.getByRole("checkbox", { name: "신입" }).focus();

    fireEvent.keyDown(document, { key: "Escape" });

    expect(document.activeElement).toBe(opener);
  });
});

describe("공고 상세의 '목록'", () => {
  const listLink = () => screen.getByRole("link", { name: "목록" }).getAttribute("href");

  it.each([
    ["career=NEW&q=%EC%84%9C%EB%B2%84", "/jobs?career=NEW&q=%EC%84%9C%EB%B2%84"],
    ["", "/jobs"],
  ])("마지막으로 본 목록의 조건(%s)으로 간다", async (query, href) => {
    address.query = query;
    server();
    show(<JobList />);
    await screen.findByText("공고 1");
    cleanup();

    renderPage(
      <LoginPromptProvider>
        <JobDetail posting={posting()} now={new Date()} />
      </LoginPromptProvider>,
    );

    expect(listLink()).toBe(href);
  });
});
