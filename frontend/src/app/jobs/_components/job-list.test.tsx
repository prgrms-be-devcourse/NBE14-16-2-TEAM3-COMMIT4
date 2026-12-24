// @vitest-environment jsdom
import { cleanup, screen } from "@testing-library/react";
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
