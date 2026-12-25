// @vitest-environment jsdom
import { cleanup, fireEvent, render, screen } from "@testing-library/react";
import type { ComponentProps } from "react";
import { afterEach, describe, expect, it, vi } from "vitest";

import { JobRow } from "../_components/job-row";
import { posting } from "../_lib/fixture";
import { JobDetail } from "./job-detail";

// 라우터 없이는 Link 가 onNavigate 를 부르지 않아, 화면을 옮기는 누르기만 흉내 낸다.
let moved = false;
vi.mock("next/link", () => ({
  default: ({
    href,
    onNavigate,
    ...props
  }: ComponentProps<"a"> & { onNavigate?: (event: { preventDefault(): void }) => void }) => (
    <a
      {...props}
      href={href}
      onClick={(event) => {
        event.preventDefault();
        moved = true;
        onNavigate?.({ preventDefault: () => (moved = false) });
      }}
    />
  ),
}));

const NOW = new Date("2027-01-01T00:00:00+09:00");

/** 상세에서 '목록'을 누르고, 뒤로 갔는지와 /jobs 로 옮겼는지를 돌려준다. */
function pressList(id: number) {
  const back = vi.spyOn(window.history, "back").mockImplementation(() => {});
  render(<JobDetail posting={posting({ id })} now={NOW} />);
  moved = false;
  fireEvent.click(screen.getByRole("link", { name: "목록" }));
  return { back: back.mock.calls.length, moved };
}

function openFromRow(id: number) {
  render(<JobRow posting={posting({ id })} now={NOW} />);
  fireEvent.click(screen.getByRole("link", { name: "백엔드 개발자" }));
  cleanup();
}

afterEach(() => {
  cleanup();
  vi.restoreAllMocks();
});

describe("공고 상세의 '목록'", () => {
  it("목록에서 들어왔으면 뒤로 가서 고른 조건을 그대로 둔다", () => {
    openFromRow(11);

    expect(pressList(11)).toEqual({ back: 1, moved: false });
  });

  it("주소로 바로 들어왔으면 /jobs 로 옮긴다", () => {
    openFromRow(11);

    expect(pressList(12)).toEqual({ back: 0, moved: true });
  });
});
